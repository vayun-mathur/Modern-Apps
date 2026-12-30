# FindFamily AirTag-Shaped UWB + BLE Tag — Hardware Design

Companion to `docs/hardware/findfamily-uwb-tracker-design.md` and `firmware/findfamily-tracker/`.

Goal: fit a **Qorvo UWB (FiRa 802.15.4z ch 5/9)** + **Nordic BLE 5 MCU** tracker
(crowd-finding BLE extended beacon + Android FiRa UWB precision finding + piezo
buzzer + accelerometer + CR2032 coin cell) into the **Apple AirTag envelope
(`31.9 mm Ø × 8.1 mm` thick)** using pre-certified modules rather than bare-chip
RF design.

---

## 1. Mechanical Reality Check (Module Fit Inside 31.9 mm AirTag)

An Apple AirTag is **`31.9 mm` outer diameter × `8.0 mm` nominal height**. With a
`1.45 mm` radial enclosure wall, the usable circular PCB is **`29.0 mm Ø`**
(radius `14.5 mm`).

| Architecture | Modules & Verified Dimensions | Diagonal / PCB Fit (29 mm Ø) | Z-Stack w/ CR2032 (`3.2 mm`) | Verdict |
|---|---|---|---|---|
| **Option 1 (Recommended): Single Combo Module** | **Murata Type 2AB (`LBUA5QJ2AB-828`)**: Qorvo `QM33120W` + Nordic `nRF52840` + **internal ST `LIS2DW12`** + clocks + FCC ID `VPYLB2AB` — **`10.5 × 8.3 × 1.44 mm`** | `13.38 mm` diagonal — **fits easily** with room for 2 PCB antennas, `PKMCS0909E4000-R1` piezo (`9×9×1.9 mm`), `PAM8904JER`, `TPS63900`, `4× 100 µF` 1206 MLCC bank, and `B3U-1000P` switch | `0.6` (door) + `3.35` (CR2032+preload) + `0.8` (PCB) + `2.4` (clears `1.9 mm` piezo) + `0.95` (dome wall) = **`8.1 mm`** | **Best fit for true AirTag shape.** Uses VPYLB2AB-certified PCB antennas (`WB003` + `JS-1055`) with 0402 π-match footprints. |
| **Option 2: Two Built-in-Antenna Modules** | **Qorvo `DWM3000`** (`DW3110` + ceramic UWB antenna, **`23.0 × 13.0 × 2.9 mm`**) + **u-blox `ANNA-B402`** (`nRF52833` + built-in BLE antenna, **`6.5 × 6.5 × 1.2 mm`**) *(or Insight SiP `ISP1807` `nRF52840`, `8.0 × 8.0 × 1.0 mm`)* | DWM3000 sits at `y = -6.0..+7.0 mm` (chord width `25.4 mm > 23.0 mm`); ANNA-B402 sits at `y = -13.2..-6.7 mm` (chord width `12.0 mm > 6.5 mm`) — **fits 29.0 mm Ø!** | `0.6 + 3.35 + 0.8 + 3.2 + 0.85` = **`8.8 mm`** (~0.8 mm taller than AirTag) | **Best zero-RF-tuning option** if you want zero external antennas/matching networks and can accept `8.8 mm` height. |
| **Option 3 (Does NOT Fit AirTag)** | **Qorvo `DWM3001C`** (`DW3110` + `nRF52833` + antennas + LIS2DH12, **`27.0 × 19.13 × 3.2 mm`**) | **`33.09 mm` diagonal > `31.9 mm` AirTag OD!** | `> 9.0 mm` | **Rejected for AirTag shell.** Only fits a larger `~36 mm Ø × 9.5 mm` puck. |

> **Why Option 1 (`Murata Type 2AB`) wins for an AirTag clone:** It integrates
> **Qorvo `QM33120W`** (FiRa 802.15.4z UWB ch 5/9), **Nordic `nRF52840`** (1 MB
> flash / 256 kB RAM), **and an ST `LIS2DW12` 3-axis accelerometer** into a
> single **`10.5 × 8.3 × 1.44 mm`** resin-molded SiP. Removing the external
> accelerometer frees ~16 mm² of PCB area and drops standby draw, leaving
> generous room for clean orthogonal BLE and UWB antenna keep-outs, a `9×9 mm`
> piezo buzzer, and the low-leakage MLCC pulse-reservoir bank.
>
> **If you specifically want zero antenna tuning (two discrete modules):** build
> **Option 2 (`DWM3000` + `ANNA-B402` or `ISP1807`)** — exact chord geometry and
> wiring for **both** Option 1 and Option 2 are given below.

---

## 2. The CR2032 + UWB Power Problem (Critical!)

A **CR2032** (`3.0 V` nominal, `~225 mAh`, `20.0 × 3.2 mm`) gives ~1 year of
BLE crowd-finding (~15–25 µA average budget), **but** a CR2032 has `10–30 Ω`
internal impedance (rising to `50+ Ω` when cold or half-used). A bare CR2032
**cannot** directly supply Murata Type 2AB's **`41.9–61.2 mA`** peak UWB TX/RX
bursts (or `DWM3000`'s bursts) without browning out below Type 2AB's **`2.5 V`**
minimum supply voltage.

**Mandatory Power Tree (Option 1 — Murata Type 2AB):**

```
  CR2032 (2.0–3.2 V, 225 mAh)
    │  (Keystone 110TR 3.2 mm SMD side-rim leaf = + contact; B.Cu 14 mm ENIG pad = - contact)
    ▼
  TI TPS63900DSKR Buck-Boost (75 nA Iq, 1.8–5.5 V in → 3.0 V out, 400 mA)
    │  [EN=SEL=VBAT_RAW; CFG1=20.5 kΩ (VO2=3.0V), CFG2=1.87 kΩ (ILIM=25mA), CFG3=13.3 kΩ (VO1=3.0V)]
    │  [C5/C6 = 22 µF 6.3 V X5R 0603 (≥5 µF in / ≥10 µF out effective @ 3.0 V DC bias)]
    ▼
  Pulse Reservoir: 4× 100 µF / 6.3 V X5R 1206 MLCC (CL31A107MQHNNNE, LCSC C15008)
    │  (<0.2 µA total DC leakage; ~220+ µF effective @ 3.0 V → <0.35 V droop on 61.2 mA
    │   burst w/ 25 mA ILIM, staying >2.65 V vs 2.5 V Type 2AB min!)
    ├──► Murata Type 2AB (VDD1/VDD2/VDDMCU = 3.0 V; internal LIS2DW12; internal DC/DC enabled)
    └──► Diodes PAM8904JER (U-QFN3030-16) 3× Boost Driver → Murata PKMCS0909E4000-R1 piezo (off unless ringing)
```

- **Why `TI TPS63900DSKR` (`75 nA` Iq, LCSC `C1518762`) instead of `TPS63802` (`11 µA` Iq):**
  On a `225 mAh` CR2032, `11 µA` regulator Iq alone burns **~96 mAh/year (43% of
  the entire battery!)**. `TPS63900`'s `75 nA` Iq burns `< 0.7 mAh/year` AND its
  programmable **`ILIM = 25 mA`** (`CFG2 = 1.87 kΩ 1%`) prevents coin-cell sag
  while refilling the output reservoir between UWB ranging frames.
- **Exact `TPS63900DSKR` (`U2`, WSON-10 `2.5×2.5 mm`) Pinout (`TI SLVSET3D` Tables 7-2 & 7-3):**
  - `Pin 1 (EN)` → `VBAT_RAW`
  - `Pin 2 (SEL)` → `VBAT_RAW` (selects `VO(2) = 3.0 V`)
  - `Pin 3 (CFG1)` → **`20.5 kΩ 1%`** (`R5`, 0402) to `GND` (`VO(2) = 3.0 V`)
  - `Pin 4 (CFG2)` → **`1.87 kΩ 1%`** (`R6`, 0402) to `GND` (`ILIM = 25 mA`)
  - `Pin 5 (CFG3)` → **`13.3 kΩ 1%`** (`R7`, 0402) to `GND` (`VO(1) = 3.0 V`)
  - `Pin 6 (VOUT)` → `+3V0_RAIL` (`C6 = 22 µF 6.3 V X5R 0603` local output cap)
  - `Pin 7 (LX2)` → `L1.2` (`DFE201610E-2R2M=P2`, `2.2 µH`, LCSC `C337891`)
  - `Pin 8 (GND)` + `EPAD` → `GND`
  - `Pin 9 (LX1)` → `L1.1`
  - `Pin 10 (VIN)` → `VBAT_RAW` (`C5 = 22 µF 6.3 V X5R 0603` local input cap)
- **Why 4× `100 µF 6.3 V X5R 1206` MLCC (`CL31A107MQHNNNE`, LCSC `C15008`) instead of polymer tantalum:**
  Polymer tantalums (e.g. `220 µF` Case A) leak up to `~140–280 µA` each — draining
  a CR2032 in weeks! Four `1206` `100 µF 6.3 V X5R` MLCCs have **`< 0.2 µA` total
  DC leakage**, retain **`~220+ µF` effective capacitance at `3.0 V` DC bias**
  (much better DC-bias retention than 0805), and sit at `≤ 1.8 mm` max height.
  During a `61.2 mA` peak UWB burst with `25 mA` `ILIM` (`36.2 mA` net from caps
  for `~1.5–2 ms`), droop is `ΔV = I·Δt/C ≈ 0.25–0.33 V` (`< 0.35 V`), keeping
  `+3V0_RAIL` safely above **`2.65 V > 2.5 V`** Type 2AB minimum.
- **High-Side Gated `VBAT` Sense (Zero ESD Back-Powering):**
  A low-side-only NFET divider leaves `R3 (100 kΩ)` permanently connected from
  `VBAT_RAW` to `P0.28/AIN4` whenever `VBAT_RAW > VDD`, forward-biasing the MCU's
  upper ESD clamp diode during startup/BOR and leaking current in sleep. Instead,
  **`Q2` (`AO3401A`, P-FET, LCSC `C15127`)** gates the **high side** between
  `VBAT_RAW` and `R3 (100 kΩ)`, pulled OFF by **`R_PU (1 MΩ)`** to `VBAT_RAW` and
  pulled ON by **`Q1` (`BSS138`, LCSC `C52895`)** driven from `P0.30`, with
  **`R4 (100 kΩ)`** tied directly to `GND`. Standby draw is `0 nA`, `AIN4` sits
  cleanly at `0 V` when idle, and BOR is unaffected.

---

## 3. Option 1 Detail: Murata Type 2AB (`LBUA5QJ2AB-828`) — Recommended

### Key Module Specs (from Murata `SP-2AB-828_I` & `AN-ZZ2AB-001`)
- **Silicon:** Qorvo `QM33120W` (802.15.4z FiRa UWB ch 5 & 9, STS) + Nordic `nRF52840` (BLE 5.2, 1 MB flash, 256 kB RAM, USB) + **internal ST `LIS2DW12` 3-axis accelerometer** — SPI (UWB) and I²C (accel) are wired **internally** inside the `10.5 × 8.3 × 1.44 mm` package!
- **Internal Accelerometer (`LIS2DW12`) Pin Mapping:** `P0.19` (SCL, pin 30), `P0.22` (SDA, pin 29), `P1.03` (CS), `P1.00` (SA0), `P1.01` (INT1), `P1.04` (INT2). No external accelerometer (`U3`), decoupling cap (`C8`), or I²C pull-ups (`R1`, `R2`) are placed on the board.
- **Supply Voltage & Peak Current:** **`2.5–3.6 V` (typ `3.0 V`)**; peak UWB TX/RX current **`41.9–61.2 mA`** (NOT `1.8–3.3 V` / `80–130 mA`).
- **Certification:** FCC Single Modular Approval **`FCC ID: VPYLB2AB`**, IC `772C-LB2AB`, BT QDID `138767`, approved under **FCC Part 15.519 (handheld UWB)**.
- **Antennas & Mandatory `AN-ZZ2AB-001` §7 RF Layout Rules:**
  - Certified antennas under `VPYLB2AB` §15.3 (avoiding C2PC):
    - `ANT1` (Pin 37, UWB ch 5/9): Qorvo **`WB003`** PCB antenna on the **North** edge (`≥ 7.5 mm` battery-free radial clearance with CR2032 shifted to `(-1.0, -3.0)` mm).
    - `BT_ANT` (Pin 17, 2.4 GHz BLE): Murata **`JS-1055_2AB_EVB_Layout.dxf`** PCB antenna on the **East** edge (`90°` orthogonal to `ANT1`, clear of the south-west-shifted CR2032).
  - **0402 π-match footprints:** Both `BT_ANT` (`C_BT1`, `R_RF1` [0 Ω default], `C_BT2`) and `ANT1` (`C_UWB1`, `R_RF2` [0 Ω default], `C_UWB2`) include 0402 shunt-series-shunt pads for VNA tuning.
  - **`ANT2` (Pin 27) Termination:** Must **NOT** be left floating — terminate `U1.27 (ANT2)` directly to `GND` via a **`49.9 Ω 1% 0402`** RF resistor (`R_TERM`, `C25120`).
  - **Mandatory `AN-ZZ2AB-001` §7 Stackup & Solder-Mask Rule:** On a `0.8 mm` 4-layer PCB, **void L2 (`In1.Cu`) directly under all 50 Ω RF traces** (`BT_ANT` and `ANT1`) so the RF reference ground plane sits **`≥ 0.45 mm`** below L1 (referencing L3 `In2.Cu` or L4 `B.Cu` for a wide, low-loss 50 Ω microstrip), and **remove solder mask (`F.Mask` opening) over the 6.5/8 GHz UWB 50 Ω trace** to minimize dielectric loss and dispersion.
  - *Portable use note (§15.4):* `VPYLB2AB`'s modular grant was filed for mobile (`≥20 cm`) separation; a commercial pocket/keychain tag still needs a §2.1093 portable SAR-exemption check (and standard Part 15B host verification), though both UWB and BLE transmit well below SAR test exclusion thresholds.

### Pin Connections (`LBUA5QJ2AB-828`)
| Type 2AB Pin | Signal | Connection |
|---|---|---|
| `44 (VDD1)`, `43 (VDD2)`, `46 (VDDMCU)` | Power (`2.5–3.6 V`, typ `3.0 V`) | `+3V0_RAIL` from `TPS63900` + `4× 100 µF` 1206 MLCC bank + `100 nF` (`C7–C9`) per pin |
| `45 (VUSB)` | USB VBUS | NC (CR2032 build) |
| `1, 16, 18, 19, 23, 26, 28, 31, 36, 38, 41, 47, 53, 62, 72–97` | `GND` | Solid Layer-2 ground plane (all 40 GND pads including RF grounds `18, 19, 38`) |
| `17 (BT_ANT)` | 2.4 GHz RF | 50 Ω trace (L2 voided) → 0402 π-match (`C_BT1`, `R_RF1`, `C_BT2`) → East `JS-1055` BLE PCB antenna |
| `37 (ANT1)` | UWB RF1 | 50 Ω trace (L2 voided, `F.Mask` open) → 0402 π-match (`C_UWB1`, `R_RF2`, `C_UWB2`) → North `WB003` UWB PCB antenna |
| `27 (ANT2)` | UWB RF2 | Terminated to `GND` via `49.9 Ω 1% 0402` (`R_TERM`, LCSC `C25120`) |
| `24 (SWDCLK)`, `25 (SWDIO)`, `35 (P0.18/nRESET)` | Debug/Flash | 5-pad `1.27 mm` pogo edge pads `J1` (`SWDIO`, `SWDCLK`, `nRST`, `+3V0_RAIL`, `GND`) |
| Internal `LIS2DW12` (`P0.19/30` SCL, `P0.22/29` SDA, `P1.03` CS, `P1.00` SA0, `P1.01` INT1, `P1.04` INT2) | Accelerometer | Internal to Murata Type 2AB (motion wake / anti-stalking; zero external parts) |
| `56 (P0.13)` | Button `SW1` | Omron `B3U-1000P` (`3.0×2.5×1.6 mm`, LCSC `C231329`) top-push tactile switch to GND |
| `54 (P0.12)`, `55 (P0.11)` | Piezo PWM + EN | `PAM8904JER` (`U-QFN3030-16` `3.0×3.0 mm`): `DIN`=`P0.12`, `EN1`+`EN2`=`P0.11` (3× boost / shutdown), `C10`/`C11`=`1 µF 25 V`, `C12`/`C13`=`2.2 µF 16 V` → `BZ1` (`PKMCS0909E4000-R1`) |
| `7 (P0.28/AIN4)`, `6 (P0.30)` | VBAT sense | `P0.30` → `Q1 (BSS138)` pulls down `Q2 (AO3401A)` gate (`1 MΩ` pull-up to `VBAT_RAW`), gating high-side `R3 (100 kΩ)` into `AIN4` + `R4 (100 kΩ)` to `GND` |

### `PAM8904JER` (`U4`, `U-QFN3030-16`, `3.0 × 3.0 mm`) Pinout (`Diodes DS37246`)
| Pin | Name | Connection |
|---|---|---|
| `1`, `2` | `EN1`, `EN2` | Both tied to `U1.55 (P0.11)` (`11` = 3× boost 9 Vpp diff; `00` = `<1 µA` shutdown) |
| `3` | `DIN` | `U1.54 (P0.12)` (4 kHz PWM square wave) |
| `5`, `11` | `CN1`, `CP1` | `C10`: `1 µF 25 V X5R 0402` (`CL05A105KA5NQNC`, `C52923`; ≥10 V required) |
| `10`, `14` | `CN2`, `CP2` | `C11`: `1 µF 25 V X5R 0402` (`CL05A105KA5NQNC`, `C52923`; ≥16 V required) |
| `13` | `VOUT` | `C12`: `2.2 µF 16 V X5R 0603` (`CL10A225KO8NNNC`, `C23630`) to `GND` |
| `15` | `VIN` | `+3V0_RAIL` + `C13`: `2.2 µF 16 V X5R 0603` (`CL10A225KO8NNNC`, `C23630`; ≥10 V required) to `GND` |
| `6`, `EPAD` | `GND` | `GND` |
| `7`, `9` | `VO2`, `VO1` | `BZ1` (`PKMCS0909E4000-R1`, `±12.5 Vo-p max`) |
| `4, 8, 12, 16` | `NC` | No connect |

### Mechanical Stackup (`airtag_shell.scad` — `31.9 × 8.1 mm` AirTag Shell)
- Bottom twist-off door (`bot_wall`): `0.60 mm` (3× bayonet tabs with vertical lead-in channels + 18° twist-lock grooves)
- Bottom of PCB: bare `CR2032` (`20.0 mm Ø × 3.20 mm`) + `0.15 mm` preload = `3.35 mm`, offset to **`(-1.0, -3.0)` mm** (south-west) for **`≥ 7.5 mm`** battery-free radial clearance at the North UWB antenna; positive rim contacted by **`Keystone 110TR`** (`3.5×3.5×3.2 mm` gold-plated SS SMD side-rim leaf contact, zero Z overhang; replaces oversized `30.73 mm` `Keystone 3002`), negative face on `14.0 mm Ø` `B.Cu` ENIG pad
- 4-layer circular PCB (`29.0 mm Ø`): `0.80 mm`
- Top component cavity (`27.8 mm Ø`): `2.40 mm` — clears **`PKMCS0909E4000-R1` (`1.90 mm` max)** with `0.50 mm` acoustic gap, `1206` MLCCs (`1.80 mm` max), `B3U-1000P` (`1.60 mm` + integrated top-dome compliant button plunger with `0.10 mm` pre-clearance), and Murata Type 2AB (`1.44 mm`)
- Top shell dome roof (ABS/PC/PETG, RF-transparent): `0.95 mm` at crown (`≥ 0.83 mm` at cavity edge)
- **Total assembled height:** `0.60 + 3.35 + 0.80 + 2.40 + 0.95` = **`8.10 mm`** (`0.1 mm` over Apple AirTag's `8.0 mm`, zero internal collisions!)

---

## 4. Option 2 Detail: Two Built-in-Antenna Modules (`DWM3000` + `ANNA-B402` or `ISP1807`)

Choose this if you want **zero external antennas and zero RF matching networks**
(both modules ship pre-tuned with onboard antennas and FCC certification). Note
that Option 2 requires an external accelerometer (`LIS2DH12TR`) because neither
`DWM3000` nor `ANNA-B402` integrates one.

### Circular PCB Geometry (`29.0 mm Ø` inside `31.9 mm` AirTag OD)
```
              .-""""""""-.
           .'    +Y       '.
          /   [ DWM3000 ]   \    DWM3000: 23.0 × 13.0 × 2.9 mm
         |   23.0 x 13.0mm   |   y = -6.0 .. +7.0 mm (chord @ +7 = 25.4 mm)
         |   (UWB ant ↑ +Y)  |   Keep copper clear under ceramic UWB ant!
         |                   |
          \ [ANNA]  [piezo] /    ANNA-B402: 6.5 × 6.5 × 1.2 mm (y = -13.2..-6.7)
           '.6.5x6.5  cap .'     (or ISP1807 8.0×8.0mm) + TPS63900 + LIS2DH12
              '-........-'
  Back side: CR2032 (20.0 mm Ø × 3.2 mm) shifted to y = -3.0 mm so metal coin cell
  keeps >= 7.5 mm north radial clearance from DWM3000's ceramic UWB antenna edge.
```

### Wiring (`ANNA-B402` nRF52833 or `ISP1807` nRF52840 ↔ `DWM3000`)
| Signal | Nordic Module GPIO | DWM3000 Pin | Notes |
|---|---|---|---|
| `SPI_SCK` | `P0.04` | Pin 20 (`SPICLK`) | Up to 36 MHz SPIM |
| `SPI_MOSI` | `P0.05` | Pin 18 (`SPIMOSI`) | |
| `SPI_MISO` | `P0.06` | Pin 19 (`SPIMISO`) | |
| `SPI_CSn` | `P0.07` | Pin 17 (`SPICSn`) | Active-low |
| `UWB_IRQ` | `P0.08` | Pin 22 (`IRQ`) | GPIOTE wakeup |
| `UWB_RSTn` | `P0.11` | Pin 3 (`RSTn`) | Open-drain only (never drive high!) |
| `UWB_WAKEUP` | `P0.12` | Pin 2 (`WAKEUP`) | Wake DW3110 from deep sleep |
| `VDD` | `VDD` (`3.0 V`) | Pin 6 (`VDD3V3`), Pin 7 (`VDD1`) | Fed by `TPS63900` + `4× 100 µF` 1206 MLCC bank |

### Option 2 Trade-offs vs Option 1
- **Pros:** Zero external RF matching; direct drop-in with the existing `DW3110` driver in `firmware/findfamily-tracker/` (`nRF52833` in `ANNA-B402` matches `DWM3001CDK` silicon identically, or `nRF52840` in `ISP1807` doubles flash/RAM).
- **Cons:** Total height is **`~8.8 mm`** (thicker than AirTag because `DWM3000` is `2.9 mm` tall vs Type 2AB's `1.44 mm`) and needs an external `LIS2DH12TR`.

---

## 5. BOM Comparison (Qty 10–25)

| Component | Option 1 (`Murata Type 2AB`) | Option 2 (`DWM3000` + `ANNA-B402`) |
|---|---|---|
| UWB + BLE core | Murata `LBUA5QJ2AB-828` (~$14–$18, includes `LIS2DW12`) | Qorvo `DWM3000` (~$11) + u-blox `ANNA-B402` (~$6.50) |
| Antennas | `WB003` + `JS-1055` PCB copper ($0) + 0402 π-match (~$0.05) | Built into both modules ($0) |
| Power (`TPS63900DSKR` + `4× 100 µF` 1206 MLCC + `22 µF` + `2.2 µH` + E96) | ~$1.90 | ~$1.90 |
| Peripherals (`PAM8904JER`, `PKMCS0909E4000-R1`, `B3U-1000P`, `AO3401A`+`BSS138`) | ~$2.10 | ~$2.60 (adds external `LIS2DH12TR`) |
| `29 mm Ø` 4-layer `0.8 mm` PCB + `Keystone 110TR` + `CR2032` | ~$2.50 | ~$2.50 |
| **Total BOM (excl. enclosure)** | **~$21–$25** | **~$24.50** |

---

## 6. Enclosure & RF Layout Rules (AirTag Form Factor)

1. **Never put metal over the antennas:** Keep the CR2032 on the bottom side shifted to `(-1.0, -3.0)` mm so the North UWB antenna keep-out has **`≥ 7.5 mm`** battery-free radial clearance and the East BLE antenna keep-out stays clear of the coin cell; keep the top shell pure ABS/PC/PETG (no carbon-filled or metallic filament!).
2. **Orthogonal antennas & `AN-ZZ2AB-001` §7 stackup:** Place the 6.5/8 GHz UWB antenna (`WB003`, North) and 2.4 GHz BLE antenna (`JS-1055`, East) `90°` orthogonal with all-layer copper keep-outs, **void L2 (`In1.Cu`) under both 50 Ω RF feed traces** (`≥ 0.45 mm` to reference ground on a `0.8 mm` 4-layer board), **remove solder mask (`F.Mask`) over the UWB feed trace**, and terminate unused `ANT2` (pin 27) with `49.9 Ω` (`R_TERM`).
3. **Pogo-pad flashing:** Omit pin headers to stay at `8.1 mm`—expose 5 gold test pads (`J1`: `SWDIO`, `SWDCLK`, `nRST`, `+3V0_RAIL`, `GND`) on the NW PCB perimeter for a spring-pin jig.
4. **Firmware compatibility:** Both Option 1 (`QM33120W` + `nRF52840` + internal `LIS2DW12`) and Option 2 (`DW3110` + `nRF52833`/`nRF52840`) run the exact Zephyr firmware in `firmware/findfamily-tracker/` (`TrackerBle` 35-byte BLE 5 extended beacon + GATT binding + FiRa responder over Qorvo's `dw3xxx` / `qm33` driver)—only the board overlay (`boards/*.overlay`) changes between them.
