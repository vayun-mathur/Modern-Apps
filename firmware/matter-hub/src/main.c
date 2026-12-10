#include "hub_ble.h"
#include "hub_matter.h"
#include "hub_protocol.h"
#include "hub_server.h"
#include "hub_store.h"

#include <stdio.h>
#include <string.h>
#include <zephyr/drivers/gpio.h>
#include <zephyr/drivers/watchdog.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>
#include <zephyr/net/net_if.h>
#include <zephyr/net/net_mgmt.h>
#include <zephyr/net/wifi_mgmt.h>
#include <zephyr/sys/reboot.h>

LOG_MODULE_REGISTER(ma_hub_main, LOG_LEVEL_INF);

static const struct gpio_dt_spec led_blue = GPIO_DT_SPEC_GET_OR(DT_ALIAS(led_blue), gpios, {0});
static const struct gpio_dt_spec led_green = GPIO_DT_SPEC_GET_OR(DT_ALIAS(led_green), gpios, {0});
static const struct gpio_dt_spec led_red = GPIO_DT_SPEC_GET_OR(DT_ALIAS(led_red), gpios, {0});
static const struct gpio_dt_spec button_sw0 = GPIO_DT_SPEC_GET_OR(DT_ALIAS(sw0), gpios, {0});

#define WIFI_BOOT_CONNECT_TIMEOUT_MS 30000
#define FACTORY_RESET_HOLD_MS        10000

static K_SEM_DEFINE(wifi_connect_sem, 0, 1);
static struct net_mgmt_event_callback g_wifi_cb;
static struct net_mgmt_event_callback g_ipv4_cb;
static atomic_t g_wifi_connected;
static atomic_t g_wifi_failed;
static char g_ip_str[NET_IPV4_ADDR_LEN];

static K_MUTEX_DEFINE(prov_lock);
static struct {
	char ssid[MA_HUB_MAX_SSID_LEN + 1];
	char psk[MA_HUB_MAX_PSK_LEN + 1];
	char hub_name[MA_HUB_MAX_NAME_LEN + 1];
	bool pending;
} g_pending_prov;
static struct k_work g_prov_work;

static void set_rgb(bool r, bool g, bool b)
{
	if (gpio_is_ready_dt(&led_red)) {
		gpio_pin_set_dt(&led_red, r ? 1 : 0);
	}
	if (gpio_is_ready_dt(&led_green)) {
		gpio_pin_set_dt(&led_green, g ? 1 : 0);
	}
	if (gpio_is_ready_dt(&led_blue)) {
		gpio_pin_set_dt(&led_blue, b ? 1 : 0);
	}
}

static void wifi_event_handler(struct net_mgmt_event_callback *cb,
			       uint32_t mgmt_event, struct net_if *iface)
{
	if (mgmt_event == NET_EVENT_WIFI_CONNECT_RESULT) {
		const struct wifi_status *st = cb ? (const struct wifi_status *)cb->info : NULL;
		if (st && st->status == 0) {
			LOG_INF("Wi-Fi associated; awaiting DHCPv4");
		} else {
			LOG_WRN("Wi-Fi connect failed (status=%d)", st ? st->status : -1);
			atomic_set(&g_wifi_failed, 1);
			set_rgb(true, false, false);
			hub_ble_notify_status(MA_HUB_BLE_STATE_FAILED, "", CONFIG_MA_HUB_TCP_PORT,
					      "Wi-Fi authentication failed.");
		}
	} else if (mgmt_event == NET_EVENT_WIFI_DISCONNECT_RESULT) {
		atomic_set(&g_wifi_connected, 0);
		set_rgb(true, true, false);
	} else if (mgmt_event == NET_EVENT_IPV4_ADDR_ADD && iface != NULL) {
		struct in_addr *addr = net_if_ipv4_get_global_addr(iface, NET_ADDR_PREFERRED);
		if (addr) {
			net_addr_ntop(AF_INET, addr, g_ip_str, sizeof(g_ip_str));
			atomic_set(&g_wifi_connected, 1);
			atomic_set(&g_wifi_failed, 0);
			set_rgb(false, true, false);
			LOG_INF("LAN IPv4 acquired: %s", g_ip_str);
			hub_ble_notify_status(MA_HUB_BLE_STATE_CONNECTED, g_ip_str,
					      CONFIG_MA_HUB_TCP_PORT, "Connected to Wi-Fi.");
			k_sem_give(&wifi_connect_sem);
		}
	}
}

static int connect_wifi(const char *ssid, const char *psk)
{
	struct net_if *iface = net_if_get_default();
	if (!iface) {
		return -ENODEV;
	}
	struct wifi_connect_req_params params = {0};
	params.ssid = (const uint8_t *)ssid;
	params.ssid_length = strlen(ssid);
	params.psk = (const uint8_t *)psk;
	params.psk_length = strlen(psk);
	params.security = params.psk_length > 0 ? WIFI_SECURITY_TYPE_PSK : WIFI_SECURITY_TYPE_NONE;
	params.band = WIFI_FREQ_BAND_UNKNOWN;
	params.channel = WIFI_CHANNEL_ANY;
	params.mfp = WIFI_MFP_OPTIONAL;

	atomic_set(&g_wifi_failed, 0);
	set_rgb(false, false, true);
	hub_ble_notify_status(MA_HUB_BLE_STATE_CONNECTING, "", CONFIG_MA_HUB_TCP_PORT,
			      "Joining Wi-Fi...");
	return net_mgmt(NET_REQUEST_WIFI_CONNECT, iface, &params, sizeof(params));
}

/* Runs on system workqueue so BLE RX thread never blocks on NVS/Wi-Fi or notifies inline. */
static void prov_work_handler(struct k_work *work)
{
	char ssid[MA_HUB_MAX_SSID_LEN + 1];
	char psk[MA_HUB_MAX_PSK_LEN + 1];
	char hub_name[MA_HUB_MAX_NAME_LEN + 1];
	bool has_work = false;

	ARG_UNUSED(work);

	k_mutex_lock(&prov_lock, K_FOREVER);
	if (g_pending_prov.pending) {
		memcpy(ssid, g_pending_prov.ssid, sizeof(ssid));
		memcpy(psk, g_pending_prov.psk, sizeof(psk));
		memcpy(hub_name, g_pending_prov.hub_name, sizeof(hub_name));
		g_pending_prov.pending = false;
		has_work = true;
	}
	k_mutex_unlock(&prov_lock);

	if (!has_work) {
		return;
	}

	LOG_INF("applying BLE Wi-Fi provisioning for SSID '%s'", ssid);
	(void)hub_store_set_wifi(ssid, psk);
	if (hub_name[0] != '\0') {
		(void)hub_store_set_name(hub_name);
	}
	int rc = connect_wifi(ssid, psk);
	if (rc != 0) {
		atomic_set(&g_wifi_failed, 1);
		hub_ble_notify_status(MA_HUB_BLE_STATE_FAILED, "", CONFIG_MA_HUB_TCP_PORT,
				      "Could not start Wi-Fi association.");
	}
}

static void on_ble_provision(const char *ssid, const char *psk, const char *hub_name)
{
	k_mutex_lock(&prov_lock, K_FOREVER);
	strncpy(g_pending_prov.ssid, ssid, sizeof(g_pending_prov.ssid) - 1);
	g_pending_prov.ssid[sizeof(g_pending_prov.ssid) - 1] = '\0';
	strncpy(g_pending_prov.psk, psk ? psk : "", sizeof(g_pending_prov.psk) - 1);
	g_pending_prov.psk[sizeof(g_pending_prov.psk) - 1] = '\0';
	strncpy(g_pending_prov.hub_name, hub_name ? hub_name : "",
		sizeof(g_pending_prov.hub_name) - 1);
	g_pending_prov.hub_name[sizeof(g_pending_prov.hub_name) - 1] = '\0';
	g_pending_prov.pending = true;
	k_mutex_unlock(&prov_lock);
	k_work_submit(&g_prov_work);
}

static void on_matter_attr_changed(int64_t node_id, uint16_t ep, uint32_t cluster,
				   uint32_t attr_id, const char *value)
{
	hub_store_set_attr(node_id, ep, cluster, attr_id, value);
	hub_server_broadcast_attr(node_id, ep, cluster, attr_id, value);
}

static void poll_factory_reset_button(bool *pressing, int64_t *press_start_ms)
{
	if (gpio_is_ready_dt(&button_sw0) && gpio_pin_get_dt(&button_sw0) == 1) {
		if (!(*pressing)) {
			*pressing = true;
			*press_start_ms = k_uptime_get();
		} else if (k_uptime_get() - *press_start_ms >= FACTORY_RESET_HOLD_MS) {
			set_rgb(true, false, false);
			hub_store_factory_reset();
			k_msleep(300);
			sys_reboot(SYS_REBOOT_COLD);
		}
	} else {
		*pressing = false;
	}
}

int main(void)
{
	if (gpio_is_ready_dt(&led_red)) {
		gpio_pin_configure_dt(&led_red, GPIO_OUTPUT_INACTIVE);
	}
	if (gpio_is_ready_dt(&led_green)) {
		gpio_pin_configure_dt(&led_green, GPIO_OUTPUT_INACTIVE);
	}
	if (gpio_is_ready_dt(&led_blue)) {
		gpio_pin_configure_dt(&led_blue, GPIO_OUTPUT_INACTIVE);
	}
	if (gpio_is_ready_dt(&button_sw0)) {
		gpio_pin_configure_dt(&button_sw0, GPIO_INPUT);
	}

	k_work_init(&g_prov_work, prov_work_handler);
	hub_store_init();

	net_mgmt_init_event_callback(&g_wifi_cb, wifi_event_handler,
				     NET_EVENT_WIFI_CONNECT_RESULT | NET_EVENT_WIFI_DISCONNECT_RESULT);
	net_mgmt_add_event_callback(&g_wifi_cb);
	net_mgmt_init_event_callback(&g_ipv4_cb, wifi_event_handler, NET_EVENT_IPV4_ADDR_ADD);
	net_mgmt_add_event_callback(&g_ipv4_cb);

	hub_ble_init(on_ble_provision);

	struct hub_wifi_creds wifi;
	bool ble_adv_started = false;
	int64_t wifi_wait_start_ms = k_uptime_get();

	hub_store_get_wifi(&wifi);
	if (wifi.valid) {
		if (connect_wifi(wifi.ssid, wifi.psk) != 0) {
			atomic_set(&g_wifi_failed, 1);
		}
	} else {
		/* Unconfigured first boot: blue LED + BLE GATT provisioning. */
		set_rgb(false, false, true);
		hub_ble_start_provisioning_adv();
		ble_adv_started = true;
	}

	bool pressing = false;
	int64_t press_start_ms = 0;

	/* Wait for Wi-Fi IPv4 before starting LAN server + OTBR.
	 * Keep the 10 s factory-reset button active and fall back to BLE provisioning
	 * if stored Wi-Fi credentials fail or time out. */
	while (!atomic_get(&g_wifi_connected)) {
		poll_factory_reset_button(&pressing, &press_start_ms);
		if (!ble_adv_started &&
		    (atomic_get(&g_wifi_failed) ||
		     (k_uptime_get() - wifi_wait_start_ms >= WIFI_BOOT_CONNECT_TIMEOUT_MS))) {
			LOG_WRN("Wi-Fi join failed/timed out; enabling BLE provisioning fallback");
			hub_ble_start_provisioning_adv();
			ble_adv_started = true;
		}
		if (k_sem_take(&wifi_connect_sem, K_MSEC(200)) == 0 &&
		    atomic_get(&g_wifi_connected)) {
			break;
		}
	}
	hub_ble_stop_provisioning_adv();
	hub_matter_init(on_matter_attr_changed);
	hub_server_start();

	while (true) {
		poll_factory_reset_button(&pressing, &press_start_ms);
		k_msleep(200);
	}
	return 0;
}
