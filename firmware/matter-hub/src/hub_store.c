#include "hub_store.h"

#include <string.h>
#include <stdio.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>
#include <zephyr/settings/settings.h>
#include <zephyr/drivers/hwinfo.h>

LOG_MODULE_REGISTER(hub_store, LOG_LEVEL_INF);

static K_MUTEX_DEFINE(store_lock);

static struct hub_identity g_identity;
static struct hub_wifi_creds g_wifi;
static struct hub_room g_rooms[CONFIG_MA_HUB_MAX_ROOMS];
static struct hub_device g_devices[CONFIG_MA_HUB_MAX_DEVICES];
static struct hub_attr g_attrs[HUB_MAX_ATTRS];

static int hub_settings_set(const char *name, size_t len, settings_read_cb read_cb, void *cb_arg)
{
	if (strcmp(name, "wifi") == 0 && len == sizeof(g_wifi)) {
		return read_cb(cb_arg, &g_wifi, sizeof(g_wifi)) >= 0 ? 0 : -EIO;
	}
	if (strcmp(name, "identity") == 0 && len == sizeof(g_identity)) {
		return read_cb(cb_arg, &g_identity, sizeof(g_identity)) >= 0 ? 0 : -EIO;
	}
	if (strcmp(name, "rooms") == 0 && len == sizeof(g_rooms)) {
		return read_cb(cb_arg, g_rooms, sizeof(g_rooms)) >= 0 ? 0 : -EIO;
	}
	if (strcmp(name, "devices") == 0 && len == sizeof(g_devices)) {
		return read_cb(cb_arg, g_devices, sizeof(g_devices)) >= 0 ? 0 : -EIO;
	}
	if (strcmp(name, "attrs") == 0 && len == sizeof(g_attrs)) {
		return read_cb(cb_arg, g_attrs, sizeof(g_attrs)) >= 0 ? 0 : -EIO;
	}
	return -ENOENT;
}

SETTINGS_STATIC_HANDLER_DEFINE(ma_hub, "ma_hub", NULL, hub_settings_set, NULL, NULL);

static void sanitize_loaded_store(void)
{
	g_identity.hub_id[sizeof(g_identity.hub_id) - 1] = '\0';
	g_identity.hub_name[sizeof(g_identity.hub_name) - 1] = '\0';
	g_wifi.ssid[sizeof(g_wifi.ssid) - 1] = '\0';
	g_wifi.psk[sizeof(g_wifi.psk) - 1] = '\0';

	for (size_t i = 0; i < ARRAY_SIZE(g_rooms); i++) {
		g_rooms[i].id[sizeof(g_rooms[i].id) - 1] = '\0';
		g_rooms[i].name[sizeof(g_rooms[i].name) - 1] = '\0';
	}
	for (size_t i = 0; i < ARRAY_SIZE(g_devices); i++) {
		g_devices[i].name[sizeof(g_devices[i].name) - 1] = '\0';
		g_devices[i].room_id[sizeof(g_devices[i].room_id) - 1] = '\0';
		g_devices[i].commissioning_state[sizeof(g_devices[i].commissioning_state) - 1] = '\0';
		if (g_devices[i].cluster_count > HUB_MAX_CLUSTERS_PER_EP) {
			g_devices[i].cluster_count = HUB_MAX_CLUSTERS_PER_EP;
		}
	}
	for (size_t i = 0; i < ARRAY_SIZE(g_attrs); i++) {
		g_attrs[i].value[sizeof(g_attrs[i].value) - 1] = '\0';
	}
}

void hub_store_lock(void)
{
	k_mutex_lock(&store_lock, K_FOREVER);
}

void hub_store_unlock(void)
{
	k_mutex_unlock(&store_lock);
}

static void derive_default_identity(void)
{
	uint8_t dev_id[8] = {0};
	ssize_t n = hwinfo_get_device_id(dev_id, sizeof(dev_id));

	if (n >= 4) {
		snprintf(g_identity.hub_id, sizeof(g_identity.hub_id),
			 "hub-%02x%02x%02x%02x", dev_id[0], dev_id[1], dev_id[2], dev_id[3]);
	} else {
		snprintf(g_identity.hub_id, sizeof(g_identity.hub_id), "hub-rw612");
	}
	strncpy(g_identity.hub_name, CONFIG_MA_HUB_DEFAULT_NAME, sizeof(g_identity.hub_name) - 1);
	g_identity.hub_name[sizeof(g_identity.hub_name) - 1] = '\0';
}

int hub_store_init(void)
{
	int rc = settings_subsys_init();
	if (rc != 0) {
		LOG_ERR("settings_subsys_init failed: %d", rc);
		return rc;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	memset(&g_identity, 0, sizeof(g_identity));
	memset(&g_wifi, 0, sizeof(g_wifi));
	memset(g_rooms, 0, sizeof(g_rooms));
	memset(g_devices, 0, sizeof(g_devices));
	memset(g_attrs, 0, sizeof(g_attrs));

	settings_load_subtree("ma_hub");
	sanitize_loaded_store();
	if (g_identity.hub_id[0] == '\0') {
		derive_default_identity();
		settings_save_one("ma_hub/identity", &g_identity, sizeof(g_identity));
	}
	LOG_INF("hub identity=%s name=%s wifi_configured=%d",
		g_identity.hub_id, g_identity.hub_name, g_wifi.valid ? 1 : 0);
	k_mutex_unlock(&store_lock);
	return 0;
}

int hub_store_factory_reset(void)
{
	k_mutex_lock(&store_lock, K_FOREVER);
	memset(&g_wifi, 0, sizeof(g_wifi));
	memset(g_rooms, 0, sizeof(g_rooms));
	memset(g_devices, 0, sizeof(g_devices));
	memset(g_attrs, 0, sizeof(g_attrs));
	derive_default_identity();
	settings_delete("ma_hub/wifi");
	settings_delete("ma_hub/rooms");
	settings_delete("ma_hub/devices");
	settings_delete("ma_hub/attrs");
	settings_save_one("ma_hub/identity", &g_identity, sizeof(g_identity));
	k_mutex_unlock(&store_lock);
	LOG_WRN("factory reset complete");
	return 0;
}

void hub_store_get_identity(struct hub_identity *out)
{
	if (!out) {
		return;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	*out = g_identity;
	k_mutex_unlock(&store_lock);
}

int hub_store_set_name(const char *name)
{
	if (!name || name[0] == '\0') {
		return -EINVAL;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	strncpy(g_identity.hub_name, name, sizeof(g_identity.hub_name) - 1);
	g_identity.hub_name[sizeof(g_identity.hub_name) - 1] = '\0';
	int rc = settings_save_one("ma_hub/identity", &g_identity, sizeof(g_identity));
	k_mutex_unlock(&store_lock);
	return rc;
}

void hub_store_get_wifi(struct hub_wifi_creds *out)
{
	if (!out) {
		return;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	*out = g_wifi;
	k_mutex_unlock(&store_lock);
}

int hub_store_set_wifi(const char *ssid, const char *psk)
{
	if (!ssid || ssid[0] == '\0') {
		return -EINVAL;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	memset(&g_wifi, 0, sizeof(g_wifi));
	g_wifi.valid = true;
	strncpy(g_wifi.ssid, ssid, sizeof(g_wifi.ssid) - 1);
	g_wifi.ssid[sizeof(g_wifi.ssid) - 1] = '\0';
	if (psk) {
		strncpy(g_wifi.psk, psk, sizeof(g_wifi.psk) - 1);
		g_wifi.psk[sizeof(g_wifi.psk) - 1] = '\0';
	}
	int rc = settings_save_one("ma_hub/wifi", &g_wifi, sizeof(g_wifi));
	k_mutex_unlock(&store_lock);
	return rc;
}

int hub_store_upsert_room(const char *id, const char *name)
{
	if (!id || id[0] == '\0' || !name || name[0] == '\0') {
		return -EINVAL;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	struct hub_room *slot = NULL;
	for (size_t i = 0; i < ARRAY_SIZE(g_rooms); i++) {
		if (g_rooms[i].used && strcmp(g_rooms[i].id, id) == 0) {
			slot = &g_rooms[i];
			break;
		}
		if (!g_rooms[i].used && !slot) {
			slot = &g_rooms[i];
		}
	}
	if (!slot) {
		k_mutex_unlock(&store_lock);
		return -ENOSPC;
	}
	slot->used = true;
	strncpy(slot->id, id, sizeof(slot->id) - 1);
	slot->id[sizeof(slot->id) - 1] = '\0';
	strncpy(slot->name, name, sizeof(slot->name) - 1);
	slot->name[sizeof(slot->name) - 1] = '\0';
	int rc = settings_save_one("ma_hub/rooms", g_rooms, sizeof(g_rooms));
	k_mutex_unlock(&store_lock);
	return rc;
}

int hub_store_delete_room(const char *id)
{
	if (!id) {
		return -EINVAL;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	for (size_t i = 0; i < ARRAY_SIZE(g_rooms); i++) {
		if (g_rooms[i].used && strcmp(g_rooms[i].id, id) == 0) {
			memset(&g_rooms[i], 0, sizeof(g_rooms[i]));
		}
	}
	for (size_t i = 0; i < ARRAY_SIZE(g_devices); i++) {
		if (g_devices[i].used && strcmp(g_devices[i].room_id, id) == 0) {
			g_devices[i].room_id[0] = '\0';
		}
	}
	settings_save_one("ma_hub/rooms", g_rooms, sizeof(g_rooms));
	int rc = settings_save_one("ma_hub/devices", g_devices, sizeof(g_devices));
	k_mutex_unlock(&store_lock);
	return rc;
}

const struct hub_room *hub_store_rooms(size_t *count)
{
	if (count) {
		*count = ARRAY_SIZE(g_rooms);
	}
	return g_rooms;
}

int hub_store_upsert_device(const struct hub_device *dev)
{
	if (!dev) {
		return -EINVAL;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	struct hub_device *slot = NULL;
	for (size_t i = 0; i < ARRAY_SIZE(g_devices); i++) {
		if (g_devices[i].used && g_devices[i].node_id == dev->node_id) {
			slot = &g_devices[i];
			break;
		}
		if (!g_devices[i].used && !slot) {
			slot = &g_devices[i];
		}
	}
	if (!slot) {
		k_mutex_unlock(&store_lock);
		return -ENOSPC;
	}
	*slot = *dev;
	slot->used = true;
	slot->name[sizeof(slot->name) - 1] = '\0';
	slot->room_id[sizeof(slot->room_id) - 1] = '\0';
	slot->commissioning_state[sizeof(slot->commissioning_state) - 1] = '\0';
	if (slot->cluster_count > HUB_MAX_CLUSTERS_PER_EP) {
		slot->cluster_count = HUB_MAX_CLUSTERS_PER_EP;
	}
	int rc = settings_save_one("ma_hub/devices", g_devices, sizeof(g_devices));
	k_mutex_unlock(&store_lock);
	return rc;
}

int hub_store_rename_device(int64_t node_id, const char *name)
{
	if (!name || name[0] == '\0') {
		return -EINVAL;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	for (size_t i = 0; i < ARRAY_SIZE(g_devices); i++) {
		if (g_devices[i].used && g_devices[i].node_id == node_id) {
			strncpy(g_devices[i].name, name, sizeof(g_devices[i].name) - 1);
			g_devices[i].name[sizeof(g_devices[i].name) - 1] = '\0';
			int rc = settings_save_one("ma_hub/devices", g_devices, sizeof(g_devices));
			k_mutex_unlock(&store_lock);
			return rc;
		}
	}
	k_mutex_unlock(&store_lock);
	return -ENOENT;
}

int hub_store_assign_room(int64_t node_id, const char *room_id)
{
	k_mutex_lock(&store_lock, K_FOREVER);
	for (size_t i = 0; i < ARRAY_SIZE(g_devices); i++) {
		if (g_devices[i].used && g_devices[i].node_id == node_id) {
			if (room_id && room_id[0] != '\0') {
				strncpy(g_devices[i].room_id, room_id, sizeof(g_devices[i].room_id) - 1);
				g_devices[i].room_id[sizeof(g_devices[i].room_id) - 1] = '\0';
			} else {
				g_devices[i].room_id[0] = '\0';
			}
			int rc = settings_save_one("ma_hub/devices", g_devices, sizeof(g_devices));
			k_mutex_unlock(&store_lock);
			return rc;
		}
	}
	k_mutex_unlock(&store_lock);
	return -ENOENT;
}

int hub_store_remove_device(int64_t node_id)
{
	k_mutex_lock(&store_lock, K_FOREVER);
	bool found = false;
	for (size_t i = 0; i < ARRAY_SIZE(g_devices); i++) {
		if (g_devices[i].used && g_devices[i].node_id == node_id) {
			memset(&g_devices[i], 0, sizeof(g_devices[i]));
			found = true;
		}
	}
	for (size_t i = 0; i < ARRAY_SIZE(g_attrs); i++) {
		if (g_attrs[i].used && g_attrs[i].node_id == node_id) {
			memset(&g_attrs[i], 0, sizeof(g_attrs[i]));
		}
	}
	int rc = 0;
	if (found) {
		settings_save_one("ma_hub/attrs", g_attrs, sizeof(g_attrs));
		rc = settings_save_one("ma_hub/devices", g_devices, sizeof(g_devices));
	} else {
		rc = -ENOENT;
	}
	k_mutex_unlock(&store_lock);
	return rc;
}

bool hub_store_has_device(int64_t node_id)
{
	bool found = false;
	k_mutex_lock(&store_lock, K_FOREVER);
	for (size_t i = 0; i < ARRAY_SIZE(g_devices); i++) {
		if (g_devices[i].used && g_devices[i].node_id == node_id) {
			found = true;
			break;
		}
	}
	k_mutex_unlock(&store_lock);
	return found;
}

struct hub_device *hub_store_find_device(int64_t node_id)
{
	for (size_t i = 0; i < ARRAY_SIZE(g_devices); i++) {
		if (g_devices[i].used && g_devices[i].node_id == node_id) {
			return &g_devices[i];
		}
	}
	return NULL;
}

const struct hub_device *hub_store_devices(size_t *count)
{
	if (count) {
		*count = ARRAY_SIZE(g_devices);
	}
	return g_devices;
}

int hub_store_set_attr(int64_t node_id, uint16_t ep, uint32_t cluster,
		       uint32_t attr_id, const char *value)
{
	if (!value) {
		return -EINVAL;
	}
	k_mutex_lock(&store_lock, K_FOREVER);
	struct hub_attr *slot = NULL;
	for (size_t i = 0; i < ARRAY_SIZE(g_attrs); i++) {
		if (g_attrs[i].used &&
		    g_attrs[i].node_id == node_id &&
		    g_attrs[i].endpoint_id == ep &&
		    g_attrs[i].cluster_id == cluster &&
		    g_attrs[i].attribute_id == attr_id) {
			slot = &g_attrs[i];
			break;
		}
		if (!g_attrs[i].used && !slot) {
			slot = &g_attrs[i];
		}
	}
	if (!slot) {
		k_mutex_unlock(&store_lock);
		return -ENOSPC;
	}
	slot->used = true;
	slot->node_id = node_id;
	slot->endpoint_id = ep;
	slot->cluster_id = cluster;
	slot->attribute_id = attr_id;
	strncpy(slot->value, value, sizeof(slot->value) - 1);
	slot->value[sizeof(slot->value) - 1] = '\0';
	int rc = settings_save_one("ma_hub/attrs", g_attrs, sizeof(g_attrs));
	k_mutex_unlock(&store_lock);
	return rc;
}

const struct hub_attr *hub_store_attrs(size_t *count)
{
	if (count) {
		*count = ARRAY_SIZE(g_attrs);
	}
	return g_attrs;
}
