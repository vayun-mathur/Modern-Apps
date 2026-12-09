#ifndef MA_HUB_BLE_H
#define MA_HUB_BLE_H

#include <stdbool.h>
#include <stdint.h>

typedef void (*hub_ble_provision_cb_t)(const char *ssid, const char *psk, const char *hub_name);

int hub_ble_init(hub_ble_provision_cb_t on_provision);
int hub_ble_start_provisioning_adv(void);
int hub_ble_stop_provisioning_adv(void);
void hub_ble_notify_status(const char *state, const char *ip, uint16_t port, const char *detail);

#endif /* MA_HUB_BLE_H */
