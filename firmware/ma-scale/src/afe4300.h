/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * TI AFE4300 Weigh Scale + Dual-Frequency I/Q BIA Front-End Driver (TI SBAS586C).
 */

#ifndef MA_SCALE_AFE4300_H_
#define MA_SCALE_AFE4300_H_

#include <stdbool.h>
#include <stdint.h>

#include "scale_protocol.h"

#ifdef __cplusplus
extern "C" {
#endif

/* TI AFE4300 SPI Register Map (TI SBAS586C Table 2). */
#define AFE4300_REG_ADC_DATA_RESULT      0x00U
#define AFE4300_REG_ADC_CTRL1            0x01U
#define AFE4300_REG_MISC1                0x02U
#define AFE4300_REG_MISC2                0x03U
#define AFE4300_REG_DEVICE_CTRL1         0x09U
#define AFE4300_REG_ISW_MUX              0x0AU
#define AFE4300_REG_VSENSE_MUX           0x0BU
#define AFE4300_REG_IQ_MODE_ENABLE       0x0CU
#define AFE4300_REG_WEIGHT_SCALE_CTRL    0x0DU
#define AFE4300_REG_BCM_DAC_FREQ         0x0EU
#define AFE4300_REG_DEVICE_CTRL2         0x0FU
#define AFE4300_REG_ADC_CTRL2            0x10U
#define AFE4300_REG_MISC3                0x1AU

/* On-board 0.1% thin-film 4-wire Kelvin BCM calibration resistors (RP0/RN0, RP1/RN1). */
#define AFE4300_CAL_RES0_DECI_OHM 1000U /* 100.0 ohm */
#define AFE4300_CAL_RES1_DECI_OHM 7500U /* 750.0 ohm */

/* Weight calibration persisted in NVS: weight_10g = (adc - zero) / slope. */
struct afe4300_weight_cal {
	int32_t zero_counts;
	/* Fixed-point counts per 0.01 kg, scaled by 1000 (e.g. 30000 = 30.0 counts/10g at A1=183). */
	int32_t counts_per_10g_x1000;
	bool valid;
};

/* BCM 2-point linear calibration derived from on-board R_CAL0/R_CAL1. */
struct afe4300_bia_cal {
	float slope_deci_ohm_per_lsb;
	float offset_deci_ohm;
	bool valid;
};

/* Sliding-window weight stability detector. */
struct afe4300_stability {
	uint16_t window[32];
	uint8_t count;
	uint8_t head;
	uint8_t window_len;
	uint16_t tol_10g;
};

/* Complete BIA measurement result (4-electrode + optional 8-electrode segmental). */
struct afe4300_bia_result {
	uint16_t r50_deci_ohm;
	uint16_t r500_deci_ohm;
	bool has_segmental;
	struct ma_scale_segmental seg;
};

int afe4300_init(void);
int afe4300_power_down(void);
int afe4300_write_reg(uint8_t reg, uint16_t val);
int afe4300_read_reg(uint8_t reg, uint16_t *val);

/* Weigh Scale (WS) mode. */
int afe4300_enter_weigh_mode(void);
int afe4300_read_adc_averaged(uint8_t samples, int32_t *out_counts);
uint16_t afe4300_counts_to_weight_10g(int32_t counts, const struct afe4300_weight_cal *cal);

/* 2-point weight calibration helpers. */
int afe4300_calibrate_zero(struct afe4300_weight_cal *cal);
int afe4300_calibrate_known_weight(uint16_t known_weight_10g, struct afe4300_weight_cal *cal);

/* Sliding-window stability detector. */
void afe4300_stability_reset(struct afe4300_stability *st, uint8_t window_len, uint16_t tol_10g);
bool afe4300_stability_push(struct afe4300_stability *st, uint16_t weight_10g,
			    uint16_t *settled_out_10g);

/* Body Composition Meter (BCM) mode: 50 kHz I/Q + 125 kHz I/Q + optional 20/100 kHz segmental. */
int afe4300_measure_bia(bool eight_electrode, struct afe4300_bia_result *out);

#ifdef __cplusplus
}
#endif

#endif /* MA_SCALE_AFE4300_H_ */
