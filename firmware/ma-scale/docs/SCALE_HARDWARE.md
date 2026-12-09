# MA BIA Smart Scale — Open Hardware Design

Open-hardware, zero-cloud bioelectrical impedance analysis (BIA) smart scale designed to replace proprietary Renpho / Qingniu scales in `:things`. Measures body weight (0.01 kg resolution, 180 kg max) and dual-frequency tetrapolar BIA (50 kHz & 125 kHz I/Q in-spec, plus 20/100 kHz segmental for optional 8-electrode handlebar), computing body fat %, lean mass, muscle mass, bone mass, total body water %, BMR, and visceral fat entirely on-device in `:things` (`BodyComposition.kt`).

---

## 1. Architecture Overview

```
                    +-------------------------------------------------------+
 4x 50 kg Half-     |  4-Cell Full Wheatstone Bridge (4-Corner Ring)        |
 Bridge Load Cells -+-> EXC+ (VLDO 1.7V, pin 16) / EXC- (GND)              |
                    |  SIG+ / SIG- --[1k + 100nF RC]--> INP1(2) / INM1(3)  |
                    +----------------------------+--------------------------+
                                                 |  R_G = 1.10k 0.1% (7-8, A1=183)
 4x Foot Electrodes --[1uF 50V X7R + AFE-side ESD + Fig.12 10k]--+
 (LF_I, RF_I, LF_V, RF_V)                        |               |
                                                 v               v
 4x Handbar Header  --[1uF 50V X7R + AFE-side ESD + Fig.12 10k]->+-------------------+
 (J5: LH_I, RH_I, LH_V, RH_V, HANDLE_DET)                        |  TI AFE4300PNR    |
                                                                 |  (LQFP-80)        |
 100R 0.1% + 750R 0.1% 4-Wire Kelvin Cal Refs ------------------>|  16-bit ADC (WS)  |
 (w/ 10k VSENSE replication) + R_DAC=2.49k (19->20)              |  DDS + I/Q (BCM)  |
                                                                 +---------+---------+
                                                                           | SPI (2 MHz Mode 1, SCK=P0.13)
                                                                           | + 800kHz/1MHz CLK + RDY + RST
                                                                 +---------+---------+
 Piezo Disc -> 100k + BAT54S -> TLV3691 (75 nA, 50 mV ref) ----->|  Raytac MDBT50Q-  |
 Tare Button (SW1) ----------------------------------> BTN_TARE ->|  1MV2 (nRF52840,  |
                                                                 |  chip antenna,    |
                                                                 |  FCC SH6MDBT50Q)  |
                                                                 +----+---------+----+
                                                                      | I2C0    | High-Side Gated
                                                                      v         v 3:1 AIN4 (0 nA)
                                                      J4: Native 3.0V SSD1306/  VBAT Sense
                                                      SH1106 White I2C OLED     (Q4+Q2, 200k/100k)
                                                      (Q3 gated +3V0_DISP,      (3x AAA or 1S LiPo)
                                                       I2C pull-ups on gated)
```

### Core Silicon Selection

| Subsystem | Part | Rationale |
|---|---|---|
| **MCU + BLE 5.3** | **Raytac MDBT50Q-1MV2** (nRF52840, **ceramic chip antenna**, Ver. J) — drop-in alternative: **u-blox NINA-B306** | Pre-certified **FCC ID `SH6MDBT50Q`** / IC `8017A-MDBT50Q` / CE / TELEC modular approval. Eliminates RF matching and intentional radiator FCC testing when the 5.5 mm east-edge chip-antenna keep-out zone is cleared across all 4 layers. Runs on internal 32.768 kHz RC oscillator (`CONFIG_CLOCK_CONTROL_NRF_K32SRC_RC=y`, 500 ppm calibrated) so no external 32 kHz crystal is required. |
| **Weigh Scale + BIA AFE** | **TI AFE4300PNR** (LQFP-80, `SBAS586C`) | Single-chip 16-bit sigma-delta ADC + INA (`R_G = 1.10 kΩ 0.1%` across pins 7–8 → `A1 = 183`) + 1.7 V bridge excitation LDO (`VLDO` pin 16) + 6-bit 1 MSPS DDS + synchronous I/Q demodulator (`4.7 µF` X7R on pins 47–48 and 49–50) + internal 6:2 current/voltage electrode switch matrices (`ISW_MUX`, `VSENSE_MUX`). |
| **Step-On Wake** | **TI TLV3691IDCKR** (SC-70-5, `SBOS694A`, 75 nA comparator, 17 mV internal hysteresis) + `BAT54S` clamp + 12 mm piezo disc | Zero-polling wake from nRF52840 System OFF (`V_REF = 49.9 mV` via `10 MΩ / 169 kΩ` at 295 nA; `100 kΩ` + `BAT54S` + `1 nF` input protection; ~0.8 µA total standby current). |
| **Display** | **Native 3.0 V 0.96"/1.3" White `SSD1306`/`SH1106` I2C OLED module** (`J4`) | Internal OLED charge pump operates natively from `+3V0_DISP` (no 5 V boost or HT16K33 needed, saving 2 ICs and BOM cost), shines crisp white through smoked glass ("hidden-until-lit"), and draws 0 µA in sleep via `Q3` (`AO3401A`) with `I2C0` pull-ups (`R13`/`R17` = `4.7 kΩ`) on `+3V0_DISP` + `100 kΩ` rail bleed (`R33`) + `100 kΩ` gate pull-up (`R34`). |
| **Power Regulator** | **TI TPS62840DLCR** (SON-8, `SLVSEC6D`, 60 nA Iq buck, 1.8–6.5 V → 3.00 V, 750 mA, `R25 = 52.3 kΩ 1%`) | SON-8 package is straightforward to assemble and inspect (vs 0.4 mm WCSP). Handles **both** **3× AAA** alkaline/NiMH (`3.0–4.95 V`, safely under 6.5 V abs max!) **and** optional **1S LiPo** (`3.0–4.2 V`) with optional USB-C **`MCP73832T-2ACI/OT`** (open-drain `STAT`, safe for 3.0 V GPIO) + `4.7 µF` VBAT cap. |

---

## 2. Electrical Safety — IEC 60601-1 Patient Auxiliary Current Compliance

BIA injects a small AC excitation current between two skin-contact electrodes (`IOUTP`, `IOUTN`) and measures the resulting differential voltage across two separate Kelvin sense electrodes (`VSENSEP`, `VSENSEN`). Because the user stands barefoot on conductive pads, **IEC 60601-1 (Table 3, Type BF Applied Part)** limits must be met under both **Normal Condition (NC)** and **Single-Fault Condition (SFC)**:

| Limit Category | IEC 60601-1 Limit (NC / SFC) | MA-Scale Design Target | Worst-Case Calculation |
|---|---|---|---|
| **DC Patient Auxiliary Current** | 10 µA / 50 µA | **< 0.1 µA** | Every electrode lead passes through a `1 µF, 50 V, X7R` 1206 DC-blocking capacitor (`C1..C8`, insulation resistance > 10 GΩ → < 0.3 nA at 3 V; > 1.6 mm pad-to-pad creepage). ESD diode arrays (`U6, U7`) sit on the **AFE side** of `C1..C8` so an ESD diode fault cannot inject DC into the patient. |
| **AC Patient Auxiliary Current @ 20–125 kHz** | 200 µA RMS / 500 µA RMS @ 20 kHz (500 µA / 1 mA @ 50 kHz) | **~93–100 µA RMS** (compliant even at 20 kHz!) | Excitation current is set at the DAC filter input (`DACOUT` pin 19 → `C27 = 1 µF X7R` + `R_DAC = 2.49 kΩ 1%` → `DAC_FILT_IN` pin 20) in series with AFE4300 internal `R1 = 1.5 kΩ ±20%`. No `2.49 kΩ` resistors sit in the `IOUT` feedback loop, so `OPAMP1` never clips! |

### Excitation Current & OPAMP1 Headroom Verification (`SBAS586C` §7.3.2.1 & Fig. 12–13)

1. **DAC excitation current (`V_DACOUT = 1.05 V_pp = 371.2 mV RMS`):**
   - Nominal (`R1 = 1.5 kΩ`, `R_DAC = 2.49 kΩ`):
     $$I_{\text{exc,nom}} = \frac{371.2\text{ mV}}{1500\ \Omega + 2490\ \Omega} = \mathbf{93.0\ \mu\text{A RMS}}$$
   - Worst-case low `R1` (`-20%` → `1.20 kΩ`):
     $$I_{\text{exc,max}} = \frac{371.2\text{ mV}}{1200\ \Omega + 2490\ \Omega} = \mathbf{100.6\ \mu\text{A RMS}}$$
   - Strictly within IEC 60601-1 Type BF NC limits across the entire 20–125 kHz band (`200 µA RMS` @ 20 kHz, `500 µA RMS` @ 50 kHz), and independent of `Z_body` (constant-current drive!).
2. **OPAMP1 Output Swing Headroom:**
   - Because `IOUT0..3` no longer carry `2.49 kΩ` series resistors inside the feedback loop, `OPAMP1`'s `1.0 V_pp` (`353.5 mV RMS`) output compliance supports up to `353.5 mV / 93 µA ≈ 3.8 kΩ` total body + skin-contact impedance without clipping!
   - `10 kΩ 1%` DC feedback resistors (`R1, R2, R5, R6` wired to star node `BIA_DC_MID` per `SBAS586C` Fig. 12) stabilize the DC operating point of `OPAMP1` when electrodes are open-circuit.
   - `R_CM = 1.0 kΩ` (`R28`) + `C_CM = 1 nF` (`C30`) to GND on `IOUT4` (pin 23, switched in via `ISW_MUX` bit 14 `IOUTP4` during all BCM runs per `SBAS586C` Fig. 13 Method 2) preserves `OPAMP1` phase margin under capacitive electrode/body loading.
3. **Voltage sense leads (`VSENSE0..3`, pins 38/37/36/35):**
   - Electrode → `1 µF 50 V X7R` DC-blocking cap (`C3, C4, C7, C8`) → AFE-side ESD clamp (`U6`/`U7` `SRV05-4`) → `10.0 kΩ 1%` series protection (`R3, R4, R7, R8`) → `VSENSE0..3`.
   - Because AFE4300 `VSENSE` input impedance is `50 kΩ` (`SBAS586C` §6.6), the exact same `10.0 kΩ 1%` series resistors (`R29..R32`) are replicated on all four calibration sense pins (`VSENSEP_R0/M_R0/P_R1/M_R1`, pins 40/42/39/41), canceling the divider attenuation with **0% systematic calibration error**.
4. **Mains Isolation:**
   - Primary 3× AAA battery operation provides inherent galvanic isolation from mains. When the optional USB-C LiPo charger (`U5` `MCP73832`) is populated, firmware checks `NRF_POWER->USBREGSTATUS` (`VBUS` detected on `MDBT50Q-1MV2` pin 32) and **refuses BIA excitation whenever USB VBUS is present**.

---

## 3. Load-Cell Wheatstone Bridge Wiring

Four standard 50 kg 3-wire half-bridge strain-gauge load cells (nominal 1000 Ω per leg, 1.0 ± 0.1 mV/V full-scale sensitivity) mount at the four corners of the 300 × 300 mm tempered-glass platform.

Standard wire color convention (verify with a multimeter before soldering — measure 1000 Ω from center tap to each outer leg, 2000 Ω outer-to-outer):
- **Red** = center tap (strain-gauge midpoint)
- **White** = leg A (tension)
- **Black** = leg B (compression)

Combine the four half-bridges into a single 4-corner ring Wheatstone bridge on terminal block `J3` (4-pin JST-XH: `1=EXC+`, `2=EXC-`, `3=SIG+`, `4=SIG-`):

```
                      EXC+ (VLDO 1.7 V, J3.1)
                                 |
                             [FL Red]
                           /          \
                   [FL Black]        [FL White]
                       |                  |
                    FL_BL_B            FL_FR_W
                       |                  |
                   [BL Black]        [FR White]
                       |                  |
  SIG- (INM1, J3.4) <--[BL Red]      [FR Red]--> SIG+ (INP1, J3.3)
                       |                  |
                   [BL White]        [FR Black]
                       |                  |
                    BL_BR_W            FR_BR_B
                       |                  |
                   [BR White]        [BR Black]
                           \          /
                             [BR Red]
                                 |
                         EXC- (GND, J3.2)
```

Pairwise wiring checklist (matches the ring diagram above 1:1):
- **Corner 1 (Front-Left, FL):** Red → `EXC+ (VLDO, J3.1)`, White → `FL_FR_W` (joins FR White), Black → `FL_BL_B` (joins BL Black)
- **Corner 2 (Front-Right, FR):** Red → `SIG+ (INP1, J3.3)`, White → `FL_FR_W` (joins FL White), Black → `FR_BR_B` (joins BR Black)
- **Corner 3 (Back-Left, BL):** Red → `SIG- (INM1, J3.4)`, White → `BL_BR_W` (joins BR White), Black → `FL_BL_B` (joins FL Black)
- **Corner 4 (Back-Right, BR):** Red → `EXC- (GND, J3.2)`, White → `BL_BR_W` (joins BL White), Black → `FR_BR_B` (joins FR Black)

### Signal Budget & Resolution
- Combined capacity: `4 × 50 kg = 200 kg` (firmware flags overload above `180.00 kg`).
- Excitation `VLDO = 1.70 V` (pin 16, `C16 = 470 nF` X7R to GND); full-scale bridge output at 200 kg = `1.70 V × 1.0 mV/V = 1.70 mV`.
- Mandatory INA gain resistor `R_G` (`R26`) = **`1.10 kΩ 0.1%`** between `INP_R` (pin 7) and `INM_R` (pin 8) sets first-stage gain `A1 = 1 + 2 × 100 kΩ / 1.10 kΩ = 182.8 ≈ 183` (second-stage `WS_PGA_GAIN = 1`).
- Full-scale INA output at 200 kg = `1.70 mV × 182.8 = 310.8 mV` across the 16-bit bipolar ADC (`±1.7 V` ratiometric `VLDO` reference → `~5,991` counts at 200 kg → `~30.0 counts / 0.01 kg` → `~33 g/LSB` raw, oversampled at 128 SPS → `< 10 g` effective noise floor, comfortably supporting `0.01 kg` precision).
- Anti-alias RC filter on `INP1/INM1` (pins 2/3): `R10 = R11 = 1.0 kΩ`, `C17 = C18 = 100 nF` common-mode, `C19 = 100 nF` differential (`f_c ≈ 530 Hz`).

---

## 4. BIA Frequency, Pinout & Self-Calibration Design

### Verified Silicon Pin Maps

- **`TI AFE4300PNR` (`U2`, LQFP-80, `SBAS586C` §5):**
  - Power: `AVDD (+3V0_ANA)` = pins `18, 46, 80` (no DVDD pin); `AVSS (GND)` = pins `1, 6, 9, 14, 21, 32, 45, 60, 77` (all 9 grounded).
  - Ref/LDO: `VLDO` = pin `16` (`470 nF` X7R to GND); `VREF` = pin `17` (`470 nF` X7R to GND).
  - Weight Scale: `INP1/INM1` = `2/3`; `INP_R/INM_R` = `7/8` (`R_G = 1.10 kΩ 0.1%`). Unused `INP2..4/INM2..4` (`4,5,10,11,12,13`) tied to GND.
  - BCM Drive/Filter: `DACOUT (19)` → `1 µF X7R + 2.49 kΩ` → `DAC_FILT_IN (20)`; `OUTM_I_FILT/OUTP_I_FILT (47/48)` = `4.7 µF X7R`; `OUTM_Q_FILT/OUTP_Q_FILT (49/50)` = `4.7 µF X7R`.
  - Electrodes: `IOUT0..3` = `27, 26, 25, 24`; `IOUT4 (23)` → `R_CM=1 kΩ + C_CM=1 nF` to GND; `VSENSE0..3` = `38, 37, 36, 35`.
  - Calibration Kelvin pairs: `R_CAL0 = 100.0 Ω 0.1%` across `RP0 (29)` / `RN0 (31)` sensed via `10 kΩ` to `VSENSEP_R0 (40)` / `VSENSEM_R0 (42)`; `R_CAL1 = 750.0 Ω 0.1%` across `RP1 (28)` / `RN1 (30)` sensed via `10 kΩ` to `VSENSEP_R1 (39)` / `VSENSEM_R1 (41)`.
  - SPI + Control: `SCLK=58`, `SDIN=57`, `SDOUT=56`, `STE=54`, `RDY=59`, `RST=53`, `CLK=79`.
  - Strictly NC: `43, 44, 52, 55, 61–76, 78` (plus unused `AAUX1=15`, `AAUX2=51`, `IOUT5=22`, `VSENSE4=34`, `VSENSE5=33`).

- **`Raytac MDBT50Q-1MV2` (`U1`, Ver. J §2.5, ceramic chip antenna):**
  - Power/USB/Debug: `VDD=28`, `VDDH=30` (both `+3V0_DIG`; `DCCH` pin `31` NC per Ver. J §8.3); `VBUS(5V)=32`; `D-/D+=34/35`; `GND=1, 2, 15, 33, 55`; `SWDIO=51`, `SWDCLK=53`, `nRESET(P0.18)=40`.
  - AFE SPI & Control: `SCK=P0.13 (pin 37, moved OFF RF-sensitive low-freq P0.03!)`, `MOSI=P0.04 (20)`, `MISO=P0.05 (21)`, `CSN=P0.06 (22)`, `CLK=P0.07 (23)`, `RDY=P0.30 (14)`, `RST=P0.31 (12)`.
  - Peripherals: `I2C_SDA=P0.26 (19)`, `I2C_SCL=P0.27 (16)`, `DISP_PWR_EN=P0.08 (24)`, `HANDLE_DET=P1.08 (25)`, `CHG_STAT=P1.09 (26)`, `WAKE_IRQ=P0.11 (27)`, `BTN_TARE=P0.12 (29)`, `VBAT_SENSE_EN=P0.29 (10)`, `VBAT_DIV_MID=P0.28/AIN4 (13)`.

### Valid AFE4300 I/Q & FWR Frequency Plan (`SBAS586C` §7.6.1.10–12)

In I/Q demodulation mode, `SBAS586C` requires `IQ_DEMOD_CLK = f_CLK / IQ_DEMOD_CLK_DIV_FAC = 4 × f_DAC`, and `f_CLK` must remain `≤ 1.024 MHz` (never 2 MHz / 500 kHz!). I and Q channels are selected via `ADC_CONTROL_REGISTER2 (0x10)` (`0x0063` for I / FWR, `0x0065` for Q), while `DEVICE_CONTROL2 (0x0F)` bits `[13:11]` select `IQ_DEMOD_CLK_DIV_FAC`:

| Measurement Slot | Mode | `f_CLK` (PWM0 on P0.07) | `IQ_DEMOD_CLK_DIV_FAC` | `BCM_DAC_FREQ` | Exact `f_exc` |
|---|---|---|---|---|---|
| **Primary 50 kHz (`r50`)** | **I/Q** (`0x0063`/`0x0065`) | `800.0 kHz` (`1250 ns` exact, 16 MHz / 20) | `DIV = 4` (`010b` → `0x1000`) | `64` (`0x0040`) | **`50.000 kHz`** |
| **High-Freq (`r500` wire slot)** | **I/Q** (`0x0063`/`0x0065`) | `1.000 MHz` (`1000 ns` exact, 16 MHz / 16) | `DIV = 2` (`001b` → `0x0800`) | `128` (`0x0080`) | **`125.000 kHz`** (in-spec inside 150 kHz DAC LPF; `128 kHz` at 1.024 MHz) |
| **Segmental Low (`20 kHz`)** | **FWR** (`0x0063`) | `1.000 MHz` (`1000 ns`) | N/A (`0x0000`) | `20` (`0x0014`) | **`19.531 kHz`** |
| **Segmental High (`100 kHz`)** | **I/Q** (`0x0063`/`0x0065`) | `800.0 kHz` (`1250 ns`) | `DIV = 2` (`001b` → `0x0800`) | `128` (`0x0080`) | **`100.000 kHz`** |

Before every frequency band, firmware performs a fresh 2-point calibration across `R_CAL0 = 100.0 Ω 0.1%` and `R_CAL1 = 750.0 Ω 0.1%` (canceling gain, switch resistance, replicated 10 kΩ sense attenuation, and asynchronous I/Q phase offset per `SBAS586C` §8.1.3).

### 8-Electrode Segmental Handlebar Header (`J5`)
Optional 6-pin JST-GH connector (`J5`):
1. `EL_LH_I` (Left Hand Current, via `1 µF 50 V X7R` + AFE-side ESD + `10 kΩ` DC fb)
2. `EL_LH_V` (Left Hand Sense, via `1 µF 50 V X7R` + AFE-side ESD + `10 kΩ` series)
3. `EL_RH_I` (Right Hand Current, via `1 µF 50 V X7R` + AFE-side ESD + `10 kΩ` DC fb)
4. `EL_RH_V` (Right Hand Sense, via `1 µF 50 V X7R` + AFE-side ESD + `10 kΩ` series)
5. `HANDLE_DET` (`P1.08`, pin 25, internally pulled high; shorted to GND by handlebar cable plug)
6. `GND` (cable shield)

---

## 5. Power Tree, Gated VBAT Sense & Battery Life Estimate

### Dual Power Option
- **Default (3× AAA Alkaline/NiMH, `3.0–4.95 V`):** Connect a 3× AAA battery sled (`Keystone 2474`) to `J1` (JST-PH 2-pin). Keeping cell count at 3× AAA caps fresh open-circuit voltage at `4.95 V` — well below `TPS62840`'s `6.5 V` `VIN`/`EN` absolute maximum! `Q1` (`AO3401A`) provides lossless reverse-polarity protection. `U3` (`TPS62840DLCR`, SON-8, 60 nA Iq, `MODE=GND`, `STOP=GND`, `R25 = 52.3 kΩ 1%` per `SLVSEC6D` Table 1) regulates `3.0–4.95 V` down to `3.00 V` (`+3V0_DIG`, entering 100% duty-cycle pass-through at 120 nA Iq near end-of-life).
- **Optional (USB-C + 1S LiPo, `3.0–4.2 V`):** Populate `J2` (USB-C 16-pin), `R14/R15` (`5.1 kΩ` CC1/CC2), `U5` (`MCP73832T-2ACI/OT` with open-drain `STAT` safe for 3.0 V `P1.09`), `R16` (`2.0 kΩ` → 500 mA), `C11` (`10 µF` on `VBUS`), and `C31` (`4.7 µF` on `VBAT`).
- **High-Side Gated `VBAT` Divider (0 nA Standby):** Taps `VBAT_PROT` (after `Q1`) through P-FET `Q4` (`AO3401A`, gate pulled to `VBAT_PROT` via `R36 = 1 MΩ`), driven by N-FET `Q2` (`BSS138W`, gate `P0.29` with `R21 = 100 kΩ` pull-down). When enabled, `R18 = 200 kΩ` / `R19 = 100 kΩ` (3:1 divider) + `C32 = 10 nF` sampling cap feeds `P0.28/AIN4` (`1.65 V` max on 3× AAA, `1.40 V` max on 1S LiPo). When off, `0 nA` flows and `AIN4` sees `0 V` (zero ESD-diode back-powering).

### Power Budget (3× AAA Alkaline, ~1100 mAh usable)

| Mode | Duration / Day | Current Draw | Daily Charge |
|---|---|---|---|
| System OFF (`0.4 µA`) + `TLV3691` (`0.075 µA`) + `V_REF` (`0.295 µA`) + `TPS62840` (`0.06 µA`) + leakage | 23 h 59 m 20 s | ~1.0 µA | 0.024 mAh |
| Active weigh + BIA + OLED (`SSD1306` ~12 mA) + BLE sync (2×/day, 20 s each) | 40 s | ~20 mA | 0.222 mAh |
| **Total** | **24 h** | **~10.3 µA avg** | **0.246 mAh/day** |

- **Estimated Battery Life:** `1100 mAh / 0.246 mAh/day ≈ 4,470 days` (> 3–4 years realistic including alkaline self-discharge; ~2+ years with heavy multi-user household use).

---

## 6. 4-Layer PCB Stackup & Layout Guidelines (`hardware/ma_scale.kicad_pcb`)

- **Board size:** `60.0 × 45.0 mm`, `1.6 mm` FR-4 (JLCPCB JLC04161H-7628 4-layer stackup, ENIG surface finish).
- **Manufacturing files:** `hardware/bom_jlcpcb.csv`, `hardware/cpl_jlcpcb.csv`, `hardware/netlist.txt`, `hardware/ma_scale.kicad_pcb`.
- **Stackup:**
  - `F.Cu` (L1): `U1` (`MDBT50Q-1MV2` east edge with ceramic chip antenna overhanging keep-out), `U2` (`AFE4300PNR` LQFP-80 west analog island), `U3` (`TPS62840DLCR` SON-8), electrode safety passives (`C1..C8` 1206 `1 µF 50 V X7R` + AFE-side `U6`/`U7` `SRV05-4`), `J4` OLED header + `Q3` gate, `U8` (`TLV3691`) + `D1` (`BAT54S`), JST headers.
  - `In1.Cu` (L2): Solid `GND` reference plane, partitioned under `U2` with a single-point bridge between `AGND` and `DGND` directly beneath `U2`'s 9 `AVSS` pins. **Clear all copper on all 4 layers** in the `5.5 × 16 mm` ceramic chip antenna keep-out along the east edge (`X = 154.5..160.0 mm`).
  - `In2.Cu` (L3): `+3V0_DIG` and ferrite-filtered (`FB1` `GZ1608D601TF`) `+3V0_ANA` power pours.
  - `B.Cu` (L4): Mounting zone for native 3.0 V 0.96"/1.3" white `SSD1306`/`SH1106` I2C OLED module (faces UP toward smoked glass when PCB is inverted in housing), SWD pogo pads (`J6`).
- **Routing rules:**
  - Keep `BRIDGE_SIG_P` / `BRIDGE_SIG_N` tightly coupled differential pair (`0.2 mm` trace / `0.2 mm` gap), guarded by `AGND` pour.
  - Place `R26` (`1.10 kΩ R_G`), `C14/C16` (`470 nF`), `C27/R27` (`1 µF + 2.49 kΩ`), `C28/C29` (`4.7 µF`), and Kelvin cal resistors `R9/R12` immediately adjacent to their `U2` pins.
  - Route `AFE_CLK` and SPI (`SCK=P0.13`) away from `INP1/INM1` and `VSENSE0..3`.
  - Maintain `≥ 1.6 mm` creepage across `C1..C8` (1206) between electrode-side pads (`EL_*`) and AFE/digital ground.

---

## 7. Mechanical Integration (`hardware/enclosure.scad`)

Designed around a standard **300 × 300 × 6 mm tempered glass** platform with 4 ITO-coated (or adhesive 304 stainless steel foil) quadrant foot electrodes:
- **4× Corner Load-Cell Foot Mounts:** Hold standard `34 × 34 × 8 mm` 50 kg half-bridge load cells with a cantilevered central boss so the strain gauge bends freely under load without bottoming out, plus a recessed silicone anti-slip foot pad pocket and strain-relieved wire exit channel.
- **Central Mainboard Housing (`68 × 53 × 18 mm`):** Bonds to the underside of the glass via 3M VHB 4910 tape, aligns the 0.96"/1.3" white OLED light-baffle aperture against the smoked display window, provides M2.5 brass heat-set insert bosses for the `60 × 45 mm` PCB, and exposes a bottom-access tare button + cable channels to all 4 corners and the 3× AAA battery sled.
