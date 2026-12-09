# MA BIA Smart Scale — Open Hardware Design

Open-hardware, zero-cloud bioelectrical impedance analysis (BIA) smart scale designed to replace proprietary Renpho / Qingniu scales in `:things`. Measures body weight (0.01 kg resolution, 180 kg max) and dual-frequency tetrapolar BIA (50 kHz & 500 kHz, 4-electrode foot-to-foot standard plus optional 8-electrode handlebar segmental), computing body fat %, lean mass, muscle mass, bone mass, total body water %, BMR, and visceral fat entirely on-device in `:things` (`BodyComposition.kt`).

---

## 1. Architecture Overview

```
                    +-------------------------------------------------------+
 4x 50 kg Half-     |  4-Cell Full Wheatstone Bridge                        |
 Bridge Load Cells -+-> EXC+ (VLDO 1.7V) / EXC- (GND)                      |
                    |  SIG+ / SIG- --[1k + 100nF RC]--> INP1 / INM1         |
                    +----------------------------+--------------------------+
                                                 |
 4x Foot Electrodes --[100nF 50V + 2.49k/10k + ESD]--+
 (LF_I, RF_I, LF_V, RF_V)                        |   |
                                                 v   v
 4x Handbar Header  --[100nF 50V + 2.49k/10k + ESD]->+-------------------+
 (J5: LH_I, RH_I, LH_V, RH_V, HANDLE_DET)            |   TI AFE4300PNR   |
                                                     |  16-bit ADC (WS)  |
 100R 0.1% + 750R 0.1% Cal Refs -------------------->|  DDS + I/Q (BCM)  |
                                                     +---------+---------+
                                                               | SPI (2 MHz Mode 1)
                                                               | + 1 MHz CLK + RDY + RSTn
                                                     +---------+---------+
 Piezo Step-On Disc -> TLV3691 (75 nA) -> WAKE_IRQ ->|  Raytac MDBT50Q   |
 Tare Button (SW1) ---------------------> BTN_TARE ->|  (nRF52840 BLE 5) |
                                                     |  FCC: SH6MDBT50Q  |
                                                     +----+---------+----+
                                                          | I2C0    | Gated AIN4
                                                          v         v
                                              HT16K33 + 4-Digit   VBAT Sense
                                              White 7-Seg LED     (0 nA sleep)
                                              (or J4 SSD1306)
```

### Core Silicon Selection

| Subsystem | Part | Rationale |
|---|---|---|
| **MCU + BLE 5.3** | **Raytac MDBT50Q-1MV2** (nRF52840, built-in PCB antenna) — drop-in alternative: **u-blox NINA-B306** | Pre-certified **FCC ID `SH6MDBT50Q`** / IC `8017A-MDBT50Q` / CE / TELEC modular approval. Eliminates RF matching and intentional radiator FCC testing as long as the antenna keep-out zone is preserved. 1 MB flash / 256 KB RAM runs Zephyr RTOS + BLE GATT + NVS ring buffer comfortably. |
| **Weigh Scale + BIA AFE** | **TI AFE4300PNR** (TQFP-80) | Single-chip 16-bit sigma-delta ADC + programmable-gain instrumentation amplifier + 1.7 V bridge excitation LDO + DDS sine-wave generator + synchronous I/Q demodulator + internal 6:2 current/voltage electrode switch matrices (`ISW_MUX`, `VSENSE_MUX`). Eliminates discrete op-amp chains, external ADCs (HX711), and discrete analog switches. |
| **Step-On Wake** | **TI TLV3691IDCKR** (75 nA comparator) + 12 mm piezo disc | Zero-polling wake from nRF52840 System OFF (~0.4 µA total sleep current → >18 months on 4× AAA). |
| **Display** | **Holtek HT16K33** + 0.56" White 4-digit 7-seg LED (plus unpopulated `J4` I2C header for 0.96" White SSD1306 OLED) | Bright white digits shine cleanly through a smoked acrylic/silkscreened window in the tempered-glass top ("hidden-until-lit"); load-switched off (`DISP_PWR_EN`) during sleep. |
| **Power Regulator** | **TI TPS62840YBGR** (60 nA Iq buck, 1.8–6.5 V → 3.0 V, 750 mA) | Handles **both** 4× AAA alkaline/NiMH (3.6–6.4 V) **and** optional 1S LiPo (3.0–4.2 V) with USB-C `MCP73831` charging on the same PCB with zero rework. |

---

## 2. Electrical Safety — IEC 60601-1 Patient Auxiliary Current Compliance

BIA injects a small AC excitation current between two skin-contact electrodes (`IOUTP`, `IOUTN`) and measures the resulting differential voltage across two separate Kelvin sense electrodes (`VSENSEP`, `VSENSEN`). Because the user stands barefoot on conductive pads, **IEC 60601-1 (Table 3, Type BF Applied Part)** limits must be met under both **Normal Condition (NC)** and **Single-Fault Condition (SFC)**:

| Limit Category | IEC 60601-1 Limit (NC / SFC) | MA-Scale Design Target | Worst-Case Calculation |
|---|---|---|---|
| **DC Patient Auxiliary Current** | 10 µA / 50 µA | **< 0.1 µA** | Every electrode lead passes through a `100 nF, 50 V, X7R` DC-blocking capacitor (`C_BLK_1..8`, insulation resistance > 10 GΩ → < 0.3 nA at 3 V). |
| **AC Patient Auxiliary Current @ 50 kHz** | 500 µA RMS / 1 mA RMS (scales as `f / 1 kHz × 10 µA` up to 10 mA) | **< 100 µA RMS** (even under SFC!) | AFE4300 DAC sine output is `V_pp ≈ 0.70 V` (`V_rms ≈ 247 mV` at `AVDD = 3.0 V`). Each `IOUT` path has a `2.49 kΩ 1%` series current-limiting resistor (`R_LIM_1, R_LIM_2, R_LIM_5, R_LIM_6`). |

### Current Budget Verification

1. **Normal operating condition (`Z_body = 500 Ω`):**
   $$I_{\text{RMS}} = \frac{0.247\text{ V}}{2490\ \Omega + 2490\ \Omega + 500\ \Omega} = \mathbf{45.1\ \mu\text{A RMS}}$$
2. **Dead-short skin/wet-glass condition (`Z_body = 0 Ω`):**
   $$I_{\text{short}} = \frac{0.247\text{ V}}{2490\ \Omega + 2490\ \Omega} = \mathbf{49.6\ \mu\text{A RMS}}$$
3. **Single-fault condition (one `2.49 kΩ` resistor shorted, `Z_body = 0 Ω`):**
   $$I_{\text{SFC}} = \frac{0.247\text{ V}}{2490\ \Omega} = \mathbf{99.2\ \mu\text{A RMS}} < 100\ \mu\text{A RMS}$$
4. **Voltage sense leads (`VSENSE0..3`):**
   Each sense lead includes `100 nF 50 V` DC-blocking capacitor (`C_BLK_3,4,7,8`) + `10.0 kΩ 1%` series resistor (`R_LIM_3,4,7,8`), limiting any fault current to `3.0 V / 10 kΩ` transient (< 10 nA steady-state AC/DC).
5. **ESD Protection:**
   Low-capacitance (`< 1.0 pF`) TVS arrays (`U6, U7`: `USBLC6-2SC6` / `PESD5V0U1BA` equivalent, `SRV05-4`) sit on the **AFE side** of the DC-blocking caps or electrode side with low leakage so human-body ±15 kV air ESD never damages the AFE4300 mux without loading the 50/500 kHz impedance measurement (`X_C(1 pF @ 500 kHz) = 318 kΩ`).
6. **Mains Isolation:**
   Battery-only operation (4× AAA) provides inherent galvanic isolation from mains. If the optional USB-C LiPo charger is populated, firmware **disables BIA measurement whenever `VBUS` is present** (`USB_VBUS` detected on nRF52840 pin 28) so the user can never stand on electrodes while plugged into a non-medical mains USB charger.

---

## 3. Load-Cell Wheatstone Bridge Wiring

Four standard 50 kg 3-wire half-bridge strain-gauge load cells (nominal 1000 Ω per leg, 1.0 ± 0.1 mV/V full-scale sensitivity) mount at the four corners of the 300 × 300 mm tempered-glass platform.

Standard wire color convention (verify with a multimeter before soldering — measure 1000 Ω from center tap to each outer leg, 2000 Ω outer-to-outer):
- **Red** = center tap (strain-gauge midpoint)
- **White** = leg A (tension)
- **Black** = leg B (compression)

Combine the four half-bridges into a single full Wheatstone bridge on terminal block `J3` (8-pin JST-XH or direct solder pads):

```
                VLDO (+1.7 V, EXC+)
                   |           |
           [FL White]         [FR White]
               |                  |
  SIG+ <---- FL Red            FR Red ----> SIG-
               |                  |
           [FL Black]         [FR Black]
               |                  |
           [BL Black]         [BR Black]
               |                  |
  SIG- <--- (cross)  BL Red    BR Red  (cross) ---> SIG+
               |                  |
           [BL White]         [BR White]
                   |           |
                    GND (EXC-)
```

Simplified pairwise connection (standard 4-corner smart-scale Wheatstone topology):
- **Corner 1 (Front-Left, FL):** Red → `EXC+ (VLDO)`, White → `FL_FR_W` (joins FR White), Black → `FL_BL_B` (joins BL Black)
- **Corner 2 (Front-Right, FR):** Red → `SIG+ (INP1)`, White → `FL_FR_W` (joins FL White), Black → `FR_BR_B` (joins BR Black)
- **Corner 3 (Back-Left, BL):** Red → `SIG- (INM1)`, White → `BL_BR_W` (joins BR White), Black → `FL_BL_B` (joins FL Black)
- **Corner 4 (Back-Right, BR):** Red → `EXC- (GND)`, White → `BL_BR_W` (joins BL White), Black → `FR_BR_B` (joins FR Black)

### Signal Budget & Resolution
- Combined capacity: `4 × 50 kg = 200 kg` (firmware clamps overload at `180.00 kg`).
- Excitation `VLDO = 1.70 V`; full-scale bridge output at 200 kg = `1.70 V × 1.0 mV/V = 1.70 mV`.
- AFE4300 Weight Scale INA gain set to `128×` (or datasheet max `100×` / stage gain; `WEIGHT_SCALE_CONTROL = 0x0000` default gain 100×): `1.70 mV × 100 = 170 mV` across the 16-bit bipolar ADC (`±1.7 V` reference → ~3,277 LSB for 200 kg → `~61 g/LSB` raw, oversampled 16× at 128 SPS → `< 15 g` effective noise floor, easily supporting `0.01 kg` display/BLE precision with 5-sample moving average).
- Anti-alias RC filter on `INP1/INM1`: `R10 = R11 = 1.0 kΩ`, `C17 = C18 = 100 nF` common-mode, `C19 = 100 nF` differential (`f_c ≈ 530 Hz`).

---

## 4. BIA Frequency & Self-Calibration Design

- **Master Clock (`AFE_CLK_1M`):** nRF52840 `PWM0` on `P0.07` drives AFE4300 `CLK` (pin 58) directly from the crystal-locked 16 MHz HFCLK (`prescaler = 1`, `top = 16` → **1.000 MHz** exact 50% duty square wave).
- **50 kHz Measurement (I/Q Synchronous Demodulation):**
  - `BCM_DAC_FREQ = 0x0033` (decimal 51 → `51 / 1024 × 1.000 MHz = 49.805 kHz`).
  - `IQ_MODE_ENABLE = 0x0800`; measures in-phase `I` (`DEVICE_CONTROL2` phase bit = 0) and quadrature `Q` (`phase bit = 1`), yielding full complex impedance $|Z| = \sqrt{I^2 + Q^2}$ and phase angle $\phi = \text{atan2}(Q, I)$.
- **500 kHz / High-Frequency Band:**
  - The AFE4300 `CLK` nominal rating is 1 MHz (Nyquist 500 kHz, useful DDS ceiling ~250 kHz at `f_CLK = 1 MHz`). For the high-frequency BIA channel (`r500` in the BLE protocol), firmware switches `PWM0` to 2.0 MHz (or runs 250 kHz FWR mode within the strict 1 MHz clock spec — selectable via `CONFIG_MA_SCALE_HIGH_FREQ_250K=y`, default `250 kHz` in-spec) and records the calibrated high-frequency magnitude in `r500_deci_ohm`.
- **On-Board 2-Point Calibration References (`R_CAL0`, `R_CAL1`):**
  - `R_CAL0 = 100.0 Ω 0.1%` across `RP0/RN0` (AFE4300 pins 69–70).
  - `R_CAL1 = 750.0 Ω 0.1%` across `RP1/RN1` (AFE4300 pins 67–68).
  - Before every BIA sweep, firmware routes `ISW_MUX` / `VSENSE_MUX` through `R_CAL0` and `R_CAL1`, solving `slope = (750 - 100) / (adc1 - adc0)` and `offset = 100 - slope * adc0`. This cancels AFE4300 gain drift, temperature drift, and series switch resistance automatically.

### 8-Electrode Segmental Handlebar Header (`J5`)
Optional 6-pin JST-GH connector (`J5`):
1. `EL_LH_I` (Left Hand Current, via `100 nF + 2.49 kΩ`)
2. `EL_LH_V` (Left Hand Sense, via `100 nF + 10 kΩ`)
3. `EL_RH_I` (Right Hand Current, via `100 nF + 2.49 kΩ`)
4. `EL_RH_V` (Right Hand Sense, via `100 nF + 10 kΩ`)
5. `HANDLE_DET` (`P1.08`, internally pulled high; shorted to GND by handlebar cable plug)
6. `GND` (cable shield)

When `HANDLE_DET == 0`, firmware automatically runs the 5-segment mux sequence (RH, LH, Trunk, RF, LF) at both low (20/50 kHz) and high (100/250 kHz) frequencies and sets `FLAG_HAS_SEGMENTAL` in `CHAR_MEASUREMENT`.

---

## 5. Power Tree & Battery Life Estimate

### Dual Power Option
- **Default (4× AAA Alkaline/NiMH):** Connect a 4× AAA battery sled to `J1` (JST-PH 2-pin). `Q1` (`AO3401A`) provides lossless reverse-polarity protection. `U3` (`TPS62840YBGR`, 60 nA Iq) bucks 3.6–6.4 V down to `3.00 V` (`+3V0_DIG`).
- **Optional (USB-C + 1S LiPo):** Populate `J2` (USB-C 16-pin), `R14/R15` (5.1 kΩ CC1/CC2), and `U5` (`MCP73831T-2ACI/OT`, `R16 = 2.0 kΩ` → 500 mA charge). Connect a 1000 mAh 1S LiPo with JST-PH to `J1`. `TPS62840` regulates down to 3.0 V (works down to 3.1 V battery cutoff).

### Power Budget (4× AAA Alkaline, ~1100 mAh usable)

| Mode | Duration / Day | Current Draw | Daily Charge |
|---|---|---|---|
| System OFF + TLV3691 + TPS62840 + leakage | 23 h 59 m 20 s | ~0.8 µA | 0.019 mAh |
| Active weigh + BIA + BLE sync (2×/day, 20 s each) | 40 s | ~32 mA (LED on) | 0.356 mAh |
| **Total** | **24 h** | **~15.6 µA avg** | **0.375 mAh/day** |

- **Estimated Battery Life:** `1100 mAh / 0.375 mAh/day ≈ 2,930 days` (> 4 years realistic including alkaline self-discharge; ~18–24 months with heavy multi-user household use).

---

## 6. 4-Layer PCB Stackup & Layout Guidelines (`hardware/ma_scale.kicad_pcb`)

- **Board size:** `60.0 × 45.0 mm`, `1.6 mm` FR-4 (JLCPCB JLC04161H-7628 4-layer stackup, ENIG surface finish).
- **Stackup:**
  - `F.Cu` (L1): MDBT50Q-1MV2 (east edge with antenna overhanging keep-out), AFE4300PNR (west analog island), TPS62840, electrode safety passives (`C_BLK`, `R_LIM`), HT16K33, JST headers.
  - `In1.Cu` (L2): Solid `GND` reference plane, partitioned under `U2` with a single-point bridge between `AGND` and `DGND` directly beneath the AFE4300 thermal/ground pins. **Clear all copper on all 4 layers** in the `11 × 16 mm` antenna keep-out under the MDBT50Q-1MV2 east edge.
  - `In2.Cu` (L3): `+3V0_DIG` and LC-filtered `+3V0_ANA` power pours.
  - `B.Cu` (L4): Display connector / hidden-until-lit 7-seg LED mounting pads (faces UP toward smoked glass when PCB is inverted in housing), SWD pogo pads (`J6`), piezo wake preamp (`U8`).
- **Routing rules:**
  - Keep `BRIDGE_SIG_P` / `BRIDGE_SIG_N` tightly coupled differential pair (`0.2 mm` trace / `0.2 mm` gap), guarded by `AGND` pour.
  - Route `AFE_CLK_1M` and SPI lines away from `INP1/INM1` and `VSENSE0..3`.
  - Maintain `≥ 1.0 mm` creepage between electrode-side pads (`EL_*`) and digital ground/USB rails.

---

## 7. Mechanical Integration (`hardware/enclosure.scad`)

Designed around a standard **300 × 300 × 6 mm tempered glass** platform with 4 ITO-coated (or adhesive 304 stainless steel foil) quadrant foot electrodes:
- **4× Corner Load-Cell Foot Mounts:** Hold standard `34 × 34 × 8 mm` 50 kg half-bridge load cells with a cantilevered central boss so the strain gauge bends freely under load without bottoming out, plus a recessed silicone anti-slip foot pad pocket and strain-relieved wire exit channel.
- **Central Mainboard Housing (`68 × 53 × 18 mm`):** Bonds to the underside of the glass via 3M VHB 4910 tape, aligns the 7-segment display window against the smoked display aperture, provides M2.5 brass heat-set insert bosses for the `60 × 45 mm` PCB, and exposes a bottom-access tare button + cable channels to all 4 corners and the 4× AAA battery sled.
