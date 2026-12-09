# MA Wi-Fi Matter Hub — Hardware Design (u-blox IRIS-W106-10B)

Companion to `firmware/matter-hub/` and `:home` / `:home:protocol`.

Dedicated, Wi-Fi-only Matter Controller + OpenThread Border Router built around a
single pre-certified SMD module: **u-blox IRIS-W106-10B** (NXP RW612, 260 MHz
Cortex-M33, 1.2 MB SRAM, 16 MB flash, dual-band Wi-Fi 6, BLE 5.4, 802.15.4
Thread, integrated dual-band PCB antenna). No Ethernet PHY, no display, no
external USB-UART bridge (native HS USB 2.0 OTG handles flashing/console).

> **Bench prototype first on NXP FRDM-RW612 (~$25)** before ordering a custom PCB;
> `boards/frdm_rw612.overlay` and `boards/iris_w106_hub.overlay` share the exact
> same application code.

---

## 1. Mechanical Target & Form Factor

- **Module size:** `14.6 × 20.9 × 2.1 mm` (UBX-23002331 R07).
- **Carrier PCB:** **`24 × 38 mm`**, 4-layer FR4 (`1.0 mm` or `1.6 mm` thick, JLC04161H-7628).
  - Compact USB-C dongle/puck that plugs into any 5 V USB-C wall brick.
  - Place `IRIS-W106-10B` at the far end opposite USB-C with the **PCB antenna end overhanging/flush with the board edge** and a **strict copper keep-out across all 4 layers** under the antenna area (per u-blox IRIS-W10 System Integration Manual UBX-23003263).

---

## 2. Block Diagram

```
  USB-C (5 V, D+/D-)
    ├── CC1, CC2 ──► 5.1 kΩ ×2 to GND (USB-C sink)
    ├── ESD (USBLC6-2SC6) ──► IRIS-W106 USB_DP (F1), USB_DM (E1), USB_VBUS (E3)
    └── 5 V ──► 3.3 V Buck ≥1 A (TLV62569 / AP63203)
                  │ +3V3_SYS (22 µF + 10 µF + 100 nF)
                  ▼
        ┌────────────────────────────────────────────┐
        │          u-blox IRIS-W106-10B              │
        │  RW612 · 260 MHz M33 · 1.2 MB RAM · 16 MB  │
        │  Wi-Fi 6 + BLE 5.4 + Thread · PCB Antenna  │
        └──┬──────────┬──────────┬──────────┬────────┘
           │          │          │          │
     FlexSPI B     GPIO42-44   GPIO51     J1/J2
   (optional DNP)  RGB LED     Button   32.768 kHz
   APS6404L 8MB    (M8/N8/M7)   (N4)     XTAL (opt)
```

---

## 3. Power Tree (Single 3.3 V Supply)

From `UBX-23002331-R07` Electrical Specifications:
- Supply range (`+Vin` on `H1, H2, H3`): **3.15 V – 3.45 V** (nominal **3.3 V**).
- Peak radio TX draw: **350 mA** (2.4 GHz Wi-Fi 17 dBm), **375 mA** (5 GHz Wi-Fi 17 dBm), plus MCU/calibration bursts → design for **≥1.0 A continuous** with ≥20% margin.
- **Use a synchronous buck converter, not an LDO** (an LDO drops `1.7 V × 0.5 A = 0.85 W` as heat inside a tiny enclosure and risks brownout on Wi-Fi TX spikes).

| Stage | Part | Key Notes |
|---|---|---|
| USB-C receptacle | `USB4110-GF-A` or `TYPE-C-31-M-12` (16-pin USB 2.0) | Two **5.1 kΩ 1%** resistors from `CC1` & `CC2` to GND so USB-C PD chargers output 5 V. |
| USB ESD | `USBLC6-2SC6` (SOT-23-6) | Protects `VBUS`, `D+`, `D-` right behind the USB-C connector. |
| 3.3 V Buck | TI **`TLV62569DBVR`** (SOT-23-5, 2 A) or Diodes `AP63203WU` (fixed 3.3 V, 2 A) | `2.2 µH` shielded inductor (≥2.5 A sat, e.g. `SWPA3015S2R2NT`), `10 µF` input cap, `22 µF + 10 µF + 100 nF` output caps right at `H1–H3`. |
| I/O Reference | Tie **`L6 (+VIO)` directly to `L8 (+3V3)`** | **Critical:** `L6 (+VIO)` sets the module's GPIO logic level (3.3 V when tied to `L8`, 1.8 V when tied to `L7`). Leaving `L6` floating disables all GPIOs. |
| Reset (`PDn`) | `10 kΩ` pull-up to `+3V3` + `100 nF` cap to GND on **`L5 (PDn)`** | Clean power-on reset; also route to SWD header reset pin. |

---

## 4. Verified IRIS-W106-10B Pin Connections (`UBX-23002331-R07`)

### Power & Ground
| IRIS-W106 Pin | Signal | Connection |
|---|---|---|
| `H1, H2, H3` | `+Vin` | `+3V3_SYS` from buck regulator (`22 µF + 100 nF` adjacent) |
| `L6` | `+VIO` | Short directly to `L8 (+3V3)` (3.3 V GPIO rail) |
| `L8` | `+3V3` | Internal 3.3 V output → feeds `L6` (`+VIO`) |
| `L7` | `+1V8` | Internal 1.8 V DC/DC output (leave NC or 1 µF bypass) |
| `L5` | `PDn` | Active-low reset: `10 kΩ` to `+3V3_SYS`, `100 nF` to GND, SWD `nRST` |
| `A15, A19, A20, B15, B16, B20, C3, C15, D14–16, E14–16, F5–11, F14–16, G1–3, G14–16, H5–11, H14–16, J14–16, K14–16, L3, L15, M15, M16, M20, N15, N19, N20` | `GND` | Solid Layer-2 ground plane with thermal vias under center ground array |

### USB 2.0 (Flashing / DFU / CDC Console — No USB-UART IC Needed)
| IRIS-W106 Pin | Signal | Connection |
|---|---|---|
| `F1` | `USB-Dp` | 90 Ω differential pair through `USBLC6-2SC6` to USB-C `D+` |
| `E1` | `USB-Dm` | 90 Ω differential pair through `USBLC6-2SC6` to USB-C `D-` |
| `E3` | `USB-VBUS` | USB-C 5 V VBUS (`1 µF` bypass) |
| `F2` | `USB-ID` | Leave NC (device mode) |

### SWD Debug & UART Console (Tag-Connect `TC2050-IDC-NL` = $0 BOM)
| IRIS-W106 Pin | Signal | RW612 GPIO | Connection |
|---|---|---|---|
| `A6` | `SWCLK` | `GPIO[13]` | SWD header `SWCLK` |
| `B5` | `SWDIO` | `GPIO[14]` | SWD header `SWDIO` |
| `L5` | `PDn` | Reset | SWD header `nRESET` |
| `A10` | `FC3-TxD` | `GPIO[26]` | Test pad / UART TX (3.3 V) |
| `B9` | `FC3-RxD` | `GPIO[24]` | Test pad / UART RX (3.3 V) |

### User Interface (Status RGB LED & Tactile Button)
| IRIS-W106 Pin | Signal | RW612 GPIO | Connection |
|---|---|---|---|
| `M8` | `GPIO42` | `GPIO[42]` | Blue LED cathode via `330 Ω` to `+3V3` (active-low; BLE setup) |
| `N8` | `GPIO43` | `GPIO[43]` | Green LED cathode via `330 Ω` to `+3V3` (active-low; LAN ready) |
| `M7` | `GPIO44` | `GPIO[44]` | Red LED cathode via `330 Ω` to `+3V3` (active-low; error/reset) |
| `N4` | `GPIO51` | `GPIO[51]` | Tactile switch `SW1` to GND (internal pull-up; 10 s hold = factory reset) |

### Optional 8 MB QSPI PSRAM (`APS6404L-3SQR`, 8-pin SOIC — Populate or DNP)
Include the footprint on every board ($0 PCB cost, ~$0.80 populated). Provides
8 MB external RAM if Matter CASE session count or multi-client snapshots exceed
internal 1.2 MB SRAM headroom.

| IRIS-W106 Pin | Signal | RW612 GPIO | APS6404L-3SQR Pin |
|---|---|---|---|
| `A2` | `QSPI-RCLK` | `GPIO[35]` | Pin 6 (`SCLK`) |
| `A5` | `QSPI-RCE` | `GPIO[36]` | Pin 1 (`CE#`, `10 kΩ` pull-up to `+3V3`) |
| `B4` | `QSPI-RD0` | `GPIO[38]` | Pin 5 (`SI/SIO0`) |
| `A4` | `QSPI-RD1` | `GPIO[39]` | Pin 2 (`SO/SIO1`) |
| `B3` | `QSPI-RD2` | `GPIO[40]` | Pin 3 (`SIO2`) |
| `A3` | `QSPI-RD3` | `GPIO[41]` | Pin 7 (`SIO3`) |
| — | Power | — | Pin 8 (`VDD` → `+3V3` + `100 nF`), Pin 4 (`VSS` → GND) |

### Optional 32.768 kHz Sleep Crystal (Free Because RMII Is Unused!)
Since Ethernet RMII is omitted, `J1` (`GPIO[22]` / 32k-i) and `J2` (`GPIO[23]` / 32k-o)
are free for a `32.768 kHz` SMD crystal (`ABS07-32.768KHZ-T` + 2× load caps) for
accurate low-power Thread/BLE timing.

### Boot Configuration Straps
Leave `CONFIG0` (`N12`), `CONFIG1` (`M12`), `CONFIG2` (`N14`), `CONFIG3` (`M14`),
`CONFIG5` (`B6`), `CONFIG7` (`A8`), `CONFIG8` (`B7`), `CONFIG11` (`A7`) un-driven
during reset (or follow `UBX-23003263` Table of boot straps for internal QSPI
flash boot + optional UART/USB ISP recovery jumper on a test pad).

---

## 5. Bill of Materials (Estimated Unit Cost @ Qty 10–25)

| Ref | Part | Qty | Est. Cost |
|---|---|---|---|
| `U1` | u-blox `IRIS-W106-10B` (RW612, 16 MB flash, PCB antenna) | 1 | ~$7.50 |
| `U2` | TI `TLV62569DBVR` (3.3 V 2 A buck) + `2.2 µH` inductor + caps/resistors | 1 | ~$0.75 |
| `U3` | `USBLC6-2SC6` USB ESD array | 1 | ~$0.15 |
| `U4` | `APS6404L-3SQR` 8 MB QSPI PSRAM *(optional, DNP if unneeded)* | 0–1 | ~$0.80 |
| `J1` | USB-C 16-pin receptacle (`USB4110-GF-A`) | 1 | ~$0.35 |
| `D1` | Common-anode 0606 RGB LED (`B1931RGB-20C`) + 3× `330 Ω` | 1 | ~$0.15 |
| `SW1` | Tactile switch (`EVQ-P7C01P` or `TS-1187A`) | 1 | ~$0.10 |
| `Y1` | 32.768 kHz crystal + 2× load caps *(optional)* | 1 | ~$0.25 |
| — | 4-layer PCB (`24 × 38 mm`) + passives (5.1 kΩ ×2, 10 kΩ ×2, MLCCs) | 1 | ~$1.50 |
| **Total** | **Assembled board (excl. 3D-printed shell)** | | **~$11–$13** |

---

## 6. PCB Layout Checklist

1. **4-layer stackup:** `L1` Signals/Components, `L2` Solid GND, `L3` `+3V3_SYS` + QSPI routing, `L4` GND/test pads.
2. **Antenna keep-out:** Zero copper, zero traces, zero silkscreen/enclosure metal within the datasheet keep-out zone under and around the `IRIS-W106-10B` antenna edge; orient module so the antenna edge sits directly on the board perimeter.
3. **Buck loop:** Keep `TLV62569` input cap (`10 µF`), SW node, and `2.2 µH` inductor tight (<3 mm) and away from the module antenna end.
4. **QSPI PSRAM:** Place `APS6404L` within 10 mm of pins `A2–A5 / B3–B4`; length-match `QSPI-RCLK` and `RD0–RD3` within ±2 mm over solid `L2` GND.
5. **USB 2.0:** Route `USB-Dp` (`F1`) / `USB-Dm` (`E1`) as a 90 Ω differential pair with `USBLC6-2SC6` adjacent to `J1`.
