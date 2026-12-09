/*
 * Wire-format constants mirrored byte-for-byte from:
 *   - home/protocol/src/main/java/com/vayunmathur/home/protocol/HomeContract.kt
 *   - home/protocol/src/main/java/com/vayunmathur/home/protocol/HubBleContract.kt
 *   - home/protocol/src/main/java/com/vayunmathur/home/protocol/HomeMessages.kt
 *
 * Any change here MUST be reflected in :home:protocol at the same time.
 */

#ifndef MA_HUB_PROTOCOL_H
#define MA_HUB_PROTOCOL_H

#include <stdint.h>

/* --- LAN protocol (_ma-home._tcp) ---------------------------------------- */

#define MA_HOME_PROTOCOL_VERSION     2
#define MA_HOME_SERVICE_TYPE         "_ma-home._tcp"
#define MA_HOME_INSTANCE_TAG         "MA Home"
#define MA_HOME_HUB_TYPE_HW          "hw"

#define MA_HOME_TXT_NAME             "fn"
#define MA_HOME_TXT_VERSION          "pv"
#define MA_HOME_TXT_HUB_ID           "id"
#define MA_HOME_TXT_HUB_TYPE         "ht"

#define MA_HOME_PING_INTERVAL_MS     20000
#define MA_HOME_READ_TIMEOUT_MS      60000
#define MA_HOME_MAX_FRAME_BYTES      32768 /* MCU frame ceiling; client allows 1 MiB */

/* --- BLE GATT Wi-Fi provisioning (HubBleContract) ------------------------ */

#define MA_HUB_BLE_NAME_PREFIX       "MA-Hub-"

/* 7d3e0001-8c4a-4b1e-9a2d-5e6f7a8b9c0d (little-endian 128-bit UUID bytes) */
#define MA_HUB_BLE_SVC_UUID_VAL \
	BT_UUID_128_ENCODE(0x7d3e0001, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_HUB_BLE_INFO_UUID_VAL \
	BT_UUID_128_ENCODE(0x7d3e0002, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_HUB_BLE_PROV_UUID_VAL \
	BT_UUID_128_ENCODE(0x7d3e0003, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)
#define MA_HUB_BLE_STAT_UUID_VAL \
	BT_UUID_128_ENCODE(0x7d3e0004, 0x8c4a, 0x4b1e, 0x9a2d, 0x5e6f7a8b9c0d)

#define MA_HUB_BLE_STATE_IDLE        "IDLE"
#define MA_HUB_BLE_STATE_CONNECTING  "CONNECTING"
#define MA_HUB_BLE_STATE_CONNECTED   "CONNECTED"
#define MA_HUB_BLE_STATE_FAILED      "FAILED"

#define MA_HUB_MAX_SSID_LEN          32
#define MA_HUB_MAX_PSK_LEN           64
#define MA_HUB_MAX_NAME_LEN          48
#define MA_HUB_MAX_ID_LEN            32

/* --- Matter clusters / attributes / commands ----------------------------- */

#define MATTER_CLUSTER_ON_OFF            0x0006
#define MATTER_CLUSTER_LEVEL_CONTROL     0x0008
#define MATTER_CLUSTER_DOOR_LOCK         0x0101
#define MATTER_CLUSTER_THERMOSTAT        0x0201
#define MATTER_CLUSTER_COLOR_CONTROL     0x0300
#define MATTER_CLUSTER_TEMPERATURE       0x0402
#define MATTER_CLUSTER_HUMIDITY          0x0405
#define MATTER_CLUSTER_OCCUPANCY         0x0406

#define MATTER_ATTR_ON_OFF               0x0000
#define MATTER_ATTR_CURRENT_LEVEL        0x0000
#define MATTER_ATTR_COLOR_TEMP_MIREDS    0x0007
#define MATTER_ATTR_LOCK_STATE           0x0000
#define MATTER_ATTR_MEASURED_VALUE       0x0000
#define MATTER_ATTR_OCCUPANCY            0x0000

#define MATTER_CMD_ON_OFF_OFF            0x0000
#define MATTER_CMD_ON_OFF_ON             0x0001
#define MATTER_CMD_ON_OFF_TOGGLE         0x0002
#define MATTER_CMD_LEVEL_MOVE_TO_LEVEL   0x0004
#define MATTER_CMD_COLOR_MOVE_TO_TEMP    0x000A
#define MATTER_CMD_DOOR_LOCK             0x0000
#define MATTER_CMD_DOOR_UNLOCK           0x0001

#endif /* MA_HUB_PROTOCOL_H */
