# FindFamily AirTag-Shaped UWB + BLE Tag — Hardware Design

Companion to `FINDFAMILY_UWB_TRACKER_DESIGN.md` and `firmware/findfamily-tracker/`.

Goal: fit a **Qorvo UWB (FiRa 802.15.4z ch 5/9)** + **Nordic BLE 5 MCU** tracker
(crowd-finding BLE extended beacon + Android FiRa UWB precision finding + piezo
buzzer + accelerometer + CR2032 coin cell) into the **exact Apple AirTag
envelope (`31.9 mm Ø × 8.0 mm` thick)** using pre-certified modules rather than
bare-chip RF design.

---

## 1. Mechanical Reality Check (Module Fit Inside 31.9 mm AirTag)

An Apple AirTag is **`31.9 mm` outer diameter × `8.0 mm` total height**. With a
`1.45 mm` radial enclosure wall, the usable circular PCB is **`29.0 mm Ø`**
(radius `14.5 mm`).

| Architecture | Modules & Verified Dimensions | Diagonal / PCB Fit (29 mm Ø) | Z-Stack w/ CR2032 (`3.2 mm`) | Verdict |
|---|---|---|---|---|
| **Option 1 (Recommended): Single Combo Module** | **Murata Type 2AB (`LBUA5QJ2AB-828`)**: Qorvo `QM33120W` + Nordic `nRF52840` + clocks + FCC ID `VPYLB2AB` — **`10.5 × 8.3 × 1.44 mm`** | `13.38 mm` diagonal — **fits easily** with room for 2 chip antennas, piezo, LIS2DH12, TPS63900, and 2× 220 µF reservoir caps | `0.8 + 1.44 + 0.8 + 3.2 + 0.6` = **`6.8 mm`** (comfortably under `8.0 mm`!) | **Best fit for true AirTag shape.** Requires two small SMD chip antennas (`2.4 GHz` + `UWB 6.5/8 GHz`) with reference π-matches. |
| **Option 2: Two Built-in-Antenna Modules** | **Qorvo `DWM3000`** (`DW3110` + ceramic UWB antenna, **`23.0 × 13.0 × 2.9 mm`**) + **u-blox `ANNA-B402`** (`nRF52833` + built-in BLE antenna, **`6.5 × 6.5 × 1.2 mm`**) *(or Insight SiP `ISP1807` `nRF52840`, `8.0 × 8.0 × 1.0 mm`)* | DWM3000 sits at `y = -6.0..+7.0 mm` (chord width `25.4 mm > 23.0 mm`); ANNA-B402 sits at `y = -13.2..-6.7 mm` (chord width `12.0 mm > 6.5 mm`) — **fits 29.0 mm Ø!** | `0.8 + 2.9 + 0.8 + 3.2 + 0.6` = **`8.3 mm`** (~AirTag height using twist-off backplate as battery `+` contact) | **Best zero-RF-tuning option** if you want zero external antennas/matching networks and can accept `8.3–8.5 mm` height. |
| **Option 3 (Does NOT Fit AirTag)** | **Qorvo `DWM3001C`** (`DW3110` + `nRF52833` + antennas + LIS2DH12, **`27.0 × 19.13 × 3.2 mm`**) | **`33.09 mm` diagonal > `31.9 mm` AirTag OD!** | `> 8.8 mm` | **Rejected for AirTag shell.** Only fits a larger `~36 mm Ø × 9.5 mm` puck. |

> **Why Option 1 (`Murata Type 2AB`) wins for an AirTag clone:** It integrates
> **both** Qorvo's `QM33120W` (next-gen DW3xxx-compatible FiRa UWB silicon) and
> Nordic's **`nRF52840`** (1 MB flash / 256 kB RAM + USB, vs `nRF52833`'s 512 kB /
> 128 kB) into a **`10.5 × 8.3 × 1.44 mm`** resin-molded SiP that is less than
> 1/5th the footprint and half the height of `DWM3000`. That leaves generous
> PCB perimeter for clean orthogonal BLE and UWB antenna keep-outs, a loud piezo
> buzzer, and the CR2032 pulse-reservoir capacitors.
>
> **If you specifically want zero antenna tuning (two discrete modules):** build
> **Option 2 (`DWM3000` + `ANNA-B402` or `ISP1807`)** — exact chord geometry and
> wiring for **both** Option 1 and Option 2 are given below.

---

## 2. The CR2032 + UWB Power Problem (Critical!)

A **CR2032** (`3.0 V` nominal, `~225 mAh`, `20.0 × 3.2 mm`) gives ~1 year of
BLE crowd-finding (~15–25 µA average budget), **but** a CR2032 has `10–30 Ω`
internal impedance (rising to `50+ Ω` when cold or half-used). A bare CR2032
**cannot** directly supply a `80–130 mA` UWB TX/RX burst without browning out
below `2.0 V`.

**Mandatory Power Tree (identical for Option 1 and Option 2):**

```
  CR2032 (2.0–3.2 V, 225 mAh)
    │  (twist-off metal backplate = + contact; PCB gold pad = - contact)
    ▼
  TI TPS63900 Buck-Boost (75 nA Iq!!, 1.8–5.5 V in → 3.0 V out, 400 mA)
    │  [set input current limit ILIM = 10–25 mA so CR2032 never sags]
    ▼
  Pulse Reservoir: 2× 220 µF / 6.3 V Low-ESR Polymer-Tantalum or X5R MLCC
    │  (ESR < 50 mΩ, leakage < 2 µA; supplies 1–2 ms 130 mA UWB bursts!)
    ├──► UWB + Nordic BLE Module (VDD = 3.0 V; internal DC/DC enabled)
    ├──► ST LIS2DH12TR Accelerometer (~2 µA motion wake)
    └──► PAM8904 Piezo Boost Driver → 12–14 mm flat piezo disc (off unless ringing)
```

- **Why `TI TPS63900` (`75 nA` Iq) instead of `TPS63802` (`11 µA` Iq):** On a
  `225 mAh` CR2032, `11 µA` regulator Iq alone burns **~96 mAh/year (43% of the
  entire battery!)**. `TPS63900`'s `75 nA` Iq burns `< 0.7 mAh/year` AND includes
  a programmable **input current limit** that naturally trickle-charges the
  `440 µF` output reservoir without over-drawing the coin cell.
- **VBAT sense:** Do **not** use a permanent resistive divider on a CR2032 (even
  `2× 1 MΩ` wastes `1.5 µA`). Instead, sample `VDD` or gate the divider with a
  GPIO/NFET once per hour, or use the `nRF52` internal `VDD` SAADC channel
  (zero external parts, zero standby current — and when `TPS63900` drops into
  bypass/tracks low battery, or via a GPIO-switched `100 kΩ` divider on `VBAT`
  sampled once per 15-min epoch).

---

## 3. Option 1 Detail: Murata Type 2AB (`LBUA5QJ2AB-828`) — Recommended

### Key Module Specs (from Murata `SP-2AB-828_I`)
- **Silicon:** Qorvo `QM33120W` (802.15.4z FiRa UWB ch 5 & 9, STS) + Nordic `nRF52840` (BLE 5.2, 1 MB flash, 256 kB RAM, USB) — SPI between them is wired **internally** inside the `10.5 × 8.3 × 1.44 mm` package!
- **Certification:** FCC Single Modular Approval **`FCC ID: VPYLB2AB`**, IC `772C-LB2AB`, BT QDID `138767`, approved under **FCC Part 15.519 (handheld UWB)**.
- **Antennas (critical to stay under `VPYLB2AB`'s existing FCC grant — see `SP-2AB-828_I` §15.3):**
  - To avoid a Class II Permissive Change (C2PC), use the exact antennas already certified under `VPYLB2AB`:
    - `ANT1` (Pin 37, UWB ch 5/9): Qorvo **`WB003`** (TWR/TDoA PCB antenna, 3.9/2.8 dBi) or Murata **`REMC22003`** (0.9/2.8 dBi).
    - `BT_ANT` (Pin 17, 2.4 GHz BLE): Murata **`JS-1055_2AB_EVB_Layout.dxf`** PCB antenna (`-3.8 dBi`).
  - *Alternative (if space forces ceramic chip antennas like Johanson `2450AT18A100` + UWB chip antenna):* fits even easier on a 29 mm circle, but changing antenna type from §15.3 triggers a C2PC if sold commercially.
  - *Portable use note (§15.4):* `VPYLB2AB`'s modular grant was filed for mobile (`≥20 cm`) separation; a commercial pocket/keychain tag still needs a §2.1093 portable SAR-exemption check (and standard Part 15B host verification), though both UWB and BLE transmit well below SAR test exclusion thresholds.
  - `ANT2` (Pin 27) → NC (single-antenna FiRa responder; the phone's multi-antenna array computes azimuth/elevation).

### Pin Connections (`LBUA5QJ2AB-828`)
| Type 2AB Pin | Signal | Connection |
|---|---|---|
| `44 (VDD1)`, `43 (VDD2)`, `46 (VDDMCU)` | Power (1.8–3.3 V) | `3.0 V` regulated rail from `TPS63900` + `440 µF` reservoir + `100 nF` per pin |
| `45 (VUSB)` | USB VBUS | NC (CR2032 build; or test pad for bench USB) |
| `1, 16, 23, 26, 28, 31, 36, 41, 47, 53, 62, 72–97` | `GND` | Solid Layer-2 ground plane |
| `17 (BT_ANT)` | 2.4 GHz RF | 50 Ω trace → π-match → 2.4 GHz chip antenna |
| `37 (ANT1)` | UWB RF1 | 50 Ω trace → π-match → ch 5/9 UWB chip antenna |
| `27 (ANT2)` | UWB RF2 | NC (single-antenna responder) |
| `24 (SWDCLK)`, `25 (SWDIO)`, `35 (P0.18/nRESET)` | Debug/Flash | 6-pin pogo/Tag-Connect pads on PCB edge (`SWDIO`, `SWDCLK`, `nRST`, `VDD`, `GND`) |
| `5 (P0.26)`, `4 (P0.27)` | I²C SDA / SCL | ST `LIS2DH12TR` accelerometer (`4.7 kΩ` pull-ups) |
| `57 (P0.14)` | Accel INT1 | `LIS2DH12TR` `INT1` (motion wake for anti-stalking / sleep) |
| `56 (P0.13)` | Button `SW1` | Ultra-low-profile tactile switch to GND (pair / mute) |
| `54 (P0.12)`, `55 (P0.11)` | Piezo PWM + EN | `PAM8904` boost driver → `12 mm` flat SMD piezo (e.g. `PKMCS0909E4000-R1`) |
| `7 (P0.28/AIN4)`, `6 (P0.30)` | VBAT sense | `P0.30` gates an NFET + `100 kΩ / 100 kΩ` divider from CR2032 `+` to `AIN4` |

### Mechanical Stackup (Option 1 — Fits True `31.9 × 8.0 mm` AirTag Shell)
- Top shell (ABS/PC plastic, RF-transparent): `0.8 mm`
- Top of PCB (Murata Type 2AB `1.44 mm`, TPS63900 `0.6 mm`, piezo `1.5 mm`, caps `1.6 mm`): `1.8 mm` max height
- 4-layer circular PCB (`29.0 mm Ø`): `0.8 mm`
- Bottom of PCB: bare `CR2032` coin cell (`20.0 mm Ø × 3.2 mm`) resting on gold-plated PCB negative pad + spring contact ring (no plastic holder!)
- Bottom twist-off cap (stainless steel or plastic + spring clip): `0.8 mm`
- **Total height:** `0.8 + 1.8 + 0.8 + 3.2 + 0.8` = **`7.4 mm`** (under AirTag's `8.0 mm` with `0.6 mm` acoustic cavity for the piezo!)

---

## 4. Option 2 Detail: Two Built-in-Antenna Modules (`DWM3000` + `ANNA-B402` or `ISP1807`)

Choose this if you want **zero external antennas and zero RF matching networks**
(both modules ship pre-tuned with onboard antennas and FCC certification).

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
  Back side: CR2032 (20.0 mm Ø × 3.2 mm) centered at (0, 0) — keep cell
  shifted 2 mm toward -Y so metal coin cell does NOT sit under DWM3000's
  ceramic UWB antenna edge!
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
| `VDD` | `VDD` (`3.0 V`) | Pin 6 (`VDD3V3`), Pin 7 (`VDD1`) | Fed by `TPS63900` + `440 µF` reservoir |

### Option 2 Trade-offs vs Option 1
- **Pros:** Zero external RF matching; direct drop-in with the existing `DW3110` driver in `firmware/findfamily-tracker/` (`nRF52833` in `ANNA-B402` matches `DWM3001CDK` silicon identically, or `nRF52840` in `ISP1807` doubles flash/RAM).
- **Cons:** Total height is **`~8.3 mm`** (0.3 mm thicker than AirTag because `DWM3000` is `2.9 mm` tall vs Type 2AB's `1.44 mm`), and the CR2032 must be offset ~2 mm from the UWB ceramic antenna edge to avoid detuning ch 5/9.

---

## 5. BOM Comparison (Qty 10–25)

| Component | Option 1 (`Murata Type 2AB`) | Option 2 (`DWM3000` + `ANNA-B402`) |
|---|---|---|
| UWB + BLE core | Murata `LBUA5QJ2AB-828` (~$14–$18) | Qorvo `DWM3000` (~$11) + u-blox `ANNA-B402` (~$6.50) |
| Antennas | `2450AT18A100` (~$0.40) + UWB chip ant (~$1.50) | Built into both modules ($0) |
| Power (`TPS63900` + `2× 220 µF` caps + inductor) | ~$2.20 | ~$2.20 |
| Peripherals (`LIS2DH12TR`, `PAM8904`, flat piezo, switch) | ~$2.50 | ~$2.50 |
| `29 mm Ø` 4-layer `0.8 mm` PCB + CR2032 contact + cell | ~$2.50 | ~$2.50 |
| **Total BOM (excl. enclosure)** | **~$23–$27** | **~$25** |

---

## 6. Enclosure & RF Layout Rules (AirTag Form Factor)

1. **Never put metal over the antennas:** Apple's AirTag puts its stainless-steel battery cover on the **bottom** over the CR2032 and uses an RF-transparent **plastic dome on top** over the antennas. Mirror that exact stackup—keep the battery on the bottom side away from the UWB antenna edge, and keep the top shell pure ABS/PC/PETG (no carbon-filled or metallic filament!).
2. **Orthogonal antennas:** Place the 2.4 GHz BLE antenna and 6.5/8 GHz UWB antenna on opposite edges (`180°` apart) and orthogonally polarized with clear ground-plane keep-outs.
3. **Pogo-pad flashing:** Omit pin headers to stay under 8 mm—expose 5 gold test pads (`SWDIO`, `SWDCLK`, `nRST`, `VDD`, `GND`) on the PCB perimeter for a spring-pin jig.
4. **Firmware compatibility:** Both Option 1 (`QM33120W` + `nRF52840`) and Option 2 (`DW3110` + `nRF52833`/`nRF52840`) run the exact Zephyr firmware in `firmware/findfamily-tracker/` (`TrackerBle` 35-byte BLE 5 extended beacon + GATT binding + FiRa responder over Qorvo's `dw3xxx` / `qm33` driver)—only the board overlay (`boards/*.overlay`) changes between them.
