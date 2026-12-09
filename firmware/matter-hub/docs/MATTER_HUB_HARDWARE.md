# MA Wi-Fi Matter Hub — Hardware Design (u-blox IRIS-W106-10B)

Companion to `firmware/matter-hub/` and `:home` / `:home:protocol`.

Dedicated, Wi-Fi-only Matter Controller + OpenThread Border Router built around a
single pre-certified SMD module: **u-blox IRIS-W106-10B** (NXP RW612, 260 MHz
Cortex-M33, 1.2 MB SRAM, 16 MB flash, dual-band Wi-Fi 6, BLE 5.3/5.4, 802.15.4
Thread, integrated dual-band PCB antenna). No Ethernet PHY, no display, no
external USB-UART bridge (native HS USB 2.0 OTG handles flashing/console).

> **Bench prototype first on NXP FRDM-RW612 (~$25)** before ordering a custom PCB;
> `boards/frdm_rw612.overlay` and `boards/iris_w106_hub.overlay` share the exact
> same application code. For the production `IRIS-W106-10B` board, build with
> `ubx_evk_iris_w1@fidelix_16mb/rw612` or `ubx_evk_iris_w1@macronix_16mb/rw612`
> to match the module's 16 MB QSPI flash IC (see Section 7).

---

## 1. Mechanical Target & Form Factor

- **Module size:** `14.6 × 20.9 × 2.1 mm` (`UBX-23002331-R07`).
- **Carrier PCB:** **`35 × 42 mm`**, 4-layer FR4 (`1.6 mm` thick, `JLC04161H-7628`).
  - Centered horizontally on the `35 mm` width, `IRIS-W106-10B` (`14.6 mm` wide) gets **`10.2 mm` of solid ground plane on both sides**, meeting u-blox's recommended **`≥10 mm` lateral ground plane** (`UBX-23003263-R07`).
  - Place `IRIS-W106-10B` at the top (`+Y`) edge opposite USB-C with the **PCB antenna end flush with the top edge** and a **strict copper keep-out across all 4 copper layers** across the top `6.5 mm` antenna region.
- **Manufacturing files:** `hardware/matter_hub.kicad_pcb`, `hardware/netlist.txt`, `hardware/bom_jlcpcb.csv`, `hardware/cpl_jlcpcb.csv`, `hardware/enclosure.scad`.

---

## 2. Block Diagram

```
  USB-C TYPE-C-31-M-12 (5 V, D+/D-)
    ├── CC1 (A5), CC2 (B5) ──► 5.1 kΩ 1% ×2 to GND (USB-C sink)
    ├── USBLC6-2SC6 feed-through (1→6 DP, 3→4 DM, 5=VBUS+100 nF) ──► IRIS-W106 F1/E1/E3
    └── 5 V ──► Diodes AP63203WU-7 (Fixed 3.30 V ±1%, 2 A, 3.8–32 V in / 40 V abs max)
                  │ +3V3_SYS (2.2 µH FXL0420-2R2-M + 2×22 µF 25 V + 10 µF + 100 nF)
                  ▼
        ┌────────────────────────────────────────────┐
        │          u-blox IRIS-W106-10B              │
        │  RW612 · 260 MHz M33 · 1.2 MB RAM · 16 MB  │
        │  Wi-Fi 6 + BLE + Thread · PCB Antenna      │
        └──┬──────────┬──────────┬──────────┬────────┘
           │          │          │          │
     FlexSPI B     GPIO42-44   GPIO51     J1/J2
   (optional DNP)  RGB LED     Button   32.768 kHz
   APS6404L 8MB    (M8/N8/M7)  +ESD D2  Epson XTAL
   (≤84 MHz)      Common Anode  (N4)    +2×18 pF
```

---

## 3. Power Tree (Single 3.3 V Supply)

From `UBX-23002331-R07` Electrical Specifications:
- Supply range (`+Vin` on `H1, H2, H3`): **3.15 V – 3.45 V** (nominal **3.3 V**).
- Peak radio TX draw: **350 mA** (2.4 GHz Wi-Fi 17 dBm), **375 mA** (5 GHz Wi-Fi 17 dBm), plus MCU/calibration bursts → design for **≥1.0 A continuous** with ≥20% margin.
- **Synchronous buck converter (`AP63203WU-7`), not an LDO or 6 V-max buck:** eliminates both LDO heat dissipation (`0.85 W`) and USB-C hot-plug inductive overshoot damage (which can exceed 6 V abs-max on 5.5 V bucks like `TLV62569`).

| Stage | Part (LCSC) | Key Notes |
|---|---|---|
| USB-C receptacle | Korean Hroparts `TYPE-C-31-M-12` (`C165948`) | All 4 `VBUS` (`A4,B4,A9,B9`) tied, all 4 `GND` (`A1,B1,A12,B12`) + 4 `SHIELD` tied, `SBU1/SBU2` (`A8,B8`) NC. Two **5.1 kΩ 1%** resistors (`C25905`) on `CC1`/`CC2` to GND. |
| USB ESD | ST `USBLC6-2SC6` (`C7519`, SOT-23-6) | Feed-through right behind `J1`: Pin `1→6` (`USB_DP`), Pin `3→4` (`USB_DM`), Pin `2=GND`, Pin `5=VBUS` with local `100 nF` cap `C15` (`C1525`). |
| 3.3 V Buck | Diodes **`AP63203WU-7`** (`C780769`, TSOT-23-6) | Fixed **3.30 V ±1%** (3.27–3.33 V typ, safely inside `IRIS-W106`'s `3.15–3.45 V`), 2 A continuous, **3.8–32 V** input (**35 V DC / 40 V 400 ms** abs max), 1.1 MHz with ±6% FSS EMI spread. **Verified DS41326 Rev. 3-2 pinout:** Pin `1=FB` (tied directly to `+3V3_SYS` — no `R8`/`R9` divider), Pin `2=EN` (tied to `VBUS_5V`), Pin `3=VIN` (`VBUS_5V` + `C3` `10 µF`), Pin `4=GND`, Pin `5=SW` (`L1.1`), Pin `6=BST` (`C14` **`100 nF`** to Pin `5 SW`, never to GND). |
| Buck Inductor | cjiang **`FXL0420-2R2-M`** (`C167206`, `4.4×4.2×2.0 mm`) | Molded shielded **2.2 µH ±20%**, **`Isat = 4.0 A max` (5.0 A typ)**, **`Irms = 3.8 A`**, **`DCR ≤ 58 mΩ`**. DS41326 Table 2 specifies 3.9 µH for 12 V in (recommended range 2.2–10 µH); at 5 V USB input and 1.1 MHz, 2.2 µH gives `ΔIL = 0.46 A` (23% of 2 A). Verified alternate: `3.3 µH` `FXL0630-3R3-M` (`C167219`, `Isat = 8.7 A`, `DCR = 22 mΩ`). |
| Bulk Decoupling | `2 × 22 µF` 25 V (`C45783`) + `10 µF` (`C19702`) + `100 nF` (`C1525`) | Matches DS41326 Table 2 (`COUT = 2 × 22 µF`, `CIN = 10 µF`, `CBST = 100 nF`) plus local decoupling at `U1.H1–H3`. |
| I/O Reference | Tie **`L6 (+VIO)` directly to `L8 (+3V3)`** | **Critical:** `L6 (+VIO)` sets GPIO logic level (3.3 V when tied to `L8`, 1.8 V when tied to `L7`). Leaving `L6` floating disables all GPIOs. Bypass with `C10` (`100 nF`). |
| Reset (`PDn`) | `10 kΩ` pull-up (`R3`) to `+3V3_SYS` + `100 nF` (`C8`) to GND on **`L5 (PDn)`** | Clean power-on reset; also routed to Tag-Connect SWD `nRST` (`J2.3`). |

---

## 4. Verified IRIS-W106-10B Pin Connections (`UBX-23002331-R07` / `UBX-23003263-R07`)

### Power & Ground
| IRIS-W106 Pin | Signal | Connection |
|---|---|---|
| `H1, H2, H3` | `+Vin` | `+3V3_SYS` from `AP63203WU-7` (`2×22 µF + 10 µF + 100 nF` adjacent) |
| `L6` | `+VIO` | Short directly to `L8 (+3V3)` (3.3 V GPIO rail) + `C10` `100 nF` |
| `L8` | `+3V3` | Internal 3.3 V output → feeds `L6` (`+VIO`) |
| `L7` | `+1V8` | Internal 1.8 V DC/DC output (`C6` `1 µF` 25 V bypass) |
| `L5` | `PDn` | Active-low reset: `R3` `10 kΩ` to `+3V3_SYS`, `C8` `100 nF` to GND, `J2.3` (`nRST`) |
| **All 54 R07 GND pads** | `GND` | `A15, A19, A20, B15, B16, B20, C3, C15, D14, D15, D16, E14, E15, E16, F5, F6, F7, F8, F9, F10, F11, F14, F15, F16, G1, G2, G3, G14, G15, G16, H5, H6, H7, H8, H9, H10, H11, H14, H15, H16, J14, J15, J16, K14, K15, K16, L3, L15, M15, M16, M20, N15, N19, N20` (48 body pads + 6 IRIS-W106 antenna-extension pads) → solid Layer-2 GND plane with thermal vias |

### Boot & Debug Configuration Straps (`UBX-23003263-R07`)
| IRIS-W106 Pin | Signal | Connection / Rule |
|---|---|---|
| `A7` | `CONFIG11` / `RF_CNTL2` | **`R10` `4.7 kΩ` 1% pull-down to GND** (`C105871`) — enables SWD (`A6`/`B5`) on every reset |
| `N12` | `CONFIG0` / `EXT_REQ` | Exposed **`TP_ISP_BOOT`** test pad + optional DNP **`R11` `4.7 kΩ`** footprint to GND — ground during reset to enter USB/UART `blhost` ISP recovery |
| `M12, N14, M14` | `CONFIG1` (`EXT_GNT`), `CONFIG2` (`EXT_PRI`), `CONFIG3` (`EXT_FRQ`) | **Keep floating** (unconnected) |
| `B6, A8, B7` | `CONFIG5` (`RF_CNTL0`), `CONFIG7` (`RF_CNTL3`), `CONFIG8` (`RF_CNTL1`) | **Strictly NC** (Reserved — do not use) |

### USB 2.0 (Flashing / DFU / CDC Console — No USB-UART IC Needed)
| IRIS-W106 Pin | Signal | Connection |
|---|---|---|
| `F1` | `USB-Dp` | 90 Ω differential pair through `USBLC6-2SC6` feed-through (`U3.1→U3.6`) to USB-C `A6/B6` |
| `E1` | `USB-Dm` | 90 Ω differential pair through `USBLC6-2SC6` feed-through (`U3.3→U3.4`) to USB-C `A7/B7` |
| `E3` | `USB-VBUS` | USB-C 5 V `VBUS_5V` (`C5` `1 µF` 25 V bypass) |
| `F2` | `USB-ID` | Leave NC (device mode) |

### SWD Debug & UART Console (Tag-Connect `TC2050-IDC-NL` = $0 BOM)
| IRIS-W106 Pin | Signal | RW612 GPIO | Connection |
|---|---|---|---|
| `A6` | `SWCLK` | `GPIO[13]` | `J2.4` (`SWCLK`) — enabled by `A7` 4.7 kΩ pull-down |
| `B5` | `SWDIO` | `GPIO[14]` | `J2.2` (`SWDIO`) |
| `L5` | `PDn` | Reset | `J2.3` (`nRST`) |
| `A10` | `FC3-TxD` | `GPIO[26]` | `TP_TX` (3.3 V UART TX) |
| `B9` | `FC3-RxD` | `GPIO[24]` | `TP_RX` (3.3 V UART RX), with **`TP_GND`** adjacent to `TP_TX`/`TP_RX` |

### User Interface (Status RGB LED & Tactile Button)
- **RGB LED (`D1`):** NATIONSTAR **`FM-B2020RGBA-HG`** (`C108793`, Common Anode, SMD-4P `2.1 × 2.1 × 1.0 mm`, `Vf`: R 2.0 V, G 3.0 V, B 3.0 V).
  - Common Anode (`D1.CA`) ties directly to `+3V3_SYS`; each cathode routes through its dedicated current-limiting resistor to the active-low GPIO sink:

| IRIS-W106 Pin | Signal | RW612 GPIO | Connection |
|---|---|---|---|
| `M8` | `GPIO42` | `GPIO[42]` | `R5` (`150 Ω`, `C25082`) → `D1.B_K` (~2.0 mA @ 3.3 V; BLE setup) |
| `N8` | `GPIO43` | `GPIO[43]` | `R6` (`150 Ω`, `C25082`) → `D1.G_K` (~2.0 mA @ 3.3 V; LAN ready) |
| `M7` | `GPIO44` | `GPIO[44]` | `R7` (`470 Ω`, `C23179`) → `D1.R_K` (~2.8 mA @ 3.3 V; error/reset) |
| `N4` | `GPIO51` | `GPIO[51]` | Tactile switch `SW1` (`TS-1187A-B-A-B`, `SW_SPST_5.1x5.1mm`, `C318884`) to GND + ESD diode **`D2`** (`SLPESD3V3L1BA`, `C5122607`) to GND; internal pull-up, 10 s hold = factory reset |

### Optional 8 MB QSPI PSRAM (`APS6404L-3SQR-SN`, SOIC-8 — Populate or DNP)
Include the footprint on every board ($0 PCB cost, DNP by default; order from DigiKey/Mouser ~$0.80 if needed — legacy LCSC code `C261881` is delisted/404).
- **Clock & burst limits (AP Memory datasheet Rev. 2.7):** Configure FlexSPI B for **`≤84 MHz`** in linear burst mode (`109 MHz` max in 32-byte wrapped bursts at 3.3 V ±10%), and enforce **`tCEM ≤ 8 µs`** max CE# low pulse width so internal DRAM self-refresh is never starved.
- **Decoupling:** Fit **`C13` (`1 µF` 25 V X5R, `C52923`)** beside **`C9` (`100 nF`, `C1525`)** right at `U4.8 (VDD)`.

| IRIS-W106 Pin | Signal | RW612 GPIO | APS6404L-3SQR-SN Pin |
|---|---|---|---|
| `A2` | `QSPI-RCLK` | `GPIO[35]` | Pin 6 (`SCLK`) |
| `A5` | `QSPI-RCE` | `GPIO[36]` | Pin 1 (`CE#`, `R4` `10 kΩ` pull-up to `+3V3_SYS`) |
| `B4` | `QSPI-RD0` | `GPIO[38]` | Pin 5 (`SI/SIO0`) |
| `A4` | `QSPI-RD1` | `GPIO[39]` | Pin 2 (`SO/SIO1`) |
| `B3` | `QSPI-RD2` | `GPIO[40]` | Pin 3 (`SIO2`) |
| `A3` | `QSPI-RD3` | `GPIO[41]` | Pin 7 (`SIO3`) |
| — | Power | — | Pin 8 (`VDD` → `+3V3_SYS` + `1 µF` `C13` + `100 nF` `C9`), Pin 4 (`VSS` → GND) |

### Optional 32.768 kHz Sleep Crystal (Free Because RMII Is Unused)
Since Ethernet RMII is omitted, `J1` (`GPIO[22]` / `32k-i`) and `J2` (`GPIO[23]` / `32k-o`) connect to an **EPSON `Q13FC13500004`** (`C32346`, `32.768 kHz`, `12.5 pF CL`, ±20 ppm, `XTAL_3215`) with two **`18 pF` 50 V C0G** load capacitors (`C11`, `C12` — Samsung `CL10C180JB8NNNC`, `C1647`; `CL = (18×18)/(18+18) + ~3.5 pF stray = 12.5 pF`).

---

## 5. Bill of Materials (Live-Verified LCSC Codes — `hardware/bom_jlcpcb.csv`)

Every LCSC SKU below is live-verified on `lcsc.com` and matches `hardware/bom_jlcpcb.csv` and `hardware/cpl_jlcpcb.csv` 100%:

| Ref | Part | Manufacturer / MPN | LCSC | Qty | Est. Cost |
|---|---|---|---|---|---|
| `U1` | RW612 Tri-Radio Module (16 MB Flash, PCB Ant) | u-blox `IRIS-W106-10B` | *(DigiKey/Mouser)* | 1 | ~$7.50 |
| `U2` | Fixed 3.30 V 2 A Sync Buck (3.8–32 V in, TSOT-23-6) | Diodes `AP63203WU-7` | `C780769` | 1 | ~$0.40 |
| `U3` | USB 2.0 ESD Protection Array (SOT-23-6) | ST `USBLC6-2SC6` | `C7519` | 1 | ~$0.15 |
| `U4` | 8 MB QSPI PSRAM 3.3 V (SOIC-8, Optional DNP) | AP Memory `APS6404L-3SQR-SN` | *(DNP / DigiKey)* | 0 | ~$0.80 opt |
| `J1` | USB-C 16-pin Receptacle (USB 2.0) | Korean Hroparts `TYPE-C-31-M-12` | `C165948` | 1 | ~$0.30 |
| `L1` | 2.2 µH Shielded Molded Inductor (Isat 4.0 A, 58 mΩ) | cjiang `FXL0420-2R2-M` | `C167206` | 1 | ~$0.21 |
| `D1` | Common-Anode RGB LED (`2.1×2.1 mm`, Vf 2/3/3 V) | NATIONSTAR `FM-B2020RGBA-HG` | `C108793` | 1 | ~$0.08 |
| `D2` | 3.3 V Bidirectional ESD Diode (`SOD-323`, `BTN_USER`) | Slkor `SLPESD3V3L1BA` | `C5122607` | 1 | ~$0.04 |
| `SW1` | Tactile Switch (`5.1×5.1 mm`, 160 gf, SPST) | XKB `TS-1187A-B-A-B` | `C318884` | 1 | ~$0.02 |
| `Y1` | 32.768 kHz Crystal (`12.5 pF CL`, `XTAL_3215`) | EPSON `Q13FC13500004` | `C32346` | 1 | ~$0.15 |
| `R1–R2` | 5.1 kΩ 1% 0402 (`CC1/CC2`) | UNI-ROYAL `0402WGF5101TCE` | `C25905` | 2 | ~$0.01 |
| `R3–R4` | 10 kΩ 1% 0402 (`PDn`, `QSPI_CE`) | UNI-ROYAL `0402WGF1002TCE` | `C25744` | 2 | ~$0.01 |
| `R5–R6` | 150 Ω 1% 0402 (`LED_B`, `LED_G`) | UNI-ROYAL `0402WGF1500TCE` | `C25082` | 2 | ~$0.01 |
| `R7` | 470 Ω 1% 0603 (`LED_R`) | UNI-ROYAL `0603WAF4700T5E` | `C23179` | 1 | ~$0.01 |
| `R10` (`R11` DNP) | 4.7 kΩ 1% 0402 (`A7` SWD PD; `N12` ISP DNP) | YAGEO `RC0402FR-074K7L` | `C105871` | 1 | ~$0.01 |
| `C1–C2` | 22 µF 25 V X5R 0805 (`AP63203 COUT`) | Samsung `CL21A226MAQNNNE` | `C45783` | 2 | ~$0.08 |
| `C3–C4` | 10 µF 10 V X5R 0603 (`VIN CIN`, `+3V3_SYS`) | Samsung `CL10A106KP8NNNC` | `C19702` | 2 | ~$0.04 |
| `C5–C6, C13` | 1 µF 25 V X5R 0402 (`VBUS`, `+1V8`, `U4 VDD`) | Samsung `CL05A105KA5NQNC` | `C52923` | 3 | ~$0.02 |
| `C7–C10, C14–C15` | 100 nF 16 V X7R 0402 (decoupling, `C_BST`, `U3 VBUS`) | Samsung `CL05B104KO5NNNC` | `C1525` | 6 | ~$0.02 |
| `C11–C12` | 18 pF 50 V C0G 0603 (`Y1` crystal load caps) | Samsung `CL10C180JB8NNNC` | `C1647` | 2 | ~$0.01 |
| `J2` | Tag-Connect 6-pin SWD Pads (`TC2050-IDC-NL`) | PCB Footprint `NO-PART` | — | 0 | $0.00 |
| — | 4-layer PCB (`35 × 42 mm`, `1.6 mm`, `JLC04161H-7628`) | JLCPCB | — | 1 | ~$1.50 |
| **Total** | **Assembled board (excl. 3D-printed shell & opt. PSRAM)** | | | | **~$10.50–$12** |

---

## 6. PCB Layout Checklist

1. **4-layer stackup (`35 × 42 mm`):** `L1` Signals/Components, `L2` Solid GND (below top `6.5 mm` keep-out, giving `10.2 mm` lateral GND wings on both sides of `U1`), `L3` `+3V3_SYS` + QSPI routing, `L4` GND/test pads.
2. **Antenna keep-out:** Zero copper, zero traces, zero vias, zero metal enclosure fasteners within the top `6.5 mm` (`Y = 79.0..85.5 mm`) across all 4 copper layers; orient `IRIS-W106-10B` with its antenna edge flush with the top edge.
3. **AP63203WU-7 buck loop:** Place `C3` (`10 µF`) directly adjacent to Pin 3 (`VIN`) / Pin 4 (`GND`), keep `C14` (`100 nF`) tightly across Pin 6 (`BST`) and Pin 5 (`SW`), keep `SW` copper compact into `L1` (`FXL0420-2R2-M`), sense Pin 1 (`FB`) quietly at `C1`/`C2` (`2 × 22 µF`), and stitch thermal/GND vias under `U2` and `C1`–`C3` (located in the bottom-right quadrant away from the antenna).
4. **QSPI PSRAM:** Place `U4` (`APS6404L-3SQR-SN`) within 10 mm of pins `A2–A5 / B3–B4` with `C13` (`1 µF`) + `C9` (`100 nF`) directly at Pin 8 (`VDD`); length-match `QSPI_CLK` and `QSPI_D0–D3` within ±2 mm over solid `L2` GND and keep FlexSPI B clock ≤84 MHz (linear burst).
5. **USB 2.0:** Route `USB_DP`/`USB_DM` straight through `USBLC6-2SC6` (`1→6`, `3→4`) immediately behind `J1` as a 90 Ω differential pair with zero stubs, and place `C15` (`100 nF`) right at `U3.5` (`VBUS`) and `U3.2` (`GND`).
6. **Testability & ESD:** Place `D2` (`SLPESD3V3L1BA`) right beside `SW1` (`TS-1187A-B-A-B`), group `TP_TX`, `TP_RX`, and `TP_GND` together on a 2.5 mm pitch, and expose `TP_ISP_BOOT` (`U1.N12`) + DNP `R11` for unbricking via `blhost`.

---

## 7. Firmware Build Target (`boards/iris_w106_hub.overlay`)

`boards/iris_w106_hub.overlay` enables `&hsgpio1` (`status = "okay";`) for the RGB LED (`GPIO42–44`) and user button (`GPIO51`). Because `IRIS-W106-10B` carries **16 MB** of internal QSPI flash (either Fidelix `FM25Q128A` or Macronix `MX25L12845G` depending on module build lot) rather than `frdm_rw612`'s 64 MB flash, select the matching Zephyr IRIS-W10 revision:

```bash
# Fidelix 16 MB flash (FM25Q128A — modules built 2023W46+):
west build -b ubx_evk_iris_w1@fidelix_16mb/rw612 firmware/matter-hub -- \
  -DDTC_OVERLAY_FILE=boards/iris_w106_hub.overlay

# Macronix 16 MB flash (MX25L12845G — earlier lots):
west build -b ubx_evk_iris_w1@macronix_16mb/rw612 firmware/matter-hub -- \
  -DDTC_OVERLAY_FILE=boards/iris_w106_hub.overlay
```
