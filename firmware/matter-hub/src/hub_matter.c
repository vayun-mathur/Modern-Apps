#include "hub_matter.h"
#include "hub_protocol.h"
#include "hub_store.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>

#ifdef CONFIG_NET_L2_OPENTHREAD
#include <zephyr/net/openthread.h>
#include <openthread/dataset_ftd.h>
#include <openthread/instance.h>
#include <openthread/srp_server.h>
#include <openthread/thread.h>
#endif

LOG_MODULE_REGISTER(hub_matter, LOG_LEVEL_INF);

static hub_attr_changed_cb_t g_attr_cb;
static int64_t g_next_node_id = 1000;

static void init_openthread_border_router(void)
{
#ifdef CONFIG_NET_L2_OPENTHREAD
	struct openthread_context *ctx = openthread_get_default_context();
	if (!ctx) {
		LOG_WRN("OpenThread default context unavailable");
		return;
	}
	openthread_api_mutex_lock(ctx);
	otInstance *ot = ctx->instance;
	otOperationalDataset dataset;

	if (otDatasetGetActive(ot, &dataset) != OT_ERROR_NONE) {
		if (otDatasetCreateNewNetwork(ot, &dataset) == OT_ERROR_NONE) {
			strncpy(dataset.mNetworkName.m8, "MA-Thread",
				sizeof(dataset.mNetworkName.m8) - 1);
			dataset.mNetworkName.m8[sizeof(dataset.mNetworkName.m8) - 1] = '\0';
			dataset.mComponents.mIsNetworkNamePresent = true;
			otDatasetSetActive(ot, &dataset);
			LOG_INF("created new Thread network on ch %u", dataset.mChannel);
		}
	}
	otIp6SetEnabled(ot, true);
	otThreadSetEnabled(ot, true);
	otSrpServerSetEnabled(ot, true);
	openthread_api_mutex_unlock(ctx);
#endif
}

int hub_matter_init(hub_attr_changed_cb_t on_attr_changed)
{
	g_attr_cb = on_attr_changed;
	init_openthread_border_router();

	size_t count = 0;
	hub_store_lock();
	const struct hub_device *devs = hub_store_devices(&count);
	for (size_t i = 0; i < count; i++) {
		if (devs[i].used && devs[i].node_id >= g_next_node_id) {
			g_next_node_id = devs[i].node_id + 1;
		}
	}
	hub_store_unlock();
#ifdef CONFIG_MA_HUB_CHIP
	LOG_INF("CHIP Matter Controller enabled (own fabric)");
#else
	LOG_WRN("CONFIG_MA_HUB_CHIP=n: OTBR active, CHIP controller calls return unavailable");
#endif
	return 0;
}

void hub_matter_get_thread_info(struct hub_thread_info *out)
{
	memset(out, 0, sizeof(*out));
#ifdef CONFIG_NET_L2_OPENTHREAD
	struct openthread_context *ctx = openthread_get_default_context();
	if (!ctx) {
		return;
	}
	openthread_api_mutex_lock(ctx);
	otInstance *ot = ctx->instance;
	otDeviceRole role = otThreadGetDeviceRole(ot);
	out->active = (role >= OT_DEVICE_ROLE_CHILD);
	out->channel = otLinkGetChannel(ot);
	const char *net = otThreadGetNetworkName(ot);
	if (net) {
		strncpy(out->network_name, net, sizeof(out->network_name) - 1);
		out->network_name[sizeof(out->network_name) - 1] = '\0';
	}
	openthread_api_mutex_unlock(ctx);
#endif
}

int hub_matter_commission_payload(const char *payload, const char *wifi_ssid, const char *wifi_psk,
				  const char *name, const char *room_id,
				  int64_t *out_node_id, char *detail, size_t detail_sz)
{
	if (!payload || payload[0] == '\0') {
		snprintf(detail, detail_sz, "Missing Matter pairing payload.");
		return -EINVAL;
	}
#ifdef CONFIG_MA_HUB_CHIP
	/*
	 * Hook into NXP connectedhomeip DeviceController::PairDevice():
	 *   - Parse QR (MT:...) or manual code via chip::SetupPayloadParser
	 *   - For Thread devices: pass active OTBR dataset via SetThreadOperationalDataset()
	 *   - For Wi-Fi devices: pass wifi_ssid/wifi_psk (defaulting to hub_store_get_wifi())
	 *   - Read Descriptor + BasicInformation clusters on commissioning complete,
	 *     persist via hub_store_upsert_device(), and open CASE attribute subscriptions
	 *     forwarding ReportData updates to g_attr_cb().
	 */
	(void)wifi_ssid;
	(void)wifi_psk;
	(void)name;
	(void)room_id;
	(void)out_node_id;
	snprintf(detail, detail_sz, "CHIP commissioning hook pending SDK link.");
	return -ENOTSUP;
#else
	(void)wifi_ssid;
	(void)wifi_psk;
	(void)name;
	(void)room_id;
	(void)out_node_id;
	snprintf(detail, detail_sz, "Firmware built without CONFIG_MA_HUB_CHIP.");
	return -ENOTSUP;
#endif
}

int hub_matter_commission_node(int64_t node_id, const char *setup_code,
			       char *detail, size_t detail_sz)
{
	int64_t out = node_id;
	return hub_matter_commission_payload(setup_code, "", "", "", "", &out, detail, detail_sz);
}

int hub_matter_invoke(int64_t node_id, uint16_t ep, uint32_t cluster, uint32_t cmd,
		      const char *arg_key, const char *arg_val,
		      char *detail, size_t detail_sz)
{
	if (!hub_store_has_device(node_id)) {
		if (detail && detail_sz > 0) {
			snprintf(detail, detail_sz, "Unknown device.");
		}
		return -ENOENT;
	}
#ifdef CONFIG_MA_HUB_CHIP
	/*
	 * Route over CASE session via chip::Controller::DeviceCommissioner:
	 *   - OnOff (0x0006): Off(0), On(1), Toggle(2)
	 *   - LevelControl (0x0008): MoveToLevelWithOnOff(4) using arg "level"
	 *   - ColorControl (0x0300): MoveToColorTemperature(10) using arg "mireds"
	 *   - DoorLock (0x0101): LockDoor(0), UnlockDoor(1)
	 * Only call hub_store_set_attr + g_attr_cb after the Matter node acks.
	 */
	(void)ep;
	(void)cluster;
	(void)cmd;
	(void)arg_key;
	(void)arg_val;
	snprintf(detail, detail_sz, "CHIP invoke hook pending SDK link.");
	return -ENOTSUP;
#else
	(void)ep;
	(void)cluster;
	(void)cmd;
	(void)arg_key;
	(void)arg_val;
	snprintf(detail, detail_sz, "Firmware built without CONFIG_MA_HUB_CHIP.");
	return -ENOTSUP;
#endif
}

int hub_matter_remove_node(int64_t node_id, char *detail, size_t detail_sz)
{
	/* With CONFIG_MA_HUB_CHIP, invoke OperationalCredentials::RemoveFabric first. */
	int rc = hub_store_remove_device(node_id);
	if (rc != 0) {
		snprintf(detail, detail_sz, "No such device.");
		return rc;
	}
	snprintf(detail, detail_sz, "Removed.");
	return 0;
}

int hub_matter_open_window(int64_t node_id, char *manual_code, size_t manual_sz,
			   char *qr_code, size_t qr_sz, char *detail, size_t detail_sz)
{
	if (!hub_store_has_device(node_id)) {
		if (detail && detail_sz > 0) {
			snprintf(detail, detail_sz, "Unknown device.");
		}
		return -ENOENT;
	}
	if (manual_sz > 0) {
		manual_code[0] = '\0';
	}
	if (qr_sz > 0) {
		qr_code[0] = '\0';
	}
	snprintf(detail, detail_sz, "OpenCommissioningWindow requires CONFIG_MA_HUB_CHIP.");
	return -ENOTSUP;
}
