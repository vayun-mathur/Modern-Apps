/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * Zephyr BLE GATT Server for MA BIA Smart Scale (service 7d3e1001-...).
 */

#ifndef MA_SCALE_BLE_H_
#define MA_SCALE_BLE_H_

#include <stdbool.h>
#include <stdint.h>

#include "afe4300.h"
#include "scale_protocol.h"

#ifdef __cplusplus
extern "C" {
#endif

struct scale_ble_callbacks {
	void (*on_time_sync)(uint32_t unix_sec);
	void (*on_history_drain)(void);
	void (*on_history_ack)(uint16_t last_record_id);
	void (*on_tare)(void);
	void (*on_calibrate_known)(uint16_t known_weight_10g);
	void (*on_clear_history)(void);
};

int scale_ble_init(const struct scale_ble_callbacks *cbs);
int scale_ble_start_adv(void);
int scale_ble_stop_adv(void);

bool scale_ble_is_connected(void);
bool scale_ble_meas_subscribed(void);
bool scale_ble_history_subscribed(void);

void scale_ble_set_device_info(uint8_t capabilities, uint8_t battery_pct, uint8_t history_count,
			       bool calibrated);

int scale_ble_notify_measurement(uint8_t flags, uint8_t seq, uint16_t weight_10g,
				 uint16_t r50_deci_ohm, uint16_t r500_deci_ohm,
				 uint32_t timestamp_s, const struct ma_scale_segmental *seg);

int scale_ble_notify_history(uint8_t index, uint8_t total, uint16_t record_id,
			     uint32_t timestamp_s, uint16_t weight_10g, uint16_t r50_deci_ohm,
			     uint16_t r500_deci_ohm, uint8_t flags);

#ifdef __cplusplus
}
#endif

#endif /* MA_SCALE_BLE_H_ */
