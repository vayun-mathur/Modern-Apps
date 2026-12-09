# MA Smart Water Bottle — Open-Hardware IP67 Smart Lid

Cloud-free, open-hardware smart water bottle lid powered by a pre-certified Nordic BLE
module (`u-blox ANNA-B402-00B` nRF52833 56-pad LGA or `Insight SiP ISP1807` nRF52840),
an **ST `VL53L8CXV0GC/1`** 8×8 multizone histogram Time-of-Flight laser ranging sensor
(using ST's `AN6271` / `STSW-IMG039` center-zone specular-peak liquid-level algorithm),
and an **ST `LIS2DH12TR`** ultra-low-power accelerometer.

Pairs directly with the `:things` Android app (`MaBottleProtocol.kt` + `BleManager.kt`)
over an open BLE GATT service and writes drained sip history to Health Connect with zero
accounts or cloud servers.

> **Care note:** Hand-wash only (`< 60 °C` LiPo cell safety limit — never dishwasher).

## Repository Layout

| Path | Description |
|---|---|
| `docs/BOTTLE_HARDWARE.md` | Full IP67 lid architecture, `VL53L8CX` dual-aperture septum & `AN6271` rules, power budget, AC TDS |
| `hardware/bom_jlcpcb.csv` | JLCPCB-ready BOM with live-verified LCSC/MPN codes, footprints, quantities, unit cost |
| `hardware/cpl_jlcpcb.csv` | JLCPCB Pick-and-Place CPL (`Designator,Mid X,Mid Y,Layer,Rotation`) for all SMT parts |
| `hardware/netlist.txt` | Exact pin-to-pin netlist matching `ANNA-B402` 56-pad LGA, `VL53L8CX` LGA-16, `BQ25101`, `TPS63900`, `LIS2DH12` |
| `hardware/ma_bottle.kicad_pcb` | KiCad 8 4-layer `42.0 mm Ø` circular lid PCB (B.Cu `VL53L8CX` + F.Cu BLE keep-out) |
| `hardware/lid_shell.scad` | Parametric OpenSCAD 3D-printable 53 mm smart lid w/ dual-aperture opaque optical septum & pogo cap |
| `boards/nrf52833dk_nrf52833.overlay` | Devicetree pin/bus overlay (`I2C0`, `VL53L8CX` power-gate, `LIS2DH12TR` `sense-edge-mask`, `SAADC`, `LED`, charger) |
| `src/bottle_protocol.h` | Wire-level BLE GATT UUIDs and packed little-endian frame definitions |
| `src/tof_sensor.{h,c}` | `VL53L8CX` multizone I2C/ULD driver, `AN6271` center-4×4 specular peak selector, volume & sip state machine |
| `src/bottle_store.{h,c}` | NVS bottle geometry calibration + 128-entry offline timestamped sip ring buffer |
| `src/bottle_ble.{h,c}` | Zephyr GATT peripheral (`7d3e2001-...`, chars `2002`/`2003`/`2004`, `MA-Bottle-XXXX` adv) |
| `src/main.c` | `LIS2DH12` (`0x19`) motion-wake → 2 s signed `+Z` upright/still debounce → ToF/NTC/VBAT/VBUS/TDS → sleep |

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

To enable full `VL53L8CX` 8×8 firmware download and ranging, place ST's **`STSW-IMG040`**
(`VL53L8CX_ULD_API`) sources in `firmware/ma-bottle/third_party/vl53l8cx_uld/` and enable
`CONFIG_MA_BOTTLE_VL53L8CX_ULD=y`. Without the ST ULD blob, the firmware still builds and
probes `VL53L8CX` hardware ID (`0xF0` / `0x0C`) cleanly.

On the custom `42 mm Ø` `ANNA-B402` lid PCB, connect a J-Link or nRF52 DK debug-out header
to the 5-pad SWD edge connector (`J2`: `SWDIO`, `SWDCLK`, `nRST`, `+3V0`, `GND`) and run
`west flash`. Monitor live logs losslessly via `JLinkRTTViewer` (UART console is disabled
in `prj.conf` to preserve microamp deep sleep).
