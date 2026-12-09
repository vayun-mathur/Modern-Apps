# MA BIA Smart Scale Firmware (Zephyr / nRF52840 + TI AFE4300)

Open-source Zephyr RTOS firmware for the **MA BIA Smart Scale**, designed to pair offline over BLE with `:things` (`com.vayunmathur.things`) with zero cloud accounts, zero login, and zero proprietary native libraries.

## Hardware

See [`docs/SCALE_HARDWARE.md`](docs/SCALE_HARDWARE.md) for the complete electrical, safety (IEC 60601-1 ~93–100 µA RMS), and mechanical design, and `hardware/` for:

- `hardware/bom_jlcpcb.csv` — JLCPCB-ready BOM with live-verified LCSC codes and manufacturer MPNs
- `hardware/cpl_jlcpcb.csv` — JLCPCB Pick-and-Place component placement list (60 × 45 mm board)
- `hardware/netlist.txt` — Datasheet-audited pin-to-pin netlist (Raytac MDBT50Q-1MV2 Ver. J ↔ TI AFE4300PNR SBAS586C)
- `hardware/ma_scale.kicad_pcb` — KiCad 8 4-layer `60 × 45 mm` mainboard outline & placement
- `hardware/enclosure.scad` — Parametric OpenSCAD 3D-printable load-cell foot mounts & mainboard housing

## Features

- **TI AFE4300 SPI Driver (`src/afe4300.c`):**
  - 16-bit Weigh Scale (WS) mode over 4× 50 kg load cells in a 4-corner Wheatstone ring with 1.7 V VLDO excitation, `R_G = 1.10 kΩ 0.1%` (`A1 = 183`), 2-point zero/slope calibration, GPIO rising-edge `RDY` interrupt (with single-shot fallback), and sliding-window stability detector.
  - Body Composition Meter (BCM) synchronous I/Q demodulation using datasheet-valid `IQ_DEMOD_CLK_DIV_FAC` dividers and `ADC_CONTROL_REGISTER2` (`0x0063` I / `0x0065` Q): `50.0 kHz` I/Q (`f_CLK = 800 kHz, DIV = 4`) + `125.0 kHz` I/Q high-frequency band (`f_CLK = 1.000 MHz, DIV = 2`, strictly within the 1 MHz CLK and 150 kHz LPF specs), self-calibrated against on-board 4-wire Kelvin `100.0 Ω 0.1%` and `750.0 Ω 0.1%` references (`RP0/RN0`, `RP1/RN1`, with replicated `10 kΩ` `VSENSE` protection).
  - Automatic 8-electrode segmental sweep (`20 kHz` FWR + `100 kHz` I/Q) when the optional handlebar connector (`HANDLE_DET`) is plugged in.
  - USB VBUS safety interlock (`NRF_POWER->USBREGSTATUS`): refuses BIA excitation whenever mains USB charging is connected.
- **Persistent NVS Storage (`src/scale_store.c`):**
  - Stores zero-point ADC offset and slope calibration factor (`counts / 0.01 kg`).
  - 64-entry offline timestamped weigh-in ring buffer surviving deep sleep and power loss.
- **Open BLE GATT Service (`src/scale_protocol.h`, `src/scale_ble.c`):**
  - Service `7d3e1001-8c4a-4b1e-9a2d-5e6f7a8b9c0d`, advertised as `MA-Scale-XXXX`.
  - `1002` Measurement Notify (12 B 4-electrode, 32 B 8-electrode segmental).
  - `1003` History Notify (16 B offline records, drained on connect & ACK-popped).
  - `1004` Control Write (time sync, history drain/ack, tare, 2-point known-weight calibration, clear history).
  - `1005` Device Info Read (protocol version, firmware version, capabilities, battery %, pending history count).
- **Deep Sleep Lifecycle (`src/main.c`):**
  - Step-on piezo wake (`WAKE_IRQ` from `TLV3691`) or tare button (`BTN_TARE`) wakes nRF52840 from System OFF (using calibrated internal 32.768 kHz RC oscillator — no external XTAL required) → weigh → lock stability → dual-frequency BIA → notify phone (or persist to NVS ring buffer if disconnected) → power down AFE4300 (`0x6000`) & gated 3.0 V I2C OLED (`+3V0_DISP`) → return to System OFF (~1.0 µA standby on 3× AAA).

## Building & Flashing

Requires nRF Connect SDK / Zephyr 3.7+ (`west`):

```bash
west build -b nrf52840dk/nrf52840 firmware/ma-scale \
  -- -DDTC_OVERLAY_FILE=boards/nrf52840dk_nrf52840.overlay
west flash
```

### Bench Testing Without an AFE4300

Enable the built-in AFE4300 simulator to verify BLE discovery, live weight streaming, settled BIA delivery, and offline history drain against the `:things` Android app using a bare nRF52840-DK:

```bash
west build -b nrf52840dk/nrf52840 firmware/ma-scale \
  -- -DDTC_OVERLAY_FILE=boards/nrf52840dk_nrf52840.overlay \
     -DCONFIG_MA_SCALE_SIMULATE_AFE=y
west flash
```

## Two-Point Weight Calibration

1. Ensure the scale platform is empty and press `SW1` (or write `0x04` `CMD_TARE` to `CHAR_CONTROL`) to capture and persist the zero-load ADC offset.
2. Place a known calibration mass (e.g. `20.00 kg` dumbbell) on the platform and write `[0x05, 0xD0, 0x07]` (`CMD_CALIBRATE_KNOWN`, `2000` in little-endian `0.01 kg` units) to `CHAR_CONTROL`. The new zero + slope pair is written to NVS immediately.
