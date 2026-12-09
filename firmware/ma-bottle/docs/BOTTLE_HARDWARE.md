# MA Smart Water Bottle — Open Hardware Design (IP67 Smart Lid)

Companion to `firmware/ma-bottle/` and `:things` (`MaBottleProtocol.kt`, `BleManager.kt`).

Goal: build an **open-hardware, cloud-free IP67 smart bottle lid** that threads onto
standard **53 mm wide-mouth insulated stainless-steel bottles** (Hydro Flask, Nalgene,
Takeya, ThermoFlask wide-mouth) and measures:

- **Water level & sip volume (`±10–20 mL` realistic liquid accuracy):** ST **`VL53L8CXV0GC/1`**
  8×8 multizone histogram 940 nm Time-of-Flight sensor (`DS14161`) mounted on the lid underside
  behind an opaque dual-aperture optical septum and sealed optical-grade polycarbonate window,
  running ST's **`AN6271` / `STSW-IMG039`** center-zone specular-peak liquid-level algorithm.
  Unlike single-zone sensors (`VL53L4CD`), multizone histogram selection isolates the center
  perpendicular water return from `53 mm` bottle sidewalls and shiny stainless bottoms.
- **Zero-false-sip motion gating:** ST **`LIS2DH12TR`** ultra-low-power 3-axis
  accelerometer (`2 µA` @ 10 Hz, `CS = SA0 = +3V0_RAIL` → `0x19`, `0 nA` SA0 leakage) wakes
  the MCU via low-power GPIOTE PORT SENSE (`sense-edge-mask` on `P0.08`) and waits until the
  bottle is returned **signed upright (`+Z ≥ 920 mg`) and still for ≥ 2.0 s** before powering
  the `VL53L8CX` for a ranging burst.
- **Water / headspace temperature:** Waterproof `10 kΩ` NTC thermistor (`B = 3435 K`)
  potted into a food-grade 316L stainless thermal slug, gated by an NFET (`0 nA` standby).
- **Optional water quality (TDS):** 2-pin 316L stainless steel probe excited with a
  capacitively-coupled (`10 µF` X5R + `1 MΩ` DC bleed) **1 kHz bipolar AC square wave**
  (zero DC electrolysis / corrosion).
- **Open BLE 5.1 GATT protocol:** Pre-certified Nordic module (**`u-blox ANNA-B402-00B`**
  `nRF52833` 56-pad LGA primary, or **`Insight SiP ISP1807`** `nRF52840` alternative),
  advertising `MA-Bottle-XXXX` with service UUID `7d3e2001-8c4a-4b1e-9a2d-5e6f7a8b9c0d`.

> **Thermal Safety Limit — HAND-WASH ONLY (`< 60 °C`):**
> Although the `ANNA-B402` module is rated to `+105 °C`, the **`250 mAh` LiPo pouch cell**
> is strictly limited to **`0–45 °C` charging** (enforced by `BQ25101` JEITA `TS` + `10 kΩ`
> NTC `TH2`) and **`< 60 °C` storage / wash temperature**, and the `VL53L8CX` / `LIS2DH12TR`
> sensors max out at `+85 °C`. **Never place the smart lid in a dishwasher or seal it over
> boiling liquids (`> 60 °C` headspace).** Hand-wash in warm soapy water (`≤ 50 °C`) only.

---

## 1. Mechanical Architecture & IP67 Sealing

Standard wide-mouth insulated bottles use a `~53 mm` internal mouth bore (`~57–63 mm` outer
thread diameter). Placing all electronics inside a **`42.0 mm Ø`** 4-layer circular PCB
housed inside the upper dry chamber of the lid keeps the entire assembly compact, modular,
and hand-washable (IP67).

```
                     ┌─── Magnetic 2-pin Pogo Charge Pads (top rim, flush 316L)
                     │          ┌─── Translucent Light-Pipe (RGB Reminder LED)
               ┌─────┴──────────┴─────┐
               │   PETG/ABS Top Cap   │  RF-transparent (no metal/carbon over BLE ant!)
               │   [ 250 mAh LiPo ]   │  502025 pouch (20 × 25 × 5 mm), South half (< 60 °C!)
   ╔═══════════╧══════════════════════╧═══════════╗
   ║  42.0 mm Ø 4-Layer PCB (1.0 mm FR4)          ║  F.Cu: ANNA-B402 (LGA-56, North keep-out),
   ║   F.Cu: U1, U3..U9, Q1..Q3, D1..D3, LED1     ║        TPS63900, BQ25101, TLV75518/33, PCA9306
   ║   B.Cu: VL53L8CX (LGA-16) centered at (0,0)  ║  B.Cu: VL53L8CX looking straight down
   ╚═══════════╤══════════════════════╤═══════════╝
               │ Dual-Aperture Septum │  Opaque black matte septum separates Tx VCSEL & Rx SPAD
       ┌───────┴────[ PC Window ]─────┴───────┐  1.0 mm clear optical polycarbonate (>90% @ 940 nm)
       │  Silicone O-Ring (ID 50 × CS 3.0 mm) │  Radial/axial seal against stainless bottle mouth
       └───────┬──────────────────────┬───────┘
               │  >= 40–50 mm Dead-Zone       │  Mandatory headspace below window at max fill!
               │  Center 4×4 Specular Zones   │  AN6271 selects peak-signal center zone (ignores walls)
               │      ▼  ▼  ▼         │
               │   ~~~~~~~~~~~~~~~    │  Water surface (±10–20 mL realistic accuracy in 70 mm Ø bottle)
               │  [Dark Silicone Pad] │  Recommended matte dark coaster on stainless bottle floor
```

### Optical Window, Septum & Liquid-Level Rules (ST `TN1450`, `AN6271` & `AN5897`)

1. **Why `VL53L8CX` instead of `VL53L4CD`:** Per ST `TN1450` and `AN6271`, clear still water
   acts as a specular mirror while some 940 nm photons penetrate to the bottle bottom. A
   single-zone `VL53L4CD` (`22°` FoV) averages water-surface, sidewall (`53 mm` bore), and
   reflective stainless-bottom returns into a single biased distance and fails on shallow clear
   water. The `VL53L8CX` (`8×8` zones, histogram processing) isolates the perpendicular center
   zones (`12` center zones of the `8×8` array, prioritizing the innermost `2×2`: zones
   `27, 28, 35, 36`) and picks the specular peak-signal zone per `AN6271` / `STSW-IMG039`.
2. **Realistic liquid-level accuracy (`±10–20 mL`):** For a `70 mm` ID bottle
   (`A = π × 35² = 3848 mm²`, `3.85 mL/mm`), real-world liquid-surface accuracy through a
   `1.0 mm` polycarbonate window with meniscus/condensation effects is **`±2.5–5 mm` (`±10–20 mL`)**.
   Firmware sets `CONFIG_MA_BOTTLE_MIN_SIP_ML = 25 mL` to reject liquid optical jitter while
   accumulating smaller sips cleanly against the settled baseline.
3. **Mandatory `≥ 40–50 mm` top dead-zone:** Cover-glass crosstalk and near-field VCSEL/SPAD
   parallax degrade accuracy below `40 mm`. Keep the maximum fill line **`≥ 40–50 mm`** below
   the polycarbonate window face (`CONFIG_MA_BOTTLE_DEFAULT_FULL_MM = 50`).
4. **Physical dual-aperture opaque optical septum:** `hardware/lid_shell.scad` models an
   opaque central baffle wall (`0.8 mm` thick) between the `VL53L8CX` Tx VCSEL and Rx SPAD
   apertures (`x = ±1.65 mm`) with `≤ 0.45 mm` air gap to the `1.0 mm` clear polycarbonate
   window (`Makrolon` / `Lexan`, `> 90%` @ `940 nm`), preventing internal window crosstalk
   per `AN5897`.
5. **Matte dark silicone bottom coaster pad (recommended):** Per ST `AN6271` §5 ("Container
   reflectivity") and `TN1450` §2.2, a polished stainless-steel bottom strongly reflects
   photons penetrating shallow clear water (`< 30 mm`). Dropping a thin (`2 mm`) **matte dark
   food-grade silicone coaster pad** (`PAD1`) onto the inside floor of stainless bottles
   greatly improves empty/low-level accuracy.
6. **Condensation mitigation:** Apply a food-safe hydrophobic/anti-fog treatment to the
   water-facing window surface; firmware rejects high-sigma or low-signal zones and retries
   after settling.

---

## 2. Nordic BLE Module Selection (`u-blox ANNA-B402-00B`, 56-pad LGA)

| Parameter | Primary: **u-blox `ANNA-B402-00B`** | Alternative: **Insight SiP `ISP1807-LR`** |
|---|---|---|
| SoC | Nordic **`nRF52833`** (64 MHz Cortex-M4F) | Nordic **`nRF52840`** (64 MHz Cortex-M4F) |
| Flash / RAM | `512 kB` / `128 kB` | `1024 kB` / `256 kB` |
| Footprint | `6.5 × 6.5 × 1.2 mm` **56-pad LGA** (`UBX-20032372`) | `8.0 × 8.0 × 1.0 mm` LGA-62 |
| Antenna | Integrated ceramic 2.4 GHz antenna | Integrated 2.4 GHz antenna |
| Regulatory | FCC ID `XPYANNAB4`, IC, CE, MIC | FCC ID `2AAQSUP1807`, IC, CE, TELEC |
| Module temp rating | `-40 °C .. +105 °C` (lid still limited to `< 60 °C` by LiPo!) | `-40 °C .. +85 °C` |
| Unit cost (qty 10) | `~$6.50` (DigiKey/Mouser; LCSC `C6124130`) | `~$7.80` |

### Critical `ANNA-B402` RF & Clock Rules (`UBX-20032372` + SIM `UBX-21000517`)

1. **Internal Antenna Feed Bridge:** Bridge **`Pin 6 (ANT)` directly to `Pin 5 (ANT_INT)`**
   with a minimal short 50 Ω top-layer trace! Without this bridge the internal chip antenna
   is completely disconnected.
2. **Edge Placement Counterpoise (Appendix B.2):** Because `U1` sits along the north edge
   of the circular PCB (`(100.0, 88.25)`), wire **`Pin 2 (ANT_GND1)`** and **`Pin 3 (ANT_GND2)`**
   to the u-blox Appendix B.2 edge counterpoise ground strip and leave **`Pin 1 (ANT_PCB)`** NC
   (corner-only). Keep the all-layer RF keep-out strictly north of `U1` (`y ≤ 84.80 mm`) and
   strictly inside the `42.0 mm Ø` PCB edge (`R ≤ 20.6 mm`) so it never overlaps `U1` pads or
   protrudes outside `Edge.Cuts`.
3. **USB Pins NC:** Leave **`Pin 21 (VBUS)`**, **`Pin 34 (USBDP)`**, and **`Pin 35 (USBDM)`**
   unconnected (never tie `USBDP`/`USBDM` to `GND` per `ANNA-B4` SIM Fig. 33).
4. **32.768 kHz LFCLK:** Ground **`Pin 17 (XL1 / P0.00)`** and **`Pin 18 (XL2 / P0.01)`**
   per `UBX-20032372` Table 4 and enable the calibrated internal RC oscillator in `prj.conf`
   (`CONFIG_CLOCK_CONTROL_NRF_K32SRC_RC=y`, `500PPM`, `RC_CALIBRATION`). This avoids fragile
   watch-crystal shock damage when a water bottle is dropped.

---

## 3. Power Tree & Battery Life Budget

`VL53L8CX` (`DS14161` Rev 7 Table 10 & Table 12) requires **`AVDD = 3.3 V (3.13–3.47 V)`**,
**`CORE_1V8 = 1.8 V (1.62–1.98 V)`**, and **`IOVDD = 1.2 V or 1.8 V (Abs Max 1.98 V)`**, and
draws `55 µA` typ (`390 µA` max) in LP-idle if left powered. Therefore `VL53L8CX` is fed by
two tiny power-gated LDOs (`U6` `TLV75518PDBVR` + `U7` `TLV75533PDBVR`, `0.1 µA` shutdown)
enabled simultaneously by `TOF_PWR_EN` (`P0.06`), and isolated from the `3.0 V` I2C/IRQ lines
by `U8`/`U9` (`PCA9306DCUR`, biased from `TOF_PWR_EN` for `0 nA` sleep leakage).

```
  Magnetic 2-Pin Pogo Pads (5.0 V VBUS, GND)
    │  [D1 ESD5Z6.0T1G 6.0 V TVS (10 nA @ 6 V) + D2 PMEG2010AEH-QX Schottky]
    ├──► VBUS_DET: 100k/100k divider + D3 BZT52C3V3S 3.3 V Zener clamp ──► U1.15 (P0.12)
    ▼
  TI BQ25101YFPR Linear LiPo Charger (DSBGA-6, SLUSBV8C, < 75 nA BAT leak)
    │  A2=IN, A1=OUT, C2=VSS
    │  B2=ISET  ──► R11 = 1.1 kΩ 1% ──► I_CHG = 135 / 1100 ≈ 123 mA (~0.5 C)
    │  Internal fixed 10% termination (~12.3 mA) & 20% precharge (~24.5 mA) (no R12!)
    │  B1=TS    ──► TH2 10 kΩ B=3435 K NTC coupled to LiPo cell (JEITA 0–45 °C safety)
    │  C1=/CHG  ──► U1.14 (P0.11, internal pull-up)
    ▼
  250 mAh 3.7 V LiPo Cell (502025 pouch w/ Seiko PCM; HAND-WASH ONLY < 60 °C!)
    ├──► High-Side Gated VBAT Divider: Q3 (SI2301CDS P-FET) + R20 (1 MΩ) + Q2 (BSS138W on P0.05)
    │    + R7/R8 (100k/100k, R8 directly to GND) ──► U1.19 (AIN1) = 0 nA ESD diode leak!
    ├──► U7 TLV75533PDBVR (3.3 V 500 mA LDO, EN=TOF_PWR_EN, ~25 mV Vdo @ 50 mA, 0.1 µA shdn)
    │    └──► VL53L8CX AVDD (C4, 3.3 V; stays >= 3.20 V > 3.13 V down to 3.3 V battery cutoff)
    ▼
  TI TPS63900DSKR Buck-Boost Regulator (WSON-10-EP, 75 nA Iq, SLVSET3D Tables 7-2 & 7-3)
    │  EN=SEL=VBAT_CELL; CFG1=20.5k (R13), CFG2=0R (R19, Unlimited ILIM), CFG3=13.3k (R14) -> 3.0 V
    │  L1 = 2.2 µH Murata DFE201610E-2R2M=P2 (Isat = 2.4 A >= 2.0 A), C2/C3 = 22 µF 10 V X5R 0603, C1 = 100 µF
    ├──► ANNA-B402-00B (U1.9 VCC = 3.0 V, internal nRF52 DC/DC enabled, calibrated RC LFCLK)
    ├──► U6 TLV75518PDBVR (1.8 V 500 mA LDO, EN=TOF_PWR_EN, 0.1 µA shdn)
    │    └──► VL53L8CX CORE_1V8 (B7) + IOVDD (A3) + U8/U9 PCA9306 VREF1 (3.0 V <-> 1.8 V)
    ├──► LIS2DH12TR (U3.9/10 VDD/VDD_IO = 3.0 V; CS=SA0=+3V0_RAIL -> 0x19; 10 Hz LP = 2.0 µA)
    ├──► Gated NTC divider (R6 10k 0.1% + TH1 10k NTC + Q1 BSS138W on P0.04 -> AIN0) = 0 nA idle
    └──► RGB LED1 (Everlight 19-337 6-pin wired CA to 3.0 V; R/G/B sunk by P0.13/14/15 via 1k/1.5k)
```

### Power Budget Breakdown (Typical Daily Use: 35 Sips/Day + BLE Sync)

| Operating State | Current | Duty / Duration | Daily Charge (`µAh/day`) |
|---|---|---|---|
| `TPS63900` regulator quiescent (`Iq`) | `0.075 µA` | 24 h | `1.8` |
| `BQ25101` battery leakage (VBUS absent) | `0.075 µA` | 24 h | `1.8` |
| `U6` + `U7` (`TLV75518/33`) shutdown (`TOF_PWR_EN = 0`) | `0.20 µA` | 24 h | `4.8` |
| `LIS2DH12TR` 10 Hz low-power motion wake (`SA0 = VDD`) | `2.0 µA` | 24 h | `48.0` |
| `nRF52833` System ON sleep + calibrated RC LFCLK + 1 s BLE adv | `16.0 µA` | 24 h | `384.0` |
| Active `VL53L8CX` boot + ULD load + 3-shot burst (`~95 mA × 150 ms × 35/day`) | `95 mA` | `5.25 s/day` | `138.5` |
| NTC + VBAT + optional AC TDS (`3 mA × 16 ms × 35/day`) | `3 mA` | `0.56 s/day` | `0.5` |
| Subtle RGB reminder + sip glow (`1.5 mA × 250 ms × 40/day`) | `1.5 mA` | `10 s/day` | `4.2` |
| BLE connected telemetry/log sync (5 min/day active) | `60 µA` avg | `5 min/day` | `5.0` |
| **Total Daily Consumption** | **~24.5 µA avg** | **24 h** | **`~589 µAh/day` (`0.59 mAh/day`)** |

- **Usable energy from `250 mAh` LiPo** (80% derated to `3.3 V` cutoff): `200 mAh`.
- **Expected runtime:**
  - Typical usage (`0.59 mAh/day`): **~335 days** (practical LiPo self-discharge at ~3%/month
    gives ~5–7 months between charges).
  - Heavy usage (frequent connected sync + RGB reminders, `~3 mAh/day`): **~65 days (~9 weeks)**
    between ~2.5-hour magnetic pogo charges (`123 mA`).

---

## 4. Optional 2-Pin AC-Excited TDS Probe

DC excitation of stainless electrodes in tap water causes electrolysis, hydrogen bubbles,
and rapid chromium/nickel leaching. This design uses **zero-DC bipolar AC excitation**:

1. `P0.29 (TDS_DRV_A)` drives a `1 kHz` 50% duty square wave through a **`10 µF` 10 V X5R**
   DC-blocking capacitor (`C12`, reactance `X_C ≈ 15.9 Ω << 1 kΩ` at `1 kHz`, eliminating the
   phase shift and DC droop of a `100 nF` cap) and `1.0 kΩ 0.1%` precision reference resistor
   (`R15`) into probe pin 1 (`J3.1`).
2. `P0.30 (TDS_DRV_B)` drives the exact inverse (`~TDS_DRV_A`) onto probe pin 2 (`J3.2`).
3. A **`1 MΩ` bleed resistor (`R21`)** across `J3.1`–`J3.2` drains residual cap charge whenever
   pins return to High-Z so `AIN4` never sees negative excursions or DC electrode bias.
4. At the midpoint of each half-cycle, `P0.28 (AIN4)` samples the divider node between `R15`
   and the water impedance (`R_water`), computing:
   $$R_{\text{water}} = R_{\text{ref}} \cdot \frac{V_{\text{probe}}}{V_{\text{dd}} - V_{\text{probe}}}$$
5. After 16 alternating cycles (`16 ms` total), both drive pins return to High-Z input mode
   (`0 nA` leakage). Conductance `G = K_cell / R_water` is temperature-compensated at
   `2.0% / °C` to `25 °C` using the NTC reading, then converted to ppm (`TDS = 0.5 × EC_25`).
6. **DNP-friendly:** If the two stainless TDS pins are omitted, `R_water` reads `~1 MΩ`
   (open-circuit threshold in firmware), clearing `TDS_VALID` and sending `0xFFFF`.

---

## 5. Pin Allocation Summary (`ANNA-B402-00B` 56-pad LGA / `nRF52833`)

| Function | ANNA-B402 Pin | nRF52833 Port | Peripheral / Part | Notes |
|---|---|---|---|---|
| `BLE_ANT_FEED` | `5`, `6` | `ANT_INT` ↔ `ANT` | Internal ceramic antenna | Direct short bridge! |
| `BLE_ANT_EDGE_GND` | `2`, `3` | `ANT_GND1`, `ANT_GND2` | Appendix B.2 edge strip | Pin `1 (ANT_PCB)` NC |
| `VCC` | `9` | `VDD` | `+3V0_RAIL` | `100 nF` local cap `C6` |
| `GND` | `4,7,8,43–46,53–56` | `GND` + `XL1(17)/XL2(18)` | Solid `In1.Cu` GND | `XL1/XL2` grounded (RC LFCLK) |
| `I2C_SDA` | `33` | `P0.26` | `TWI0` → `LIS2DH12` (`0x19`), `U8` → `VL53L8CX` (`0x29`) | `2.2 kΩ` pull-up (`400 kHz`) |
| `I2C_SCL` | `31` | `P0.27` | `TWI0` → `LIS2DH12`, `U8` → `VL53L8CX` | `2.2 kΩ` pull-up (`400 kHz`) |
| `TOF_PWR_EN` | `32` | `P0.06` | `U6/U7` LDO `EN` + `U8/U9` `200 kΩ` bias | `10 kΩ` pull-down (`0.2 µA` sleep) |
| `TOF_INT_3V0` | `48` | `P0.07` | `U9` ← `VL53L8CX` `A1 (INT)` (active-low) | `47 kΩ` pull-up (`1.8 V` & `3.0 V`) |
| `ACCEL_INT1` | `50` | `P0.08` | `LIS2DH12TR` `U3.12 (INT1)` (active-high) | `sense-edge-mask` PORT SENSE |
| `NTC_ADC` | `20` | `P0.02` (`AIN0`) | `10 kΩ 0.1%` / `10 kΩ NTC` midpoint | Sampled only when `NTC_SENSE_EN=1` |
| `NTC_SENSE_EN` | `25` | `P0.04` | `Q1` (`BSS138W`) gate | `0 nA` standby |
| `VBAT_ADC` | `19` | `P0.03` (`AIN1`) | High-side `Q3` + `100 kΩ / 100 kΩ` midpoint | `R8` to GND (`0 nA` ESD leak) |
| `VBAT_SENSE_EN` | `24` | `P0.05` | `Q2` (`BSS138W`) → `Q3` (`SI2301CDS`) gate | `0 nA` standby |
| `TDS_ADC` | `30` | `P0.28` (`AIN4`) | Optional AC TDS sense midpoint (`1 MΩ` bleed) | DNP-safe |
| `TDS_DRV_A` | `29` | `P0.29` | Optional AC TDS drive A (`10 µF` + `1 kΩ 0.1%`) | High-Z when idle |
| `TDS_DRV_B` | `28` | `P0.30` | Optional AC TDS drive B (complementary) | High-Z when idle |
| `CHG_STAT_n` | `14` | `P0.11` | `BQ25101` `C1 (/CHG)` open-drain (active-low) | Internal pull-up |
| `VBUS_DET` | `15` | `P0.12` | `100 kΩ / 100 kΩ` + `D3` `3.3 V` Zener clamp | Detects dock even at 100% |
| `LED_R_n` | `52` | `P0.13` | `LED1` Red cathode via `1.0 kΩ` | Active-low |
| `LED_G_n` | `11` | `P0.14` | `LED1` Green cathode via `1.5 kΩ` | Active-low |
| `LED_B_n` | `40` | `P0.15` | `LED1` Blue cathode via `1.5 kΩ` | Active-low |
| `SWDIO / SWDCLK / nRST` | `42 / 41 / 12` | `SWD / P0.18` | `J2` 5-pad SWD pogo edge connector | `$0` BOM |

---

## 6. Estimated Unit Cost (Qty 25, JLCPCB PCBA + DigiKey)

| Subsystem | Components | Est. Cost |
|---|---|---|
| BLE MCU | `u-blox ANNA-B402-00B` (DigiKey/Mouser, or LCSC `C6124130`) | `$6.50` |
| Sensors | `VL53L8CXV0GC/1` (`$8.19`) + `LIS2DH12TR` (`$0.89`) + waterproof NTC (`$0.90`) + `U8/U9` `PCA9306` (`$1.04`) | `$11.02` |
| Power | `TPS63900` (`$0.99`) + `BQ25101` (`$0.76`) + `TLV75518/33` (`$0.32`) + `2.2 µH` + passives + `250 mAh` LiPo (`$2.20`) | `$5.15` |
| UI / Charge / PCB | RGB LED + magnetic pogo contacts + `42 mm Ø` 4-layer ENIG PCB (`$1.50`) + silicone pad (`$0.40`) | `$2.95` |
| **Total Electronics BOM (excl. 3D-printed lid shell & O-ring)** | | **`~$25.60`** |
