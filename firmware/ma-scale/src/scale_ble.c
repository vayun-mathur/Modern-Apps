/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * Zephyr BLE GATT Server implementing scale_protocol.h.
 */

#include "scale_ble.h"

#include <errno.h>
#include <stdio.h>
#include <string.h>

#include <zephyr/bluetooth/bluetooth.h>
#include <zephyr/bluetooth/conn.h>
#include <zephyr/bluetooth/gatt.h>
#include <zephyr/bluetooth/uuid.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>
#include <zephyr/sys/byteorder.h>

LOG_MODULE_REGISTER(scale_ble, LOG_LEVEL_INF);

static struct bt_uuid_128 uuid_service = BT_UUID_INIT_128(MA_SCALE_UUID_SERVICE_VAL);
static struct bt_uuid_128 uuid_meas = BT_UUID_INIT_128(MA_SCALE_UUID_MEASUREMENT_VAL);
static struct bt_uuid_128 uuid_history = BT_UUID_INIT_128(MA_SCALE_UUID_HISTORY_VAL);
static struct bt_uuid_128 uuid_control = BT_UUID_INIT_128(MA_SCALE_UUID_CONTROL_VAL);
static struct bt_uuid_128 uuid_dev_info = BT_UUID_INIT_128(MA_SCALE_UUID_DEVICE_INFO_VAL);

static struct k_spinlock ble_lock;
static struct bt_conn *active_conn;
static bool meas_notify_en;
static bool hist_notify_en;
static bool adv_desired;
static struct k_work adv_restart_work;
static struct scale_ble_callbacks user_cbs;
static struct ma_scale_device_info_pkt dev_info_pkt;

static void meas_ccc_changed(const struct bt_gatt_attr *attr, uint16_t value)
{
	k_spinlock_key_t key = k_spin_lock(&ble_lock);

	ARG_UNUSED(attr);
	meas_notify_en = (value == BT_GATT_CCC_NOTIFY);
	k_spin_unlock(&ble_lock, key);
	LOG_INF("Measurement notify %s", (value == BT_GATT_CCC_NOTIFY) ? "ON" : "OFF");
}

static void hist_ccc_changed(const struct bt_gatt_attr *attr, uint16_t value)
{
	k_spinlock_key_t key = k_spin_lock(&ble_lock);

	ARG_UNUSED(attr);
	hist_notify_en = (value == BT_GATT_CCC_NOTIFY);
	k_spin_unlock(&ble_lock, key);
	LOG_INF("History notify %s", (value == BT_GATT_CCC_NOTIFY) ? "ON" : "OFF");
}

static ssize_t read_dev_info(struct bt_conn *conn, const struct bt_gatt_attr *attr, void *buf,
			     uint16_t len, uint16_t offset)
{
	struct ma_scale_device_info_pkt snap;
	uint8_t raw[MA_SCALE_DEVICE_INFO_LEN];
	k_spinlock_key_t key = k_spin_lock(&ble_lock);

	snap = dev_info_pkt;
	k_spin_unlock(&ble_lock, key);

	raw[0] = snap.protocol_version;
	raw[1] = snap.fw_major;
	raw[2] = snap.fw_minor;
	raw[3] = snap.fw_patch;
	raw[4] = snap.capabilities;
	raw[5] = snap.battery_pct;
	raw[6] = snap.history_count;
	raw[7] = snap.calibrated;
	sys_put_le16(snap.max_load_kg, &raw[8]);

	return bt_gatt_attr_read(conn, attr, buf, len, offset, raw, sizeof(raw));
}

static ssize_t write_control(struct bt_conn *conn, const struct bt_gatt_attr *attr, const void *buf,
			     uint16_t len, uint16_t offset, uint8_t flags)
{
	ARG_UNUSED(conn);
	ARG_UNUSED(attr);

	if (flags & BT_GATT_WRITE_FLAG_PREPARE) {
		return 0;
	}
	if (offset != 0U) {
		return BT_GATT_ERR(BT_ATT_ERR_INVALID_OFFSET);
	}
	if (len < 1U) {
		return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
	}

	const uint8_t *data = (const uint8_t *)buf;
	uint8_t opcode = data[0];

	switch (opcode) {
	case MA_SCALE_CMD_TIME_SYNC:
		if (len != MA_SCALE_CMD_TIME_SYNC_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (user_cbs.on_time_sync != NULL) {
			user_cbs.on_time_sync(sys_get_le32(&data[1]));
		}
		break;

	case MA_SCALE_CMD_HISTORY_DRAIN:
		if (len != MA_SCALE_CMD_HISTORY_DRAIN_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (user_cbs.on_history_drain != NULL) {
			user_cbs.on_history_drain();
		}
		break;

	case MA_SCALE_CMD_HISTORY_ACK:
		if (len != MA_SCALE_CMD_HISTORY_ACK_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (user_cbs.on_history_ack != NULL) {
			user_cbs.on_history_ack(sys_get_le16(&data[1]));
		}
		break;

	case MA_SCALE_CMD_TARE:
		if (len != MA_SCALE_CMD_TARE_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (user_cbs.on_tare != NULL) {
			user_cbs.on_tare();
		}
		break;

	case MA_SCALE_CMD_CALIBRATE_KNOWN:
		if (len != MA_SCALE_CMD_CALIBRATE_KNOWN_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (user_cbs.on_calibrate_known != NULL) {
			user_cbs.on_calibrate_known(sys_get_le16(&data[1]));
		}
		break;

	case MA_SCALE_CMD_CLEAR_HISTORY:
		if (len != MA_SCALE_CMD_CLEAR_HISTORY_LEN) {
			return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
		}
		if (user_cbs.on_clear_history != NULL) {
			user_cbs.on_clear_history();
		}
		break;

	default:
		LOG_WRN("Unknown control opcode 0x%02x", opcode);
		return BT_GATT_ERR(BT_ATT_ERR_VALUE_NOT_ALLOWED);
	}

	return (ssize_t)len;
}

BT_GATT_SERVICE_DEFINE(
	ma_scale_svc,
	BT_GATT_PRIMARY_SERVICE(&uuid_service),
	/* [1, 2] Measurement Notify (1002) */
	BT_GATT_CHARACTERISTIC(&uuid_meas.uuid, BT_GATT_CHRC_NOTIFY, BT_GATT_PERM_NONE, NULL, NULL,
			       NULL),
	BT_GATT_CCC(meas_ccc_changed, BT_GATT_PERM_READ | BT_GATT_PERM_WRITE),
	/* [4, 5] History Notify (1003) */
	BT_GATT_CHARACTERISTIC(&uuid_history.uuid, BT_GATT_CHRC_NOTIFY, BT_GATT_PERM_NONE, NULL,
			       NULL, NULL),
	BT_GATT_CCC(hist_ccc_changed, BT_GATT_PERM_READ | BT_GATT_PERM_WRITE),
	/* [7, 8] Control Write (1004) */
	BT_GATT_CHARACTERISTIC(&uuid_control.uuid,
			       BT_GATT_CHRC_WRITE | BT_GATT_CHRC_WRITE_WITHOUT_RESP,
			       BT_GATT_PERM_WRITE, NULL, write_control, NULL),
	/* [9, 10] Device Info Read (1005) */
	BT_GATT_CHARACTERISTIC(&uuid_dev_info.uuid, BT_GATT_CHRC_READ, BT_GATT_PERM_READ,
			       read_dev_info, NULL, NULL),
);

static const struct bt_data adv_data[] = {
	BT_DATA_BYTES(BT_DATA_FLAGS, (BT_LE_AD_GENERAL | BT_LE_AD_NO_BREDR)),
	BT_DATA_BYTES(BT_DATA_UUID128_ALL, MA_SCALE_UUID_SERVICE_VAL),
};

static char adv_name[20] = "MA-Scale-0000";

static void adv_restart_handler(struct k_work *work)
{
	ARG_UNUSED(work);
	k_spinlock_key_t key = k_spin_lock(&ble_lock);
	bool should_adv = adv_desired && (active_conn == NULL);

	k_spin_unlock(&ble_lock, key);
	if (should_adv) {
		int err = scale_ble_start_adv();
		if (err != 0 && err != -EALREADY) {
			LOG_WRN("BLE adv restart failed (%d)", err);
		}
	}
}

static void connected_cb(struct bt_conn *conn, uint8_t err)
{
	struct bt_conn *old_conn;
	k_spinlock_key_t key;

	if (err != 0U) {
		LOG_WRN("BLE connect error 0x%02x", err);
		return;
	}
	key = k_spin_lock(&ble_lock);
	old_conn = active_conn;
	active_conn = bt_conn_ref(conn);
	k_spin_unlock(&ble_lock, key);
	if (old_conn != NULL) {
		bt_conn_unref(old_conn);
	}
	LOG_INF("BLE phone connected");
}

static void disconnected_cb(struct bt_conn *conn, uint8_t reason)
{
	struct bt_conn *old_conn = NULL;
	bool should_restart;
	k_spinlock_key_t key;

	LOG_INF("BLE phone disconnected (reason 0x%02x)", reason);
	key = k_spin_lock(&ble_lock);
	if (active_conn == conn) {
		old_conn = active_conn;
		active_conn = NULL;
		meas_notify_en = false;
		hist_notify_en = false;
	}
	should_restart = adv_desired;
	k_spin_unlock(&ble_lock, key);
	if (old_conn != NULL) {
		bt_conn_unref(old_conn);
	}
	if (should_restart) {
		k_work_submit(&adv_restart_work);
	}
}

BT_CONN_CB_DEFINE(scale_conn_cbs) = {
	.connected = connected_cb,
	.disconnected = disconnected_cb,
};

int scale_ble_init(const struct scale_ble_callbacks *cbs)
{
	if (cbs != NULL) {
		user_cbs = *cbs;
	}
	k_work_init(&adv_restart_work, adv_restart_handler);

	k_spinlock_key_t key = k_spin_lock(&ble_lock);
	dev_info_pkt.protocol_version = MA_SCALE_PROTO_VERSION;
	dev_info_pkt.fw_major = MA_SCALE_FW_MAJOR;
	dev_info_pkt.fw_minor = MA_SCALE_FW_MINOR;
	dev_info_pkt.fw_patch = MA_SCALE_FW_PATCH;
	dev_info_pkt.max_load_kg = CONFIG_MA_SCALE_MAX_LOAD_KG;
	k_spin_unlock(&ble_lock, key);

	int err = bt_enable(NULL);
	if (err != 0) {
		LOG_ERR("bt_enable failed (%d)", err);
		return err;
	}

	/* Build unique name "MA-Scale-XXXX" from static BLE address tail. */
	bt_addr_le_t addrs[CONFIG_BT_ID_MAX];
	size_t count = ARRAY_SIZE(addrs);
	bt_id_get(addrs, &count);
	if (count > 0U) {
		snprintf(adv_name, sizeof(adv_name), "%s%02X%02X", MA_SCALE_ADV_NAME_PREFIX,
			 addrs[0].a.val[1], addrs[0].a.val[0]);
	}
	(void)bt_set_name(adv_name);
	LOG_INF("BLE initialized as %s", adv_name);
	return 0;
}

int scale_ble_start_adv(void)
{
	const struct bt_data sd[] = {
		BT_DATA(BT_DATA_NAME_COMPLETE, adv_name, strlen(adv_name)),
	};
	k_spinlock_key_t key = k_spin_lock(&ble_lock);
	adv_desired = true;
	k_spin_unlock(&ble_lock, key);
	return bt_le_adv_start(BT_LE_ADV_CONN, adv_data, ARRAY_SIZE(adv_data), sd, ARRAY_SIZE(sd));
}

int scale_ble_stop_adv(void)
{
	k_spinlock_key_t key = k_spin_lock(&ble_lock);
	adv_desired = false;
	k_spin_unlock(&ble_lock, key);
	return bt_le_adv_stop();
}

bool scale_ble_is_connected(void)
{
	k_spinlock_key_t key = k_spin_lock(&ble_lock);
	bool connected = (active_conn != NULL);
	k_spin_unlock(&ble_lock, key);
	return connected;
}

bool scale_ble_meas_subscribed(void)
{
	k_spinlock_key_t key = k_spin_lock(&ble_lock);
	bool sub = (active_conn != NULL && meas_notify_en);
	k_spin_unlock(&ble_lock, key);
	return sub;
}

bool scale_ble_history_subscribed(void)
{
	k_spinlock_key_t key = k_spin_lock(&ble_lock);
	bool sub = (active_conn != NULL && hist_notify_en);
	k_spin_unlock(&ble_lock, key);
	return sub;
}

void scale_ble_set_device_info(uint8_t capabilities, uint8_t battery_pct, uint8_t history_count,
			       bool calibrated)
{
	k_spinlock_key_t key = k_spin_lock(&ble_lock);
	dev_info_pkt.capabilities = capabilities;
	dev_info_pkt.battery_pct = battery_pct;
	dev_info_pkt.history_count = history_count;
	dev_info_pkt.calibrated = calibrated ? 1U : 0U;
	k_spin_unlock(&ble_lock, key);
}

int scale_ble_notify_measurement(uint8_t flags, uint8_t seq, uint16_t weight_10g,
				 uint16_t r50_deci_ohm, uint16_t r500_deci_ohm,
				 uint32_t timestamp_s, const struct ma_scale_segmental *seg)
{
	struct bt_conn *conn = NULL;
	k_spinlock_key_t key = k_spin_lock(&ble_lock);

	if (active_conn != NULL && meas_notify_en) {
		conn = bt_conn_ref(active_conn);
	}
	k_spin_unlock(&ble_lock, key);
	if (conn == NULL) {
		return -ENOTCONN;
	}

	uint8_t raw[MA_SCALE_MEAS_SEGMENTAL_LEN];
	uint16_t payload_len = MA_SCALE_MEAS_CORE_LEN;

	raw[0] = (seg != NULL) ? (uint8_t)(flags | MA_SCALE_FLAG_HAS_SEGMENTAL) : flags;
	raw[1] = seq;
	sys_put_le16(weight_10g, &raw[2]);
	sys_put_le16(r50_deci_ohm, &raw[4]);
	sys_put_le16(r500_deci_ohm, &raw[6]);
	sys_put_le32(timestamp_s, &raw[8]);

	if (seg != NULL) {
		sys_put_le16(seg->rh_20_deci_ohm, &raw[12]);
		sys_put_le16(seg->lh_20_deci_ohm, &raw[14]);
		sys_put_le16(seg->t_20_deci_ohm, &raw[16]);
		sys_put_le16(seg->rf_20_deci_ohm, &raw[18]);
		sys_put_le16(seg->lf_20_deci_ohm, &raw[20]);
		sys_put_le16(seg->rh_100_deci_ohm, &raw[22]);
		sys_put_le16(seg->lh_100_deci_ohm, &raw[24]);
		sys_put_le16(seg->t_100_deci_ohm, &raw[26]);
		sys_put_le16(seg->rf_100_deci_ohm, &raw[28]);
		sys_put_le16(seg->lf_100_deci_ohm, &raw[30]);
		payload_len = MA_SCALE_MEAS_SEGMENTAL_LEN;
	}

	int err = bt_gatt_notify(conn, &ma_scale_svc.attrs[2], raw, payload_len);
	bt_conn_unref(conn);
	return err;
}

int scale_ble_notify_history(uint8_t index, uint8_t total, uint16_t record_id,
			     uint32_t timestamp_s, uint16_t weight_10g, uint16_t r50_deci_ohm,
			     uint16_t r500_deci_ohm, uint8_t flags)
{
	struct bt_conn *conn = NULL;
	k_spinlock_key_t key = k_spin_lock(&ble_lock);

	if (active_conn != NULL && hist_notify_en) {
		conn = bt_conn_ref(active_conn);
	}
	k_spin_unlock(&ble_lock, key);
	if (conn == NULL) {
		return -ENOTCONN;
	}

	uint8_t raw[MA_SCALE_HISTORY_LEN];

	raw[0] = index;
	raw[1] = total;
	sys_put_le16(record_id, &raw[2]);
	sys_put_le32(timestamp_s, &raw[4]);
	sys_put_le16(weight_10g, &raw[8]);
	sys_put_le16(r50_deci_ohm, &raw[10]);
	sys_put_le16(r500_deci_ohm, &raw[12]);
	raw[14] = flags;
	raw[15] = 0U;

	int err = bt_gatt_notify(conn, &ma_scale_svc.attrs[5], raw, sizeof(raw));
	bt_conn_unref(conn);
	return err;
}
