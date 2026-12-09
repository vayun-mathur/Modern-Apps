/*
 * NVS-Backed Bottle Geometry Calibration & 128-Entry Offline Sip Ring Buffer
 */
#ifndef MA_BOTTLE_STORE_H_
#define MA_BOTTLE_STORE_H_

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "bottle_protocol.h"
#include "tof_sensor.h"

#ifdef __cplusplus
extern "C" {
#endif

#define BOTTLE_STORE_RING_CAPACITY 128u

/** Callback invoked for each pending unacknowledged sip record during log drain. */
typedef int (*bottle_store_iter_cb)(const struct ma_bottle_sip_record *rec, void *user_data);

/** Mount NVS on storage_partition and load calibration + ring metadata. */
int bottle_store_init(void);

/** Load persisted bottle geometry (or compile-time Kconfig defaults if uncalibrated). */
void bottle_store_get_geometry(struct bottle_geometry *out);

/** Persist updated bottle geometry to NVS. */
int bottle_store_save_geometry(const struct bottle_geometry *geom);

/**
 * Append a new offline sip or refill record into the 128-entry NVS ring buffer.
 * Assigns the next monotonic 16-bit sequence number (evicting oldest if full).
 */
int bottle_store_append_sip(struct ma_bottle_sip_record *rec);

/** Number of unacknowledged sip records waiting to be drained over BLE (0..128). */
uint8_t bottle_store_pending_count(void);

/** Iterate over all pending sip records from oldest to newest. Stops if cb returns non-zero. */
int bottle_store_iter_pending(bottle_store_iter_cb cb, void *user_data);

/**
 * Acknowledge and advance the ring buffer read tail through ack_seq (inclusive, mod 65536).
 * Returns the number of records cleared, or negative errno on NVS write error.
 */
int bottle_store_ack_seq(uint16_t ack_seq);

#ifdef __cplusplus
}
#endif

#endif /* MA_BOTTLE_STORE_H_ */
