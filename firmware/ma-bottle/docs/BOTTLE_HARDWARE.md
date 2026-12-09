# MA Smart Water Bottle — Open Hardware Design (IP67 Smart Lid)

Companion to `firmware/ma-bottle/` and `:things` (`MaBottleProtocol.kt`, `BleManager.kt`).

Goal: build an **open-hardware, cloud-free IP67 smart bottle lid** that threads onto
standard **53 mm wide-mouth insulated stainless-steel bottles** (Hydro Flask, Nalgene,
Takeya, ThermoFlask wide-mouth) and measures:

- **Water level & sip volume (`±1 mm ≈ 3–5 mL`):** ST **`VL53L4CD`** 940 nm Time-of-Flight
  laser ranging sensor mounted on the lid underside behind a sealed optical-grade
  polycarbonate window looking straight down at the water surface.
- **Zero-false-sip motion gating:** ST **`LIS2DH12TR`** ultra-low-power 3-axis
  accelerometer (`2 µA` @ 10 Hz) wakes the MCU on pick-up and waits until the bottle is
  returned **upright and still for ≥ 2.0 s** before firing a single **15 ms** ToF ranging
  burst — delivering **weeks to months of battery life** from a `250 mAh` LiPo.
- **Water / headspace temperature:** Waterproof `10 kΩ` NTC thermistor (`B = 3435 K`)
  potted into a food-grade 316L stainless thermal slug, gated by an NFET (`0 nA` standby).
- **Optional water quality (TDS):** 2-pin 316L stainless steel probe excited with a
  capacitively-coupled **1 kHz AC square wave** (zero DC electrolysis / corrosion).
- **Open BLE 5 GATT protocol:** Pre-certified Nordic module (**`u-blox ANNA-B402`**
  `nRF52833` primary, or **`Insight SiP ISP1807`** `nRF52840` alternative), advertising
  `MA-Bottle-XXXX` with service UUID `7d3e2001-8c4a-4b1e-9a2d-5e6f7a8b9c0d`.

---

## 1. Mechanical Architecture & IP67 Sealing

Standard wide-mouth insulated bottles use a `~53 mm` internal mouth bore (`~57–63 mm` outer
thread diameter). Placing all electronics inside a **`42.0 mm Ø`** 4-layer circular PCB
housed inside the upper dry chamber of the lid keeps the entire assembly compact, modular,
and fully washable (IP67).

```
                     ┌─── Magnetic 2-pin Pogo Charge Pads (top rim, flush 316L)
                     │          ┌─── Translucent Light-Pipe (RGB Reminder LED)
               ┌─────┴──────────┴─────┐
               │   ABS/PC Top Cap     │  RF-transparent (no metal/carbon over BLE ant!)
               │   [ 250 mAh LiPo ]   │  502025 pouch (20 × 25 × 5 mm), offset away from ANT
   ╔═══════════╧══════════════════════╧═══════════╗
   ║  42.0 mm Ø 4-Layer PCB (1.0 mm FR4)          ║  F.Cu: ANNA-B402 (north edge keepout),
   ║   F.Cu: MCU, BQ25100, TPS63900, LIS2DH12,LED ║        BQ25100, TPS63900, LIS2DH12TR
   ║   B.Cu: VL53L4CD centered at (0,0)           ║  B.Cu: VL53L4CD looking straight down
   ╚═══════════╤══════════════════════╤═══════════╝
               │   Optical Baffle     │  Black matte EPDM gasket separates VCSEL & SPAD
       ┌───────┴────[ PC Window ]─────┴───────┐  1.0 mm clear optical polycarbonate (>90% @ 940 nm)
       │  Silicone O-Ring (ID 50 × CS 3.0 mm) │  Radial/axial seal against stainless bottle mouth
       └───────┬──────────────────────┬───────┘
               │   940 nm ToF Cone    │  18° FoV (spot Ø ≈ 45 mm @ 140 mm, stays inside 53 mm bore)
               │      ▼  ▼  ▼         │
               │   ~~~~~~~~~~~~~~~    │  Water surface (±1 mm ≈ 3.8 mL in 70 mm Ø bottle)
```

### Optical Window & Baffle Rules (Critical for VL53L4CD Accuracy)

1. **Window material:** Use `1.0 mm` optical-grade clear **polycarbonate** (Makrolon / Lexan)
   or **PMMA** (acrylic) — both transmit `> 90%` at `940 nm` and bond cleanly into the lid
   recess with food-grade neutral-cure silicone (`Dow Corning 732` / `Permatex 80050`) or
   ultrasonic welding for IP67 immersion.
2. **Air gap ≤ 0.5 mm:** Keep the VL53L4CD glass face within `0.3–0.5 mm` of the inside
   surface of the polycarbonate window and surround it with an opaque black matte EPDM
   gasket with two separate holes (or a septum wall between the VCSEL emitter and SPAD array)
   so internal window reflections do not create crosstalk.
3. **Crosstalk (Xtalk) calibration:** Run ST's built-in Xtalk calibration once per lid mold
   variant against a dull grey target at `100 mm` and store the offset in NVS.
4. **Condensation mitigation:** Apply a thin anti-fog / hydrophobic coating to the water-facing
   side of the polycarbonate window; the firmware also flags low-signal / high-sigma frames
   (`sigma > 4 mm`) and falls back to the last valid distance rather than emitting bogus sips.
5. **Volume math:** For a cylindrical stainless flask of inner diameter `D = 70 mm`
   (cross-section `A = π × 35² = 3848 mm²`), `1 mm` of water height equals **`3.85 mL`**.
   The VL53L4CD's `±1 mm` repeatability therefore resolves sips down to **`~3–5 mL`**.

---

## 2. Nordic BLE Module Selection (Pre-Certified RF)

| Parameter | Primary: **u-blox `ANNA-B402-00B`** | Alternative: **Insight SiP `ISP1807-LR`** |
|---|---|---|
| SoC | Nordic **`nRF52833`** (64 MHz Cortex-M4F) | Nordic **`nRF52840`** (64 MHz Cortex-M4F) |
| Flash / RAM | `512 kB` / `128 kB` | `1024 kB` / `256 kB` |
| Footprint | `6.5 × 6.5 × 1.2 mm` LGA-45 | `8.0 × 8.0 × 1.0 mm` LGA-62 |
| Antenna | Integrated ceramic 2.4 GHz antenna | Integrated 2.4 GHz antenna |
| Regulatory | FCC ID `XPYANNAB4`, IC, CE, MIC | FCC ID `2AAQSUP1807`, IC, CE, TELEC |
| Temp rating | `-40 °C .. +105 °C` (survives hot liquids / dishwasher warm rinse) | `-40 °C .. +85 °C` |
| Unit cost (qty 10) | `~$6.50` | `~$7.80` |

**Why `ANNA-B402` is the default:** `+105 °C` industrial temperature rating handles boiling tea
or coffee headspace safely, `6.5 × 6.5 mm` leaves maximum room on the `42 mm Ø` lid PCB for
the LiPo cell and keep-out, and `512 kB` flash / `128 kB` RAM comfortably fits Zephyr BLE
peripheral + NVS + sensor drivers with > 200 kB headroom.

**RF Keep-Out Rule:** Mount `U1` (`ANNA-B402`) on the **north edge of `F.Cu`** (`y ≈ 84 mm`
on the `42 mm Ø` PCB centered at `(100, 100)`) with a `10 × 6 mm` all-layer copper keep-out
extending to `Edge.Cuts`. Place the `250 mAh` LiPo pouch shifted toward the **south half**
(`y > 100 mm`) so its aluminum laminate pouch never shadows the BLE antenna.

---

## 3. Power Tree & Battery Life Budget

```
  Magnetic 2-Pin Pogo Pads (5.0 V VBUS, GND)
    │  [TVS ESD protection + Schottky reverse-polarity guard]
    ▼
  TI BQ25100YFPR Linear LiPo Charger (DSBGA-6, < 75 nA BAT leakage when unplugged)
    │  I_CHG = 125 mA (0.5 C for 250 mAh cell; R_ISET = 1.1 kΩ 1%)
    │  I_TERM = 12.5 mA (10%; R_PRETERM = 2.0 kΩ 1%)
    │  /CHG open-drain ──► P0.11 (MCU reads live charging state)
    ▼
  250 mAh 3.7 V LiPo Cell (502025 pouch with integrated Seiko PCM: OV/UV/OC)
    │  ├──► Gated 100k/100k VBAT divider (BSS138W Q2 on P0.05 → AIN1 / P0.03) = 0 nA idle
    ▼
  TI TPS63900DSKR Buck-Boost Regulator (WSON-10, 75 nA Iq!!, 1.8–5.5 V → 3.0 V, 400 mA)
    │  [2.2 µH DFE201610E-2R2M inductor, 2× 10 µF + 100 µF reservoir]
    ├──► ANNA-B402 (VDD = 3.0 V, internal nRF52 DC/DC enabled)
    ├──► VL53L4CD (AVDD/AVDDVCSEL = 3.0 V; XSHUT held LOW in sleep = 1–5 µA)
    ├──► LIS2DH12TR (VDD/VDD_IO = 3.0 V; 10 Hz low-power mode = 2.0 µA)
    ├──► Gated NTC divider (BSS138W Q1 on P0.04 → AIN0 / P0.02) = 0 nA idle
    └──► RGB LED (common anode to 3.0 V; R/G/B sunk by P0.13/P0.14/P0.15 via 1.0–1.5 kΩ)
```

### Power Budget Breakdown (Typical Daily Use: 35 Sips/Day + BLE Sync)

| Operating State | Current | Duty / Duration | Daily Charge (`µAh/day`) |
|---|---|---|---|
| `TPS63900` regulator quiescent (`Iq`) | `0.075 µA` | 24 h | `1.8` |
| `BQ25100` battery leakage (VBUS absent) | `0.075 µA` | 24 h | `1.8` |
| `LIS2DH12TR` 10 Hz low-power motion wake | `2.0 µA` | 24 h | `48.0` |
| `VL53L4CD` hardware standby (`XSHUT = 0`) | `2.0 µA` typ (`5 µA` max) | 24 h | `48.0` |
| `nRF52833` System ON sleep + RTC + 1 s BLE adv | `14.0 µA` | 24 h | `336.0` |
| Active ToF sip ranging (`25 mA × 20 ms × 35/day`) | `25 mA` | `0.7 s/day` | `4.9` |
| NTC + VBAT + optional AC TDS (`3 mA × 10 ms × 35/day`) | `3 mA` | `0.35 s/day` | `0.3` |
| Subtle RGB reminder + sip glow (`1.5 mA × 250 ms × 40/day`) | `1.5 mA` | `10 s/day` | `4.2` |
| BLE connected telemetry/log sync (5 min/day active) | `60 µA` avg | `5 min/day` | `5.0` |
| **Total Daily Consumption** | **~18.8 µA avg** | **24 h** | **`~450 µAh/day` (`0.45 mAh/day`)** |

- **Usable energy from `250 mAh` LiPo** (80% derated to `3.3 V` cutoff): `200 mAh`.
- **Expected runtime:**
  - Typical usage (`0.45 mAh/day`): **~440 days** (14+ months; practical self-discharge of a
    250 mAh LiPo at 3%/month limits shelf life to ~6–9 months).
  - Heavy usage (fast 200 ms BLE advertising while connected all day + frequent RGB reminders,
    `~3 mAh/day`): **~65 days (~9 weeks)** between 2-hour magnetic pogo charges!

---

## 4. Optional 2-Pin AC-Excited TDS Probe

DC excitation of stainless electrodes in tap water causes electrolysis, hydrogen bubbles,
and rapid chromium/nickel leaching. This design uses **zero-DC bipolar AC excitation**:

1. `P0.29 (TDS_DRV_A)` drives a `1 kHz` 50% duty square wave through a `100 nF` X7R DC-blocking
   capacitor (`C12`) and `1.0 kΩ 0.1%` precision reference resistor (`R14`) into probe pin 1.
2. `P0.30 (TDS_DRV_B)` drives the exact inverse (`~TDS_DRV_A`) onto probe pin 2.
3. At the midpoint of each half-cycle, `P0.28 (AIN4)` samples the divider node between `R14`
   and the water impedance (`R_water`), computing:
   $$R_{\text{water}} = R_{\text{ref}} \cdot \frac{V_{\text{probe}}}{V_{\text{dd}} - V_{\text{probe}}}$$
4. After 16 alternating cycles (`16 ms` total), both pins return to High-Z input mode (`0 nA`
   leakage). Conductance `G = K_cell / R_water` is temperature-compensated at `2.0% / °C` to
   `25 °C` using the NTC reading, then converted to ppm (`TDS = 0.5 × EC_25`).
5. **DNP-friendly:** If the two stainless TDS pins are omitted on a simpler lid build,
   `R_water` reads open-circuit (`> 2 MΩ`), so firmware clears the `TDS_VALID` telemetry bit
   and sends `0xFFFF` (`tds = null` in `:things`).

---

## 5. Pin Allocation Summary (`ANNA-B402` / `nRF52833`)

| Function | nRF52833 GPIO | Peripheral / Part | Notes |
|---|---|---|---|
| `I2C_SDA` | `P0.26` | `TWI0` → `VL53L4CD` (`0x29`), `LIS2DH12TR` (`0x18`) | `4.7 kΩ` pull-up to `+3V0_RAIL` |
| `I2C_SCL` | `P0.27` | `TWI0` → `VL53L4CD`, `LIS2DH12TR` | `4.7 kΩ` pull-up to `+3V0_RAIL` |
| `TOF_XSHUT` | `P0.06` | `VL53L4CD` `XSHUT` (active-low standby) | `10 kΩ` pull-down (off during reset) |
| `TOF_GPIO1` | `P0.07` | `VL53L4CD` `GPIO1` (data-ready IRQ, active-low) | `10 kΩ` pull-up to `+3V0_RAIL` |
| `ACCEL_INT1` | `P0.08` | `LIS2DH12TR` `INT1` (motion wake, active-high) | GPIOTE PORT sense wake |
| `NTC_ADC` | `P0.02` (`AIN0`) | `10 kΩ 0.1%` / `10 kΩ NTC` midpoint | Sampled only when `NTC_SENSE_EN=1` |
| `NTC_SENSE_EN` | `P0.04` | `Q1` (`BSS138W`) gate | `0 nA` standby |
| `VBAT_ADC` | `P0.03` (`AIN1`) | `100 kΩ / 100 kΩ` VBAT divider midpoint | Sampled only when `VBAT_SENSE_EN=1` |
| `VBAT_SENSE_EN` | `P0.05` | `Q2` (`BSS138W`) gate | `0 nA` standby |
| `TDS_ADC` | `P0.28` (`AIN4`) | Optional AC TDS sense midpoint | DNP-safe |
| `TDS_DRV_A` | `P0.29` | Optional AC TDS drive A (`100 nF` + `1 kΩ`) | High-Z when idle |
| `TDS_DRV_B` | `P0.30` | Optional AC TDS drive B (complementary) | High-Z when idle |
| `CHG_STAT_n` | `P0.11` | `BQ25100` `/CHG` open-drain (active-low) | Internal pull-up |
| `VBUS_DET` | `P0.12` | `100 kΩ / 100 kΩ` divider from `VBUS_5V` | Detects charger dock even at 100% |
| `LED_R_n` | `P0.13` | RGB LED Red cathode via `1.0 kΩ` | Active-low |
| `LED_G_n` | `P0.14` | RGB LED Green cathode via `1.5 kΩ` | Active-low |
| `LED_B_n` | `P0.15` | RGB LED Blue cathode via `1.5 kΩ` | Active-low |
| `SWDIO / SWDCLK / nRST` | `SWD / P0.18` | `J2` 5-pad SWD pogo edge connector | `$0` BOM |

---

## 6. Estimated Unit Cost (Qty 25, JLCPCB PCBA + DigiKey)

| Subsystem | Components | Est. Cost |
|---|---|---|
| BLE MCU | `u-blox ANNA-B402-00B` (DigiKey/Mouser) | `$6.50` |
| Sensors | `VL53L4CD` (`$2.40`) + `LIS2DH12TR` (`$0.85`) + waterproof NTC (`$0.90`) | `$4.15` |
| Power | `TPS63900` (`$1.45`) + `BQ25100` (`$0.95`) + `2.2 µH` + passives + `250 mAh` LiPo (`$2.20`) | `$5.30` |
| UI / Charge / PCB | RGB LED + magnetic pogo contacts + `42 mm Ø` 4-layer ENIG PCB (`$1.50`) | `$2.55` |
| **Total Electronics BOM (excl. 3D-printed lid shell & O-ring)** | | **`~$18.50`** |
