# MA Wi-Fi Matter Hub Firmware

Dedicated, single-purpose Matter hub firmware running on **Zephyr RTOS** for the
**NXP RW612** tri-radio MCU (bench target: **NXP FRDM-RW612**; production board:
**u-blox IRIS-W106-10B**, Wi-Fi-only carrier board — see `docs/MATTER_HUB_HARDWARE.md`).

It does nothing but be a Matter hub:
- **OpenThread Border Router (OTBR)** on the RW612's 802.15.4 radio (auto-forms
  a persistent Thread network with SRP + DNS-SD advertising proxy + IPv6 routing).
- **Matter Controller** owning one local fabric (no cloud, no accounts) over Wi-Fi,
  BLE, and Thread.
- **BLE GATT Wi-Fi provisioning** on first boot (or after a 10 s factory-reset
  button hold), advertising `MA-Hub-xxxx` so the `:home` phone app sends Wi-Fi
  credentials without soft-AP switching or a web UI.
- **`_ma-home._tcp` LAN server** speaking `:home:protocol` v2 (`int32be(len)` +
  UTF-8 JSON) to both phone and TV `:home` clients concurrently.

## Wire contract mirror

Constants in `src/hub_protocol.h` mirror:
- `home/protocol/src/main/java/com/vayunmathur/home/protocol/HomeContract.kt`
- `home/protocol/src/main/java/com/vayunmathur/home/protocol/HubBleContract.kt`
- `home/protocol/src/main/java/com/vayunmathur/home/protocol/HomeMessages.kt`

Changing any UUID, TXT key, cluster ID, or message `"type"` requires updating both
sides together.

## Layout

| File | Role |
|---|---|
| `src/hub_protocol.h` | Wire constants mirrored from `:home:protocol` |
| `src/hub_store.c` | Zephyr Settings/NVS persistence (Wi-Fi creds, identity, rooms, devices, attrs) |
| `src/hub_ble.c` | First-boot BLE GATT Wi-Fi provisioning service (`7d3e0001-...`) |
| `src/hub_matter.c` | OpenThread Border Router startup + Matter Controller seam (`CONFIG_MA_HUB_CHIP`) |
| `src/hub_server.c` | `_ma-home._tcp` mDNS advertisement + multi-client framed TCP server |
| `src/main.c` | Wi-Fi STA bring-up, RGB status LED, 10 s factory-reset button |
| `boards/frdm_rw612.overlay` | Dev-kit LED/button mapping for NXP FRDM-RW612 |
| `boards/iris_w106_hub.overlay` | Custom Wi-Fi-only IRIS-W106-10B carrier board pin mapping |
| `tools/mock_hub.py` | Zero-dependency Python mock hub for testing `:home` on phone & TV today |
| `docs/MATTER_HUB_HARDWARE.md` | Complete Wi-Fi-only IRIS-W106-10B carrier schematic, pinout, BOM, layout |

## Building (Zephyr / NXP RW612)

Fetch Zephyr (v4.x with NXP RW612 blobs) **outside this repo** and build with `west`:

```bash
# Bench dev kit (NXP FRDM-RW612):
west build -b frdm_rw612 firmware/matter-hub -- \
  -DDTC_OVERLAY_FILE=boards/frdm_rw612.overlay
west flash

# Custom IRIS-W106-10B carrier board (select flash variant matching your module lot):
west build -b ubx_evk_iris_w1@fidelix_16mb/rw612 firmware/matter-hub -- \
  -DDTC_OVERLAY_FILE=boards/iris_w106_hub.overlay
# (or -b ubx_evk_iris_w1@macronix_16mb/rw612 for Macronix MX25L12845G modules)
```

To enable full Matter Controller pairing/control, check out NXP's `connectedhomeip`
Zephyr module in your west workspace and build with `-DCONFIG_MA_HUB_CHIP=y`.

## Testing `:home` without hardware

```bash
python3 firmware/matter-hub/tools/mock_hub.py
```

And in another terminal, advertise it via mDNS so phones and TVs discover it automatically:

```bash
avahi-publish -s 'Matter Hub (Mock) (MA Home)' _ma-home._tcp 55400 \
  fn='Matter Hub (Mock)' pv=2 id=hub-mock-01 ht=hw
```
