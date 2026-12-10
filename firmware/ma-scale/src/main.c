/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * MA BIA Smart Scale Main Lifecycle:
 *   Step-on wake (piezo/tare) -> BLE adv + Weigh Scale -> Stability lock ->
 *   50/125 kHz BIA (4- or 8-electrode, refused if USB VBUS present) ->
 *   Notify phone or buffer to NVS -> Idle timeout ->
 *   Power down AFE4300 (0x6000) + gated 3.0V OLED -> nRF52840 System OFF.
 */

#include <stdbool.h>
#include <stdint.h>

#include <zephyr/drivers/gpio.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>
#include <zephyr/sys/atomic.h>
#include <zephyr/sys/poweroff.h>

#if defined(CONFIG_SOC_SERIES_NRF52X)
#include <hal/nrf_power.h>
#endif

#include "afe4300.h"
#include "scale_ble.h"
#include "scale_protocol.h"
#include "scale_store.h"

LOG_MODULE_REGISTER(ma_scale, LOG_LEVEL_INF);

static const struct gpio_dt_spec wake_irq = GPIO_DT_SPEC_GET(DT_ALIAS(wake_irq), gpios);
static const struct gpio_dt_spec tare_btn = GPIO_DT_SPEC_GET(DT_ALIAS(tare_btn), gpios);
static const struct gpio_dt_spec handle_det = GPIO_DT_SPEC_GET(DT_ALIAS(handle_det), gpios);
static const struct gpio_dt_spec chg_stat = GPIO_DT_SPEC_GET_OR(DT_ALIAS(chg_stat), gpios, { 0 });
static const struct gpio_dt_spec disp_pwr = GPIO_DT_SPEC_GET(DT_ALIAS(disp_pwr), gpios);
static const struct gpio_dt_spec vbat_en = GPIO_DT_SPEC_GET(DT_ALIAS(vbat_en), gpios);

static struct afe4300_weight_cal weight_cal;
static struct afe4300_stability stability;

/* Wall-clock base synced by phone CMD_TIME_SYNC; 0 = not yet synced. */
static struct k_spinlock cmd_state_lock;
static uint32_t epoch_base_s;
static int64_t epoch_base_uptime_ms;
static uint8_t meas_seq;

/* Pending command flags set by GATT write callbacks (handled on main thread). */
static atomic_t cmd_flags;
static uint16_t pending_cal_known_10g;
static uint16_t pending_ack_record_id;

#define CMD_BIT_HISTORY_DRAIN 0
#define CMD_BIT_HISTORY_ACK   1
#define CMD_BIT_TARE          2
#define CMD_BIT_CAL_KNOWN     3
#define CMD_BIT_CLEAR_HIST    4
#define CMD_BIT_TIME_SYNCED   5

static uint32_t current_unix_seconds(void)
{
	k_spinlock_key_t key = k_spin_lock(&cmd_state_lock);
	uint32_t base_s = epoch_base_s;
	int64_t base_ms = epoch_base_uptime_ms;
	k_spin_unlock(&cmd_state_lock, key);

	if (base_s == 0U) {
		return 0U;
	}
	int64_t elapsed_s = (k_uptime_get() - base_ms) / 1000LL;
	return (elapsed_s > 0) ? (base_s + (uint32_t)elapsed_s) : base_s;
}

static bool usb_vbus_present(void)
{
#if defined(CONFIG_SOC_SERIES_NRF52X) && !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	/* IEC 60601-1 mains isolation interlock: detect 5V VBUS on MDBT50Q pin 32. */
	return (nrf_power_usbregstatus_vbusdet_get(NRF_POWER) != false);
#else
	return false;
#endif
}

static bool handlebar_connected(void)
{
	if (!gpio_is_ready_dt(&handle_det)) {
		return false;
	}
	return gpio_pin_get_dt(&handle_det) > 0;
}

static uint8_t current_capabilities(void)
{
	uint8_t caps = MA_SCALE_CAP_BIA_50K | MA_SCALE_CAP_BIA_500K |
		       MA_SCALE_CAP_OFFLINE_HISTORY | MA_SCALE_CAP_DISPLAY;
	if (handlebar_connected()) {
		caps |= MA_SCALE_CAP_EIGHT_ELECTRODE;
	}
	return caps;
}

static void refresh_device_info(void)
{
	/* Nominal battery percentage placeholder until SAADC AIN4 3:1 divider read is sampled. */
	const uint8_t battery_pct = 95U;
	scale_ble_set_device_info(current_capabilities(), battery_pct,
				  scale_store_history_count(), weight_cal.valid);
}

static void on_time_sync(uint32_t unix_sec)
{
	k_spinlock_key_t key = k_spin_lock(&cmd_state_lock);
	epoch_base_s = unix_sec;
	epoch_base_uptime_ms = k_uptime_get();
	k_spin_unlock(&cmd_state_lock, key);
	atomic_set_bit(&cmd_flags, CMD_BIT_TIME_SYNCED);
	LOG_INF("Clock synced to unix=%u", unix_sec);
}

static void on_history_drain(void)
{
	atomic_set_bit(&cmd_flags, CMD_BIT_HISTORY_DRAIN);
}

static void on_history_ack(uint16_t last_record_id)
{
	k_spinlock_key_t key = k_spin_lock(&cmd_state_lock);
	pending_ack_record_id = last_record_id;
	atomic_set_bit(&cmd_flags, CMD_BIT_HISTORY_ACK);
	k_spin_unlock(&cmd_state_lock, key);
}

static void on_tare(void)
{
	atomic_set_bit(&cmd_flags, CMD_BIT_TARE);
}

static void on_calibrate_known(uint16_t known_weight_10g)
{
	k_spinlock_key_t key = k_spin_lock(&cmd_state_lock);
	pending_cal_known_10g = known_weight_10g;
	atomic_set_bit(&cmd_flags, CMD_BIT_CAL_KNOWN);
	k_spin_unlock(&cmd_state_lock, key);
}

static void on_clear_history(void)
{
	atomic_set_bit(&cmd_flags, CMD_BIT_CLEAR_HIST);
}

static void drain_history_to_phone(void)
{
	uint8_t total = scale_store_history_count();
	if (total == 0U) {
		(void)scale_ble_notify_history(MA_SCALE_HISTORY_END_IDX, 0U, 0U, 0U, 0U, 0U, 0U,
					       0U);
		return;
	}

	for (uint8_t i = 0; i < total; i++) {
		struct scale_history_entry e;
		if (scale_store_history_get(i, &e) != 0) {
			break;
		}
		int err = scale_ble_notify_history(i, total, e.record_id, e.timestamp_s,
						   e.weight_10g, e.r50_deci_ohm, e.r500_deci_ohm,
						   e.flags);
		if (err != 0) {
			LOG_WRN("History notify %u/%u failed (%d)", i, total, err);
			break;
		}
		k_sleep(K_MSEC(20));
	}
}

static bool process_pending_commands(void)
{
	bool handled = false;

	if (atomic_test_and_clear_bit(&cmd_flags, CMD_BIT_TIME_SYNCED)) {
		handled = true;
	}
	if (atomic_test_and_clear_bit(&cmd_flags, CMD_BIT_HISTORY_DRAIN)) {
		drain_history_to_phone();
		handled = true;
	}
	{
		k_spinlock_key_t key = k_spin_lock(&cmd_state_lock);
		bool do_ack = atomic_test_and_clear_bit(&cmd_flags, CMD_BIT_HISTORY_ACK);
		uint16_t ack_id = pending_ack_record_id;
		k_spin_unlock(&cmd_state_lock, key);

		if (do_ack) {
			(void)scale_store_history_ack(ack_id);
			refresh_device_info();
			handled = true;
		}
	}
	if (atomic_test_and_clear_bit(&cmd_flags, CMD_BIT_CLEAR_HIST)) {
		(void)scale_store_history_clear();
		refresh_device_info();
		handled = true;
	}
	if (atomic_test_and_clear_bit(&cmd_flags, CMD_BIT_TARE)) {
		if (afe4300_calibrate_zero(&weight_cal) == 0) {
			(void)scale_store_save_cal(&weight_cal);
			refresh_device_info();
		}
		handled = true;
	}
	{
		k_spinlock_key_t key = k_spin_lock(&cmd_state_lock);
		bool do_cal = atomic_test_and_clear_bit(&cmd_flags, CMD_BIT_CAL_KNOWN);
		uint16_t known_10g = pending_cal_known_10g;
		k_spin_unlock(&cmd_state_lock, key);

		if (do_cal) {
			if (afe4300_calibrate_known_weight(known_10g, &weight_cal) == 0) {
				(void)scale_store_save_cal(&weight_cal);
				refresh_device_info();
			}
			handled = true;
		}
	}
	return handled;
}

static void configure_board_gpios(void)
{
	if (gpio_is_ready_dt(&wake_irq)) {
		(void)gpio_pin_configure_dt(&wake_irq, GPIO_INPUT);
	}
	if (gpio_is_ready_dt(&tare_btn)) {
		(void)gpio_pin_configure_dt(&tare_btn, GPIO_INPUT);
	}
	if (gpio_is_ready_dt(&handle_det)) {
		(void)gpio_pin_configure_dt(&handle_det, GPIO_INPUT);
	}
	if (chg_stat.port != NULL && gpio_is_ready_dt(&chg_stat)) {
		(void)gpio_pin_configure_dt(&chg_stat, GPIO_INPUT);
	}
	if (gpio_is_ready_dt(&disp_pwr)) {
		(void)gpio_pin_configure_dt(&disp_pwr, GPIO_OUTPUT_ACTIVE);
	}
	if (gpio_is_ready_dt(&vbat_en)) {
		/* Keep Q2/Q4 high-side VBAT divider OFF except during explicit SAADC reads. */
		(void)gpio_pin_configure_dt(&vbat_en, GPIO_OUTPUT_INACTIVE);
	}
}

static void enter_deep_sleep(void)
{
	LOG_INF("Entering System OFF deep sleep");
	(void)scale_ble_stop_adv();
	(void)afe4300_power_down();
	if (gpio_is_ready_dt(&vbat_en)) {
		(void)gpio_pin_set_dt(&vbat_en, 0);
	}
	if (gpio_is_ready_dt(&disp_pwr)) {
		/* Cut Q3 (+3V0_DISP); R34 pulls Q3.G high, R33 bleeds rail to 0V (0 uA). */
		(void)gpio_pin_set_dt(&disp_pwr, 0);
	}
	/* Arm GPIO DETECT on piezo step-on wake and tare button for System OFF wake. */
	if (gpio_is_ready_dt(&wake_irq)) {
		(void)gpio_pin_interrupt_configure_dt(&wake_irq, GPIO_INT_LEVEL_ACTIVE);
	}
	if (gpio_is_ready_dt(&tare_btn)) {
		(void)gpio_pin_interrupt_configure_dt(&tare_btn, GPIO_INT_LEVEL_ACTIVE);
	}
	k_sleep(K_MSEC(50));
	sys_poweroff();
}

int main(void)
{
	LOG_INF("MA BIA Smart Scale booting (fw %u.%u.%u)", MA_SCALE_FW_MAJOR, MA_SCALE_FW_MINOR,
		MA_SCALE_FW_PATCH);
	configure_board_gpios();

	if (scale_store_init() == 0) {
		(void)scale_store_load_cal(&weight_cal);
	}

	const struct scale_ble_callbacks cbs = {
		.on_time_sync = on_time_sync,
		.on_history_drain = on_history_drain,
		.on_history_ack = on_history_ack,
		.on_tare = on_tare,
		.on_calibrate_known = on_calibrate_known,
		.on_clear_history = on_clear_history,
	};
	if (scale_ble_init(&cbs) == 0) {
		refresh_device_info();
		(void)scale_ble_start_adv();
	}

	if (afe4300_init() != 0 || afe4300_enter_weigh_mode() != 0) {
		LOG_ERR("AFE4300 bring-up failed");
		k_sleep(K_SECONDS(5));
		enter_deep_sleep();
	}

	/* Hold tare button at boot -> zero calibration. */
	if (gpio_is_ready_dt(&tare_btn) && gpio_pin_get_dt(&tare_btn) > 0) {
		if (afe4300_calibrate_zero(&weight_cal) == 0) {
			(void)scale_store_save_cal(&weight_cal);
			refresh_device_info();
		}
	}

	afe4300_stability_reset(&stability, CONFIG_MA_SCALE_SETTLE_WINDOW_SAMPLES,
				CONFIG_MA_SCALE_SETTLE_TOLERANCE_10G);

	bool settled_sent = false;
	int64_t last_activity_ms = k_uptime_get();
	const uint16_t max_load_10g = (uint16_t)(CONFIG_MA_SCALE_MAX_LOAD_KG * 100U);

	while (true) {
		if (process_pending_commands()) {
			last_activity_ms = k_uptime_get();
		}

		int32_t adc_counts = 0;
		if (afe4300_read_adc_averaged(4U, &adc_counts) == 0) {
			uint16_t weight_10g = afe4300_counts_to_weight_10g(adc_counts, &weight_cal);

			if (weight_10g >= CONFIG_MA_SCALE_MIN_STEP_ON_10G) {
				last_activity_ms = k_uptime_get();
				uint8_t flags = (weight_10g > max_load_10g)
							? MA_SCALE_FLAG_OVERLOAD
							: 0U;

				if (!settled_sent) {
					(void)scale_ble_notify_measurement(
						flags, meas_seq++, weight_10g, 0U, 0U,
						current_unix_seconds(), NULL);

					uint16_t settled_10g = 0U;
					if (flags == 0U &&
					    afe4300_stability_push(&stability, weight_10g,
								   &settled_10g)) {
						struct afe4300_bia_result bia = { 0 };
						bool has_bia = false;
						if (usb_vbus_present()) {
							LOG_WRN("USB VBUS present: BIA blocked");
						} else {
							has_bia = (afe4300_measure_bia(
									   handlebar_connected(),
									   &bia) == 0 &&
								   bia.r50_deci_ohm > 0U);
						}
						uint8_t final_flags = MA_SCALE_FLAG_STABLE;
						if (has_bia) {
							final_flags |= MA_SCALE_FLAG_HAS_BIA;
						}
						uint32_t ts = current_unix_seconds();

						LOG_INF("Settled: %u.%02u kg r50=%u rhi=%u",
							settled_10g / 100U, settled_10g % 100U,
							bia.r50_deci_ohm, bia.r500_deci_ohm);

						int nerr = scale_ble_notify_measurement(
							final_flags, meas_seq++, settled_10g,
							bia.r50_deci_ohm, bia.r500_deci_ohm, ts,
							(has_bia && bia.has_segmental) ? &bia.seg : NULL);
						if (nerr != 0) {
							(void)scale_store_push_history(
								ts, settled_10g, bia.r50_deci_ohm,
								bia.r500_deci_ohm, final_flags);
							refresh_device_info();
						}
						settled_sent = true;
						(void)afe4300_enter_weigh_mode();
					}
				}
			} else if (settled_sent) {
				/* User stepped off: allow another weigh-in before sleep. */
				settled_sent = false;
				afe4300_stability_reset(&stability,
							CONFIG_MA_SCALE_SETTLE_WINDOW_SAMPLES,
							CONFIG_MA_SCALE_SETTLE_TOLERANCE_10G);
			}
		}

		if ((k_uptime_get() - last_activity_ms) >=
		    ((int64_t)CONFIG_MA_SCALE_IDLE_SLEEP_S * 1000LL)) {
			if (!scale_ble_is_connected()) {
				enter_deep_sleep();
			}
			/* Keep link alive briefly while connected, then sleep on extended idle. */
			if ((k_uptime_get() - last_activity_ms) >=
			    ((int64_t)CONFIG_MA_SCALE_IDLE_SLEEP_S * 3000LL)) {
				enter_deep_sleep();
			}
		}

		k_sleep(K_MSEC(100));
	}
}
