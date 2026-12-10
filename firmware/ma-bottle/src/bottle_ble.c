/*
 * MA Smart Water Bottle — Zephyr BLE GATT Peripheral
 *
 * Service UUID : 7d3e2001-8c4a-4b1e-9a2d-5e6f7a8b9c0d
 *   2002       : Live telemetry (READ | NOTIFY, 14 bytes LE)
 *   2003       : Offline sip log (NOTIFY, 16 bytes LE)
 *   2004       : Control / time-sync / drain-ack / calibrate (WRITE | WRITE_NO_RESP)
 * Adv name     : "MA-Bottle-XXXX"
 */
#include "bottle_ble.h"

#include <stdio.h>
#include <string.h>
#include <zephyr/bluetooth/bluetooth.h>
#include <zephyr/bluetooth/conn.h>
#include <zephyr/bluetooth/gatt.h>
#include <zephyr/bluetooth/uuid.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>

LOG_MODULE_REGISTER(bottle_ble, LOG_LEVEL_INF);

static struct bt_uuid_128 g_svc_uuid = BT_UUID_INIT_128(MA_BOTTLE_SVC_UUID_VAL);
static struct bt_uuid_128 g_telemetry_uuid = BT_UUID_INIT_128(MA_BOTTLE_TELEMETRY_UUID_VAL);
static struct bt_uuid_128 g_sip_log_uuid = BT_UUID_INIT_128(MA_BOTTLE_SIP_LOG_UUID_VAL);
static struct bt_uuid_128 g_control_uuid = BT_UUID_INIT_128(MA_BOTTLE_CONTROL_UUID_VAL);

static struct bottle_ble_callbacks g_cbs;
static struct k_spinlock g_ble_lock;
static struct bt_conn *g_conn;
static bool g_telemetry_notify;
static bool g_sip_notify;
static uint8_t g_last_telemetry_wire[MA_BOTTLE_TELEMETRY_LEN];
static struct k_work g_adv_restart_work;

/* Legacy 31-byte adv packet: Flags (3 B) + 128-bit Service UUID (18 B) = 21 B */
static const struct bt_data g_ad[] = {
	BT_DATA_BYTES(BT_DATA_FLAGS, (BT_LE_AD_GENERAL | BT_LE_AD_NO_BREDR)),
	BT_DATA_BYTES(BT_DATA_UUID128_ALL, MA_BOTTLE_SVC_UUID_VAL),
};

static char g_device_name[20] = "MA-Bottle-0000";

static void start_advertising(void)
{
	struct bt_data sd[] = {
		BT_DATA(BT_DATA_NAME_COMPLETE, g_device_name, strlen(g_device_name)),
	};
	/* 1 s slow connectable advertising keeps BLE idle draw ~12-14 uA. */
	struct bt_le_adv_param param = BT_LE_ADV_PARAM_INIT(
		BT_LE_ADV_OPT_CONNECTABLE,
		BT_GAP_ADV_SLOW_INT_MIN,
		BT_GAP_ADV_SLOW_INT_MAX,
		NULL);

	int err = bt_le_adv_start(&param, g_ad, ARRAY_SIZE(g_ad), sd, ARRAY_SIZE(sd));

	if (err < 0 && err != -EALREADY) {
		LOG_ERR("bt_le_adv_start failed (%d)", err);
	}
}

static void adv_restart_handler(struct k_work *work)
{
	ARG_UNUSED(work);
	start_advertising();
}

static ssize_t read_telemetry(struct bt_conn *conn,
			      const struct bt_gatt_attr *attr,
			      void *buf,
			      uint16_t len,
			      uint16_t offset)
{
	uint8_t wire[MA_BOTTLE_TELEMETRY_LEN];
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);

	memcpy(wire, g_last_telemetry_wire, sizeof(wire));
	k_spin_unlock(&g_ble_lock, key);
	return bt_gatt_attr_read(conn, attr, buf, len, offset, wire, sizeof(wire));
}

static void telemetry_ccc_changed(const struct bt_gatt_attr *attr, uint16_t value)
{
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);

	ARG_UNUSED(attr);
	g_telemetry_notify = (value == BT_GATT_CCC_NOTIFY);
	k_spin_unlock(&g_ble_lock, key);
	LOG_INF("Telemetry notify=%d", value == BT_GATT_CCC_NOTIFY);
}

static void sip_ccc_changed(const struct bt_gatt_attr *attr, uint16_t value)
{
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);

	ARG_UNUSED(attr);
	g_sip_notify = (value == BT_GATT_CCC_NOTIFY);
	k_spin_unlock(&g_ble_lock, key);
	LOG_INF("Sip-log notify=%d", value == BT_GATT_CCC_NOTIFY);
}

static ssize_t write_control(struct bt_conn *conn,
			     const struct bt_gatt_attr *attr,
			     const void *buf,
			     uint16_t len,
			     uint16_t offset,
			     uint8_t flags)
{
	ARG_UNUSED(conn);
	ARG_UNUSED(attr);

	if (flags & BT_GATT_WRITE_FLAG_PREPARE) {
		return 0;
	}
	if (offset != 0u) {
		return BT_GATT_ERR(BT_ATT_ERR_INVALID_OFFSET);
	}
	if (len < 1u) {
		return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
	}

	const uint8_t *data = (const uint8_t *)buf;
	uint8_t opcode = data[0];

	switch (opcode) {
	case MA_BOTTLE_CMD_TIME_SYNC:
		if (len < MA_BOTTLE_CMD_TIME_SYNC_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (g_cbs.on_time_sync) {
			g_cbs.on_time_sync(ma_get_le32(&data[1]));
		}
		break;

	case MA_BOTTLE_CMD_REQUEST_LOGS:
		if (g_cbs.on_request_logs) {
			g_cbs.on_request_logs();
		}
		break;

	case MA_BOTTLE_CMD_DRAIN_ACK:
		if (len < MA_BOTTLE_CMD_DRAIN_ACK_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (g_cbs.on_drain_ack) {
			g_cbs.on_drain_ack(ma_get_le16(&data[1]));
		}
		break;

	case MA_BOTTLE_CMD_CALIBRATE:
		if (len < MA_BOTTLE_CMD_CALIBRATE_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (g_cbs.on_calibrate) {
			struct bottle_geometry geom = {
				.empty_dist_mm = ma_get_le16(&data[1]),
				.full_dist_mm = ma_get_le16(&data[3]),
				.capacity_ml = ma_get_le16(&data[5]),
				.inner_diam_mm = ma_get_le16(&data[7]),
			};
			g_cbs.on_calibrate(&geom);
		}
		break;

	case MA_BOTTLE_CMD_CAPTURE_CAL:
		if (len < MA_BOTTLE_CMD_CAPTURE_CAL_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (g_cbs.on_capture_cal) {
			g_cbs.on_capture_cal(data[1]);
		}
		break;

	case MA_BOTTLE_CMD_REQUEST_TELEMETRY:
		if (g_cbs.on_request_telemetry) {
			g_cbs.on_request_telemetry();
		}
		break;

	case MA_BOTTLE_CMD_SET_REMINDER:
		if (len < MA_BOTTLE_CMD_SET_REMINDER_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (g_cbs.on_set_reminder) {
			g_cbs.on_set_reminder(data[1] != 0u, ma_get_le16(&data[2]));
		}
		break;

	default:
		LOG_WRN("Unknown control opcode 0x%02x", opcode);
		return BT_GATT_ERR(BT_ATT_ERR_NOT_SUPPORTED);
	}

	return len;
}

BT_GATT_SERVICE_DEFINE(ma_bottle_svc,
	BT_GATT_PRIMARY_SERVICE(&g_svc_uuid),
	/* Index 1: decl, 2: value, 3: CCC */
	BT_GATT_CHARACTERISTIC(&g_telemetry_uuid.uuid,
			       BT_GATT_CHRC_READ | BT_GATT_CHRC_NOTIFY,
			       BT_GATT_PERM_READ,
			       read_telemetry, NULL, NULL),
	BT_GATT_CCC(telemetry_ccc_changed, BT_GATT_PERM_READ | BT_GATT_PERM_WRITE),
	/* Index 4: decl, 5: value, 6: CCC */
	BT_GATT_CHARACTERISTIC(&g_sip_log_uuid.uuid,
			       BT_GATT_CHRC_NOTIFY,
			       BT_GATT_PERM_NONE,
			       NULL, NULL, NULL),
	BT_GATT_CCC(sip_ccc_changed, BT_GATT_PERM_READ | BT_GATT_PERM_WRITE),
	/* Index 7: decl, 8: value */
	BT_GATT_CHARACTERISTIC(&g_control_uuid.uuid,
			       BT_GATT_CHRC_WRITE | BT_GATT_CHRC_WRITE_WITHOUT_RESP,
			       BT_GATT_PERM_WRITE,
			       NULL, write_control, NULL),
);

static void connected(struct bt_conn *conn, uint8_t err)
{
	struct bt_conn *old_conn;
	k_spinlock_key_t key;

	if (err != 0u) {
		LOG_WRN("BLE connect error 0x%02x", err);
		return;
	}
	key = k_spin_lock(&g_ble_lock);
	old_conn = g_conn;
	g_conn = bt_conn_ref(conn);
	k_spin_unlock(&g_ble_lock, key);
	if (old_conn != NULL) {
		bt_conn_unref(old_conn);
	}
	LOG_INF("BLE central connected");
}

static void disconnected(struct bt_conn *conn, uint8_t reason)
{
	struct bt_conn *old_conn = NULL;
	k_spinlock_key_t key;

	LOG_INF("BLE disconnected (reason 0x%02x)", reason);
	key = k_spin_lock(&g_ble_lock);
	if (g_conn == conn) {
		old_conn = g_conn;
		g_conn = NULL;
		g_telemetry_notify = false;
		g_sip_notify = false;
	}
	k_spin_unlock(&g_ble_lock, key);
	if (old_conn != NULL) {
		bt_conn_unref(old_conn);
	}
	k_work_submit(&g_adv_restart_work);
}

BT_CONN_CB_DEFINE(ma_bottle_conn_cbs) = {
	.connected = connected,
	.disconnected = disconnected,
};

int bottle_ble_init(const struct bottle_ble_callbacks *cbs)
{
	if (cbs) {
		g_cbs = *cbs;
	}
	k_work_init(&g_adv_restart_work, adv_restart_handler);

	int err = bt_enable(NULL);

	if (err < 0) {
		LOG_ERR("bt_enable failed (%d)", err);
		return err;
	}

	bt_addr_le_t addrs[1];
	size_t count = 1;

	bt_id_get(addrs, &count);
	if (count > 0u) {
		snprintf(g_device_name, sizeof(g_device_name), "%s%02X%02X",
			 MA_BOTTLE_NAME_PREFIX, addrs[0].a.val[1], addrs[0].a.val[0]);
	}
	(void)bt_set_name(g_device_name);

	start_advertising();
	LOG_INF("BLE advertising as %s", g_device_name);
	return 0;
}

int bottle_ble_notify_telemetry(const struct ma_bottle_telemetry *telemetry)
{
	uint8_t wire[MA_BOTTLE_TELEMETRY_LEN];
	struct bt_conn *conn = NULL;
	k_spinlock_key_t key;
	int err = 0;

	if (!telemetry) {
		return -EINVAL;
	}
	ma_bottle_encode_telemetry(telemetry, wire);

	key = k_spin_lock(&g_ble_lock);
	memcpy(g_last_telemetry_wire, wire, sizeof(wire));
	if (g_conn != NULL && g_telemetry_notify) {
		conn = bt_conn_ref(g_conn);
	}
	k_spin_unlock(&g_ble_lock, key);

	if (conn == NULL) {
		return 0;
	}
	err = bt_gatt_notify(conn, &ma_bottle_svc.attrs[2], wire, sizeof(wire));
	bt_conn_unref(conn);
	return err;
}

int bottle_ble_notify_sip(const struct ma_bottle_sip_record *rec)
{
	uint8_t wire[MA_BOTTLE_SIP_RECORD_LEN];
	struct bt_conn *conn = NULL;
	k_spinlock_key_t key;
	int err;

	if (!rec) {
		return -EINVAL;
	}
	key = k_spin_lock(&g_ble_lock);
	if (g_conn != NULL && g_sip_notify) {
		conn = bt_conn_ref(g_conn);
	}
	k_spin_unlock(&g_ble_lock, key);

	if (conn == NULL) {
		return -ENOTCONN;
	}

	ma_bottle_encode_sip_record(rec, wire);
	err = bt_gatt_notify(conn, &ma_bottle_svc.attrs[5], wire, sizeof(wire));
	bt_conn_unref(conn);
	return err;
}

bool bottle_ble_is_sip_subscribed(void)
{
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	bool sub = (g_conn != NULL) && g_sip_notify;

	k_spin_unlock(&g_ble_lock, key);
	return sub;
}

bool bottle_ble_is_telemetry_subscribed(void)
{
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	bool sub = (g_conn != NULL) && g_telemetry_notify;

	k_spin_unlock(&g_ble_lock, key);
	return sub;
}
