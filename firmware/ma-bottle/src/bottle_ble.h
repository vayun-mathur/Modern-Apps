/*
 * MA Smart Water Bottle — Zephyr BLE GATT Peripheral
 */
#ifndef MA_BOTTLE_BLE_H_
#define MA_BOTTLE_BLE_H_

#include <stdbool.h>
#include <stdint.h>

#include "bottle_protocol.h"
#include "tof_sensor.h"

#ifdef __cplusplus
extern "C" {
#endif

/** Control callbacks invoked on the BLE command dispatch path. */
struct bottle_ble_callbacks {
	void (*on_time_sync)(uint32_t unix_epoch_s);
	void (*on_request_logs)(void);
	void (*on_drain_ack)(uint16_t ack_seq);
	void (*on_calibrate)(const struct bottle_geometry *geom);
	void (*on_capture_cal)(uint8_t target);
	void (*on_request_telemetry)(void);
	void (*on_set_reminder)(bool enabled, uint16_t interval_min);
};

/** Initialize Bluetooth stack, set "MA-Bottle-XXXX" name, and start advertising. */
int bottle_ble_init(const struct bottle_ble_callbacks *cbs);

/** Update cached live telemetry and notify subscribed central (char 2002). */
int bottle_ble_notify_telemetry(const struct ma_bottle_telemetry *telemetry);

/** Send one offline sip-log record notification (char 2003). */
int bottle_ble_notify_sip(const struct ma_bottle_sip_record *rec);

/** True if a phone is connected and subscribed to sip-log notifications. */
bool bottle_ble_is_sip_subscribed(void);

/** True if a phone is connected and subscribed to telemetry notifications. */
bool bottle_ble_is_telemetry_subscribed(void);

#ifdef __cplusplus
}
#endif

#endif /* MA_BOTTLE_BLE_H_ */
