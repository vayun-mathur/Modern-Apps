/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * NVS-backed calibration parameters and 64-entry offline weigh-in ring buffer.
 */

#ifndef MA_SCALE_STORE_H_
#define MA_SCALE_STORE_H_

#include <stdbool.h>
#include <stdint.h>

#include "afe4300.h"

#ifdef __cplusplus
extern "C" {
#endif

#define MA_SCALE_HISTORY_CAPACITY 64U

struct scale_history_entry {
	uint16_t record_id;
	uint32_t timestamp_s;
	uint16_t weight_10g;
	uint16_t r50_deci_ohm;
	uint16_t r500_deci_ohm;
	uint8_t flags;
	uint8_t reserved;
};

int scale_store_init(void);

int scale_store_load_cal(struct afe4300_weight_cal *cal);
int scale_store_save_cal(const struct afe4300_weight_cal *cal);

int scale_store_push_history(uint32_t timestamp_s, uint16_t weight_10g, uint16_t r50_deci_ohm,
			     uint16_t r500_deci_ohm, uint8_t flags);
uint8_t scale_store_history_count(void);
int scale_store_history_get(uint8_t index, struct scale_history_entry *out);
int scale_store_history_ack(uint16_t last_record_id);
int scale_store_history_clear(void);

#ifdef __cplusplus
}
#endif

#endif /* MA_SCALE_STORE_H_ */
