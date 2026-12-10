/*
 * MA Smart Water Bottle — Main Firmware Loop
 *
 * Ultra-low-power state machine:
 *   SLEEP (LIS2DH12 10 Hz motion wake via PORT SENSE, VL53L8CX TOF_PWR_EN=0, ~24 uA avg)
 *     -> ACCEL_INT1 motion wake
 *     -> WAIT_UPRIGHT_STILL (poll LIS2DH12 @ 25 Hz until signed +Z upright & still >= 2.0 s)
 *     -> MEASURE (VL53L8CX 8x8 AN6271 center-zone burst + gated NTC + high-side VBAT + AC TDS)
 *     -> SIP/REFILL DETECT -> NVS ring buffer + BLE notify (if connected)
 *     -> SLEEP
 */
#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <zephyr/device.h>
#include <zephyr/drivers/adc.h>
#include <zephyr/drivers/gpio.h>
#include <zephyr/drivers/i2c.h>
#include <zephyr/drivers/watchdog.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>

#include "bottle_ble.h"
#include "bottle_protocol.h"
#include "bottle_store.h"
#include "tof_sensor.h"

LOG_MODULE_REGISTER(ma_bottle, LOG_LEVEL_INF);

/* ST LIS2DH12TR accelerometer registers (CS=SA0=+3V0_RAIL -> 0 nA leak, 7-bit addr 0x19) */
#define LIS2DH12_I2C_ADDR     0x19u
#define LIS2DH12_WHO_AM_I     0x0Fu
#define LIS2DH12_WHO_AM_I_VAL 0x33u
#define LIS2DH12_CTRL_REG1    0x20u
#define LIS2DH12_CTRL_REG2    0x21u
#define LIS2DH12_CTRL_REG3    0x22u
#define LIS2DH12_CTRL_REG4    0x23u
#define LIS2DH12_OUT_X_L      0x28u
#define LIS2DH12_INT1_CFG     0x30u
#define LIS2DH12_INT1_SRC     0x31u
#define LIS2DH12_INT1_THS     0x32u
#define LIS2DH12_INT1_DUR     0x33u

/* Upright / still gating constants (mg; LIS2DH12 mounted on F.Cu with +Z pointing UP) */
#define ACCEL_POLL_MS           200
#define ACCEL_WAIT_TIMEOUT_MS   60000
#define ACCEL_UPRIGHT_Z_MIN_MG  920  /* +cos(23 deg) * 1000 mg (signed! rejects upside-down) */
#define ACCEL_UPRIGHT_XY_MAX_MG 390  /* sin(23 deg) * 1000 mg */
#define ACCEL_STILL_DELTA_MG    45

/* NTC thermistor B-parameter constants (10k @ 25 C, B=3435 K, 10k 0.1% top ref) */
#define NTC_BETA_K              3435.0f
#define NTC_T0_K                298.15f
#define ADC_FULL_SCALE_12BIT    4095.0f

/* Optional AC TDS constants (1 kHz bipolar excitation, 10 uF C12, 1.0 kOhm ref, 1 MOhm bleed) */
#define TDS_AC_HALF_PERIOD_US   500
#define TDS_AC_CYCLES           16
#define TDS_REF_OHMS            1000.0f
#define TDS_CELL_CONSTANT_CM    1.0f
#define TDS_OPEN_ADC_MAX        4060

/* Devicetree handles */
static const struct device *g_i2c_dev = DEVICE_DT_GET(DT_ALIAS(tof_i2c));
static const struct gpio_dt_spec g_tof_pwr_en = GPIO_DT_SPEC_GET(DT_NODELABEL(tof_pwr_en), gpios);
static const struct gpio_dt_spec g_tof_int = GPIO_DT_SPEC_GET(DT_NODELABEL(tof_int), gpios);
static const struct gpio_dt_spec g_accel_int1 = GPIO_DT_SPEC_GET(DT_NODELABEL(accel_int1), gpios);
static const struct gpio_dt_spec g_ntc_en = GPIO_DT_SPEC_GET(DT_NODELABEL(ntc_en), gpios);
static const struct gpio_dt_spec g_vbat_en = GPIO_DT_SPEC_GET(DT_NODELABEL(vbat_en), gpios);
static const struct gpio_dt_spec g_tds_drv_a = GPIO_DT_SPEC_GET(DT_NODELABEL(tds_drv_a), gpios);
static const struct gpio_dt_spec g_tds_drv_b = GPIO_DT_SPEC_GET(DT_NODELABEL(tds_drv_b), gpios);
static const struct gpio_dt_spec g_chg_stat = GPIO_DT_SPEC_GET(DT_NODELABEL(chg_stat), gpios);
static const struct gpio_dt_spec g_vbus_det = GPIO_DT_SPEC_GET(DT_NODELABEL(vbus_det), gpios);
static const struct gpio_dt_spec g_led_r = GPIO_DT_SPEC_GET(DT_ALIAS(led_red), gpios);
static const struct gpio_dt_spec g_led_g = GPIO_DT_SPEC_GET(DT_ALIAS(led_green), gpios);
static const struct gpio_dt_spec g_led_b = GPIO_DT_SPEC_GET(DT_ALIAS(led_blue), gpios);

static const struct adc_dt_spec g_adc_ntc = ADC_DT_SPEC_GET_BY_NAME(DT_PATH(zephyr_user), ntc);
static const struct adc_dt_spec g_adc_vbat = ADC_DT_SPEC_GET_BY_NAME(DT_PATH(zephyr_user), vbat);
static const struct adc_dt_spec g_adc_tds = ADC_DT_SPEC_GET_BY_NAME(DT_PATH(zephyr_user), tds);

/* Runtime state */
static struct tof_sensor_ctx g_tof;
static struct tof_sip_tracker g_sip_tracker;
static struct gpio_callback g_accel_cb;
static K_SEM_DEFINE(g_wake_sem, 0, 1);

static atomic_t g_pending_flags;
#define WAKE_FLAG_MOTION    BIT(0)
#define WAKE_FLAG_TELEMETRY BIT(1)
#define WAKE_FLAG_DRAIN_LOG BIT(2)
#define WAKE_FLAG_CAL_EMPTY BIT(3)
#define WAKE_FLAG_CAL_FULL  BIT(4)

static struct k_spinlock g_state_lock;
static bool g_time_synced;
static int64_t g_epoch_offset_s;
static bool g_reminder_enabled = (CONFIG_MA_BOTTLE_REMINDER_DEFAULT_MIN > 0);
static uint16_t g_reminder_interval_min = CONFIG_MA_BOTTLE_REMINDER_DEFAULT_MIN;
static int64_t g_last_sip_uptime_s;

static uint32_t current_timestamp_s(bool *is_synced)
{
	int64_t up_s = k_uptime_get() / 1000;
	k_spinlock_key_t key = k_spin_lock(&g_state_lock);
	bool synced = g_time_synced;
	int64_t offset_s = g_epoch_offset_s;

	k_spin_unlock(&g_state_lock, key);
	if (is_synced) {
		*is_synced = synced;
	}
	if (synced) {
		int64_t wall = up_s + offset_s;

		return (wall > 0) ? (uint32_t)wall : 0u;
	}
	return (uint32_t)up_s;
}

static void led_pulse(bool r, bool g, bool b, uint32_t duration_ms)
{
	(void)gpio_pin_set_dt(&g_led_r, r ? 1 : 0);
	(void)gpio_pin_set_dt(&g_led_g, g ? 1 : 0);
	(void)gpio_pin_set_dt(&g_led_b, b ? 1 : 0);
	k_msleep(duration_ms);
	(void)gpio_pin_set_dt(&g_led_r, 0);
	(void)gpio_pin_set_dt(&g_led_g, 0);
	(void)gpio_pin_set_dt(&g_led_b, 0);
}

/* --- ST LIS2DH12TR Accelerometer (Motion Wake + Signed +Z Upright/Still Gating) --- */

static int lis2dh_write(uint8_t reg, uint8_t val)
{
	uint8_t buf[2] = { reg, val };

	return i2c_write(g_i2c_dev, buf, sizeof(buf), LIS2DH12_I2C_ADDR);
}

static int lis2dh_configure_sleep_wake(void)
{
	/* 10 Hz low-power mode (2 uA), XYZ enabled, HPF on INT1, threshold ~192 mg */
	int err = lis2dh_write(LIS2DH12_CTRL_REG1, 0x2Fu); /* ODR=10Hz, LPen=1, XYZ=1 */

	if (err == 0) {
		err = lis2dh_write(LIS2DH12_CTRL_REG2, 0x09u); /* HPF enabled on IA1 */
	}
	if (err == 0) {
		err = lis2dh_write(LIS2DH12_CTRL_REG3, 0x40u); /* Route IA1 to INT1 */
	}
	if (err == 0) {
		err = lis2dh_write(LIS2DH12_CTRL_REG4, 0x00u); /* +/-2g full scale */
	}
	if (err == 0) {
		err = lis2dh_write(LIS2DH12_INT1_THS, 0x0Cu); /* 12 * 16 mg = 192 mg */
	}
	if (err == 0) {
		err = lis2dh_write(LIS2DH12_INT1_DUR, 0x01u); /* 100 ms duration */
	}
	if (err == 0) {
		err = lis2dh_write(LIS2DH12_INT1_CFG, 0x2Au); /* XHIE | YHIE | ZHIE */
	}
	return err;
}

static int lis2dh_read_mg(int16_t *ax_mg, int16_t *ay_mg, int16_t *az_mg)
{
	uint8_t reg = LIS2DH12_OUT_X_L | 0x80u; /* Auto-increment multi-byte read */
	uint8_t raw[6] = { 0 };
	int err = i2c_write_read(g_i2c_dev, LIS2DH12_I2C_ADDR, &reg, 1, raw, sizeof(raw));

	if (err < 0) {
		return err;
	}
	/* Left-justified 10/12-bit +/-2g: 16 LSB = 1 mg in 16-bit signed representation */
	int16_t rx = (int16_t)(((uint16_t)raw[1] << 8) | raw[0]);
	int16_t ry = (int16_t)(((uint16_t)raw[3] << 8) | raw[2]);
	int16_t rz = (int16_t)(((uint16_t)raw[5] << 8) | raw[4]);

	*ax_mg = (int16_t)(rx >> 4);
	*ay_mg = (int16_t)(ry >> 4);
	*az_mg = (int16_t)(rz >> 4);
	return 0;
}

static bool is_upright_mg(int16_t ax, int16_t ay, int16_t az)
{
	int32_t abs_x = (ax < 0) ? -(int32_t)ax : (int32_t)ax;
	int32_t abs_y = (ay < 0) ? -(int32_t)ay : (int32_t)ay;

	/*
	 * Signed +Z check: LIS2DH12TR sits on F.Cu with +Z pointing upward, so an upright
	 * bottle reads az ~ +1000 mg while an upside-down bottle/lid reads az ~ -1000 mg
	 * and MUST be rejected (never use abs(az)!).
	 */
	return (az >= ACCEL_UPRIGHT_Z_MIN_MG) &&
	       (abs_x <= ACCEL_UPRIGHT_XY_MAX_MG) &&
	       (abs_y <= ACCEL_UPRIGHT_XY_MAX_MG);
}

static bool wait_for_upright_and_still(void)
{
	/* Switch to 25 Hz normal mode briefly while waiting for the bottle to settle. */
	(void)lis2dh_write(LIS2DH12_CTRL_REG1, 0x37u);

	int16_t prev_x = 0, prev_y = 0, prev_z = 0;
	bool have_prev = false;
	int still_ms = 0;

	for (int elapsed = 0; elapsed < ACCEL_WAIT_TIMEOUT_MS; elapsed += ACCEL_POLL_MS) {
		int16_t ax = 0, ay = 0, az = 0;

		if (lis2dh_read_mg(&ax, &ay, &az) == 0) {
			bool upright = is_upright_mg(ax, ay, az);
			bool still = false;

			if (have_prev) {
				int dx = (ax > prev_x) ? (ax - prev_x) : (prev_x - ax);
				int dy = (ay > prev_y) ? (ay - prev_y) : (prev_y - ay);
				int dz = (az > prev_z) ? (az - prev_z) : (prev_z - az);

				still = (dx <= ACCEL_STILL_DELTA_MG) &&
					(dy <= ACCEL_STILL_DELTA_MG) &&
					(dz <= ACCEL_STILL_DELTA_MG);
			}
			prev_x = ax;
			prev_y = ay;
			prev_z = az;
			have_prev = true;

			if (upright && still) {
				still_ms += ACCEL_POLL_MS;
				if (still_ms >= CONFIG_MA_BOTTLE_STILL_DEBOUNCE_MS) {
					(void)lis2dh_configure_sleep_wake();
					return true;
				}
			} else {
				still_ms = 0;
			}
		}
		k_msleep(ACCEL_POLL_MS);
	}

	(void)lis2dh_configure_sleep_wake();
	return false;
}

static void accel_int1_isr(const struct device *dev, struct gpio_callback *cb, uint32_t pins)
{
	ARG_UNUSED(dev);
	ARG_UNUSED(cb);
	ARG_UNUSED(pins);
	atomic_or(&g_pending_flags, WAKE_FLAG_MOTION);
	k_sem_give(&g_wake_sem);
}

/* --- Gated Analog Sensors (NTC Temperature, High-Side VBAT, Optional AC TDS) --- */

static int read_adc_raw(const struct adc_dt_spec *spec, int16_t *out_raw)
{
	int16_t buf = 0;
	struct adc_sequence seq = {
		.buffer = &buf,
		.buffer_size = sizeof(buf),
	};

	int err = adc_sequence_init_dt(spec, &seq);

	if (err == 0) {
		err = adc_read(spec->dev, &seq);
	}
	if (err == 0) {
		*out_raw = (buf < 0) ? 0 : buf;
	}
	return err;
}

static bool sample_ntc_deci_c(int16_t *out_deci_c)
{
	*out_deci_c = MA_BOTTLE_TEMP_INVALID;
	(void)gpio_pin_set_dt(&g_ntc_en, 1);
	k_busy_wait(300);

	int16_t raw = 0;
	int err = read_adc_raw(&g_adc_ntc, &raw);

	(void)gpio_pin_set_dt(&g_ntc_en, 0);
	if (err < 0 || raw <= 20 || raw >= 4075) {
		return false;
	}

	/* Divider: VDD -> 10k 0.1% ref -> AIN0 -> 10k NTC -> Q1 -> GND => R_ntc/R_ref = raw/(4095-raw) */
	float ratio = (float)raw / (ADC_FULL_SCALE_12BIT - (float)raw);
	float inv_t = (1.0f / NTC_T0_K) + (logf(ratio) / NTC_BETA_K);
	float temp_c = (1.0f / inv_t) - 273.15f;

	if (temp_c < -20.0f || temp_c > 110.0f) {
		return false;
	}
	*out_deci_c = (int16_t)lroundf(temp_c * 10.0f);
	return true;
}

static uint8_t sample_battery_pct(void)
{
	/* Drives Q2 (BSS138W) -> pulls Q3 (SI2301CDS) P-FET gate low -> enables R7/R8 divider. */
	(void)gpio_pin_set_dt(&g_vbat_en, 1);
	k_busy_wait(300);

	int16_t raw = 0;
	int err = read_adc_raw(&g_adc_vbat, &raw);

	(void)gpio_pin_set_dt(&g_vbat_en, 0);
	if (err < 0) {
		return 0u;
	}

	/* 1/2 resistor divider, 3.6 V full scale -> V_bat_mV = raw * 7200 / 4095 */
	int32_t vbat_mv = ((int32_t)raw * 7200) / 4095;

	if (vbat_mv >= 4180) {
		return 100u;
	}
	if (vbat_mv <= 3300) {
		return 0u;
	}
	return (uint8_t)(((vbat_mv - 3300) * 100) / (4180 - 3300));
}

static bool sample_ac_tds_ppm(int16_t temp_deci_c, bool temp_valid, uint16_t *out_ppm)
{
	*out_ppm = MA_BOTTLE_TDS_INVALID;
#if !IS_ENABLED(CONFIG_MA_BOTTLE_ENABLE_TDS)
	ARG_UNUSED(temp_deci_c);
	ARG_UNUSED(temp_valid);
	return false;
#else
	(void)gpio_pin_configure_dt(&g_tds_drv_a, GPIO_OUTPUT_INACTIVE);
	(void)gpio_pin_configure_dt(&g_tds_drv_b, GPIO_OUTPUT_INACTIVE);

	int32_t pos_sum = 0;
	int32_t neg_sum = 0;
	bool adc_ok = true;

	/* Zero-DC bipolar 1 kHz square wave through 10 uF C12 + 1 MOhm bleed prevents corrosion. */
	for (int i = 0; i < TDS_AC_CYCLES; i++) {
		int16_t raw_pos = 0;
		int16_t raw_neg = 0;

		(void)gpio_pin_set_dt(&g_tds_drv_a, 1);
		(void)gpio_pin_set_dt(&g_tds_drv_b, 0);
		k_busy_wait(TDS_AC_HALF_PERIOD_US / 2);
		if (read_adc_raw(&g_adc_tds, &raw_pos) < 0) {
			adc_ok = false;
			break;
		}
		k_busy_wait(TDS_AC_HALF_PERIOD_US / 2);

		(void)gpio_pin_set_dt(&g_tds_drv_a, 0);
		(void)gpio_pin_set_dt(&g_tds_drv_b, 1);
		k_busy_wait(TDS_AC_HALF_PERIOD_US / 2);
		if (read_adc_raw(&g_adc_tds, &raw_neg) < 0) {
			adc_ok = false;
			break;
		}
		k_busy_wait(TDS_AC_HALF_PERIOD_US / 2);

		pos_sum += raw_pos;
		neg_sum += raw_neg;
	}

	/* Return drive pins to High-Z input; R21 (1 MOhm) bleeds C12 to 0 V DC. */
	(void)gpio_pin_configure_dt(&g_tds_drv_a, GPIO_INPUT);
	(void)gpio_pin_configure_dt(&g_tds_drv_b, GPIO_INPUT);

	if (!adc_ok) {
		return false;
	}

	int32_t avg_pos = pos_sum / TDS_AC_CYCLES;
	int32_t avg_neg = neg_sum / TDS_AC_CYCLES;

	/* Open-circuit (DNP probe or dry lid -> ~1 MOhm bleed) pulls pos near VDD and neg near GND. */
	if (avg_pos >= TDS_OPEN_ADC_MAX || avg_pos <= 10) {
		return false;
	}

	float v_norm = ((float)avg_pos + (ADC_FULL_SCALE_12BIT - (float)avg_neg)) /
		       (2.0f * ADC_FULL_SCALE_12BIT);
	if (v_norm <= 0.01f || v_norm >= 0.99f) {
		return false;
	}

	float r_water = TDS_REF_OHMS * (v_norm / (1.0f - v_norm));
	float ec_us_cm = (1.0e6f * TDS_CELL_CONSTANT_CM) / r_water;
	float temp_c = temp_valid ? ((float)temp_deci_c / 10.0f) : 25.0f;
	float ec_25 = ec_us_cm / (1.0f + 0.02f * (temp_c - 25.0f));
	float ppm = ec_25 * 0.5f;

	if (ppm < 0.0f || ppm > 5000.0f) {
		return false;
	}
	*out_ppm = (uint16_t)lroundf(ppm);
	return true;
#endif
}

static bool is_vbus_present(void)
{
	/* VBUS_DET (P0.12) via R9/R10 divider + D3 3.3V Zener clamp: 1 when pogo charger docked. */
	return gpio_pin_get_dt(&g_vbus_det) > 0;
}

static bool is_charging_active(void)
{
	/* BQ25101 /CHG (C1) is open-drain active-low (GPIO_ACTIVE_LOW in DT -> 1 while charging). */
	return gpio_pin_get_dt(&g_chg_stat) > 0;
}

/* --- Telemetry & Log Drain Helpers --- */

static int drain_one_cb(const struct ma_bottle_sip_record *rec, void *user_data)
{
	ARG_UNUSED(user_data);
	int err = bottle_ble_notify_sip(rec);

	if (err == 0) {
		k_msleep(20); /* Pace BLE ATT notifications so nothing drops */
	}
	return err;
}

static void run_measurement_cycle(bool upright_confirmed, uint8_t cal_capture_mode)
{
	struct bottle_geometry geom;

	bottle_store_get_geometry(&geom);

	struct tof_sample tof = { 0 };
	int tof_err = tof_sensor_measure_median(&g_tof, &tof);

	if (tof_err == -EAGAIN) {
		/* Brief extra settle for surface wave damping, then retry once. */
		k_msleep(500);
		tof_err = tof_sensor_measure_median(&g_tof, &tof);
	}

	if (tof_err == 0 && tof.valid && cal_capture_mode != 0xFFu) {
		struct bottle_geometry candidate = geom;

		if (cal_capture_mode == MA_BOTTLE_CAL_TARGET_EMPTY) {
			candidate.empty_dist_mm = tof.distance_mm;
		} else if (cal_capture_mode == MA_BOTTLE_CAL_TARGET_FULL &&
			   tof.distance_mm >= VL53L8CX_MIN_DEADZONE_MM) {
			candidate.full_dist_mm = tof.distance_mm;
		}
		if (candidate.empty_dist_mm > candidate.full_dist_mm &&
		    bottle_store_save_geometry(&candidate) == 0) {
			geom = candidate;
			led_pulse(false, true, false, 150);
		}
	}

	int16_t temp_deci_c = MA_BOTTLE_TEMP_INVALID;
	bool temp_ok = sample_ntc_deci_c(&temp_deci_c);
	uint16_t tds_ppm = MA_BOTTLE_TDS_INVALID;
	bool tds_ok = sample_ac_tds_ppm(temp_deci_c, temp_ok, &tds_ppm);
	uint8_t batt_pct = sample_battery_pct();
	bool vbus_docked = is_vbus_present();
	bool chg_active = is_charging_active();
	bool on_charger = vbus_docked || chg_active;

	struct tof_event ev = tof_sip_tracker_update(&g_sip_tracker, &tof, &geom, upright_confirmed);

	if (ev.type == TOF_EVENT_SIP || ev.type == TOF_EVENT_REFILL) {
		bool synced = false;
		uint32_t ts = current_timestamp_s(&synced);
		uint8_t sip_flags = 0u;

		if (temp_ok) {
			sip_flags |= MA_BOTTLE_SIP_TEMP_VALID;
		}
		if (tds_ok) {
			sip_flags |= MA_BOTTLE_SIP_TDS_VALID;
		}
		if (synced) {
			sip_flags |= MA_BOTTLE_SIP_TIME_VALID;
		}
		if (ev.type == TOF_EVENT_REFILL) {
			sip_flags |= MA_BOTTLE_SIP_IS_REFILL;
		}

		struct ma_bottle_sip_record rec = {
			.version = MA_BOTTLE_PROTO_VERSION,
			.flags = sip_flags,
			.timestamp_s = ts,
			.amount_ml = ev.delta_ml,
			.temp_deci_c = temp_deci_c,
			.tds_ppm = tds_ppm,
			.remaining_ml = ev.volume_ml,
		};

		if (bottle_store_append_sip(&rec) == 0) {
			g_last_sip_uptime_s = k_uptime_get() / 1000;
			if (ev.type == TOF_EVENT_SIP) {
				LOG_INF("Sip logged: %u mL (rem=%u mL, seq=%u)",
					rec.amount_ml, rec.remaining_ml, rec.seq);
				led_pulse(false, true, true, 120); /* Subtle cyan confirm */
			} else {
				LOG_INF("Refill logged: +%u mL (now=%u mL)",
					rec.amount_ml, rec.remaining_ml);
				led_pulse(false, true, false, 120);
			}
			if (bottle_ble_is_sip_subscribed()) {
				(void)bottle_ble_notify_sip(&rec);
			}
		}
	}

	uint8_t t_flags = 0u;

	if (on_charger) {
		t_flags |= MA_BOTTLE_FLAG_CHARGING;
	}
	if (tds_ok) {
		t_flags |= MA_BOTTLE_FLAG_TDS_VALID;
	}
	if (temp_ok) {
		t_flags |= MA_BOTTLE_FLAG_TEMP_VALID;
	}
	if (tof_err == 0 && tof.valid) {
		t_flags |= MA_BOTTLE_FLAG_TOF_VALID;
	}
	bool time_synced_now = false;

	(void)current_timestamp_s(&time_synced_now);
	if (time_synced_now) {
		t_flags |= MA_BOTTLE_FLAG_TIME_SYNC;
	}
	if (upright_confirmed) {
		t_flags |= MA_BOTTLE_FLAG_UPRIGHT;
	}

	struct ma_bottle_telemetry telem = {
		.version = MA_BOTTLE_PROTO_VERSION,
		.flags = t_flags,
		.volume_ml = g_sip_tracker.last_volume_ml,
		.capacity_ml = geom.capacity_ml,
		.temp_deci_c = temp_deci_c,
		.tds_ppm = tds_ppm,
		.battery_pct = batt_pct,
		.pending_logs = bottle_store_pending_count(),
		.distance_mm = (tof_err == 0 && tof.valid) ? tof.distance_mm : MA_BOTTLE_DIST_INVALID,
	};
	LOG_DBG("Telem: batt=%u%% vbus=%d chg=%d upright=%d dist=%u",
		batt_pct, vbus_docked, chg_active, upright_confirmed, telem.distance_mm);
	(void)bottle_ble_notify_telemetry(&telem);
}

/* --- BLE Control Command Handlers (lightweight -> wake main thread) --- */

static void on_ble_time_sync(uint32_t unix_epoch_s)
{
	int64_t up_s = k_uptime_get() / 1000;
	k_spinlock_key_t key = k_spin_lock(&g_state_lock);

	g_epoch_offset_s = (int64_t)unix_epoch_s - up_s;
	g_time_synced = true;
	k_spin_unlock(&g_state_lock, key);
	LOG_INF("Clock synced to epoch %u", unix_epoch_s);
}

static void on_ble_request_logs(void)
{
	atomic_or(&g_pending_flags, WAKE_FLAG_DRAIN_LOG);
	k_sem_give(&g_wake_sem);
}

static void on_ble_drain_ack(uint16_t ack_seq)
{
	int cleared = bottle_store_ack_seq(ack_seq);

	LOG_INF("Drain ack seq=%u -> cleared %d records (pending=%u)",
		ack_seq, cleared, bottle_store_pending_count());
}

static void on_ble_calibrate(const struct bottle_geometry *geom)
{
	if (bottle_store_save_geometry(geom) == 0) {
		LOG_INF("Geometry saved: empty=%u full=%u cap=%u diam=%u",
			geom->empty_dist_mm, geom->full_dist_mm,
			geom->capacity_ml, geom->inner_diam_mm);
		atomic_or(&g_pending_flags, WAKE_FLAG_TELEMETRY);
		k_sem_give(&g_wake_sem);
	}
}

static void on_ble_capture_cal(uint8_t target)
{
	if (target == MA_BOTTLE_CAL_TARGET_EMPTY) {
		atomic_or(&g_pending_flags, WAKE_FLAG_CAL_EMPTY);
		k_sem_give(&g_wake_sem);
	} else if (target == MA_BOTTLE_CAL_TARGET_FULL) {
		atomic_or(&g_pending_flags, WAKE_FLAG_CAL_FULL);
		k_sem_give(&g_wake_sem);
	}
}

static void on_ble_request_telemetry(void)
{
	atomic_or(&g_pending_flags, WAKE_FLAG_TELEMETRY);
	k_sem_give(&g_wake_sem);
}

static void on_ble_set_reminder(bool enabled, uint16_t interval_min)
{
	k_spinlock_key_t key = k_spin_lock(&g_state_lock);

	g_reminder_enabled = enabled && (interval_min > 0u);
	g_reminder_interval_min = interval_min;
	k_spin_unlock(&g_state_lock, key);
	LOG_INF("Hydration reminder enabled=%d interval=%u min",
		enabled && (interval_min > 0u), interval_min);
}

static void init_gpio_and_adc(void)
{
	(void)gpio_pin_configure_dt(&g_led_r, GPIO_OUTPUT_INACTIVE);
	(void)gpio_pin_configure_dt(&g_led_g, GPIO_OUTPUT_INACTIVE);
	(void)gpio_pin_configure_dt(&g_led_b, GPIO_OUTPUT_INACTIVE);
	(void)gpio_pin_configure_dt(&g_ntc_en, GPIO_OUTPUT_INACTIVE);
	(void)gpio_pin_configure_dt(&g_vbat_en, GPIO_OUTPUT_INACTIVE);
	(void)gpio_pin_configure_dt(&g_tds_drv_a, GPIO_INPUT);
	(void)gpio_pin_configure_dt(&g_tds_drv_b, GPIO_INPUT);
	(void)gpio_pin_configure_dt(&g_chg_stat, GPIO_INPUT);
	(void)gpio_pin_configure_dt(&g_vbus_det, GPIO_INPUT);

	(void)adc_channel_setup_dt(&g_adc_ntc);
	(void)adc_channel_setup_dt(&g_adc_vbat);
	(void)adc_channel_setup_dt(&g_adc_tds);

	(void)gpio_pin_configure_dt(&g_accel_int1, GPIO_INPUT);
	(void)gpio_pin_interrupt_configure_dt(&g_accel_int1, GPIO_INT_EDGE_TO_ACTIVE);
	gpio_init_callback(&g_accel_cb, accel_int1_isr, BIT(g_accel_int1.pin));
	(void)gpio_add_callback(g_accel_int1.port, &g_accel_cb);
}

int main(void)
{
	LOG_INF("MA Smart Water Bottle booting");
	init_gpio_and_adc();

	if (bottle_store_init() < 0) {
		LOG_ERR("NVS store init failed");
	}

	tof_sip_tracker_init(&g_sip_tracker,
			     CONFIG_MA_BOTTLE_MIN_SIP_ML,
			     CONFIG_MA_BOTTLE_MIN_REFILL_ML);

	if (tof_sensor_init(&g_tof, g_i2c_dev, &g_tof_pwr_en, &g_tof_int,
			    CONFIG_MA_BOTTLE_TOF_INTEGRATION_MS) < 0) {
		LOG_WRN("VL53L8CX not detected (bench/no-sensor mode)");
	}

	uint8_t whoami = 0;
	uint8_t reg = LIS2DH12_WHO_AM_I;

	if (i2c_write_read(g_i2c_dev, LIS2DH12_I2C_ADDR, &reg, 1, &whoami, 1) == 0 &&
	    whoami == LIS2DH12_WHO_AM_I_VAL) {
		(void)lis2dh_configure_sleep_wake();
		LOG_INF("LIS2DH12TR ready @ 0x%02x (10 Hz PORT SENSE wake)", LIS2DH12_I2C_ADDR);
	} else {
		LOG_WRN("LIS2DH12TR not detected @ 0x%02x (0x%02x)", LIS2DH12_I2C_ADDR, whoami);
	}

	const struct bottle_ble_callbacks ble_cbs = {
		.on_time_sync = on_ble_time_sync,
		.on_request_logs = on_ble_request_logs,
		.on_drain_ack = on_ble_drain_ack,
		.on_calibrate = on_ble_calibrate,
		.on_capture_cal = on_ble_capture_cal,
		.on_request_telemetry = on_ble_request_telemetry,
		.on_set_reminder = on_ble_set_reminder,
	};

	if (bottle_ble_init(&ble_cbs) < 0) {
		LOG_ERR("BLE init failed");
	}

	/* Take an initial baseline measurement at boot */
	run_measurement_cycle(true, 0xFFu);
	led_pulse(false, false, true, 150);

	while (true) {
		/* Park in System ON deep sleep; wake every 60 s for reminder check or on IRQ. */
		(void)k_sem_take(&g_wake_sem, K_SECONDS(60));
		uint32_t flags = (uint32_t)atomic_set(&g_pending_flags, 0);

		if (flags & WAKE_FLAG_MOTION) {
			if (wait_for_upright_and_still()) {
				run_measurement_cycle(true, 0xFFu);
			}
		}

		if (flags & WAKE_FLAG_CAL_EMPTY) {
			run_measurement_cycle(true, MA_BOTTLE_CAL_TARGET_EMPTY);
		} else if (flags & WAKE_FLAG_CAL_FULL) {
			run_measurement_cycle(true, MA_BOTTLE_CAL_TARGET_FULL);
		} else if (flags & WAKE_FLAG_TELEMETRY) {
			int16_t ax = 0, ay = 0, az = 0;
			bool upright = (lis2dh_read_mg(&ax, &ay, &az) == 0) ?
				       is_upright_mg(ax, ay, az) : true;
			run_measurement_cycle(upright, 0xFFu);
		}

		if (flags & WAKE_FLAG_DRAIN_LOG) {
			(void)bottle_store_iter_pending(drain_one_cb, NULL);
		}

		{
			k_spinlock_key_t key = k_spin_lock(&g_state_lock);
			bool rem_en = g_reminder_enabled;
			uint16_t rem_min = g_reminder_interval_min;

			k_spin_unlock(&g_state_lock, key);
			if (rem_en && rem_min > 0u && !is_vbus_present()) {
				int64_t idle_min = ((k_uptime_get() / 1000) - g_last_sip_uptime_s) / 60;

				if (idle_min >= (int64_t)rem_min) {
					led_pulse(false, true, true, 180); /* Subtle cyan hydration glow */
					g_last_sip_uptime_s = k_uptime_get() / 1000;
				}
			}
		}
	}
	return 0;
}
