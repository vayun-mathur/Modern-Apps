/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * TI AFE4300 SPI Register Driver — Weigh Scale & Dual-Frequency I/Q BIA.
 */

#include "afe4300.h"

#include <errno.h>
#include <math.h>
#include <string.h>

#include <zephyr/device.h>
#include <zephyr/drivers/gpio.h>
#include <zephyr/drivers/pwm.h>
#include <zephyr/drivers/spi.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>

LOG_MODULE_REGISTER(afe4300, LOG_LEVEL_INF);

/* SPI frame bits: bit 21 = 1 (read) / 0 (write), bits 20:16 = 5-bit addr, bits 15:0 = data. */
#define AFE4300_SPI_READ_BIT BIT(5)

/* ADC_CTRL1 presets: continuous differential conversion at 128 SPS / 32 SPS. */
#define AFE4300_ADC_CTRL1_WS_128SPS  0x4140U
#define AFE4300_ADC_CTRL1_BCM_32SPS  0x4120U
#define AFE4300_ADC_CTRL1_PDN        0x4180U

/* DEVICE_CTRL1 presets: enable WS chain + 1.7V VLDO, or BCM chain, or full power-down. */
#define AFE4300_DEV_CTRL1_WS_EN      0x6005U
#define AFE4300_DEV_CTRL1_BCM_EN     0x6006U
#define AFE4300_DEV_CTRL1_PDN        0x0000U

/* ADC_CTRL2 output mux selection. */
#define AFE4300_ADC_CTRL2_WS_OUT     0x0000U
#define AFE4300_ADC_CTRL2_BCM_OUT    0x0063U

/* IQ_MODE_ENABLE values. */
#define AFE4300_IQ_ENABLE            0x0800U
#define AFE4300_FWR_ENABLE           0x0000U

/* DEVICE_CTRL2 IQ demodulator phase select (bit 12: 0 = I 0 deg, 1 = Q 90 deg). */
#define AFE4300_DEV_CTRL2_IQ_I       0x0000U
#define AFE4300_DEV_CTRL2_IQ_Q       0x1000U

/*
 * ISW_MUX / VSENSE_MUX channel routing (TI SBAS586B Tables 14 & 15):
 *   RN0/RP0 (R_CAL0 = 100R): 0x0101
 *   RN1/RP1 (R_CAL1 = 750R): 0x0202
 *   IOUT0/IOUT1 (Foot LF/RF) -> VSENSE0/VSENSE1: 0x0408
 *   Segmental mux masks (IOUT0..3 = LF,RF,LH,RH; VSENSE0..3 = LF,RF,LH,RH):
 */
#define AFE4300_MUX_CAL0             0x0101U
#define AFE4300_MUX_CAL1             0x0202U
#define AFE4300_MUX_FOOT_TO_FOOT     0x0408U /* IOUT0/1, VSENSE0/1 */
#define AFE4300_MUX_SEG_RH_I         0x0820U /* RF -> RH current */
#define AFE4300_MUX_SEG_RH_V         0x1020U /* LH -> RH voltage (right arm) */
#define AFE4300_MUX_SEG_LH_I         0x0410U /* LF -> LH current */
#define AFE4300_MUX_SEG_LH_V         0x2010U /* RH -> LH voltage (left arm) */
#define AFE4300_MUX_SEG_TRUNK_I      0x0420U /* LF -> RH current */
#define AFE4300_MUX_SEG_TRUNK_V      0x0810U /* RF -> LH voltage (trunk) */
#define AFE4300_MUX_SEG_RF_I         0x0820U /* RF -> RH current */
#define AFE4300_MUX_SEG_RF_V         0x0408U /* LF -> RF voltage (right leg) */
#define AFE4300_MUX_SEG_LF_I         0x0410U /* LF -> LH current */
#define AFE4300_MUX_SEG_LF_V         0x0804U /* RF -> LF voltage (left leg) */

/*
 * DDS frequency tuning words for 1.000 MHz PWM master clock:
 *   f_out = (code * 1,000,000) / 1024
 *   20 kHz  -> 20  (19.53 kHz)
 *   50 kHz  -> 51  (49.80 kHz)
 *   100 kHz -> 102 (99.61 kHz)
 *   250 kHz -> 256 (250.00 kHz, in-spec 1 MHz CLK max)
 *   500 kHz -> 256 at 2.000 MHz PWM CLK (when CONFIG_MA_SCALE_HIGH_FREQ_250K=n)
 */
#define AFE4300_DDS_20KHZ            0x0014U
#define AFE4300_DDS_50KHZ            0x0033U
#define AFE4300_DDS_100KHZ           0x0066U
#define AFE4300_DDS_HIGH_FREQ        0x0100U

#define AFE4300_CLK_1MHZ_NS          1000U
#define AFE4300_CLK_2MHZ_NS          500U

/* Plausible human impedance window (100.0 .. 1500.0 ohm in 0.1 ohm units). */
#define AFE4300_MIN_VALID_DECI_OHM   1000U
#define AFE4300_MAX_VALID_DECI_OHM   15000U

/* Default factory slope (~16.4 counts per 0.01 kg at 1.7V VLDO, 100x INA gain). */
#define AFE4300_DEFAULT_SLOPE_X1000  16400

#if !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
#define AFE_NODE DT_ALIAS(afe4300)

static const struct spi_dt_spec afe_spi =
	SPI_DT_SPEC_GET(AFE_NODE, SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_MODE_CPHA, 0);
static const struct gpio_dt_spec afe_rdy = GPIO_DT_SPEC_GET(AFE_NODE, rdy_gpios);
static const struct gpio_dt_spec afe_rst = GPIO_DT_SPEC_GET(AFE_NODE, reset_gpios);
static const struct pwm_dt_spec afe_clk = PWM_DT_SPEC_GET(DT_ALIAS(afe_clk));
#endif

static int afe4300_set_clock_ns(uint32_t period_ns)
{
#if IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	ARG_UNUSED(period_ns);
	return 0;
#else
	if (!pwm_is_ready_dt(&afe_clk)) {
		return -ENODEV;
	}
	if (period_ns == 0U) {
		return pwm_set_dt(&afe_clk, AFE4300_CLK_1MHZ_NS, 0U);
	}
	return pwm_set_dt(&afe_clk, period_ns, period_ns / 2U);
#endif
}

int afe4300_write_reg(uint8_t reg, uint16_t val)
{
#if IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	ARG_UNUSED(reg);
	ARG_UNUSED(val);
	return 0;
#else
	uint8_t tx[3] = {
		(uint8_t)(reg & 0x1FU),
		(uint8_t)((val >> 8) & 0xFFU),
		(uint8_t)(val & 0xFFU),
	};
	const struct spi_buf tx_buf = { .buf = tx, .len = sizeof(tx) };
	const struct spi_buf_set tx_set = { .buffers = &tx_buf, .count = 1 };

	return spi_write_dt(&afe_spi, &tx_set);
#endif
}

int afe4300_read_reg(uint8_t reg, uint16_t *val)
{
	if (val == NULL) {
		return -EINVAL;
	}
#if IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	ARG_UNUSED(reg);
	*val = 0;
	return 0;
#else
	uint8_t tx[3] = { (uint8_t)(AFE4300_SPI_READ_BIT | (reg & 0x1FU)), 0x00U, 0x00U };
	uint8_t rx[3] = { 0 };
	const struct spi_buf tx_buf = { .buf = tx, .len = sizeof(tx) };
	const struct spi_buf rx_buf = { .buf = rx, .len = sizeof(rx) };
	const struct spi_buf_set tx_set = { .buffers = &tx_buf, .count = 1 };
	const struct spi_buf_set rx_set = { .buffers = &rx_buf, .count = 1 };

	int err = spi_transceive_dt(&afe_spi, &tx_set, &rx_set);
	if (err == 0) {
		*val = (uint16_t)(((uint16_t)rx[1] << 8) | rx[2]);
	}
	return err;
#endif
}

static int afe4300_wait_rdy_and_read_signed(int16_t *sample)
{
#if IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	k_sleep(K_MSEC(10));
	*sample = 12340;
	return 0;
#else
	int64_t deadline = k_uptime_get() + 100;

	while (gpio_pin_get_dt(&afe_rdy) == 0) {
		if (k_uptime_get() >= deadline) {
			return -ETIMEDOUT;
		}
		k_sleep(K_USEC(500));
	}
	uint16_t raw = 0;
	int err = afe4300_read_reg(AFE4300_REG_ADC_DATA_RESULT, &raw);
	if (err == 0) {
		*sample = (int16_t)raw;
	}
	return err;
#endif
}

int afe4300_init(void)
{
#if IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	LOG_INF("AFE4300 running in bench simulation mode");
	return 0;
#else
	if (!spi_is_ready_dt(&afe_spi) || !gpio_is_ready_dt(&afe_rdy) ||
	    !gpio_is_ready_dt(&afe_rst)) {
		return -ENODEV;
	}

	int err = gpio_pin_configure_dt(&afe_rdy, GPIO_INPUT);
	if (err != 0) {
		return err;
	}
	err = gpio_pin_configure_dt(&afe_rst, GPIO_OUTPUT_ACTIVE);
	if (err != 0) {
		return err;
	}

	/* Start 1.000 MHz master clock before releasing hardware reset. */
	err = afe4300_set_clock_ns(AFE4300_CLK_1MHZ_NS);
	if (err != 0) {
		return err;
	}

	k_sleep(K_MSEC(5));
	gpio_pin_set_dt(&afe_rst, 0); /* release active-low reset */
	k_sleep(K_MSEC(10));

	/* Datasheet mandatory initialization constants (TI SBAS586B Section 8.5.1). */
	err = afe4300_write_reg(AFE4300_REG_MISC1, 0x0000U);
	err |= afe4300_write_reg(AFE4300_REG_MISC2, 0xFFFFU);
	err |= afe4300_write_reg(AFE4300_REG_MISC3, 0x00C0U);
	err |= afe4300_write_reg(AFE4300_REG_WEIGHT_SCALE_CTRL, 0x0000U);
	err |= afe4300_write_reg(AFE4300_REG_IQ_MODE_ENABLE, AFE4300_FWR_ENABLE);
	if (err != 0) {
		LOG_ERR("AFE4300 register init failed (%d)", err);
		return err;
	}

	LOG_INF("AFE4300 initialized (1.000 MHz CLK)");
	return 0;
#endif
}

int afe4300_power_down(void)
{
	int err = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL1, AFE4300_DEV_CTRL1_PDN);
	err |= afe4300_write_reg(AFE4300_REG_ADC_CTRL1, AFE4300_ADC_CTRL1_PDN);
	err |= afe4300_set_clock_ns(0U);
#if !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	if (gpio_is_ready_dt(&afe_rst)) {
		gpio_pin_set_dt(&afe_rst, 1); /* hold reset low in sleep */
	}
#endif
	return err;
}

int afe4300_enter_weigh_mode(void)
{
	int err = afe4300_set_clock_ns(AFE4300_CLK_1MHZ_NS);
	err |= afe4300_write_reg(AFE4300_REG_IQ_MODE_ENABLE, AFE4300_FWR_ENABLE);
	err |= afe4300_write_reg(AFE4300_REG_DEVICE_CTRL1, AFE4300_DEV_CTRL1_WS_EN);
	err |= afe4300_write_reg(AFE4300_REG_ADC_CTRL2, AFE4300_ADC_CTRL2_WS_OUT);
	err |= afe4300_write_reg(AFE4300_REG_WEIGHT_SCALE_CTRL, 0x0000U);
	err |= afe4300_write_reg(AFE4300_REG_ADC_CTRL1, AFE4300_ADC_CTRL1_WS_128SPS);
	k_sleep(K_MSEC(40)); /* allow 1.7V VLDO bridge excitation to settle */
	return err;
}

int afe4300_read_adc_averaged(uint8_t samples, int32_t *out_counts)
{
	if (samples == 0U || out_counts == NULL) {
		return -EINVAL;
	}

#if IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	static uint32_t sim_step;
	/* Ramp smoothly to 75.25 kg over the first 6 reads, then hold stable. */
	uint16_t sim_10g = (sim_step < 6U) ? (uint16_t)(4500U + sim_step * 500U) : 7525U;
	sim_step++;
	k_sleep(K_MSEC(80));
	*out_counts = (int32_t)(((int64_t)sim_10g * AFE4300_DEFAULT_SLOPE_X1000) / 1000LL);
	return 0;
#else
	int64_t acc = 0;
	for (uint8_t i = 0; i < samples; i++) {
		int16_t s = 0;
		int err = afe4300_wait_rdy_and_read_signed(&s);
		if (err != 0) {
			return err;
		}
		acc += s;
	}
	*out_counts = (int32_t)(acc / samples);
	return 0;
#endif
}

uint16_t afe4300_counts_to_weight_10g(int32_t counts, const struct afe4300_weight_cal *cal)
{
	int32_t zero = (cal != NULL && cal->valid) ? cal->zero_counts : 0;
	int32_t slope = (cal != NULL && cal->valid && cal->counts_per_10g_x1000 > 0)
				? cal->counts_per_10g_x1000
				: AFE4300_DEFAULT_SLOPE_X1000;
	int64_t delta = (int64_t)counts - zero;

	if (delta <= 0) {
		return 0U;
	}
	int64_t weight_10g = (delta * 1000LL + (slope / 2)) / slope;
	if (weight_10g > UINT16_MAX) {
		return UINT16_MAX;
	}
	return (uint16_t)weight_10g;
}

int afe4300_calibrate_zero(struct afe4300_weight_cal *cal)
{
	if (cal == NULL) {
		return -EINVAL;
	}
	int err = afe4300_enter_weigh_mode();
	if (err != 0) {
		return err;
	}
	int32_t avg = 0;
	err = afe4300_read_adc_averaged(16U, &avg);
	if (err != 0) {
		return err;
	}
	cal->zero_counts = avg;
	if (cal->counts_per_10g_x1000 <= 0) {
		cal->counts_per_10g_x1000 = AFE4300_DEFAULT_SLOPE_X1000;
	}
	cal->valid = true;
	LOG_INF("Tare zero captured: counts=%d", (int)cal->zero_counts);
	return 0;
}

int afe4300_calibrate_known_weight(uint16_t known_weight_10g, struct afe4300_weight_cal *cal)
{
	if (cal == NULL || known_weight_10g < 100U) {
		return -EINVAL;
	}
	int err = afe4300_enter_weigh_mode();
	if (err != 0) {
		return err;
	}
	int32_t avg = 0;
	err = afe4300_read_adc_averaged(16U, &avg);
	if (err != 0) {
		return err;
	}
	int64_t delta = (int64_t)avg - cal->zero_counts;
	if (delta <= 100) {
		return -ERANGE;
	}
	cal->counts_per_10g_x1000 = (int32_t)((delta * 1000LL) / known_weight_10g);
	cal->valid = true;
	LOG_INF("2-pt slope calibrated: known=%u (10g) slope_x1000=%d", known_weight_10g,
		(int)cal->counts_per_10g_x1000);
	return 0;
}

void afe4300_stability_reset(struct afe4300_stability *st, uint8_t window_len, uint16_t tol_10g)
{
	if (st == NULL) {
		return;
	}
	memset(st, 0, sizeof(*st));
	st->window_len = (window_len > ARRAY_SIZE(st->window)) ? (uint8_t)ARRAY_SIZE(st->window)
							       : window_len;
	if (st->window_len < 2U) {
		st->window_len = 2U;
	}
	st->tol_10g = tol_10g;
}

bool afe4300_stability_push(struct afe4300_stability *st, uint16_t weight_10g,
			    uint16_t *settled_out_10g)
{
	if (st == NULL || st->window_len == 0U) {
		return false;
	}
	st->window[st->head] = weight_10g;
	st->head = (uint8_t)((st->head + 1U) % st->window_len);
	if (st->count < st->window_len) {
		st->count++;
		return false;
	}

	uint16_t min_w = UINT16_MAX;
	uint16_t max_w = 0U;
	uint32_t sum = 0U;

	for (uint8_t i = 0; i < st->window_len; i++) {
		uint16_t w = st->window[i];
		if (w < min_w) {
			min_w = w;
		}
		if (w > max_w) {
			max_w = w;
		}
		sum += w;
	}

	if ((max_w - min_w) <= st->tol_10g) {
		if (settled_out_10g != NULL) {
			*settled_out_10g = (uint16_t)((sum + (st->window_len / 2U)) / st->window_len);
		}
		return true;
	}
	return false;
}

static int afe4300_read_iq_magnitude(uint16_t isw_mux, uint16_t vsense_mux, float *out_mag)
{
	int err = afe4300_write_reg(AFE4300_REG_ISW_MUX, isw_mux);
	err |= afe4300_write_reg(AFE4300_REG_VSENSE_MUX, vsense_mux);
	err |= afe4300_write_reg(AFE4300_REG_DEVICE_CTRL2, AFE4300_DEV_CTRL2_IQ_I);
	if (err != 0) {
		return err;
	}
	k_sleep(K_MSEC(45));
	int32_t i_val = 0;
	err = afe4300_read_adc_averaged(4U, &i_val);
	if (err != 0) {
		return err;
	}

	err = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL2, AFE4300_DEV_CTRL2_IQ_Q);
	if (err != 0) {
		return err;
	}
	k_sleep(K_MSEC(45));
	int32_t q_val = 0;
	err = afe4300_read_adc_averaged(4U, &q_val);
	if (err != 0) {
		return err;
	}

	float fi = (float)i_val;
	float fq = (float)q_val;
	*out_mag = sqrtf(fi * fi + fq * fq);
	return 0;
}

static int afe4300_calibrate_bia_band(uint16_t dds_word, uint32_t clk_period_ns,
				      struct afe4300_bia_cal *cal)
{
	int err = afe4300_set_clock_ns(clk_period_ns);
	err |= afe4300_write_reg(AFE4300_REG_DEVICE_CTRL1, AFE4300_DEV_CTRL1_BCM_EN);
	err |= afe4300_write_reg(AFE4300_REG_ADC_CTRL2, AFE4300_ADC_CTRL2_BCM_OUT);
	err |= afe4300_write_reg(AFE4300_REG_IQ_MODE_ENABLE, AFE4300_IQ_ENABLE);
	err |= afe4300_write_reg(AFE4300_REG_BCM_DAC_FREQ, dds_word);
	err |= afe4300_write_reg(AFE4300_REG_ADC_CTRL1, AFE4300_ADC_CTRL1_BCM_32SPS);
	if (err != 0) {
		return err;
	}

	float mag0 = 0.0f;
	float mag1 = 0.0f;
	err = afe4300_read_iq_magnitude(AFE4300_MUX_CAL0, AFE4300_MUX_CAL0, &mag0);
	err |= afe4300_read_iq_magnitude(AFE4300_MUX_CAL1, AFE4300_MUX_CAL1, &mag1);
	if (err != 0) {
		return err;
	}

	float dmag = mag1 - mag0;
	if (fabsf(dmag) < 10.0f) {
		return -EIO;
	}
	cal->slope_deci_ohm_per_lsb =
		(float)(AFE4300_CAL_RES1_DECI_OHM - AFE4300_CAL_RES0_DECI_OHM) / dmag;
	cal->offset_deci_ohm =
		(float)AFE4300_CAL_RES0_DECI_OHM - cal->slope_deci_ohm_per_lsb * mag0;
	cal->valid = true;
	return 0;
}

static uint16_t afe4300_measure_channel_deci_ohm(uint16_t isw_mux, uint16_t vsense_mux,
						 const struct afe4300_bia_cal *cal)
{
	if (cal == NULL || !cal->valid) {
		return 0U;
	}
	float mag = 0.0f;
	if (afe4300_read_iq_magnitude(isw_mux, vsense_mux, &mag) != 0) {
		return 0U;
	}
	float deci = cal->slope_deci_ohm_per_lsb * mag + cal->offset_deci_ohm;
	if (deci < (float)AFE4300_MIN_VALID_DECI_OHM ||
	    deci > (float)AFE4300_MAX_VALID_DECI_OHM) {
		return 0U; /* open circuit / no barefoot contact */
	}
	return (uint16_t)(deci + 0.5f);
}

int afe4300_measure_bia(bool eight_electrode, struct afe4300_bia_result *out)
{
	if (out == NULL) {
		return -EINVAL;
	}
	memset(out, 0, sizeof(*out));

#if IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	k_sleep(K_MSEC(250));
	out->r50_deci_ohm = 5120U;  /* 512.0 ohm */
	out->r500_deci_ohm = 4380U; /* 438.0 ohm */
	out->has_segmental = eight_electrode;
	if (eight_electrode) {
		out->seg.rh_20_deci_ohm = 3120U;
		out->seg.lh_20_deci_ohm = 3180U;
		out->seg.t_20_deci_ohm = 245U;
		out->seg.rf_20_deci_ohm = 2560U;
		out->seg.lf_20_deci_ohm = 2590U;
		out->seg.rh_100_deci_ohm = 2680U;
		out->seg.lh_100_deci_ohm = 2720U;
		out->seg.t_100_deci_ohm = 210U;
		out->seg.rf_100_deci_ohm = 2190U;
		out->seg.lf_100_deci_ohm = 2210U;
	}
	return 0;
#else
	struct afe4300_bia_cal cal50 = { 0 };
	int err = afe4300_calibrate_bia_band(AFE4300_DDS_50KHZ, AFE4300_CLK_1MHZ_NS, &cal50);
	if (err != 0) {
		LOG_WRN("50 kHz BCM self-cal failed (%d)", err);
		return err;
	}
	out->r50_deci_ohm =
		afe4300_measure_channel_deci_ohm(AFE4300_MUX_FOOT_TO_FOOT,
						 AFE4300_MUX_FOOT_TO_FOOT, &cal50);

	/* High-frequency BIA slot (250 kHz in-spec at 1 MHz CLK, or 500 kHz at 2 MHz CLK). */
	uint32_t hi_clk_ns = IS_ENABLED(CONFIG_MA_SCALE_HIGH_FREQ_250K) ? AFE4300_CLK_1MHZ_NS
								       : AFE4300_CLK_2MHZ_NS;
	struct afe4300_bia_cal cal_hi = { 0 };
	err = afe4300_calibrate_bia_band(AFE4300_DDS_HIGH_FREQ, hi_clk_ns, &cal_hi);
	if (err == 0) {
		out->r500_deci_ohm =
			afe4300_measure_channel_deci_ohm(AFE4300_MUX_FOOT_TO_FOOT,
							 AFE4300_MUX_FOOT_TO_FOOT, &cal_hi);
	}

	if (eight_electrode) {
		struct afe4300_bia_cal cal20 = { 0 };
		struct afe4300_bia_cal cal100 = { 0 };

		if (afe4300_calibrate_bia_band(AFE4300_DDS_20KHZ, AFE4300_CLK_1MHZ_NS, &cal20) ==
			    0 &&
		    afe4300_calibrate_bia_band(AFE4300_DDS_100KHZ, AFE4300_CLK_1MHZ_NS, &cal100) ==
			    0) {
			out->seg.rh_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_RH_I, AFE4300_MUX_SEG_RH_V, &cal20);
			out->seg.lh_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_LH_I, AFE4300_MUX_SEG_LH_V, &cal20);
			out->seg.t_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_TRUNK_I, AFE4300_MUX_SEG_TRUNK_V, &cal20);
			out->seg.rf_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_RF_I, AFE4300_MUX_SEG_RF_V, &cal20);
			out->seg.lf_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_LF_I, AFE4300_MUX_SEG_LF_V, &cal20);

			out->seg.rh_100_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_RH_I, AFE4300_MUX_SEG_RH_V, &cal100);
			out->seg.lh_100_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_LH_I, AFE4300_MUX_SEG_LH_V, &cal100);
			out->seg.t_100_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_TRUNK_I, AFE4300_MUX_SEG_TRUNK_V, &cal100);
			out->seg.rf_100_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_RF_I, AFE4300_MUX_SEG_RF_V, &cal100);
			out->seg.lf_100_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_LF_I, AFE4300_MUX_SEG_LF_V, &cal100);
			out->has_segmental = true;
		}
	}

	/* Disconnect electrode switches immediately after sweep. */
	(void)afe4300_write_reg(AFE4300_REG_ISW_MUX, 0x0000U);
	(void)afe4300_write_reg(AFE4300_REG_VSENSE_MUX, 0x0000U);
	(void)afe4300_set_clock_ns(AFE4300_CLK_1MHZ_NS);
	return 0;
#endif
}
