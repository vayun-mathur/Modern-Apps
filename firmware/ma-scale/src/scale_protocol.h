/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * MA BIA Smart Scale — Open BLE GATT Wire Protocol (v1)
 *
 * Byte-for-byte mirror of:
 *   things/src/main/java/com/vayunmathur/things/platform/MaScaleProtocol.kt
 *
 * All multi-byte integers are little-endian unsigned unless explicitly noted.
 */

#ifndef MA_SCALE_PROTOCOL_H_
#define MA_SCALE_PROTOCOL_H_

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Advertised GAP device name prefix (e.g. "MA-Scale-A1B2"). */
#define MA_SCALE_ADV_NAME_PREFIX "MA-Scale-"

/* Protocol & firmware version constants reported in CHAR_DEVICE_INFO. */
#define MA_SCALE_PROTO_VERSION 1U
#define MA_SCALE_FW_MAJOR      1U
#define MA_SCALE_FW_MINOR      0U
#define MA_SCALE_FW_PATCH      0U

/*
 * Open MA-Scale GATT Service and Characteristic 128-bit UUIDs:
 *   Service:      7d3e1001-8c4a-4b1e-9a2d-5e6f7a8b9c0d
 *   Measurement:  7d3e1002-8c4a-4b1e-9a2d-5e6f7a8b9c0d  (Notify)
 *   History:      7d3e1003-8c4a-4b1e-9a2d-5e6f7a8b9c0d  (Notify)
 *   Control:      7d3e1004-8c4a-4b1e-9a2d-5e6f7a8b9c0d  (Write / Write Without Resp)
 *   Device Info:  7d3e1005-8c4a-4b1e-9a2d-5e6f7a8b9c0d  (Read)
 */
#define MA_SCALE_UUID_SERVICE_VAL \
	BT_UUID_128_ENCODE(0x7d3e1001, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_SCALE_UUID_MEASUREMENT_VAL \
	BT_UUID_128_ENCODE(0x7d3e1002, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_SCALE_UUID_HISTORY_VAL \
	BT_UUID_128_ENCODE(0x7d3e1003, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_SCALE_UUID_CONTROL_VAL \
	BT_UUID_128_ENCODE(0x7d3e1004, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_SCALE_UUID_DEVICE_INFO_VAL \
	BT_UUID_128_ENCODE(0x7d3e1005, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)

/* Measurement / history flags byte. */
#define MA_SCALE_FLAG_STABLE        (1U << 0) /* 0 = live/settling, 1 = settled final */
#define MA_SCALE_FLAG_HAS_BIA       (1U << 1) /* r50_deci_ohm / r500_deci_ohm valid */
#define MA_SCALE_FLAG_HAS_SEGMENTAL (1U << 2) /* 20-byte segmental block appended */
#define MA_SCALE_FLAG_OVERLOAD      (1U << 3) /* load exceeds max capacity */
#define MA_SCALE_FLAG_LOW_BATTERY   (1U << 4) /* battery < 15% */

/* Device info capability bitmask. */
#define MA_SCALE_CAP_BIA_50K         (1U << 0)
#define MA_SCALE_CAP_BIA_500K        (1U << 1)
#define MA_SCALE_CAP_EIGHT_ELECTRODE (1U << 2)
#define MA_SCALE_CAP_OFFLINE_HISTORY (1U << 3)
#define MA_SCALE_CAP_DISPLAY         (1U << 4)

/* Control characteristic (1004) opcodes (Phone -> Scale). */
#define MA_SCALE_CMD_TIME_SYNC       0x01U /* [0x01, unix_sec_u32_le] (5 B) */
#define MA_SCALE_CMD_HISTORY_DRAIN   0x02U /* [0x02] (1 B) */
#define MA_SCALE_CMD_HISTORY_ACK     0x03U /* [0x03, last_record_id_u16_le] (3 B) */
#define MA_SCALE_CMD_TARE            0x04U /* [0x04] (1 B) */
#define MA_SCALE_CMD_CALIBRATE_KNOWN 0x05U /* [0x05, known_weight_10g_u16_le] (3 B) */
#define MA_SCALE_CMD_CLEAR_HISTORY   0x06U /* [0x06] (1 B) */

#define MA_SCALE_HISTORY_ACK_ALL 0xFFFFU
#define MA_SCALE_HISTORY_END_IDX 0xFFU

/* Exact wire packet sizes in bytes. */
#define MA_SCALE_MEAS_CORE_LEN      12U
#define MA_SCALE_MEAS_SEGMENTAL_LEN 32U
#define MA_SCALE_HISTORY_LEN        16U
#define MA_SCALE_DEVICE_INFO_LEN    10U

#define MA_SCALE_CMD_TIME_SYNC_LEN       5U
#define MA_SCALE_CMD_HISTORY_DRAIN_LEN   1U
#define MA_SCALE_CMD_HISTORY_ACK_LEN     3U
#define MA_SCALE_CMD_TARE_LEN            1U
#define MA_SCALE_CMD_CALIBRATE_KNOWN_LEN 3U
#define MA_SCALE_CMD_CLEAR_HISTORY_LEN   1U

/*
 * CHAR_MEASUREMENT (1002) core payload (12 bytes, LE):
 *   [0]      flags
 *   [1]      seq
 *   [2..3]   weight_10g       (0.01 kg units, e.g. 7525 = 75.25 kg)
 *   [4..5]   r50_deci_ohm     (0.1 ohm units, e.g. 5125 = 512.5 ohm; 0 = no contact)
 *   [6..7]   r500_deci_ohm    (0.1 ohm units; 0 = unavailable)
 *   [8..11]  timestamp_s      (Unix epoch seconds; 0 = clock unsynced)
 */
struct __attribute__((packed)) ma_scale_meas_core {
	uint8_t flags;
	uint8_t seq;
	uint16_t weight_10g;
	uint16_t r50_deci_ohm;
	uint16_t r500_deci_ohm;
	uint32_t timestamp_s;
};

/*
 * Optional 8-electrode segmental extension appended immediately after
 * ma_scale_meas_core when MA_SCALE_FLAG_HAS_SEGMENTAL is set (20 bytes, LE).
 * All channels are in 0.1 ohm units (0.1 * raw = ohms).
 */
struct __attribute__((packed)) ma_scale_segmental {
	uint16_t rh_20_deci_ohm;
	uint16_t lh_20_deci_ohm;
	uint16_t t_20_deci_ohm;
	uint16_t rf_20_deci_ohm;
	uint16_t lf_20_deci_ohm;
	uint16_t rh_100_deci_ohm;
	uint16_t lh_100_deci_ohm;
	uint16_t t_100_deci_ohm;
	uint16_t rf_100_deci_ohm;
	uint16_t lf_100_deci_ohm;
};

struct __attribute__((packed)) ma_scale_meas_full {
	struct ma_scale_meas_core core;
	struct ma_scale_segmental seg;
};

/*
 * CHAR_HISTORY (1003) offline record payload (16 bytes, LE):
 *   [0]      record_index  (0-based in drain burst; 0xFF if record_total == 0)
 *   [1]      record_total  (total records in burst; 0 = buffer empty)
 *   [2..3]   record_id     (monotonic record id for CMD_HISTORY_ACK)
 *   [4..7]   timestamp_s   (Unix epoch seconds)
 *   [8..9]   weight_10g    (0.01 kg units)
 *   [10..11] r50_deci_ohm  (0.1 ohm units)
 *   [12..13] r500_deci_ohm (0.1 ohm units)
 *   [14]     flags
 *   [15]     reserved (0)
 */
struct __attribute__((packed)) ma_scale_history_pkt {
	uint8_t record_index;
	uint8_t record_total;
	uint16_t record_id;
	uint32_t timestamp_s;
	uint16_t weight_10g;
	uint16_t r50_deci_ohm;
	uint16_t r500_deci_ohm;
	uint8_t flags;
	uint8_t reserved;
};

/*
 * CHAR_DEVICE_INFO (1005) read payload (10 bytes, LE):
 *   [0]      protocol_version
 *   [1..3]   fw_major, fw_minor, fw_patch
 *   [4]      capabilities
 *   [5]      battery_pct (0..100)
 *   [6]      history_count (0..64)
 *   [7]      calibrated (0 or 1)
 *   [8..9]   max_load_kg
 */
struct __attribute__((packed)) ma_scale_device_info_pkt {
	uint8_t protocol_version;
	uint8_t fw_major;
	uint8_t fw_minor;
	uint8_t fw_patch;
	uint8_t capabilities;
	uint8_t battery_pct;
	uint8_t history_count;
	uint8_t calibrated;
	uint16_t max_load_kg;
};

_Static_assert(sizeof(struct ma_scale_meas_core) == MA_SCALE_MEAS_CORE_LEN,
	       "ma_scale_meas_core size mismatch");
_Static_assert(sizeof(struct ma_scale_meas_full) == MA_SCALE_MEAS_SEGMENTAL_LEN,
	       "ma_scale_meas_full size mismatch");
_Static_assert(sizeof(struct ma_scale_history_pkt) == MA_SCALE_HISTORY_LEN,
	       "ma_scale_history_pkt size mismatch");
_Static_assert(sizeof(struct ma_scale_device_info_pkt) == MA_SCALE_DEVICE_INFO_LEN,
	       "ma_scale_device_info_pkt size mismatch");

#ifdef __cplusplus
}
#endif

#endif /* MA_SCALE_PROTOCOL_H_ */
