/*
 * MA Smart Water Bottle — Open BLE GATT Protocol Definitions
 *
 * Mirrored byte-for-byte in Android:
 *   things/src/main/java/com/vayunmathur/things/platform/MaBottleProtocol.kt
 *
 * All multi-byte integer fields are LITTLE-ENDIAN.
 */
#ifndef MA_BOTTLE_PROTOCOL_H_
#define MA_BOTTLE_PROTOCOL_H_

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Advertised device name prefix: "MA-Bottle-XXXX" */
#define MA_BOTTLE_NAME_PREFIX "MA-Bottle-"

/*
 * Open BLE GATT Service & Characteristic UUIDs:
 *   Service   : 7d3e2001-8c4a-4b1e-9a2d-5e6f7a8b9c0d
 *   Telemetry : 7d3e2002-8c4a-4b1e-9a2d-5e6f7a8b9c0d  (READ | NOTIFY)
 *   Sip Log   : 7d3e2003-8c4a-4b1e-9a2d-5e6f7a8b9c0d  (NOTIFY)
 *   Control   : 7d3e2004-8c4a-4b1e-9a2d-5e6f7a8b9c0d  (WRITE | WRITE_NO_RESP)
 */
#define MA_BOTTLE_SVC_UUID_VAL \
	BT_UUID_128_ENCODE(0x7d3e2001, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_BOTTLE_TELEMETRY_UUID_VAL \
	BT_UUID_128_ENCODE(0x7d3e2002, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_BOTTLE_SIP_LOG_UUID_VAL \
	BT_UUID_128_ENCODE(0x7d3e2003, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_BOTTLE_CONTROL_UUID_VAL \
	BT_UUID_128_ENCODE(0x7d3e2004, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)

#define MA_BOTTLE_PROTO_VERSION 0x01u

/* Wire payload lengths (bytes) */
#define MA_BOTTLE_TELEMETRY_LEN 14u
#define MA_BOTTLE_SIP_RECORD_LEN 16u

/* Invalid / unpopulated sensor sentinels */
#define MA_BOTTLE_TEMP_INVALID ((int16_t)-32768) /* 0x8000 */
#define MA_BOTTLE_TDS_INVALID  0xFFFFu
#define MA_BOTTLE_DIST_INVALID 0xFFFFu

/* Telemetry flags (char 2002, byte 1) */
#define MA_BOTTLE_FLAG_CHARGING   (1u << 0)
#define MA_BOTTLE_FLAG_TDS_VALID  (1u << 1)
#define MA_BOTTLE_FLAG_TEMP_VALID (1u << 2)
#define MA_BOTTLE_FLAG_TOF_VALID  (1u << 3)
#define MA_BOTTLE_FLAG_TIME_SYNC  (1u << 4)
#define MA_BOTTLE_FLAG_UPRIGHT    (1u << 5)

/* Offline sip-log record flags (char 2003, byte 1) */
#define MA_BOTTLE_SIP_TEMP_VALID  (1u << 0)
#define MA_BOTTLE_SIP_TDS_VALID   (1u << 1)
#define MA_BOTTLE_SIP_TIME_VALID  (1u << 2)
#define MA_BOTTLE_SIP_IS_REFILL   (1u << 3)

/* Control command opcodes (char 2004, byte 0) */
#define MA_BOTTLE_CMD_TIME_SYNC         0x01u /* [0x01][u32 epoch_s] (5 B) */
#define MA_BOTTLE_CMD_REQUEST_LOGS      0x02u /* [0x02] (1 B) */
#define MA_BOTTLE_CMD_DRAIN_ACK         0x03u /* [0x03][u16 ack_seq] (3 B) */
#define MA_BOTTLE_CMD_CALIBRATE         0x04u /* [0x04][u16 empty][u16 full][u16 cap][u16 diam] (9 B) */
#define MA_BOTTLE_CMD_CAPTURE_CAL       0x05u /* [0x05][u8 target: 0=empty,1=full] (2 B) */
#define MA_BOTTLE_CMD_REQUEST_TELEMETRY 0x06u /* [0x06] (1 B) */
#define MA_BOTTLE_CMD_SET_REMINDER      0x07u /* [0x07][u8 enabled][u16 interval_min] (4 B) */

#define MA_BOTTLE_CMD_TIME_SYNC_LEN         5u
#define MA_BOTTLE_CMD_REQUEST_LOGS_LEN      1u
#define MA_BOTTLE_CMD_DRAIN_ACK_LEN         3u
#define MA_BOTTLE_CMD_CALIBRATE_LEN         9u
#define MA_BOTTLE_CMD_CAPTURE_CAL_LEN       2u
#define MA_BOTTLE_CMD_REQUEST_TELEMETRY_LEN 1u
#define MA_BOTTLE_CMD_SET_REMINDER_LEN      4u

#define MA_BOTTLE_CAL_TARGET_EMPTY 0u
#define MA_BOTTLE_CAL_TARGET_FULL  1u

/**
 * Live telemetry frame (char 2002, 14 bytes LE):
 *   [0]     u8  version (= 1)
 *   [1]     u8  flags (MA_BOTTLE_FLAG_*)
 *   [2..3]  u16 volume_ml
 *   [4..5]  u16 capacity_ml
 *   [6..7]  i16 temp_deci_c  (0.1 deg C; MA_BOTTLE_TEMP_INVALID if invalid)
 *   [8..9]  u16 tds_ppm      (MA_BOTTLE_TDS_INVALID if unpopulated/invalid)
 *   [10]    u8  battery_pct  (0..100)
 *   [11]    u8  pending_logs (0..128)
 *   [12..13]u16 distance_mm  (raw filtered ToF distance; MA_BOTTLE_DIST_INVALID if invalid)
 */
struct ma_bottle_telemetry {
	uint8_t version;
	uint8_t flags;
	uint16_t volume_ml;
	uint16_t capacity_ml;
	int16_t temp_deci_c;
	uint16_t tds_ppm;
	uint8_t battery_pct;
	uint8_t pending_logs;
	uint16_t distance_mm;
};

/**
 * Offline sip-log record (char 2003, 16 bytes LE):
 *   [0]     u8  version (= 1)
 *   [1]     u8  flags (MA_BOTTLE_SIP_*)
 *   [2..3]  u16 seq          (monotonic sequence number, wraps mod 65536)
 *   [4..7]  u32 timestamp_s  (UTC Unix seconds if TIME_VALID, else uptime seconds)
 *   [8..9]  u16 amount_ml    (sip or refill delta in mL)
 *   [10..11]i16 temp_deci_c  (0.1 deg C; MA_BOTTLE_TEMP_INVALID if invalid)
 *   [12..13]u16 tds_ppm      (MA_BOTTLE_TDS_INVALID if invalid)
 *   [14..15]u16 remaining_ml (water remaining after event in mL)
 */
struct ma_bottle_sip_record {
	uint8_t version;
	uint8_t flags;
	uint16_t seq;
	uint32_t timestamp_s;
	uint16_t amount_ml;
	int16_t temp_deci_c;
	uint16_t tds_ppm;
	uint16_t remaining_ml;
};

static inline void ma_put_le16(uint8_t *dst, uint16_t v)
{
	dst[0] = (uint8_t)(v & 0xFFu);
	dst[1] = (uint8_t)((v >> 8) & 0xFFu);
}

static inline void ma_put_le32(uint8_t *dst, uint32_t v)
{
	dst[0] = (uint8_t)(v & 0xFFu);
	dst[1] = (uint8_t)((v >> 8) & 0xFFu);
	dst[2] = (uint8_t)((v >> 16) & 0xFFu);
	dst[3] = (uint8_t)((v >> 24) & 0xFFu);
}

static inline uint16_t ma_get_le16(const uint8_t *src)
{
	return (uint16_t)((uint16_t)src[0] | ((uint16_t)src[1] << 8));
}

static inline uint32_t ma_get_le32(const uint8_t *src)
{
	return ((uint32_t)src[0]) |
	       ((uint32_t)src[1] << 8) |
	       ((uint32_t)src[2] << 16) |
	       ((uint32_t)src[3] << 24);
}

static inline void ma_bottle_encode_telemetry(const struct ma_bottle_telemetry *in,
					      uint8_t out[MA_BOTTLE_TELEMETRY_LEN])
{
	out[0] = in->version;
	out[1] = in->flags;
	ma_put_le16(&out[2], in->volume_ml);
	ma_put_le16(&out[4], in->capacity_ml);
	ma_put_le16(&out[6], (uint16_t)in->temp_deci_c);
	ma_put_le16(&out[8], in->tds_ppm);
	out[10] = in->battery_pct;
	out[11] = in->pending_logs;
	ma_put_le16(&out[12], in->distance_mm);
}

static inline void ma_bottle_encode_sip_record(const struct ma_bottle_sip_record *in,
					       uint8_t out[MA_BOTTLE_SIP_RECORD_LEN])
{
	out[0] = in->version;
	out[1] = in->flags;
	ma_put_le16(&out[2], in->seq);
	ma_put_le32(&out[4], in->timestamp_s);
	ma_put_le16(&out[8], in->amount_ml);
	ma_put_le16(&out[10], (uint16_t)in->temp_deci_c);
	ma_put_le16(&out[12], in->tds_ppm);
	ma_put_le16(&out[14], in->remaining_ml);
}

#ifdef __cplusplus
}
#endif

#endif /* MA_BOTTLE_PROTOCOL_H_ */
