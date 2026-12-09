#include "hub_server.h"
#include "hub_matter.h"
#include "hub_protocol.h"
#include "hub_store.h"

#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <zephyr/data/json.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>
#include <zephyr/net/dns_sd.h>
#include <zephyr/net/socket.h>

LOG_MODULE_REGISTER(hub_server, LOG_LEVEL_INF);

static K_MUTEX_DEFINE(clients_lock);
static int g_clients[CONFIG_MA_HUB_MAX_CLIENTS];

static char g_tx_buf[16384];
static char g_rx_buf[4096];

/* mDNS DNS-SD advertisement for _ma-home._tcp */
static uint16_t g_mdns_port;
static char g_mdns_instance[80];
static char g_mdns_txt[160];

static void register_mdns_service(void)
{
	struct hub_identity id;
	hub_store_get_identity(&id);

	g_mdns_port = htons(CONFIG_MA_HUB_TCP_PORT);
	snprintf(g_mdns_instance, sizeof(g_mdns_instance), "%s (%s)",
		 id.hub_name, MA_HOME_INSTANCE_TAG);

	/* Length-prefixed DNS TXT records: fn=..., pv=2, id=..., ht=hw */
	char *p = g_mdns_txt;
	char *end = g_mdns_txt + sizeof(g_mdns_txt) - 2;
	const char *entries[4];
	char kv0[64], kv1[16], kv2[48], kv3[16];

	snprintf(kv0, sizeof(kv0), "%s=%s", MA_HOME_TXT_NAME, id.hub_name);
	snprintf(kv1, sizeof(kv1), "%s=%d", MA_HOME_TXT_VERSION, MA_HOME_PROTOCOL_VERSION);
	snprintf(kv2, sizeof(kv2), "%s=%s", MA_HOME_TXT_HUB_ID, id.hub_id);
	snprintf(kv3, sizeof(kv3), "%s=%s", MA_HOME_TXT_HUB_TYPE, MA_HOME_HUB_TYPE_HW);
	entries[0] = kv0;
	entries[1] = kv1;
	entries[2] = kv2;
	entries[3] = kv3;

	for (int i = 0; i < 4; i++) {
		size_t n = strlen(entries[i]);
		if (p + 1 + n >= end) {
			break;
		}
		*p++ = (char)n;
		memcpy(p, entries[i], n);
		p += n;
	}
	*p = '\0';
	LOG_INF("mDNS record prepared: %s on %s port %d",
		g_mdns_instance, MA_HOME_SERVICE_TYPE, CONFIG_MA_HUB_TCP_PORT);
}

DNS_SD_REGISTER_SERVICE(ma_home_mdns, g_mdns_instance, "_ma-home", "_tcp",
			"local", g_mdns_txt, &g_mdns_port);

static int send_all(int fd, const void *buf, size_t len)
{
	const uint8_t *p = buf;
	while (len > 0) {
		ssize_t n = send(fd, p, len, 0);
		if (n <= 0) {
			return -EIO;
		}
		p += n;
		len -= (size_t)n;
	}
	return 0;
}

static int recv_all(int fd, void *buf, size_t len)
{
	uint8_t *p = buf;
	while (len > 0) {
		ssize_t n = recv(fd, p, len, 0);
		if (n <= 0) {
			return -EIO;
		}
		p += n;
		len -= (size_t)n;
	}
	return 0;
}

static int send_frame(int fd, const char *json_str)
{
	uint32_t len = (uint32_t)strlen(json_str);
	uint8_t hdr[4] = {
		(uint8_t)((len >> 24) & 0xFF),
		(uint8_t)((len >> 16) & 0xFF),
		(uint8_t)((len >> 8) & 0xFF),
		(uint8_t)(len & 0xFF),
	};
	if (send_all(fd, hdr, sizeof(hdr)) != 0) {
		return -EIO;
	}
	return send_all(fd, json_str, len);
}

static size_t build_snapshot_json(char *buf, size_t sz)
{
	struct hub_identity id;
	struct hub_wifi_creds wifi;
	struct hub_thread_info thread;
	size_t room_cap = 0, dev_cap = 0, attr_cap = 0;

	hub_store_get_identity(&id);
	hub_store_get_wifi(&wifi);
	hub_matter_get_thread_info(&thread);
	const struct hub_room *rooms = hub_store_rooms(&room_cap);
	const struct hub_device *devs = hub_store_devices(&dev_cap);
	const struct hub_attr *attrs = hub_store_attrs(&attr_cap);

	size_t off = 0;
	off += snprintf(buf + off, sz - off,
			"{\"type\":\"snapshot\",\"snapshot\":{\"hubId\":\"%s\",\"hubName\":\"%s\",\"rooms\":[",
			id.hub_id, id.hub_name);

	bool first = true;
	for (size_t i = 0; i < room_cap && off + 128 < sz; i++) {
		if (!rooms[i].used) {
			continue;
		}
		off += snprintf(buf + off, sz - off, "%s{\"id\":\"%s\",\"name\":\"%s\"}",
				first ? "" : ",", rooms[i].id, rooms[i].name);
		first = false;
	}

	off += snprintf(buf + off, sz - off, "],\"devices\":[");
	first = true;
	for (size_t i = 0; i < dev_cap && off + 256 < sz; i++) {
		if (!devs[i].used) {
			continue;
		}
		off += snprintf(buf + off, sz - off,
				"%s{\"nodeId\":%lld,\"name\":\"%s\",",
				first ? "" : ",", (long long)devs[i].node_id, devs[i].name);
		if (devs[i].room_id[0] != '\0') {
			off += snprintf(buf + off, sz - off, "\"roomId\":\"%s\",", devs[i].room_id);
		}
		off += snprintf(buf + off, sz - off, "\"endpoints\":[{\"endpointId\":%u,\"clusterIds\":[",
				devs[i].endpoint_id);
		for (uint8_t c = 0; c < devs[i].cluster_count; c++) {
			off += snprintf(buf + off, sz - off, "%s%u", c ? "," : "", devs[i].cluster_ids[c]);
		}
		off += snprintf(buf + off, sz - off,
				"]}],\"reachable\":%s,\"backend\":\"MATTER_NODE\",\"commissioningState\":\"%s\","
				"\"vendorId\":%u,\"productId\":%u,\"deviceType\":%u}",
				devs[i].reachable ? "true" : "false",
				devs[i].commissioning_state[0] ? devs[i].commissioning_state : "OPERATIONAL",
				devs[i].vendor_id, devs[i].product_id, devs[i].device_type);
		first = false;
	}

	off += snprintf(buf + off, sz - off, "],\"attributes\":[");
	first = true;
	for (size_t i = 0; i < attr_cap && off + 128 < sz; i++) {
		if (!attrs[i].used) {
			continue;
		}
		off += snprintf(buf + off, sz - off,
				"%s{\"nodeId\":%lld,\"endpointId\":%u,\"clusterId\":%u,"
				"\"attributeId\":%u,\"value\":\"%s\"}",
				first ? "" : ",", (long long)attrs[i].node_id, attrs[i].endpoint_id,
				attrs[i].cluster_id, attrs[i].attribute_id, attrs[i].value);
		first = false;
	}

	off += snprintf(buf + off, sz - off,
			"],\"hubInfo\":{\"firmwareVersion\":\"%s\",\"wifiSsid\":\"%s\","
			"\"threadActive\":%s,\"threadChannel\":%u,\"threadNetworkName\":\"%s\"}}}",
			CONFIG_MA_HUB_FIRMWARE_VERSION, wifi.valid ? wifi.ssid : "",
			thread.active ? "true" : "false", thread.channel, thread.network_name);
	return off;
}

void hub_server_broadcast_attr(int64_t node_id, uint16_t ep, uint32_t cluster,
			       uint32_t attr_id, const char *value)
{
	char frame[256];
	snprintf(frame, sizeof(frame),
		 "{\"type\":\"state_changed\",\"attribute\":{\"nodeId\":%lld,\"endpointId\":%u,"
		 "\"clusterId\":%u,\"attributeId\":%u,\"value\":\"%s\"}}",
		 (long long)node_id, ep, cluster, attr_id, value);

	k_mutex_lock(&clients_lock, K_FOREVER);
	for (int i = 0; i < CONFIG_MA_HUB_MAX_CLIENTS; i++) {
		if (g_clients[i] >= 0) {
			send_frame(g_clients[i], frame);
		}
	}
	k_mutex_unlock(&clients_lock);
}

void hub_server_broadcast_snapshot(void)
{
	k_mutex_lock(&clients_lock, K_FOREVER);
	build_snapshot_json(g_tx_buf, sizeof(g_tx_buf));
	for (int i = 0; i < CONFIG_MA_HUB_MAX_CLIENTS; i++) {
		if (g_clients[i] >= 0) {
			send_frame(g_clients[i], g_tx_buf);
		}
	}
	k_mutex_unlock(&clients_lock);
}

/* Lightweight flat JSON field parser for incoming client HomeMessage frames. */
struct incoming_msg {
	const char *type;
	int64_t protocolVersion;
	int64_t requestId;
	int64_t nodeId;
	int64_t endpointId;
	int64_t clusterId;
	int64_t commandId;
	int64_t nonce;
	const char *setupCode;
	const char *payload;
	const char *wifiSsid;
	const char *wifiPsk;
	const char *name;
	const char *roomId;
	const char *hubName;
};

static const struct json_obj_descr incoming_descr[] = {
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, type, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, protocolVersion, JSON_TOK_INT64),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, requestId, JSON_TOK_INT64),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, nodeId, JSON_TOK_INT64),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, endpointId, JSON_TOK_INT64),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, clusterId, JSON_TOK_INT64),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, commandId, JSON_TOK_INT64),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, nonce, JSON_TOK_INT64),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, setupCode, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, payload, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, wifiSsid, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, wifiPsk, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, name, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, roomId, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct incoming_msg, hubName, JSON_TOK_STRING),
};

static void handle_message(int fd, char *json_body, size_t len)
{
	struct incoming_msg msg = {0};
	char reply[384];
	char detail[128] = {0};

	int mask = json_obj_parse(json_body, len, incoming_descr, ARRAY_SIZE(incoming_descr), &msg);
	if (mask < 0 || !msg.type) {
		return;
	}

	if (strcmp(msg.type, "hello") == 0) {
		if (msg.protocolVersion != MA_HOME_PROTOCOL_VERSION) {
			snprintf(reply, sizeof(reply),
				 "{\"type\":\"refused\",\"reason\":\"Protocol version mismatch.\"}");
			send_frame(fd, reply);
			return;
		}
		struct hub_identity id;
		hub_store_get_identity(&id);
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"hello_ack\",\"protocolVersion\":%d,\"hubId\":\"%s\",\"hubName\":\"%s\","
			 "\"capabilities\":[\"onoff\",\"level\",\"color\",\"sensors\",\"door_lock\","
			 "\"ble_commission\",\"wifi_commission\",\"thread_br\",\"registry_edit\",\"subscriptions\"]}",
			 MA_HOME_PROTOCOL_VERSION, id.hub_id, id.hub_name);
		send_frame(fd, reply);
		k_mutex_lock(&clients_lock, K_FOREVER);
		build_snapshot_json(g_tx_buf, sizeof(g_tx_buf));
		send_frame(fd, g_tx_buf);
		k_mutex_unlock(&clients_lock);
	} else if (strcmp(msg.type, "request_snapshot") == 0) {
		k_mutex_lock(&clients_lock, K_FOREVER);
		build_snapshot_json(g_tx_buf, sizeof(g_tx_buf));
		send_frame(fd, g_tx_buf);
		k_mutex_unlock(&clients_lock);
	} else if (strcmp(msg.type, "ping") == 0) {
		snprintf(reply, sizeof(reply), "{\"type\":\"pong\",\"nonce\":%lld}", (long long)msg.nonce);
		send_frame(fd, reply);
	} else if (strcmp(msg.type, "invoke_command") == 0) {
		int rc = hub_matter_invoke(msg.nodeId, (uint16_t)msg.endpointId,
					   (uint32_t)msg.clusterId, (uint32_t)msg.commandId,
					   "", "", detail, sizeof(detail));
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"command_result\",\"requestId\":%lld,\"success\":%s,\"detail\":\"%s\"}",
			 (long long)msg.requestId, rc == 0 ? "true" : "false", detail);
		send_frame(fd, reply);
	} else if (strcmp(msg.type, "commission_by_payload") == 0) {
		int64_t node_id = 0;
		int rc = hub_matter_commission_payload(msg.payload, msg.wifiSsid, msg.wifiPsk,
						       msg.name, msg.roomId,
						       &node_id, detail, sizeof(detail));
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"commission_result\",\"requestId\":%lld,\"success\":%s,"
			 "\"detail\":\"%s\",\"nodeId\":%lld}",
			 (long long)msg.requestId, rc == 0 ? "true" : "false", detail, (long long)node_id);
		send_frame(fd, reply);
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "commission_device") == 0) {
		int rc = hub_matter_commission_node(msg.nodeId, msg.setupCode, detail, sizeof(detail));
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"commission_result\",\"requestId\":%lld,\"success\":%s,"
			 "\"detail\":\"%s\",\"nodeId\":%lld}",
			 (long long)msg.requestId, rc == 0 ? "true" : "false", detail, (long long)msg.nodeId);
		send_frame(fd, reply);
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "rename_device") == 0) {
		int rc = hub_store_rename_device(msg.nodeId, msg.name);
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"command_result\",\"requestId\":%lld,\"success\":%s,\"detail\":\"%s\"}",
			 (long long)msg.requestId, rc == 0 ? "true" : "false",
			 rc == 0 ? "" : "Device not found.");
		send_frame(fd, reply);
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "assign_room") == 0) {
		int rc = hub_store_assign_room(msg.nodeId, msg.roomId);
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"command_result\",\"requestId\":%lld,\"success\":%s,\"detail\":\"\"}",
			 (long long)msg.requestId, rc == 0 ? "true" : "false");
		send_frame(fd, reply);
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "remove_device") == 0) {
		int rc = hub_matter_remove_node(msg.nodeId, detail, sizeof(detail));
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"command_result\",\"requestId\":%lld,\"success\":%s,\"detail\":\"%s\"}",
			 (long long)msg.requestId, rc == 0 ? "true" : "false", detail);
		send_frame(fd, reply);
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "open_commissioning_window") == 0) {
		char manual[32] = {0}, qr[64] = {0};
		int rc = hub_matter_open_window(msg.nodeId, manual, sizeof(manual),
						qr, sizeof(qr), detail, sizeof(detail));
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"commissioning_window_result\",\"requestId\":%lld,\"success\":%s,"
			 "\"manualCode\":\"%s\",\"qrCode\":\"%s\",\"detail\":\"%s\"}",
			 (long long)msg.requestId, rc == 0 ? "true" : "false", manual, qr, detail);
		send_frame(fd, reply);
	} else if (strcmp(msg.type, "rename_hub") == 0) {
		int rc = hub_store_set_name(msg.hubName);
		snprintf(reply, sizeof(reply),
			 "{\"type\":\"command_result\",\"requestId\":%lld,\"success\":%s,\"detail\":\"\"}",
			 (long long)msg.requestId, rc == 0 ? "true" : "false");
		send_frame(fd, reply);
		if (rc == 0) {
			register_mdns_service();
			hub_server_broadcast_snapshot();
		}
	}
}

static void server_thread_fn(void *a, void *b, void *c)
{
	ARG_UNUSED(a);
	ARG_UNUSED(b);
	ARG_UNUSED(c);

	int listen_fd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
	if (listen_fd < 0) {
		LOG_ERR("socket() failed: %d", errno);
		return;
	}
	int one = 1;
	setsockopt(listen_fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));

	struct sockaddr_in addr = {
		.sin_family = AF_INET,
		.sin_port = htons(CONFIG_MA_HUB_TCP_PORT),
		.sin_addr.s_addr = htonl(INADDR_ANY),
	};
	if (bind(listen_fd, (struct sockaddr *)&addr, sizeof(addr)) < 0 ||
	    listen(listen_fd, CONFIG_MA_HUB_MAX_CLIENTS) < 0) {
		LOG_ERR("bind/listen on %d failed: %d", CONFIG_MA_HUB_TCP_PORT, errno);
		close(listen_fd);
		return;
	}
	LOG_INF("MA Home TCP server listening on port %d", CONFIG_MA_HUB_TCP_PORT);

	while (true) {
		struct pollfd fds[1 + CONFIG_MA_HUB_MAX_CLIENTS];
		int nfds = 0;

		fds[nfds].fd = listen_fd;
		fds[nfds].events = POLLIN;
		nfds++;

		k_mutex_lock(&clients_lock, K_FOREVER);
		for (int i = 0; i < CONFIG_MA_HUB_MAX_CLIENTS; i++) {
			if (g_clients[i] >= 0) {
				fds[nfds].fd = g_clients[i];
				fds[nfds].events = POLLIN;
				nfds++;
			}
		}
		k_mutex_unlock(&clients_lock);

		int ready = poll(fds, nfds, 1000);
		if (ready <= 0) {
			continue;
		}
		if (fds[0].revents & POLLIN) {
			int client = accept(listen_fd, NULL, NULL);
			if (client >= 0) {
				bool stored = false;
				k_mutex_lock(&clients_lock, K_FOREVER);
				for (int i = 0; i < CONFIG_MA_HUB_MAX_CLIENTS; i++) {
					if (g_clients[i] < 0) {
						g_clients[i] = client;
						stored = true;
						break;
					}
				}
				k_mutex_unlock(&clients_lock);
				if (!stored) {
					close(client);
				} else {
					LOG_INF("client connected (fd=%d)", client);
				}
			}
		}
		for (int idx = 1; idx < nfds; idx++) {
			if (!(fds[idx].revents & (POLLIN | POLLERR | POLLHUP))) {
				continue;
			}
			int fd = fds[idx].fd;
			uint8_t hdr[4];
			if (recv_all(fd, hdr, sizeof(hdr)) != 0) {
				goto drop_client;
			}
			uint32_t flen = ((uint32_t)hdr[0] << 24) | ((uint32_t)hdr[1] << 16) |
					((uint32_t)hdr[2] << 8) | hdr[3];
			if (flen == 0 || flen >= sizeof(g_rx_buf) || flen > MA_HOME_MAX_FRAME_BYTES) {
				goto drop_client;
			}
			if (recv_all(fd, g_rx_buf, flen) != 0) {
				goto drop_client;
			}
			g_rx_buf[flen] = '\0';
			handle_message(fd, g_rx_buf, flen);
			continue;

drop_client:
			LOG_INF("client disconnected (fd=%d)", fd);
			k_mutex_lock(&clients_lock, K_FOREVER);
			for (int i = 0; i < CONFIG_MA_HUB_MAX_CLIENTS; i++) {
				if (g_clients[i] == fd) {
					g_clients[i] = -1;
				}
			}
			k_mutex_unlock(&clients_lock);
			close(fd);
		}
	}
}

K_THREAD_STACK_DEFINE(server_stack, 6144);
static struct k_thread server_thread;

int hub_server_start(void)
{
	for (int i = 0; i < CONFIG_MA_HUB_MAX_CLIENTS; i++) {
		g_clients[i] = -1;
	}
	register_mdns_service();
	k_thread_create(&server_thread, server_stack, K_THREAD_STACK_SIZEOF(server_stack),
			server_thread_fn, NULL, NULL, NULL, 5, 0, K_NO_WAIT);
	k_thread_name_set(&server_thread, "ma_home_srv");
	return 0;
}
