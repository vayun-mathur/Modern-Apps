#include "hub_ble.h"
#include "hub_protocol.h"
#include "hub_store.h"

#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <zephyr/bluetooth/bluetooth.h>
#include <zephyr/bluetooth/conn.h>
#include <zephyr/bluetooth/gatt.h>
#include <zephyr/bluetooth/uuid.h>
#include <zephyr/data/json.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>

LOG_MODULE_REGISTER(hub_ble, LOG_LEVEL_INF);

static const struct bt_uuid_128 g_svc_uuid = BT_UUID_INIT_128(MA_HUB_BLE_SVC_UUID_VAL);
static const struct bt_uuid_128 g_info_uuid = BT_UUID_INIT_128(MA_HUB_BLE_INFO_UUID_VAL);
static const struct bt_uuid_128 g_prov_uuid = BT_UUID_INIT_128(MA_HUB_BLE_PROV_UUID_VAL);
static const struct bt_uuid_128 g_stat_uuid = BT_UUID_INIT_128(MA_HUB_BLE_STAT_UUID_VAL);

static struct k_spinlock g_ble_lock;
static hub_ble_provision_cb_t g_prov_cb;
static bool g_notify_enabled;
static bool g_adv_active;
static struct k_work g_adv_restart_work;
static char g_status_json[256];
static char g_wifi_state[16] = MA_HUB_BLE_STATE_IDLE;

static void ble_json_appendf(char *buf, size_t sz, size_t *off, const char *fmt, ...)
{
	if (*off + 1 >= sz) {
		return;
	}
	va_list ap;
	va_start(ap, fmt);
	int n = vsnprintf(buf + *off, sz - *off, fmt, ap);
	va_end(ap);
	if (n > 0) {
		size_t avail = sz - 1 - *off;
		*off += ((size_t)n < avail) ? (size_t)n : avail;
	}
}

static void ble_json_append_escaped(char *buf, size_t sz, size_t *off, const char *s)
{
	if (!s || sz == 0) {
		return;
	}
	for (const unsigned char *p = (const unsigned char *)s; *p != '\0'; p++) {
		unsigned char c = *p;
		if (c == '"' || c == '\\') {
			if (*off + 2 >= sz) {
				break;
			}
			buf[(*off)++] = '\\';
			buf[(*off)++] = (char)c;
		} else if (c == '\b' || c == '\f' || c == '\n' || c == '\r' || c == '\t') {
			if (*off + 2 >= sz) {
				break;
			}
			buf[(*off)++] = '\\';
			buf[(*off)++] = (c == '\b') ? 'b' : (c == '\f') ? 'f'
					: (c == '\n') ? 'n' : (c == '\r') ? 'r' : 't';
		} else if (c < 0x20u) {
			if (*off + 6 >= sz) {
				break;
			}
			ble_json_appendf(buf, sz, off, "\\u%04x", (unsigned int)c);
		} else {
			if (*off + 1 >= sz) {
				break;
			}
			buf[(*off)++] = (char)c;
		}
	}
	buf[*off] = '\0';
}

struct ble_prov_msg {
	const char *ssid;
	const char *psk;
	const char *hubName;
};

static const struct json_obj_descr ble_prov_descr[] = {
	JSON_OBJ_DESCR_PRIM(struct ble_prov_msg, ssid, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct ble_prov_msg, psk, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct ble_prov_msg, hubName, JSON_TOK_STRING),
};

static ssize_t read_info(struct bt_conn *conn, const struct bt_gatt_attr *attr,
			 void *buf, uint16_t len, uint16_t offset)
{
	struct hub_identity id;
	char wifi_state[sizeof(g_wifi_state)];
	char payload[256];
	size_t off = 0;

	hub_store_get_identity(&id);
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	memcpy(wifi_state, g_wifi_state, sizeof(wifi_state));
	k_spin_unlock(&g_ble_lock, key);
	wifi_state[sizeof(wifi_state) - 1] = '\0';

	payload[0] = '\0';
	ble_json_appendf(payload, sizeof(payload), &off, "{\"hubId\":\"");
	ble_json_append_escaped(payload, sizeof(payload), &off, id.hub_id);
	ble_json_appendf(payload, sizeof(payload), &off, "\",\"hubName\":\"");
	ble_json_append_escaped(payload, sizeof(payload), &off, id.hub_name);
	ble_json_appendf(payload, sizeof(payload), &off, "\",\"firmwareVersion\":\"");
	ble_json_append_escaped(payload, sizeof(payload), &off, CONFIG_MA_HUB_FIRMWARE_VERSION);
	ble_json_appendf(payload, sizeof(payload), &off, "\",\"wifiState\":\"");
	ble_json_append_escaped(payload, sizeof(payload), &off, wifi_state);
	ble_json_appendf(payload, sizeof(payload), &off, "\"}");

	return bt_gatt_attr_read(conn, attr, buf, len, offset, payload, off);
}

static ssize_t read_status(struct bt_conn *conn, const struct bt_gatt_attr *attr,
			   void *buf, uint16_t len, uint16_t offset)
{
	char snap[sizeof(g_status_json)];
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	memcpy(snap, g_status_json, sizeof(snap));
	k_spin_unlock(&g_ble_lock, key);
	snap[sizeof(snap) - 1] = '\0';
	return bt_gatt_attr_read(conn, attr, buf, len, offset, snap, strlen(snap));
}

static void status_ccc_changed(const struct bt_gatt_attr *attr, uint16_t value)
{
	ARG_UNUSED(attr);
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	g_notify_enabled = (value == BT_GATT_CCC_NOTIFY);
	k_spin_unlock(&g_ble_lock, key);
}

static ssize_t write_provision(struct bt_conn *conn, const struct bt_gatt_attr *attr,
			       const void *buf, uint16_t len, uint16_t offset, uint8_t flags)
{
	char raw[256];
	struct ble_prov_msg msg = {0};

	ARG_UNUSED(conn);
	ARG_UNUSED(attr);

	if (flags & BT_GATT_WRITE_FLAG_PREPARE) {
		return 0;
	}
	if (offset != 0) {
		return BT_GATT_ERR(BT_ATT_ERR_INVALID_OFFSET);
	}
	if (len == 0 || len >= sizeof(raw)) {
		return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
	}
	memcpy(raw, buf, len);
	raw[len] = '\0';

	int ret = json_obj_parse(raw, len, ble_prov_descr, ARRAY_SIZE(ble_prov_descr), &msg);
	if (ret < 0 || !msg.ssid || msg.ssid[0] == '\0') {
		LOG_WRN("rejected malformed BLE Wi-Fi provisioning payload (rc=%d)", ret);
		return BT_GATT_ERR(BT_ATT_ERR_VALUE_NOT_ALLOWED);
	}
	if (g_prov_cb) {
		g_prov_cb(msg.ssid, msg.psk ? msg.psk : "", msg.hubName ? msg.hubName : "");
	}
	return len;
}

BT_GATT_SERVICE_DEFINE(ma_hub_ble_svc,
	BT_GATT_PRIMARY_SERVICE(&g_svc_uuid),
	BT_GATT_CHARACTERISTIC(&g_info_uuid.uuid, BT_GATT_CHRC_READ,
			       BT_GATT_PERM_READ, read_info, NULL, NULL),
	BT_GATT_CHARACTERISTIC(&g_prov_uuid.uuid, BT_GATT_CHRC_WRITE,
			       BT_GATT_PERM_WRITE, NULL, write_provision, NULL),
	BT_GATT_CHARACTERISTIC(&g_stat_uuid.uuid, BT_GATT_CHRC_READ | BT_GATT_CHRC_NOTIFY,
			       BT_GATT_PERM_READ, read_status, NULL, NULL),
	BT_GATT_CCC(status_ccc_changed, BT_GATT_PERM_READ | BT_GATT_PERM_WRITE),
);

static void adv_restart_handler(struct k_work *work)
{
	ARG_UNUSED(work);
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	bool should_adv = g_adv_active;
	k_spin_unlock(&g_ble_lock, key);
	if (should_adv) {
		(void)hub_ble_start_provisioning_adv();
	}
}

static void ble_disconnected_cb(struct bt_conn *conn, uint8_t reason)
{
	ARG_UNUSED(conn);
	ARG_UNUSED(reason);
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	g_notify_enabled = false;
	bool should_adv = g_adv_active;
	k_spin_unlock(&g_ble_lock, key);
	if (should_adv) {
		k_work_submit(&g_adv_restart_work);
	}
}

BT_CONN_CB_DEFINE(ma_hub_ble_conn_cbs) = {
	.disconnected = ble_disconnected_cb,
};

int hub_ble_init(hub_ble_provision_cb_t on_provision)
{
	struct hub_identity id;
	char adv_name[32];

	g_prov_cb = on_provision;
	k_work_init(&g_adv_restart_work, adv_restart_handler);
	hub_store_get_identity(&id);
	{
		char init_status[sizeof(g_status_json)];
		size_t off = 0;

		init_status[0] = '\0';
		ble_json_appendf(init_status, sizeof(init_status), &off, "{\"state\":\"");
		ble_json_append_escaped(init_status, sizeof(init_status), &off,
					MA_HUB_BLE_STATE_IDLE);
		ble_json_appendf(init_status, sizeof(init_status), &off, "\",\"hubId\":\"");
		ble_json_append_escaped(init_status, sizeof(init_status), &off, id.hub_id);
		ble_json_appendf(init_status, sizeof(init_status), &off,
				 "\",\"ip\":\"\",\"port\":%d,\"detail\":\"\"}",
				 CONFIG_MA_HUB_TCP_PORT);

		k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
		memcpy(g_status_json, init_status, sizeof(g_status_json));
		k_spin_unlock(&g_ble_lock, key);
	}

	int rc = bt_enable(NULL);
	if (rc != 0) {
		LOG_ERR("bt_enable failed: %d", rc);
		return rc;
	}
	size_t id_len = strlen(id.hub_id);
	const char *suffix = id_len > 4 ? id.hub_id + id_len - 4 : id.hub_id;
	snprintf(adv_name, sizeof(adv_name), "%s%s", MA_HUB_BLE_NAME_PREFIX, suffix);
	bt_set_name(adv_name);
	LOG_INF("BLE initialized as %s", adv_name);
	return 0;
}

int hub_ble_start_provisioning_adv(void)
{
	static const uint8_t svc_bytes[16] = { MA_HUB_BLE_SVC_UUID_VAL };
	const char *name = bt_get_name();
	if (!name) {
		name = MA_HUB_BLE_NAME_PREFIX;
	}
	const struct bt_data ad[] = {
		BT_DATA_BYTES(BT_DATA_FLAGS, (BT_LE_AD_GENERAL | BT_LE_AD_NO_BREDR)),
		BT_DATA(BT_DATA_UUID128_ALL, svc_bytes, sizeof(svc_bytes)),
	};
	const struct bt_data sd[] = {
		BT_DATA(BT_DATA_NAME_COMPLETE, name, strlen(name)),
	};

	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	g_adv_active = true;
	k_spin_unlock(&g_ble_lock, key);

	int rc = bt_le_adv_start(BT_LE_ADV_CONN, ad, ARRAY_SIZE(ad), sd, ARRAY_SIZE(sd));
	if (rc != 0 && rc != -EALREADY) {
		LOG_ERR("bt_le_adv_start failed: %d", rc);
		return rc;
	}
	LOG_INF("advertising BLE Wi-Fi provisioning service");
	return 0;
}

int hub_ble_stop_provisioning_adv(void)
{
	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	g_adv_active = false;
	k_spin_unlock(&g_ble_lock, key);
	int rc = bt_le_adv_stop();
	return rc == -EALREADY ? 0 : rc;
}

void hub_ble_notify_status(const char *state, const char *ip, uint16_t port, const char *detail)
{
	struct hub_identity id;
	char next_state[sizeof(g_wifi_state)];
	char next_json[sizeof(g_status_json)];
	size_t off = 0;
	bool notify;

	hub_store_get_identity(&id);
	strncpy(next_state, state ? state : MA_HUB_BLE_STATE_IDLE, sizeof(next_state) - 1);
	next_state[sizeof(next_state) - 1] = '\0';

	next_json[0] = '\0';
	ble_json_appendf(next_json, sizeof(next_json), &off, "{\"state\":\"");
	ble_json_append_escaped(next_json, sizeof(next_json), &off, next_state);
	ble_json_appendf(next_json, sizeof(next_json), &off, "\",\"hubId\":\"");
	ble_json_append_escaped(next_json, sizeof(next_json), &off, id.hub_id);
	ble_json_appendf(next_json, sizeof(next_json), &off, "\",\"ip\":\"");
	ble_json_append_escaped(next_json, sizeof(next_json), &off, ip ? ip : "");
	ble_json_appendf(next_json, sizeof(next_json), &off, "\",\"port\":%u,\"detail\":\"",
			 (unsigned int)port);
	ble_json_append_escaped(next_json, sizeof(next_json), &off, detail ? detail : "");
	ble_json_appendf(next_json, sizeof(next_json), &off, "\"}");

	k_spinlock_key_t key = k_spin_lock(&g_ble_lock);
	memcpy(g_wifi_state, next_state, sizeof(g_wifi_state));
	memcpy(g_status_json, next_json, sizeof(g_status_json));
	notify = g_notify_enabled;
	k_spin_unlock(&g_ble_lock, key);

	if (notify) {
		(void)bt_gatt_notify(NULL, &ma_hub_ble_svc.attrs[6], next_json, off);
	}
}
