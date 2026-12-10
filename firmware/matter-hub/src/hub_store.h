#ifndef MA_HUB_STORE_H
#define MA_HUB_STORE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "hub_protocol.h"

#define HUB_MAX_CLUSTERS_PER_EP 8
#define HUB_MAX_ATTRS           192

struct hub_wifi_creds {
	bool valid;
	char ssid[MA_HUB_MAX_SSID_LEN + 1];
	char psk[MA_HUB_MAX_PSK_LEN + 1];
};

struct hub_identity {
	char hub_id[MA_HUB_MAX_ID_LEN + 1];
	char hub_name[MA_HUB_MAX_NAME_LEN + 1];
};

struct hub_room {
	bool used;
	char id[32];
	char name[MA_HUB_MAX_NAME_LEN + 1];
};

struct hub_device {
	bool used;
	int64_t node_id;
	char name[MA_HUB_MAX_NAME_LEN + 1];
	char room_id[32];
	bool reachable;
	uint16_t endpoint_id;
	uint8_t cluster_count;
	uint32_t cluster_ids[HUB_MAX_CLUSTERS_PER_EP];
	uint16_t vendor_id;
	uint16_t product_id;
	uint16_t device_type;
	char commissioning_state[20];
};

struct hub_attr {
	bool used;
	int64_t node_id;
	uint16_t endpoint_id;
	uint32_t cluster_id;
	uint32_t attribute_id;
	char value[32];
};

int hub_store_init(void);
int hub_store_factory_reset(void);
void hub_store_lock(void);
void hub_store_unlock(void);

void hub_store_get_identity(struct hub_identity *out);
int hub_store_set_name(const char *name);

void hub_store_get_wifi(struct hub_wifi_creds *out);
int hub_store_set_wifi(const char *ssid, const char *psk);

int hub_store_upsert_room(const char *id, const char *name);
int hub_store_delete_room(const char *id);
const struct hub_room *hub_store_rooms(size_t *count);

int hub_store_upsert_device(const struct hub_device *dev);
int hub_store_rename_device(int64_t node_id, const char *name);
int hub_store_assign_room(int64_t node_id, const char *room_id);
int hub_store_remove_device(int64_t node_id);
bool hub_store_has_device(int64_t node_id);
struct hub_device *hub_store_find_device(int64_t node_id);
const struct hub_device *hub_store_devices(size_t *count);

int hub_store_set_attr(int64_t node_id, uint16_t ep, uint32_t cluster,
		       uint32_t attr_id, const char *value);
const struct hub_attr *hub_store_attrs(size_t *count);

#endif /* MA_HUB_STORE_H */
