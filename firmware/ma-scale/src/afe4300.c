/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * TI AFE4300 SPI Register Driver — Weigh Scale & Multi-Frequency I/Q / FWR BIA.
 * Audited against TI SBAS586C (Rev. C, September 2017).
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

/*
 * ADC_CONTROL_REGISTER1 (0x01, SBAS586C §7.6.1.2):
 *   Bit 15: ADC_CONV_MODE (1 = start single-shot when ADC_PD=1; reads 1 when idle)
 *   Bit 14: always write 1
 *   Bits 13:11: ADC_MEAS_MODE (000 = differential)
 *   Bits 10:8: always write 001
 *   Bit 7: ADC_PD (0 = continuous conversion, 1 = power-down / single-shot)
 *   Bits 6:4: ADC_DATA_RATE (010 = 32 SPS, 100 = 128 SPS)
 *   Bits 3:0: always write 0000
 */
#define AFE4300_ADC_CTRL1_CONV_BUSY_BIT BIT(15)
#define AFE4300_ADC_CTRL1_WS_128SPS     0x4140U
#define AFE4300_ADC_CTRL1_BCM_32SPS     0x4120U
#define AFE4300_ADC_CTRL1_SS_128SPS     0xC1C0U /* Single-shot 128 SPS (bit15=1, bit7=1) */
#define AFE4300_ADC_CTRL1_SS_32SPS      0xC1A0U /* Single-shot 32 SPS  (bit15=1, bit7=1) */
#define AFE4300_ADC_CTRL1_PDN           0x4180U

/*
 * DEVICE_CONTROL1 (0x09, SBAS586C §7.6.1.5):
 *   Bits 14:13 MUST ALWAYS be written '11' (0x6000) after power-up/reset,
 *   including during full power-down!
 */
#define AFE4300_DEV_CTRL1_WS_EN  0x6005U /* PDB=1, WS_PDB=1, DAC_PD=0 */
#define AFE4300_DEV_CTRL1_BCM_EN 0x6006U /* PDB=1, BCM_PDB=1, DAC_PD=0 */
#define AFE4300_DEV_CTRL1_PDN    0x6000U /* Full chip power-down keeping bits 14:13='11' */

/*
 * ADC_CONTROL_REGISTER2 (0x10, SBAS586C §7.6.1.12):
 *   Bits 6:5: ADC_REF_SEL (00 = VLDO for WS, 11 = VREF for BCM)
 *   Bits 4:0: PERIPHERAL_SEL:
 *     00000 = Weight scale output (0x0000)
 *     00011 = BCM I / FWR output OUTP_I_FILT/OUTM_I_FILT (0x0063)
 *     00101 = BCM Q output OUTP_Q_FILT/OUTM_Q_FILT       (0x0065)
 */
#define AFE4300_ADC_CTRL2_WS_OUT 0x0000U
#define AFE4300_ADC_CTRL2_BCM_I  0x0063U
#define AFE4300_ADC_CTRL2_BCM_Q  0x0065U

/* IQ_MODE_ENABLE (0x0C, SBAS586C §7.6.1.8). */
#define AFE4300_IQ_ENABLE  0x0800U
#define AFE4300_FWR_ENABLE 0x0000U

/*
 * DEVICE_CONTROL2 (0x0F, SBAS586C §7.6.1.11) IQ_DEMOD_CLK_DIV_FAC bits [13:11]:
 *   IQ_DEMOD_CLK = f_CLK / DIV_FAC = 4 * f_DAC
 */
#define AFE4300_IQ_DIV_1  (0U << 11) /* 0x0000: f_DAC = f_CLK / 4   (DAC=256) */
#define AFE4300_IQ_DIV_2  (1U << 11) /* 0x0800: f_DAC = f_CLK / 8   (DAC=128) */
#define AFE4300_IQ_DIV_4  (2U << 11) /* 0x1000: f_DAC = f_CLK / 16  (DAC=64)  */
#define AFE4300_IQ_DIV_8  (3U << 11) /* 0x1800: f_DAC = f_CLK / 32  (DAC=32)  */
#define AFE4300_IQ_DIV_16 (4U << 11) /* 0x2000: f_DAC = f_CLK / 64  (DAC=16)  */
#define AFE4300_IQ_DIV_32 (5U << 11) /* 0x2800: f_DAC = f_CLK / 128 (DAC=8)   */

/*
 * ISW_MUX (0x0A) / VSENSE_MUX (0x0B) channel routing (TI SBAS586C §7.6.1.6–7):
 *   Bit 14 (0x4000) in ISW_MUX closes IOUTP4 (pin 23), connecting the board's
 *   R_CM=1 kOhm + C_CM=1 nF compensation network to OPAMP1 output during every
 *   BCM measurement per SBAS586C Fig. 13 Method 2.
 */
#define AFE4300_ISW_COMP_IOUTP4  0x4000U
#define AFE4300_MUX_CAL0         0x0101U /* RP0/RN0, VSENSEP_R0/VSENSEM_R0 (100.0 ohm) */
#define AFE4300_MUX_CAL1         0x0202U /* RP1/RN1, VSENSEP_R1/VSENSEM_R1 (750.0 ohm) */
#define AFE4300_MUX_FOOT_TO_FOOT 0x0408U /* IOUT0/1, VSENSE0/1 */
#define AFE4300_MUX_SEG_RH_I     0x0820U /* RF -> RH current */
#define AFE4300_MUX_SEG_RH_V     0x1020U /* LH -> RH voltage (right arm) */
#define AFE4300_MUX_SEG_LH_I     0x0410U /* LF -> LH current */
#define AFE4300_MUX_SEG_LH_V     0x2010U /* RH -> LH voltage (left arm) */
#define AFE4300_MUX_SEG_TRUNK_I  0x0420U /* LF -> RH current */
#define AFE4300_MUX_SEG_TRUNK_V  0x0810U /* RF -> LH voltage (trunk) */
#define AFE4300_MUX_SEG_RF_I     0x0820U /* RF -> RH current */
#define AFE4300_MUX_SEG_RF_V     0x0408U /* LF -> RF voltage (right leg) */
#define AFE4300_MUX_SEG_LF_I     0x0410U /* LF -> LH current */
#define AFE4300_MUX_SEG_LF_V     0x0804U /* RF -> LF voltage (left leg) */

/*
 * Valid in-spec master clock periods (nRF52840 16 MHz PWM0 exact integer dividers):
 *   f_CLK = 1.000 MHz -> period = 1000 ns (16 MHz / 16):
 *     I/Q valid f_DAC: 15.625 / 31.25 / 62.5 / 125.0 kHz (or 16/32/64/128 kHz at 1.024 MHz)
 *     FWR valid f_DAC: any code (20 kHz -> DAC=20, 50 kHz -> DAC=51, 100 kHz -> DAC=102)
 *   f_CLK = 800.0 kHz -> period = 1250 ns (16 MHz / 20):
 *     I/Q valid f_DAC: 50.000 kHz (DIV=4, DAC=64), 100.000 kHz (DIV=2, DAC=128)
 */
#define AFE4300_CLK_1MHZ_NS   1000U
#define AFE4300_CLK_800KHZ_NS 1250U

#define AFE4300_DDS_IQ_DIV2   0x0080U /* 128 -> f_CLK / 8  (100 kHz @ 800k, 125 kHz @ 1M) */
#define AFE4300_DDS_IQ_DIV4   0x0040U /*  64 -> f_CLK / 16 (50 kHz @ 800k) */
#define AFE4300_DDS_FWR_20K   0x0014U /*  20 -> 19.53 kHz @ 1 MHz */
#define AFE4300_DDS_FWR_50K   0x0033U /*  51 -> 49.80 kHz @ 1 MHz */
#define AFE4300_DDS_FWR_100K  0x0066U /* 102 -> 99.61 kHz @ 1 MHz */
#define AFE4300_DDS_FWR_125K  0x0080U /* 128 -> 125.00 kHz @ 1 MHz */

/*
 * Plausible human impedance windows (in 0.1 ohm units):
 *   - Foot-to-foot & limbs: 100.0 .. 1500.0 ohm (1000 .. 15000 deci-ohm)
 *   - Trunk (4-terminal LF/RH->RF/LH): 5.0 .. 1500.0 ohm (human trunk is ~15..45 ohm)
 */
#define AFE4300_MIN_VALID_DECI_OHM       1000U
#define AFE4300_MIN_VALID_TRUNK_DECI_OHM 50U
#define AFE4300_MAX_VALID_DECI_OHM       15000U

/* Default factory slope (~30.0 counts per 0.01 kg at 1.7V VLDO, R_G=1.10k -> A1=183). */
#define AFE4300_DEFAULT_SLOPE_X1000 30000

struct afe4300_bia_band_cfg {
	uint32_t clk_period_ns;
	uint16_t dds_word;
	uint16_t iq_div_reg;
	bool iq_mode;
};

#if !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
#define AFE_NODE DT_ALIAS(afe4300)

static const struct spi_dt_spec afe_spi =
	SPI_DT_SPEC_GET(AFE_NODE, SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_MODE_CPHA, 0);
static const struct gpio_dt_spec afe_rdy = GPIO_DT_SPEC_GET(AFE_NODE, rdy_gpios);
static const struct gpio_dt_spec afe_rst = GPIO_DT_SPEC_GET(AFE_NODE, reset_gpios);
static const struct pwm_dt_spec afe_clk = PWM_DT_SPEC_GET(DT_ALIAS(afe_clk));

static struct gpio_callback afe_rdy_cb;
static K_SEM_DEFINE(afe_rdy_sem, 0, 1);
static bool afe_rdy_irq_ready;
static bool afe_in_bcm_mode;

static void afe4300_rdy_isr(const struct device *dev, struct gpio_callback *cb, uint32_t pins)
{
	ARG_UNUSED(dev);
	ARG_UNUSED(cb);
	ARG_UNUSED(pins);
	k_sem_give(&afe_rdy_sem);
}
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
	int err;
	if (afe_rdy_irq_ready) {
		/*
		 * Continuous mode RDY pulse is only 8 us wide (SBAS586C Fig. 11).
		 * Hardware GPIOTE rising-edge interrupt latches it without missing pulses.
		 */
		k_sem_reset(&afe_rdy_sem);
		err = k_sem_take(&afe_rdy_sem, K_MSEC(150));
		if (err != 0) {
			return -ETIMEDOUT;
		}
	} else {
		/*
		 * Fallback when RDY interrupt is unavailable: trigger Single-Shot
		 * conversion (SBAS586C §7.6.1.2 & Fig. 10) and poll ADC_CTRL1 bit 15.
		 */
		uint16_t ss_cmd = afe_in_bcm_mode ? AFE4300_ADC_CTRL1_SS_32SPS
						  : AFE4300_ADC_CTRL1_SS_128SPS;
		err = afe4300_write_reg(AFE4300_REG_ADC_CTRL1, ss_cmd);
		if (err != 0) {
			return err;
		}
		int64_t deadline = k_uptime_get() + 150;
		uint16_t ctrl = 0U;
		do {
			k_sleep(K_MSEC(2));
			err = afe4300_read_reg(AFE4300_REG_ADC_CTRL1, &ctrl);
			if (err != 0) {
				return err;
			}
			if (k_uptime_get() >= deadline) {
				return -ETIMEDOUT;
			}
		} while ((ctrl & AFE4300_ADC_CTRL1_CONV_BUSY_BIT) == 0U);
	}

	uint16_t raw = 0;
	err = afe4300_read_reg(AFE4300_REG_ADC_DATA_RESULT, &raw);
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
	/* Hold RST inactive (high) during power stabilization (SBAS586C Fig. 16). */
	err = gpio_pin_configure_dt(&afe_rst, GPIO_OUTPUT_INACTIVE);
	if (err != 0) {
		return err;
	}

	/* Start 1.000 MHz master clock, wait t1 > 10 ms after supplies stabilize. */
	err = afe4300_set_clock_ns(AFE4300_CLK_1MHZ_NS);
	if (err != 0) {
		return err;
	}
	k_sleep(K_MSEC(15));

	/* Assert active-low RST pulse for t2 > 50 us (100 us), then wait t3 > 1 ms (2 ms). */
	gpio_pin_set_dt(&afe_rst, 1);
	k_busy_wait(100U);
	gpio_pin_set_dt(&afe_rst, 0);
	k_sleep(K_MSEC(2));

	/* Register rising-edge interrupt on RDY to catch 8 us pulses reliably. */
	gpio_init_callback(&afe_rdy_cb, afe4300_rdy_isr, BIT(afe_rdy.pin));
	if (gpio_add_callback(afe_rdy.port, &afe_rdy_cb) == 0 &&
	    gpio_pin_interrupt_configure_dt(&afe_rdy, GPIO_INT_EDGE_TO_ACTIVE) == 0) {
		afe_rdy_irq_ready = true;
	} else {
		afe_rdy_irq_ready = false;
		LOG_WRN("AFE4300 RDY IRQ unavailable; using single-shot ADC fallback");
	}

	/* Datasheet mandatory initialization constants (TI SBAS586C Table 2 & §7.6.1). */
	err = afe4300_write_reg(AFE4300_REG_MISC1, 0x0000U);
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_MISC2, 0xFFFFU);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_MISC3, 0x0030U);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL1, AFE4300_DEV_CTRL1_PDN);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_WEIGHT_SCALE_CTRL, 0x0000U);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_IQ_MODE_ENABLE, AFE4300_FWR_ENABLE);
	}
	if (err != 0) {
		LOG_ERR("AFE4300 register init failed (%d)", err);
		return err;
	}

	LOG_INF("AFE4300 initialized (SBAS586C, RDY %s)",
		afe_rdy_irq_ready ? "IRQ" : "single-shot");
	return 0;
#endif
}

int afe4300_power_down(void)
{
	int first_err = 0;
	int rc;

	rc = afe4300_write_reg(AFE4300_REG_ISW_MUX, 0x0000U);
	if (first_err == 0 && rc != 0) {
		first_err = rc;
	}
	rc = afe4300_write_reg(AFE4300_REG_VSENSE_MUX, 0x0000U);
	if (first_err == 0 && rc != 0) {
		first_err = rc;
	}
	/* Keep bits 14:13='11' (0x6000) in DEVICE_CONTROL1 per SBAS586C §7.6.1.5. */
	rc = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL1, AFE4300_DEV_CTRL1_PDN);
	if (first_err == 0 && rc != 0) {
		first_err = rc;
	}
	rc = afe4300_write_reg(AFE4300_REG_ADC_CTRL1, AFE4300_ADC_CTRL1_PDN);
	if (first_err == 0 && rc != 0) {
		first_err = rc;
	}
	rc = afe4300_set_clock_ns(0U);
	if (first_err == 0 && rc != 0) {
		first_err = rc;
	}
#if !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	if (afe_rdy_irq_ready) {
		(void)gpio_pin_interrupt_configure_dt(&afe_rdy, GPIO_INT_DISABLE);
		afe_rdy_irq_ready = false;
	}
	if (gpio_is_ready_dt(&afe_rst)) {
		gpio_pin_set_dt(&afe_rst, 1); /* hold active-low RST asserted in sleep */
	}
#endif
	return first_err;
}

int afe4300_enter_weigh_mode(void)
{
#if !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	afe_in_bcm_mode = false;
#endif
	int err = afe4300_set_clock_ns(AFE4300_CLK_1MHZ_NS);
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_ISW_MUX, 0x0000U);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_VSENSE_MUX, 0x0000U);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_IQ_MODE_ENABLE, AFE4300_FWR_ENABLE);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL2, 0x0000U); /* Bridge 1 (INP1/INM1) */
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL1, AFE4300_DEV_CTRL1_WS_EN);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_ADC_CTRL2, AFE4300_ADC_CTRL2_WS_OUT);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_WEIGHT_SCALE_CTRL, 0x0000U);
	}
#if !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_ADC_CTRL1,
					afe_rdy_irq_ready ? AFE4300_ADC_CTRL1_WS_128SPS
							  : AFE4300_ADC_CTRL1_PDN);
	}
#endif
	if (err != 0) {
		return err;
	}
	k_sleep(K_MSEC(40)); /* allow 1.7V VLDO bridge excitation to settle */
	return 0;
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
	int64_t slope = (delta * 1000LL) / known_weight_10g;
	if (slope <= 0 || slope > INT32_MAX) {
		return -ERANGE;
	}
	cal->counts_per_10g_x1000 = (int32_t)slope;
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

static int afe4300_read_bcm_magnitude(uint16_t isw_mux, uint16_t vsense_mux, bool iq_mode,
				      float *out_mag)
{
	/* Close IOUTP4 (pin 23) for Fig. 13 Method 2 OPAMP1 oscillation compensation. */
	int err = afe4300_write_reg(AFE4300_REG_ISW_MUX,
				    (uint16_t)(isw_mux | AFE4300_ISW_COMP_IOUTP4));
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_VSENSE_MUX, vsense_mux);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_ADC_CTRL2, AFE4300_ADC_CTRL2_BCM_I);
	}
	if (err != 0) {
		return err;
	}
	/* Allow 4.7 uF demodulator low-pass filter (f_c ~ 3.4 Hz, tau ~ 47 ms) to settle. */
	k_sleep(K_MSEC(180));
	int32_t i_val = 0;
	err = afe4300_read_adc_averaged(4U, &i_val);
	if (err != 0) {
		return err;
	}

	if (!iq_mode) {
		*out_mag = fabsf((float)i_val);
		return 0;
	}

	/* Switch ADC input mux to Q channel via ADC_CONTROL_REGISTER2 (0x0065). */
	err = afe4300_write_reg(AFE4300_REG_ADC_CTRL2, AFE4300_ADC_CTRL2_BCM_Q);
	if (err != 0) {
		return err;
	}
	k_sleep(K_MSEC(45)); /* Q filter already settled concurrently; only ADC mux settles. */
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

static int afe4300_calibrate_bia_band(const struct afe4300_bia_band_cfg *cfg,
				      struct afe4300_bia_cal *cal)
{
#if !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	afe_in_bcm_mode = true;
#endif
	int err = afe4300_set_clock_ns(cfg->clk_period_ns);
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL1, AFE4300_DEV_CTRL1_BCM_EN);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_ADC_CTRL2, AFE4300_ADC_CTRL2_BCM_I);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_IQ_MODE_ENABLE,
					cfg->iq_mode ? AFE4300_IQ_ENABLE : AFE4300_FWR_ENABLE);
	}

	/* Deterministic I/Q frequency reprogram sequence per SBAS586C §8.1.3. */
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL2, 0x0000U);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_BCM_DAC_FREQ, 0x0000U);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_BCM_DAC_FREQ, cfg->dds_word);
	}
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_DEVICE_CTRL2,
					cfg->iq_mode ? cfg->iq_div_reg : 0x0000U);
	}
#if !IS_ENABLED(CONFIG_MA_SCALE_SIMULATE_AFE)
	if (err == 0) {
		err = afe4300_write_reg(AFE4300_REG_ADC_CTRL1,
					afe_rdy_irq_ready ? AFE4300_ADC_CTRL1_BCM_32SPS
							  : AFE4300_ADC_CTRL1_PDN);
	}
#endif
	if (err != 0) {
		return err;
	}

	float mag0 = 0.0f;
	float mag1 = 0.0f;
	err = afe4300_read_bcm_magnitude(AFE4300_MUX_CAL0, AFE4300_MUX_CAL0, cfg->iq_mode, &mag0);
	if (err == 0) {
		err = afe4300_read_bcm_magnitude(AFE4300_MUX_CAL1, AFE4300_MUX_CAL1, cfg->iq_mode,
						 &mag1);
	}
	if (err != 0) {
		return err;
	}

	/* R_CAL1 (750 ohm) > R_CAL0 (100 ohm), so mag1 must exceed mag0. */
	float dmag = mag1 - mag0;
	if (dmag < 10.0f) {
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
						 bool iq_mode, const struct afe4300_bia_cal *cal,
						 uint16_t min_deci_ohm)
{
	if (cal == NULL || !cal->valid) {
		return 0U;
	}
	float mag = 0.0f;
	if (afe4300_read_bcm_magnitude(isw_mux, vsense_mux, iq_mode, &mag) != 0) {
		return 0U;
	}
	float deci = cal->slope_deci_ohm_per_lsb * mag + cal->offset_deci_ohm;
	if (deci < (float)min_deci_ohm ||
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
	const bool use_iq = !IS_ENABLED(CONFIG_MA_SCALE_BIA_FWR_ONLY);

	/* 50.0 kHz: I/Q at f_CLK=800 kHz DIV=4 DAC=64 (or FWR at f_CLK=1 MHz DAC=51). */
	const struct afe4300_bia_band_cfg band50 = {
		.clk_period_ns = use_iq ? AFE4300_CLK_800KHZ_NS : AFE4300_CLK_1MHZ_NS,
		.dds_word = use_iq ? AFE4300_DDS_IQ_DIV4 : AFE4300_DDS_FWR_50K,
		.iq_div_reg = AFE4300_IQ_DIV_4,
		.iq_mode = use_iq,
	};
	struct afe4300_bia_cal cal50 = { 0 };
	int err = afe4300_calibrate_bia_band(&band50, &cal50);
	if (err != 0) {
		LOG_WRN("50 kHz BCM self-cal failed (%d)", err);
		goto cleanup;
	}
	out->r50_deci_ohm = afe4300_measure_channel_deci_ohm(AFE4300_MUX_FOOT_TO_FOOT,
							     AFE4300_MUX_FOOT_TO_FOOT,
							     band50.iq_mode, &cal50,
							     AFE4300_MIN_VALID_DECI_OHM);

	/* High-freq BIA slot: 125.0 kHz I/Q (or FWR) at f_CLK=1.000 MHz DIV=2 (in-spec!). */
	const struct afe4300_bia_band_cfg band_hi = {
		.clk_period_ns = AFE4300_CLK_1MHZ_NS,
		.dds_word = use_iq ? AFE4300_DDS_IQ_DIV2 : AFE4300_DDS_FWR_125K,
		.iq_div_reg = AFE4300_IQ_DIV_2,
		.iq_mode = use_iq,
	};
	struct afe4300_bia_cal cal_hi = { 0 };
	if (afe4300_calibrate_bia_band(&band_hi, &cal_hi) == 0) {
		out->r500_deci_ohm = afe4300_measure_channel_deci_ohm(AFE4300_MUX_FOOT_TO_FOOT,
								      AFE4300_MUX_FOOT_TO_FOOT,
								      band_hi.iq_mode, &cal_hi,
								      AFE4300_MIN_VALID_DECI_OHM);
	}

	if (eight_electrode) {
		/* 20 kHz uses FWR at f_CLK=1.000 MHz (not an exact f_CLK/(4*DIV) I/Q bin). */
		const struct afe4300_bia_band_cfg band20 = {
			.clk_period_ns = AFE4300_CLK_1MHZ_NS,
			.dds_word = AFE4300_DDS_FWR_20K,
			.iq_div_reg = 0x0000U,
			.iq_mode = false,
		};
		/* 100.0 kHz: exact I/Q at f_CLK=800 kHz DIV=2 DAC=128 (or FWR @ 1 MHz). */
		const struct afe4300_bia_band_cfg band100 = {
			.clk_period_ns = use_iq ? AFE4300_CLK_800KHZ_NS : AFE4300_CLK_1MHZ_NS,
			.dds_word = use_iq ? AFE4300_DDS_IQ_DIV2 : AFE4300_DDS_FWR_100K,
			.iq_div_reg = AFE4300_IQ_DIV_2,
			.iq_mode = use_iq,
		};
		struct afe4300_bia_cal cal20 = { 0 };
		struct afe4300_bia_cal cal100 = { 0 };

		if (afe4300_calibrate_bia_band(&band20, &cal20) == 0) {
			out->seg.rh_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_RH_I, AFE4300_MUX_SEG_RH_V, band20.iq_mode, &cal20,
				AFE4300_MIN_VALID_DECI_OHM);
			out->seg.lh_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_LH_I, AFE4300_MUX_SEG_LH_V, band20.iq_mode, &cal20,
				AFE4300_MIN_VALID_DECI_OHM);
			out->seg.t_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_TRUNK_I, AFE4300_MUX_SEG_TRUNK_V, band20.iq_mode,
				&cal20, AFE4300_MIN_VALID_TRUNK_DECI_OHM);
			out->seg.rf_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_RF_I, AFE4300_MUX_SEG_RF_V, band20.iq_mode, &cal20,
				AFE4300_MIN_VALID_DECI_OHM);
			out->seg.lf_20_deci_ohm = afe4300_measure_channel_deci_ohm(
				AFE4300_MUX_SEG_LF_I, AFE4300_MUX_SEG_LF_V, band20.iq_mode, &cal20,
				AFE4300_MIN_VALID_DECI_OHM);

			if (afe4300_calibrate_bia_band(&band100, &cal100) == 0) {
				out->seg.rh_100_deci_ohm = afe4300_measure_channel_deci_ohm(
					AFE4300_MUX_SEG_RH_I, AFE4300_MUX_SEG_RH_V, band100.iq_mode,
					&cal100, AFE4300_MIN_VALID_DECI_OHM);
				out->seg.lh_100_deci_ohm = afe4300_measure_channel_deci_ohm(
					AFE4300_MUX_SEG_LH_I, AFE4300_MUX_SEG_LH_V, band100.iq_mode,
					&cal100, AFE4300_MIN_VALID_DECI_OHM);
				out->seg.t_100_deci_ohm = afe4300_measure_channel_deci_ohm(
					AFE4300_MUX_SEG_TRUNK_I, AFE4300_MUX_SEG_TRUNK_V,
					band100.iq_mode, &cal100, AFE4300_MIN_VALID_TRUNK_DECI_OHM);
				out->seg.rf_100_deci_ohm = afe4300_measure_channel_deci_ohm(
					AFE4300_MUX_SEG_RF_I, AFE4300_MUX_SEG_RF_V, band100.iq_mode,
					&cal100, AFE4300_MIN_VALID_DECI_OHM);
				out->seg.lf_100_deci_ohm = afe4300_measure_channel_deci_ohm(
					AFE4300_MUX_SEG_LF_I, AFE4300_MUX_SEG_LF_V, band100.iq_mode,
					&cal100, AFE4300_MIN_VALID_DECI_OHM);
				out->has_segmental =
					(out->seg.rh_20_deci_ohm | out->seg.lh_20_deci_ohm |
					 out->seg.t_20_deci_ohm | out->seg.rf_20_deci_ohm |
					 out->seg.lf_20_deci_ohm | out->seg.rh_100_deci_ohm |
					 out->seg.lh_100_deci_ohm | out->seg.t_100_deci_ohm |
					 out->seg.rf_100_deci_ohm | out->seg.lf_100_deci_ohm) != 0U;
			}
		}
	}

cleanup:
	/* Disconnect electrode switches immediately after sweep. */
	(void)afe4300_write_reg(AFE4300_REG_ISW_MUX, 0x0000U);
	(void)afe4300_write_reg(AFE4300_REG_VSENSE_MUX, 0x0000U);
	(void)afe4300_set_clock_ns(AFE4300_CLK_1MHZ_NS);
	return err;
#endif
}
