#ifndef MA_HUB_MATTER_H
#define MA_HUB_MATTER_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

struct hub_thread_info {
	bool active;
	uint8_t channel;
	char network_name[24];
};

typedef void (*hub_attr_changed_cb_t)(int64_t node_id, uint16_t ep, uint32_t cluster,
				      uint32_t attr_id, const char *value);

int hub_matter_init(hub_attr_changed_cb_t on_attr_changed);
void hub_matter_get_thread_info(struct hub_thread_info *out);

int hub_matter_commission_payload(const char *payload, const char *wifi_ssid, const char *wifi_psk,
				  const char *name, const char *room_id,
				  int64_t *out_node_id, char *detail, size_t detail_sz);

int hub_matter_commission_node(int64_t node_id, const char *setup_code,
			       char *detail, size_t detail_sz);

int hub_matter_invoke(int64_t node_id, uint16_t ep, uint32_t cluster, uint32_t cmd,
		      const char *arg_key, const char *arg_val,
		      char *detail, size_t detail_sz);

int hub_matter_remove_node(int64_t node_id, char *detail, size_t detail_sz);

int hub_matter_open_window(int64_t node_id, char *manual_code, size_t manual_sz,
			   char *qr_code, size_t qr_sz, char *detail, size_t detail_sz);

#endif /* MA_HUB_MATTER_H */
