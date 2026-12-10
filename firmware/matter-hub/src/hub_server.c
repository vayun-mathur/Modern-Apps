#include "hub_server.h"
#include "hub_matter.h"
#include "hub_protocol.h"
#include "hub_store.h"

#include <errno.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/time.h>
#include <zephyr/data/json.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>
#include <zephyr/net/dns_sd.h>
#include <zephyr/net/socket.h>

LOG_MODULE_REGISTER(hub_server, LOG_LEVEL_INF);

#define CLIENT_IO_TIMEOUT_S 5

static K_MUTEX_DEFINE(clients_lock);
static int g_clients[CONFIG_MA_HUB_MAX_CLIENTS];

static char g_tx_buf[16384];
static char g_rx_buf[4096];

/* mDNS DNS-SD advertisement for _ma-home._tcp */
static uint16_t g_mdns_port;
static char g_mdns_instance[80];
static char g_mdns_txt[160];

static void json_appendf(char *buf, size_t sz, size_t *off, const char *fmt, ...)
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

static void json_append_escaped(char *buf, size_t sz, size_t *off, const char *s)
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
			json_appendf(buf, sz, off, "\\u%04x", (unsigned int)c);
		} else {
			if (*off + 1 >= sz) {
				break;
			}
			buf[(*off)++] = (char)c;
		}
	}
	buf[*off] = '\0';
}

static void register_mdns_service(void)
{
	struct hub_identity id;
	char txt_tmp[sizeof(g_mdns_txt)] = {0};
	hub_store_get_identity(&id);

	g_mdns_port = htons(CONFIG_MA_HUB_TCP_PORT);
	snprintf(g_mdns_instance, sizeof(g_mdns_instance), "%s (%s)",
		 id.hub_name, MA_HOME_INSTANCE_TAG);

	/* Length-prefixed DNS TXT records: fn=..., pv=2, id=..., ht=hw */
	char *p = txt_tmp;
	char *end = txt_tmp + sizeof(txt_tmp) - 1;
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
		if (n > 255 || (size_t)(end - p) <= 1 + n) {
			break;
		}
		*p++ = (char)(uint8_t)n;
		memcpy(p, entries[i], n);
		p += n;
	}
	*p = '\0';
	memcpy(g_mdns_txt, txt_tmp, sizeof(g_mdns_txt));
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
		if (n < 0) {
			if (errno == EINTR) {
				continue;
			}
			return -EIO;
		}
		if (n == 0) {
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
		if (n < 0) {
			if (errno == EINTR) {
				continue;
			}
			return -EIO;
		}
		if (n == 0) {
			return -EIO;
		}
		p += n;
		len -= (size_t)n;
	}
	return 0;
}

/* Caller MUST hold clients_lock so concurrent broadcasts never interleave TCP frames. */
static int send_frame_locked(int fd, const char *json_str)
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

static int send_frame(int fd, const char *json_str)
{
	k_mutex_lock(&clients_lock, K_FOREVER);
	int rc = send_frame_locked(fd, json_str);
	k_mutex_unlock(&clients_lock);
	return rc;
}

static size_t build_snapshot_json(char *buf, size_t sz)
{
	struct hub_identity id;
	struct hub_wifi_creds wifi;
	struct hub_thread_info thread;
	size_t room_cap = 0, dev_cap = 0, attr_cap = 0;
	char tail[320];
	size_t tail_off = 0;

	if (sz < 2) {
		if (sz == 1) {
			buf[0] = '\0';
		}
		return 0;
	}

	hub_store_get_identity(&id);
	hub_store_get_wifi(&wifi);
	hub_matter_get_thread_info(&thread);

	/* Pre-render the closing hubInfo suffix so loops always reserve exact room for it. */
	tail[0] = '\0';
	json_appendf(tail, sizeof(tail), &tail_off, "],\"hubInfo\":{\"firmwareVersion\":\"");
	json_append_escaped(tail, sizeof(tail), &tail_off, CONFIG_MA_HUB_FIRMWARE_VERSION);
	json_appendf(tail, sizeof(tail), &tail_off, "\",\"wifiSsid\":\"");
	json_append_escaped(tail, sizeof(tail), &tail_off, wifi.valid ? wifi.ssid : "");
	json_appendf(tail, sizeof(tail), &tail_off,
		     "\",\"threadActive\":%s,\"threadChannel\":%u,\"threadNetworkName\":\"",
		     thread.active ? "true" : "false", (unsigned int)thread.channel);
	json_append_escaped(tail, sizeof(tail), &tail_off, thread.network_name);
	json_appendf(tail, sizeof(tail), &tail_off, "\"}}}");

	/* Minimum byte reserve after each section so brackets + trailer always fit cleanly. */
	const size_t reserve = tail_off + 64;
	size_t off = 0;

	buf[0] = '\0';
	json_appendf(buf, sz, &off, "{\"type\":\"snapshot\",\"snapshot\":{\"hubId\":\"");
	json_append_escaped(buf, sz, &off, id.hub_id);
	json_appendf(buf, sz, &off, "\",\"hubName\":\"");
	json_append_escaped(buf, sz, &off, id.hub_name);
	json_appendf(buf, sz, &off, "\",\"rooms\":[");

	hub_store_lock();
	const struct hub_room *rooms = hub_store_rooms(&room_cap);
	const struct hub_device *devs = hub_store_devices(&dev_cap);
	const struct hub_attr *attrs = hub_store_attrs(&attr_cap);

	bool first = true;
	for (size_t i = 0; i < room_cap; i++) {
		if (!rooms[i].used) {
			continue;
		}
		/* Worst-case escaped room entry (~256 B) + closing reserve. */
		if (off + 256 + reserve >= sz) {
			break;
		}
		json_appendf(buf, sz, &off, "%s{\"id\":\"", first ? "" : ",");
		json_append_escaped(buf, sz, &off, rooms[i].id);
		json_appendf(buf, sz, &off, "\",\"name\":\"");
		json_append_escaped(buf, sz, &off, rooms[i].name);
		json_appendf(buf, sz, &off, "\"}");
		first = false;
	}

	json_appendf(buf, sz, &off, "],\"devices\":[");
	first = true;
	for (size_t i = 0; i < dev_cap; i++) {
		if (!devs[i].used) {
			continue;
		}
		/* Worst-case escaped device entry (~512 B) + closing reserve. */
		if (off + 512 + reserve >= sz) {
			break;
		}
		json_appendf(buf, sz, &off, "%s{\"nodeId\":%lld,\"name\":\"",
			     first ? "" : ",", (long long)devs[i].node_id);
		json_append_escaped(buf, sz, &off, devs[i].name);
		json_appendf(buf, sz, &off, "\",");
		if (devs[i].room_id[0] != '\0') {
			json_appendf(buf, sz, &off, "\"roomId\":\"");
			json_append_escaped(buf, sz, &off, devs[i].room_id);
			json_appendf(buf, sz, &off, "\",");
		}
		json_appendf(buf, sz, &off, "\"endpoints\":[{\"endpointId\":%u,\"clusterIds\":[",
			     (unsigned int)devs[i].endpoint_id);
		uint8_t n_clusters = devs[i].cluster_count;
		if (n_clusters > HUB_MAX_CLUSTERS_PER_EP) {
			n_clusters = HUB_MAX_CLUSTERS_PER_EP;
		}
		for (uint8_t c = 0; c < n_clusters; c++) {
			json_appendf(buf, sz, &off, "%s%u", c ? "," : "",
				     (unsigned int)devs[i].cluster_ids[c]);
		}
		json_appendf(buf, sz, &off,
			     "]}],\"reachable\":%s,\"backend\":\"MATTER_NODE\",\"commissioningState\":\"",
			     devs[i].reachable ? "true" : "false");
		json_append_escaped(buf, sz, &off,
				    devs[i].commissioning_state[0] ? devs[i].commissioning_state
								   : "OPERATIONAL");
		json_appendf(buf, sz, &off,
			     "\",\"vendorId\":%u,\"productId\":%u,\"deviceType\":%u}",
			     (unsigned int)devs[i].vendor_id, (unsigned int)devs[i].product_id,
			     (unsigned int)devs[i].device_type);
		first = false;
	}

	json_appendf(buf, sz, &off, "],\"attributes\":[");
	first = true;
	for (size_t i = 0; i < attr_cap; i++) {
		if (!attrs[i].used) {
			continue;
		}
		if (off + 256 + reserve >= sz) {
			break;
		}
		json_appendf(buf, sz, &off,
			     "%s{\"nodeId\":%lld,\"endpointId\":%u,\"clusterId\":%u,"
			     "\"attributeId\":%u,\"value\":\"",
			     first ? "" : ",", (long long)attrs[i].node_id,
			     (unsigned int)attrs[i].endpoint_id, (unsigned int)attrs[i].cluster_id,
			     (unsigned int)attrs[i].attribute_id);
		json_append_escaped(buf, sz, &off, attrs[i].value);
		json_appendf(buf, sz, &off, "\"}");
		first = false;
	}
	hub_store_unlock();

	json_appendf(buf, sz, &off, "%s", tail);
	return off;
}

void hub_server_broadcast_attr(int64_t node_id, uint16_t ep, uint32_t cluster,
			       uint32_t attr_id, const char *value)
{
	char frame[320];
	size_t off = 0;

	frame[0] = '\0';
	json_appendf(frame, sizeof(frame), &off,
		     "{\"type\":\"state_changed\",\"attribute\":{\"nodeId\":%lld,\"endpointId\":%u,"
		     "\"clusterId\":%u,\"attributeId\":%u,\"value\":\"",
		     (long long)node_id, (unsigned int)ep, (unsigned int)cluster,
		     (unsigned int)attr_id);
	json_append_escaped(frame, sizeof(frame), &off, value ? value : "");
	json_appendf(frame, sizeof(frame), &off, "\"}}");

	k_mutex_lock(&clients_lock, K_FOREVER);
	for (int i = 0; i < CONFIG_MA_HUB_MAX_CLIENTS; i++) {
		if (g_clients[i] >= 0) {
			(void)send_frame_locked(g_clients[i], frame);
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
			(void)send_frame_locked(g_clients[i], g_tx_buf);
		}
	}
	k_mutex_unlock(&clients_lock);
}

/* Lightweight JSON field parser for incoming client HomeMessage frames. */
struct incoming_room_msg {
	const char *id;
	const char *name;
};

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
	struct incoming_room_msg room;
};

static const struct json_obj_descr incoming_room_descr[] = {
	JSON_OBJ_DESCR_PRIM(struct incoming_room_msg, id, JSON_TOK_STRING),
	JSON_OBJ_DESCR_PRIM(struct incoming_room_msg, name, JSON_TOK_STRING),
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
	JSON_OBJ_DESCR_OBJECT(struct incoming_msg, room, incoming_room_descr),
};

static void send_command_result(int fd, int64_t request_id, bool success, const char *detail)
{
	char reply[384];
	size_t off = 0;

	reply[0] = '\0';
	json_appendf(reply, sizeof(reply), &off,
		     "{\"type\":\"command_result\",\"requestId\":%lld,\"success\":%s,\"detail\":\"",
		     (long long)request_id, success ? "true" : "false");
	json_append_escaped(reply, sizeof(reply), &off, detail ? detail : "");
	json_appendf(reply, sizeof(reply), &off, "\"}");
	(void)send_frame(fd, reply);
}

/* Returns false if the client connection should be closed. */
static bool handle_message(int fd, char *json_body, size_t len)
{
	struct incoming_msg msg = {0};
	char reply[512];
	char detail[128] = {0};
	size_t off = 0;

	int mask = json_obj_parse(json_body, len, incoming_descr, ARRAY_SIZE(incoming_descr), &msg);
	if (mask < 0 || !msg.type) {
		return true;
	}

	if (strcmp(msg.type, "hello") == 0) {
		if (msg.protocolVersion != MA_HOME_PROTOCOL_VERSION) {
			snprintf(reply, sizeof(reply),
				 "{\"type\":\"refused\",\"reason\":\"Protocol version mismatch.\"}");
			(void)send_frame(fd, reply);
			return false;
		}
		struct hub_identity id;
		hub_store_get_identity(&id);
		reply[0] = '\0';
		json_appendf(reply, sizeof(reply), &off,
			     "{\"type\":\"hello_ack\",\"protocolVersion\":%d,\"hubId\":\"",
			     MA_HOME_PROTOCOL_VERSION);
		json_append_escaped(reply, sizeof(reply), &off, id.hub_id);
		json_appendf(reply, sizeof(reply), &off, "\",\"hubName\":\"");
		json_append_escaped(reply, sizeof(reply), &off, id.hub_name);
		json_appendf(reply, sizeof(reply), &off,
			     "\",\"capabilities\":[\"onoff\",\"level\",\"color\",\"sensors\",\"door_lock\","
			     "\"ble_commission\",\"wifi_commission\",\"thread_br\",\"registry_edit\",\"subscriptions\"]}");
		(void)send_frame(fd, reply);
		k_mutex_lock(&clients_lock, K_FOREVER);
		build_snapshot_json(g_tx_buf, sizeof(g_tx_buf));
		(void)send_frame_locked(fd, g_tx_buf);
		k_mutex_unlock(&clients_lock);
	} else if (strcmp(msg.type, "request_snapshot") == 0) {
		k_mutex_lock(&clients_lock, K_FOREVER);
		build_snapshot_json(g_tx_buf, sizeof(g_tx_buf));
		(void)send_frame_locked(fd, g_tx_buf);
		k_mutex_unlock(&clients_lock);
	} else if (strcmp(msg.type, "ping") == 0) {
		snprintf(reply, sizeof(reply), "{\"type\":\"pong\",\"nonce\":%lld}", (long long)msg.nonce);
		(void)send_frame(fd, reply);
	} else if (strcmp(msg.type, "bye") == 0) {
		return false;
	} else if (strcmp(msg.type, "invoke_command") == 0) {
		int rc = hub_matter_invoke(msg.nodeId, (uint16_t)msg.endpointId,
					   (uint32_t)msg.clusterId, (uint32_t)msg.commandId,
					   "", "", detail, sizeof(detail));
		send_command_result(fd, msg.requestId, rc == 0, detail);
	} else if (strcmp(msg.type, "commission_by_payload") == 0) {
		int64_t node_id = 0;
		int rc = hub_matter_commission_payload(msg.payload, msg.wifiSsid, msg.wifiPsk,
						       msg.name, msg.roomId,
						       &node_id, detail, sizeof(detail));
		reply[0] = '\0';
		json_appendf(reply, sizeof(reply), &off,
			     "{\"type\":\"commission_result\",\"requestId\":%lld,\"success\":%s,\"detail\":\"",
			     (long long)msg.requestId, rc == 0 ? "true" : "false");
		json_append_escaped(reply, sizeof(reply), &off, detail);
		if (rc == 0) {
			json_appendf(reply, sizeof(reply), &off, "\",\"nodeId\":%lld}",
				     (long long)node_id);
		} else {
			json_appendf(reply, sizeof(reply), &off, "\",\"nodeId\":null}");
		}
		(void)send_frame(fd, reply);
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "commission_device") == 0) {
		int rc = hub_matter_commission_node(msg.nodeId, msg.setupCode, detail, sizeof(detail));
		reply[0] = '\0';
		json_appendf(reply, sizeof(reply), &off,
			     "{\"type\":\"commission_result\",\"requestId\":%lld,\"success\":%s,\"detail\":\"",
			     (long long)msg.requestId, rc == 0 ? "true" : "false");
		json_append_escaped(reply, sizeof(reply), &off, detail);
		json_appendf(reply, sizeof(reply), &off, "\",\"nodeId\":%lld}",
			     (long long)msg.nodeId);
		(void)send_frame(fd, reply);
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "rename_device") == 0) {
		int rc = hub_store_rename_device(msg.nodeId, msg.name);
		send_command_result(fd, msg.requestId, rc == 0, rc == 0 ? "" : "Device not found.");
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "assign_room") == 0) {
		int rc = hub_store_assign_room(msg.nodeId, msg.roomId);
		send_command_result(fd, msg.requestId, rc == 0, "");
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "upsert_room") == 0) {
		int rc = hub_store_upsert_room(msg.room.id, msg.room.name);
		send_command_result(fd, msg.requestId, rc == 0, rc == 0 ? "" : "Failed to save room.");
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "delete_room") == 0) {
		int rc = hub_store_delete_room(msg.roomId);
		send_command_result(fd, msg.requestId, rc == 0, "");
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "remove_device") == 0) {
		int rc = hub_matter_remove_node(msg.nodeId, detail, sizeof(detail));
		send_command_result(fd, msg.requestId, rc == 0, detail);
		if (rc == 0) {
			hub_server_broadcast_snapshot();
		}
	} else if (strcmp(msg.type, "open_commissioning_window") == 0) {
		char manual[32] = {0}, qr[64] = {0};
		int rc = hub_matter_open_window(msg.nodeId, manual, sizeof(manual),
						qr, sizeof(qr), detail, sizeof(detail));
		reply[0] = '\0';
		json_appendf(reply, sizeof(reply), &off,
			     "{\"type\":\"commissioning_window_result\",\"requestId\":%lld,"
			     "\"success\":%s,\"manualCode\":\"",
			     (long long)msg.requestId, rc == 0 ? "true" : "false");
		json_append_escaped(reply, sizeof(reply), &off, manual);
		json_appendf(reply, sizeof(reply), &off, "\",\"qrCode\":\"");
		json_append_escaped(reply, sizeof(reply), &off, qr);
		json_appendf(reply, sizeof(reply), &off, "\",\"detail\":\"");
		json_append_escaped(reply, sizeof(reply), &off, detail);
		json_appendf(reply, sizeof(reply), &off, "\"}");
		(void)send_frame(fd, reply);
	} else if (strcmp(msg.type, "rename_hub") == 0) {
		int rc = hub_store_set_name(msg.hubName);
		send_command_result(fd, msg.requestId, rc == 0, "");
		if (rc == 0) {
			register_mdns_service();
			hub_server_broadcast_snapshot();
		}
	}
	return true;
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
				struct timeval tv = { .tv_sec = CLIENT_IO_TIMEOUT_S, .tv_usec = 0 };
				(void)setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
				(void)setsockopt(client, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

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
			if (!(fds[idx].revents & POLLIN)) {
				goto drop_client;
			}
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
			if (!handle_message(fd, g_rx_buf, flen)) {
				goto drop_client;
			}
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
