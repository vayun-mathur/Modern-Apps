#include "hub_ble.h"
#include "hub_protocol.h"
#include "hub_store.h"

#include <stdio.h>
#include <string.h>
#include <zephyr/bluetooth/bluetooth.h>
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

static hub_ble_provision_cb_t g_prov_cb;
static bool g_notify_enabled;
static char g_status_json[256];
static char g_wifi_state[16] = MA_HUB_BLE_STATE_IDLE;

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
	char payload[224];

	hub_store_get_identity(&id);
	int n = snprintf(payload, sizeof(payload),
			 "{\"hubId\":\"%s\",\"hubName\":\"%s\",\"firmwareVersion\":\"%s\",\"wifiState\":\"%s\"}",
			 id.hub_id, id.hub_name, CONFIG_MA_HUB_FIRMWARE_VERSION, g_wifi_state);
	if (n < 0) {
		return BT_GATT_ERR(BT_ATT_ERR_UNLIKELY);
	}
	return bt_gatt_attr_read(conn, attr, buf, len, offset, payload,
				 (size_t)n < sizeof(payload) ? (size_t)n : sizeof(payload) - 1);
}

static ssize_t read_status(struct bt_conn *conn, const struct bt_gatt_attr *attr,
			   void *buf, uint16_t len, uint16_t offset)
{
	return bt_gatt_attr_read(conn, attr, buf, len, offset, g_status_json, strlen(g_status_json));
}

static void status_ccc_changed(const struct bt_gatt_attr *attr, uint16_t value)
{
	g_notify_enabled = (value == BT_GATT_CCC_NOTIFY);
}

static ssize_t write_provision(struct bt_conn *conn, const struct bt_gatt_attr *attr,
			       const void *buf, uint16_t len, uint16_t offset, uint8_t flags)
{
	char raw[256];
	struct ble_prov_msg msg = {0};

	if (offset != 0 || len == 0 || len >= sizeof(raw)) {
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

int hub_ble_init(hub_ble_provision_cb_t on_provision)
{
	struct hub_identity id;
	char adv_name[32];

	g_prov_cb = on_provision;
	hub_store_get_identity(&id);
	snprintf(g_status_json, sizeof(g_status_json),
		 "{\"state\":\"%s\",\"hubId\":\"%s\",\"ip\":\"\",\"port\":%d,\"detail\":\"\"}",
		 MA_HUB_BLE_STATE_IDLE, id.hub_id, CONFIG_MA_HUB_TCP_PORT);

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
	const struct bt_data ad[] = {
		BT_DATA_BYTES(BT_DATA_FLAGS, (BT_LE_AD_GENERAL | BT_LE_AD_NO_BREDR)),
		BT_DATA(BT_DATA_UUID128_ALL, svc_bytes, sizeof(svc_bytes)),
	};
	const struct bt_data sd[] = {
		BT_DATA(BT_DATA_NAME_COMPLETE, bt_get_name(), strlen(bt_get_name())),
	};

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
	int rc = bt_le_adv_stop();
	return rc == -EALREADY ? 0 : rc;
}

void hub_ble_notify_status(const char *state, const char *ip, uint16_t port, const char *detail)
{
	struct hub_identity id;

	hub_store_get_identity(&id);
	strncpy(g_wifi_state, state ? state : MA_HUB_BLE_STATE_IDLE, sizeof(g_wifi_state) - 1);
	snprintf(g_status_json, sizeof(g_status_json),
		 "{\"state\":\"%s\",\"hubId\":\"%s\",\"ip\":\"%s\",\"port\":%u,\"detail\":\"%s\"}",
		 g_wifi_state, id.hub_id, ip ? ip : "", port, detail ? detail : "");

	if (g_notify_enabled) {
		bt_gatt_notify(NULL, &ma_hub_ble_svc.attrs[6], g_status_json, strlen(g_status_json));
	}
}
