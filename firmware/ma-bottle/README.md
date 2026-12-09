# MA Smart Water Bottle — Open-Hardware IP67 Smart Lid

Cloud-free, open-hardware smart water bottle lid powered by a pre-certified Nordic BLE
module (`u-blox ANNA-B402` nRF52833 or `Insight SiP ISP1807` nRF52840), an **ST VL53L4CD**
Time-of-Flight laser ranging sensor, and an **ST LIS2DH12TR** ultra-low-power accelerometer.

Pairs directly with the `:things` Android app (`MaBottleProtocol.kt` + `BleManager.kt`)
over an open BLE GATT service and writes drained sip history to Health Connect with zero
accounts or cloud servers.

## Repository Layout

| Path | Description |
|---|---|
| `docs/BOTTLE_HARDWARE.md` | Full IP67 lid architecture, optical baffle rules, power budget, AC TDS design |
| `hardware/bom_jlcpcb.csv` | JLCPCB-ready BOM with LCSC/DigiKey MPNs, footprints, quantities, unit cost |
| `hardware/netlist.txt` | Pin-to-pin verified netlist matching `boards/nrf52833dk_nrf52833.overlay` |
| `hardware/ma_bottle.kicad_pcb` | KiCad 8 4-layer `42.0 mm Ø` circular lid PCB (B.Cu VL53L4CD + F.Cu BLE keep-out) |
| `hardware/lid_shell.scad` | Parametric OpenSCAD 3D-printable 53 mm wide-mouth smart lid + magnetic pogo cap |
| `boards/nrf52833dk_nrf52833.overlay` | Devicetree pin/bus overlay for `I2C0`, `VL53L4CD`, `LIS2DH12TR`, `SAADC`, `LED`, charger |
| `src/bottle_protocol.h` | Wire-level BLE GATT UUIDs and packed little-endian frame definitions |
| `src/tof_sensor.{h,c}` | VL53L4CD I2C driver, distance→mL volume math, slosh/tilt-filtered sip/refill state machine |
| `src/bottle_store.{h,c}` | NVS bottle geometry calibration + 128-entry offline timestamped sip ring buffer |
| `src/bottle_ble.{h,c}` | Zephyr GATT peripheral (`7d3e2001-...`, chars `2002`/`2003`/`2004`, `MA-Bottle-XXXX` adv) |
| `src/main.c` | LIS2DH12 motion-wake → 2 s upright/still debounce → ToF/NTC/VBAT/TDS sample → sleep |

## Open BLE GATT Protocol (`7d3e2001-8c4a-4b1e-9a2d-5e6f7a8b9c0d`)

- **Advertising name:** `MA-Bottle-XXXX` (last 4 hex digits of Bluetooth address)
- **Service UUID:** `7d3e2001-8c4a-4b1e-9a2d-5e6f7a8b9c0d`
- **`7d3e2002-...` (Telemetry — `READ | NOTIFY`, 14 bytes LE):**
  `[u8 ver=1][u8 flags][u16 volume_ml][u16 capacity_ml][i16 temp_deci_c][u16 tds_ppm][u8 battery_pct][u8 pending_logs][u16 distance_mm]`
- **`7d3e2003-...` (Offline Sip Log — `NOTIFY`, 16 bytes LE):**
  `[u8 ver=1][u8 flags][u16 seq][u32 timestamp_s][u16 amount_ml][i16 temp_deci_c][u16 tds_ppm][u16 remaining_ml]`
- **`7d3e2004-...` (Control — `WRITE | WRITE_NO_RESP`):**
  - `0x01 <u32 epoch_s>` — Sync UTC wall clock
  - `0x02` — Stream all unacknowledged offline sip records on `2003`
  - `0x03 <u16 ack_seq>` — Acknowledge and advance NVS ring tail through `ack_seq`
  - `0x04 <u16 empty_mm> <u16 full_mm> <u16 capacity_ml> <u16 inner_diam_mm>` — Save bottle geometry
  - `0x05 <u8 target>` — Capture current ToF reading as empty (`0`) or full (`1`) calibration point
  - `0x06` — Request immediate live telemetry sample & notify on `2002`
  - `0x07 <u8 enabled> <u16 interval_min>` — Configure subtle RGB reminder LED interval

## Building & Flashing (Zephyr / nRF Connect SDK)

```bash
west build -b nrf52833dk/nrf52833 firmware/ma-bottle
west flash
```

On the custom `42 mm Ø` `ANNA-B402` lid PCB, connect a J-Link or nRF52 DK debug-out header
to the 5-pad SWD edge connector (`J2`: `SWDIO`, `SWDCLK`, `nRST`, `+3V0`, `GND`) and run
`west flash`. Monitor live logs losslessly via `JLinkRTTViewer` (UART console is disabled
in `prj.conf` to preserve microamp deep sleep).
