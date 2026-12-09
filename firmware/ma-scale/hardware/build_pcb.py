#!/usr/bin/env python3
"""
Reproducible KiCad 8 PCB generator for Board 3: MA BIA Smart Scale
(TI AFE4300PNR + Raytac MDBT50Q-1MV2, 60.0 x 45.0 mm, 4-layer, 1.6 mm FR-4).

Run via kicad-python (pcbnew 8.0.9):
  kicad-python firmware/ma-scale/hardware/build_pcb.py --stage pre
  /home/vayun/maos/prebuilts/jdk/jdk21/linux-x86/bin/java -Djava.awt.headless=true \
      -jar /home/vayun/bin/freerouting.jar -de /tmp/ma_scale.dsn -do /tmp/ma_scale.ses \
      -mp 40 --gui.enabled=false -da
  kicad-python firmware/ma-scale/hardware/build_pcb.py --stage post

Or run all stages in one invocation (when java is reachable from the runtime):
  kicad-python firmware/ma-scale/hardware/build_pcb.py --stage all
"""

import argparse
import json
import math
import os
import subprocess
import sys

import pcbnew

FP_ROOT = "/usr/share/kicad/footprints"

# Board coordinates (mm): origin (100, 100) -> (160, 145) = 60.0 x 45.0 mm
BX0, BY0 = 100.0, 100.0
BW, BH = 60.0, 45.0
BX1, BY1 = BX0 + BW, BY0 + BH

# JLCPCB 4-layer design rules (mm)
MIN_CLEARANCE = 0.127
MIN_TRACK_W = 0.127
DEFAULT_TRACK_W = 0.13
POWER_TRACK_W = 0.25
VIA_DIAM = 0.45
VIA_DRILL = 0.25
EDGE_CLEARANCE = 0.30

# Antenna all-layer keepout along east edge under U1 ceramic chip antenna
# U1 is at (151.65, 120.0) rot -90 deg -> antenna strip local y=-7.75..-4.0 maps to X=155.65..159.40
ANT_KO_X0, ANT_KO_Y0 = 155.70, 112.50
ANT_KO_X1, ANT_KO_Y1 = 160.00, 127.50

# Official KiCad 8 footprint catalog
FP_LIBS = {
    "MDBT50Q": ("RF_Module", "Raytac_MDBT50Q"),
    "TQFP80": ("Package_QFP", "TQFP-80_12x12mm_P0.5mm"),
    "VSON8": ("Package_SON", "VSON-8_1.5x2mm_P0.5mm"),
    "SOT23_5": ("Package_TO_SOT_SMD", "SOT-23-5"),
    "SOT23_6": ("Package_TO_SOT_SMD", "SOT-23-6"),
    "SC70_5": ("Package_TO_SOT_SMD", "SOT-353_SC-70-5"),
    "SOT23": ("Package_TO_SOT_SMD", "SOT-23"),
    "SOT323": ("Package_TO_SOT_SMD", "SOT-323_SC-70"),
    "L2016": ("Inductor_SMD", "L_Murata_DFE201610P"),
    "L0603": ("Inductor_SMD", "L_0603_1608Metric"),
    "C1206": ("Capacitor_SMD", "C_1206_3216Metric"),
    "C0805": ("Capacitor_SMD", "C_0805_2012Metric"),
    "C0603": ("Capacitor_SMD", "C_0603_1608Metric"),
    "C0402": ("Capacitor_SMD", "C_0402_1005Metric"),
    "R0603": ("Resistor_SMD", "R_0603_1608Metric"),
    "R0402": ("Resistor_SMD", "R_0402_1005Metric"),
    "TS1187A": ("Button_Switch_SMD", "SW_Push_1P1T_XKB_TS-1187A"),
    "JST_PH2": ("Connector_JST", "JST_PH_S2B-PH-SM4-TB_1x02-1MP_P2.00mm_Horizontal"),
    "USBC16": ("Connector_USB", "USB_C_Receptacle_HRO_TYPE-C-31-M-12"),
    "JST_XH4": ("Connector_JST", "JST_XH_B4B-XH-A_1x04_P2.50mm_Vertical"),
    "HDR1x4": ("Connector_PinHeader_2.54mm", "PinHeader_1x04_P2.54mm_Vertical"),
    "JST_GH6": ("Connector_JST", "JST_GH_SM06B-GHS-TB_1x06-1MP_P1.25mm_Horizontal"),
    "MHOLE25": ("MountingHole", "MountingHole_2.7mm_M2.5"),
}

# Exact placement table: (ref, fp_key, value, x_mm, y_mm, rot_deg)
# Coordinates are board-absolute (origin BX0=100, BY0=100).
# Mechanical alignment verified against hardware/enclosure.scad:
#   - 4x M2.5 mounting holes at 3.5 mm corner inset: (103.5,103.5), (156.5,103.5), (103.5,141.5), (156.5,141.5)
#   - SW1 tare button at (146.0, 140.0) -> enclosure bottom access hole (+16.0, -17.5)
#   - J2 USB-C at X=115.0 south edge -> enclosure cutout (-15.0, -Y)
#   - J3 load-cell bridge on west edge around Y=119.3 -> -X wire notch
#   - J7 foot electrodes & J5 handlebar on north edge -> +Y wire notch
#   - U1 MDBT50Q-1MV2 on east edge with ceramic chip antenna inside X=155.7..160.0 keepout
COMPONENTS = [
    # --- Core Silicon ---
    ("U1", "MDBT50Q", "MDBT50Q-1MV2", 151.65, 120.00, -90),
    ("U2", "TQFP80", "AFE4300PNR", 121.00, 123.50, 0),
    # --- Power Regulators & ESD & Wake ---
    ("U3", "VSON8", "TPS62840DLCR", 126.40, 138.00, 0),
    ("U5", "SOT23_5", "MCP73832T-2ACI/OT", 122.70, 138.30, 0),
    ("U6", "SOT23_6", "SRV05-4", 122.00, 110.00, 0),
    ("U7", "SOT23_6", "SRV05-4", 138.50, 110.00, 0),
    ("U8", "SC70_5", "TLV3691IDCKR", 144.50, 130.30, 0),
    # --- MOSFETs & Diode ---
    ("Q1", "SOT23", "AO3401A", 122.70, 142.30, 0),
    ("Q2", "SOT323", "BSS138W", 144.20, 108.60, 0),
    ("Q3", "SOT23", "AO3401A", 134.50, 129.60, 0),
    ("Q4", "SOT23", "AO3401A", 144.20, 104.20, 0),
    ("D1", "SOT23", "BAT54S", 144.50, 134.30, 0),
    # --- Magnetics ---
    ("L1", "L2016", "2.2uH", 126.40, 140.70, 0),
    ("FB1", "L0603", "600R", 134.40, 117.60, 180),
    # --- Connectors & Switch ---
    ("J1", "JST_PH2", "JST-PH-2_BAT", 105.20, 130.60, -90),
    ("J2", "USBC16", "TYPE-C-31-M-12", 115.00, 140.90, 0),
    ("J3", "JST_XH4", "JST-XH-4_BRIDGE", 103.70, 122.20, 90),
    ("J4", "HDR1x4", "OLED_I2C_3V0", 138.20, 117.60, 0),
    ("J5", "JST_GH6", "JST-GH-6_HAND", 130.50, 103.60, 180),
    ("J7", "JST_XH4", "JST-XH-4_FOOT", 111.50, 103.50, 0),
    ("J8", "JST_PH2", "JST-PH-2_PIEZO", 136.80, 139.70, 0),
    ("SW1", "TS1187A", "TS-1187A", 146.00, 140.00, 0),
    # --- BIA 1uF 50V X7R 1206 DC-Blocking Capacitors (north array) ---
    ("C1", "C1206", "1uF_50V", 109.50, 110.00, 90),
    ("C2", "C1206", "1uF_50V", 112.30, 110.00, 90),
    ("C3", "C1206", "1uF_50V", 115.10, 110.00, 90),
    ("C4", "C1206", "1uF_50V", 117.90, 110.00, 90),
    ("C5", "C1206", "1uF_50V", 126.00, 110.00, 90),
    ("C6", "C1206", "1uF_50V", 128.80, 110.00, 90),
    ("C7", "C1206", "1uF_50V", 131.60, 110.00, 90),
    ("C8", "C1206", "1uF_50V", 134.40, 110.00, 90),
    # --- Power Bulk & Decoupling Capacitors ---
    ("C9", "C0603", "10uF", 126.50, 143.10, 0),
    ("C10", "C0603", "10uF", 129.90, 137.40, 0),
    ("C11", "C0603", "10uF", 129.90, 139.30, 0),
    ("C12", "C0603", "10uF", 133.80, 119.60, 0),
    ("C31", "C0603", "4.7uF", 129.90, 141.20, 0),
    # --- AFE4300 Local Decoupling, VLDO/VREF, WS RC Filter, DAC, I/Q, Comp ---
    ("C13", "C0402", "100nF", 111.90, 129.00, 90),
    ("C14", "C0603", "470nF", 111.90, 126.40, 90),
    ("C16", "C0603", "470nF", 111.20, 124.00, 0),
    ("C17", "C0402", "100nF", 111.70, 117.20, 0),
    ("C18", "C0402", "100nF", 111.70, 118.60, 0),
    ("C19", "C0402", "100nF", 111.70, 120.00, 0),
    ("C23", "C0402", "100nF", 130.80, 129.40, 0),
    ("C24", "C0402", "100nF", 111.70, 115.80, 0),
    ("C27", "C1206", "1uF_50V", 113.50, 133.20, 0),
    ("C28", "C0805", "4.7uF", 130.70, 126.40, 90),
    ("C29", "C0805", "4.7uF", 130.70, 122.40, 90),
    ("C30", "C0402", "1nF", 112.30, 130.95, 90),
    # --- Display / BLE / Wake / VBAT Sense Capacitors ---
    ("C21", "C0402", "100nF", 134.50, 124.40, 0),
    ("C22", "C0402", "100nF", 141.60, 121.60, 0),
    ("C25", "C0402", "100nF", 148.20, 128.50, 0),
    ("C26", "C0402", "1nF", 148.20, 134.20, 0),
    ("C32", "C0402", "10nF", 148.20, 111.40, 0),
    # --- BIA 10k DC Feedback + VSENSE Series Protection Resistors (north row) ---
    ("R1", "R0603", "10k", 109.50, 114.00, 0),
    ("R2", "R0603", "10k", 113.00, 114.00, 0),
    ("R3", "R0603", "10k", 116.50, 114.00, 0),
    ("R4", "R0603", "10k", 120.00, 114.00, 0),
    ("R5", "R0603", "10k", 123.50, 114.00, 0),
    ("R6", "R0603", "10k", 127.00, 114.00, 0),
    ("R7", "R0603", "10k", 130.50, 114.00, 0),
    ("R8", "R0603", "10k", 134.00, 114.00, 0),
    # --- AFE4300 WS Filter, Gain R_G, R_DAC, R_CM, Kelvin Cal + Replication ---
    ("R10", "R0402", "1k", 109.10, 117.20, 0),
    ("R11", "R0402", "1k", 109.10, 118.60, 0),
    ("R26", "R0603", "1.10k_0.1%", 111.20, 121.90, 0),
    ("R27", "R0603", "2.49k", 118.00, 133.20, 0),
    ("R28", "R0402", "1k", 111.05, 130.95, 90),
    ("R9", "R0603", "100R_0.1%", 121.90, 133.20, 0),
    ("R12", "R0603", "750R_0.1%", 125.40, 133.20, 0),
    ("R29", "R0603", "10k", 121.90, 135.00, 0),
    ("R30", "R0603", "10k", 125.40, 135.00, 0),
    ("R31", "R0603", "10k", 129.00, 133.20, 0),
    ("R32", "R0603", "10k", 129.00, 135.00, 0),
    # --- Display I2C Pull-Ups & Gate Resistors ---
    ("R13", "R0402", "4.7k", 141.60, 117.60, 0),
    ("R17", "R0402", "4.7k", 141.60, 119.20, 0),
    ("R33", "R0402", "100k", 134.50, 126.00, 0),
    ("R34", "R0402", "100k", 138.20, 129.60, 0),
    # --- USB-C & Charger & Buck Resistors ---
    ("R14", "R0402", "5.1k", 108.20, 137.40, 90),
    ("R15", "R0402", "5.1k", 108.20, 139.80, 90),
    ("R16", "R0402", "2.0k", 108.20, 142.20, 90),
    ("R25", "R0402", "52.3k", 129.90, 143.10, 0),
    # --- High-Side VBAT Divider (north-east pocket right by U1.10/13) ---
    ("R18", "R0402", "200k", 148.20, 107.00, 0),
    ("R19", "R0402", "100k", 148.20, 108.50, 0),
    ("R21", "R0402", "100k", 148.20, 110.00, 0),
    ("R36", "R0402", "1M", 148.20, 104.20, 0),
    # --- Step-On Wake Comparator Resistors ---
    ("R22", "R0603", "10M", 148.80, 130.30, 0),
    ("R24", "R0402", "169k", 148.20, 132.10, 0),
    ("R23", "R0402", "1M", 148.20, 135.70, 0),
    ("R35", "R0402", "100k", 144.50, 127.60, 0),
]

# 4x M2.5 mounting holes matching enclosure.scad (3.5 mm corner inset)
MOUNTING_HOLES = [
    ("H1", 103.50, 103.50),
    ("H2", 156.50, 103.50),
    ("H3", 103.50, 141.50),
    ("H4", 156.50, 141.50),
]

# J6: 5-pad 1.27 mm SWD edge pogo header right below U1 SWDIO(51)/SWDCLK(53)/nRESET(40)
J6_POS = (154.50, 132.50)

# Complete Datasheet-Audited Netlist (1:1 with firmware/ma-scale/hardware/netlist.txt)
# Note: SOT-23 MOSFETs (AO3401A, BSS138W): 1=G, 2=S, 3=D. BAT54S: 1=A1, 2=K2, 3=common.
NETLIST = {
    # --- Power Tree ---
    "VBAT_RAW": [("J1", "1"), ("Q1", "3"), ("U5", "3"), ("C31", "1")],
    "VBAT_PROT": [("Q1", "2"), ("U3", "2"), ("U3", "4"), ("C9", "1"), ("Q4", "2"), ("R36", "1")],
    "BUCK_SW": [("U3", "7"), ("L1", "1")],
    "BUCK_VSET": [("U3", "5"), ("R25", "1")],
    "+3V0_DIG": [
        ("L1", "2"), ("U3", "8"), ("C10", "1"), ("FB1", "1"),
        ("U1", "28"), ("U1", "30"), ("C22", "1"), ("Q3", "2"),
        ("R34", "1"), ("U8", "5"), ("C25", "1"), ("R22", "1"),
        ("D1", "2"), ("J6", "4"),
    ],
    "+3V0_ANA": [
        ("FB1", "2"), ("C12", "1"), ("U2", "18"), ("U2", "46"), ("U2", "80"),
        ("C13", "1"), ("C23", "1"), ("C24", "1"), ("U6", "5"), ("U7", "5"),
    ],
    "+3V0_DISP": [("Q3", "3"), ("R33", "1"), ("R13", "1"), ("R17", "1"), ("C21", "1"), ("J4", "2")],
    "USB_VBUS": [("J2", "A4"), ("J2", "B9"), ("J2", "B4"), ("J2", "A9"), ("U5", "4"), ("C11", "1"), ("U1", "32")],
    "USB_DP": [("J2", "A6"), ("J2", "B6"), ("U1", "35")],
    "USB_DM": [("J2", "A7"), ("J2", "B7"), ("U1", "34")],
    "USB_CC1": [("J2", "A5"), ("R14", "1")],
    "USB_CC2": [("J2", "B5"), ("R15", "1")],
    "CHG_PROG": [("U5", "5"), ("R16", "1")],
    "CHG_STAT": [("U5", "1"), ("U1", "26")],

    # --- nRF52840 <-> AFE4300 Digital Interface ---
    "AFE_SPI_SCK": [("U1", "37"), ("U2", "58")],
    "AFE_SPI_MOSI": [("U1", "20"), ("U2", "57")],
    "AFE_SPI_MISO": [("U1", "21"), ("U2", "56")],
    "AFE_SPI_CSN": [("U1", "22"), ("U2", "54")],
    "AFE_RDY": [("U1", "14"), ("U2", "59")],
    "AFE_RSTN": [("U1", "12"), ("U2", "53")],
    "AFE_CLK": [("U1", "23"), ("U2", "79")],

    # --- AFE4300 References, Gain, DAC Current Limit, Demod Filters & Calibration ---
    "AFE_VREF": [("U2", "17"), ("C14", "1")],
    "AFE_INA_INP_R": [("U2", "7"), ("R26", "1")],
    "AFE_INA_INM_R": [("U2", "8"), ("R26", "2")],
    "AFE_DACOUT": [("U2", "19"), ("C27", "1")],
    "AFE_DAC_MID": [("C27", "2"), ("R27", "1")],
    "AFE_DAC_FILT_IN": [("R27", "2"), ("U2", "20")],
    "AFE_OUTM_I_FILT": [("U2", "47"), ("C28", "1")],
    "AFE_OUTP_I_FILT": [("U2", "48"), ("C28", "2")],
    "AFE_OUTM_Q_FILT": [("U2", "49"), ("C29", "1")],
    "AFE_OUTP_Q_FILT": [("U2", "50"), ("C29", "2")],
    "AFE_IOUT4_COMP": [("U2", "23"), ("R28", "1")],
    "AFE_COMP_MID": [("R28", "2"), ("C30", "1")],
    "AFE_CAL0_P": [("U2", "29"), ("R9", "1"), ("R29", "1")],
    "AFE_CAL0_N": [("U2", "31"), ("R9", "2"), ("R30", "1")],
    "AFE_CAL0_VP": [("R29", "2"), ("U2", "40")],
    "AFE_CAL0_VN": [("R30", "2"), ("U2", "42")],
    "AFE_CAL1_P": [("U2", "28"), ("R12", "1"), ("R31", "1")],
    "AFE_CAL1_N": [("U2", "30"), ("R12", "2"), ("R32", "1")],
    "AFE_CAL1_VP": [("R31", "2"), ("U2", "39")],
    "AFE_CAL1_VN": [("R32", "2"), ("U2", "41")],

    # --- 4-Cell Load-Cell Wheatstone Bridge ---
    "BRIDGE_EXC": [("U2", "16"), ("C16", "1"), ("J3", "1")],
    "BRIDGE_SIG_P_RAW": [("J3", "3"), ("R10", "1")],
    "BRIDGE_SIG_N_RAW": [("J3", "4"), ("R11", "1")],
    "BRIDGE_SIG_P": [("R10", "2"), ("C17", "1"), ("C19", "1"), ("U2", "2")],
    "BRIDGE_SIG_N": [("R11", "2"), ("C18", "1"), ("C19", "2"), ("U2", "3")],

    # --- Foot Electrodes (J7) ---
    "BIA_DC_MID": [("R1", "2"), ("R2", "2"), ("R5", "2"), ("R6", "2")],
    "BIA_LF_I_AFE": [("U2", "27"), ("R1", "1"), ("U6", "1"), ("C1", "1")],
    "EL_LF_I": [("C1", "2"), ("J7", "1")],
    "BIA_RF_I_AFE": [("U2", "26"), ("R2", "1"), ("U6", "3"), ("C2", "1")],
    "EL_RF_I": [("C2", "2"), ("J7", "2")],
    "BIA_LF_V_ESD": [("C3", "1"), ("U6", "4"), ("R3", "1")],
    "BIA_LF_V_AFE": [("R3", "2"), ("U2", "38")],
    "EL_LF_V": [("C3", "2"), ("J7", "3")],
    "BIA_RF_V_ESD": [("C4", "1"), ("U6", "6"), ("R4", "1")],
    "BIA_RF_V_AFE": [("R4", "2"), ("U2", "37")],
    "EL_RF_V": [("C4", "2"), ("J7", "4")],

    # --- Optional 8-Electrode Handlebar Header (J5) ---
    "BIA_LH_I_AFE": [("U2", "25"), ("R5", "1"), ("U7", "1"), ("C5", "1")],
    "EL_LH_I": [("C5", "2"), ("J5", "1")],
    "BIA_RH_I_AFE": [("U2", "24"), ("R6", "1"), ("U7", "3"), ("C6", "1")],
    "EL_RH_I": [("C6", "2"), ("J5", "3")],
    "BIA_LH_V_ESD": [("C7", "1"), ("U7", "4"), ("R7", "1")],
    "BIA_LH_V_AFE": [("R7", "2"), ("U2", "36")],
    "EL_LH_V": [("C7", "2"), ("J5", "2")],
    "BIA_RH_V_ESD": [("C8", "1"), ("U7", "6"), ("R8", "1")],
    "BIA_RH_V_AFE": [("R8", "2"), ("U2", "35")],
    "EL_RH_V": [("C8", "2"), ("J5", "4")],
    "HANDLE_DET": [("U1", "25"), ("J5", "5")],

    # --- Display (I2C0 -> J4 OLED, Gated by Q3) ---
    "I2C_SDA": [("U1", "19"), ("R13", "2"), ("J4", "4")],
    "I2C_SCL": [("U1", "16"), ("R17", "2"), ("J4", "3")],
    "DISP_PWR_EN": [("U1", "24"), ("R34", "2"), ("Q3", "1")],

    # --- Step-On Wake (Piezo J8 -> TLV3691 U8 -> U1 WAKE_IRQ) ---
    "PIEZO_RAW": [("J8", "1"), ("R23", "1"), ("R35", "1")],
    "PIEZO_CLAMP": [("R35", "2"), ("D1", "3"), ("C26", "1"), ("U8", "1")],
    "WAKE_VREF": [("R22", "2"), ("R24", "1"), ("U8", "3")],
    "WAKE_IRQ": [("U8", "4"), ("U1", "27")],
    "BTN_TARE": [("SW1", "1"), ("U1", "29")],

    # --- High-Side Gated Battery Voltage Divider ---
    "VBAT_SENSE_EN": [("U1", "10"), ("R21", "1"), ("Q2", "1")],
    "VBAT_HS_GATE": [("Q2", "3"), ("R36", "2"), ("Q4", "1")],
    "VBAT_SENSE_SW": [("Q4", "3"), ("R18", "1")],
    "VBAT_DIV_MID": [("R18", "2"), ("R19", "1"), ("C32", "1"), ("U1", "13")],

    # --- SWD Debug / Programming Header (J6) ---
    "SWD_DIO": [("U1", "51"), ("J6", "1")],
    "SWD_CLK": [("U1", "53"), ("J6", "2")],
    "N_RESET": [("U1", "40"), ("J6", "3")],

    # --- Ground (Unified In1.Cu GND Reference Plane) ---
    "GND": [
        ("J1", "2"),
        ("J2", "A1"), ("J2", "B12"), ("J2", "B1"), ("J2", "A12"), ("J2", "S1"),
        ("J3", "2"), ("J4", "1"), ("J5", "6"), ("J6", "5"), ("J8", "2"),
        ("Q1", "1"), ("Q2", "2"), ("D1", "1"), ("SW1", "2"),
        # U1 MDBT50Q-1MV2 GND pins (Ver. J)
        ("U1", "1"), ("U1", "2"), ("U1", "15"), ("U1", "33"), ("U1", "55"),
        # U2 AFE4300PNR all 9 AVSS pins + 6 unused WS inputs
        ("U2", "1"), ("U2", "6"), ("U2", "9"), ("U2", "14"), ("U2", "21"),
        ("U2", "32"), ("U2", "45"), ("U2", "60"), ("U2", "77"),
        ("U2", "4"), ("U2", "5"), ("U2", "10"), ("U2", "11"), ("U2", "12"), ("U2", "13"),
        # Power / ESD / Wake ICs
        ("U3", "1"), ("U3", "3"), ("U3", "6"),
        ("U5", "2"), ("U6", "2"), ("U7", "2"), ("U8", "2"),
        # Decoupling & filter capacitors pin 2
        ("C9", "2"), ("C10", "2"), ("C11", "2"), ("C12", "2"), ("C13", "2"),
        ("C14", "2"), ("C16", "2"), ("C17", "2"), ("C18", "2"), ("C21", "2"),
        ("C22", "2"), ("C23", "2"), ("C24", "2"), ("C25", "2"), ("C26", "2"),
        ("C30", "2"), ("C31", "2"), ("C32", "2"),
        # Ground-referenced resistors pin 2
        ("R14", "2"), ("R15", "2"), ("R16", "2"), ("R19", "2"), ("R21", "2"),
        ("R23", "2"), ("R24", "2"), ("R25", "2"), ("R33", "2"),
    ],
}

POWER_NETS = {"GND", "+3V0_DIG", "+3V0_ANA", "+3V0_DISP", "VBAT_RAW", "VBAT_PROT", "BUCK_SW", "USB_VBUS"}


def mm(val):
    return pcbnew.FromMM(val)


def pt(x, y):
    return pcbnew.VECTOR2I(mm(x), mm(y))


def add_edge_cuts(board):
    corners = [(BX0, BY0), (BX1, BY0), (BX1, BY1), (BX0, BY1)]
    for i in range(4):
        x0, y0 = corners[i]
        x1, y1 = corners[(i + 1) % 4]
        seg = pcbnew.PCB_SHAPE(board)
        seg.SetShape(pcbnew.SHAPE_T_SEGMENT)
        seg.SetLayer(pcbnew.Edge_Cuts)
        seg.SetStart(pt(x0, y0))
        seg.SetEnd(pt(x1, y1))
        seg.SetWidth(mm(0.15))
        board.Add(seg)


def add_board_text(board, text, x, y, layer, size=0.8, thickness=0.14, rot=0.0):
    t = pcbnew.PCB_TEXT(board)
    t.SetText(text)
    t.SetPosition(pt(x, y))
    t.SetLayer(layer)
    t.SetTextSize(pcbnew.VECTOR2I(mm(size), mm(size)))
    t.SetTextThickness(mm(thickness))
    t.SetTextAngleDegrees(rot)
    if layer == pcbnew.B_SilkS:
        t.SetMirrored(True)
    board.Add(t)


def add_oled_bfab_outline(board):
    # B.Fab dashed outline for 0.96"/1.3" white I2C OLED module facing smoked glass
    rect = pcbnew.PCB_SHAPE(board)
    rect.SetShape(pcbnew.SHAPE_T_RECT)
    rect.SetLayer(pcbnew.B_Fab)
    rect.SetStart(pt(116.35, 113.0))
    rect.SetEnd(pt(143.65, 140.3))
    rect.SetWidth(mm(0.15))
    board.Add(rect)
    add_board_text(board, "DS1: 3.0V WHITE I2C OLED", 130.0, 126.5, pcbnew.B_Fab, size=0.85, thickness=0.14)


def make_j6_swd_footprint(board, x, y):
    """Create 5-pad 1.27 mm pitch SMD SWD pogo edge header J6 (NO-PART)."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("", "Pogo_5x1.27mm"))
    fp.SetReference("J6")
    fp.SetValue("SWD_5P_1.27mm")
    fp.SetLayer(pcbnew.F_Cu)
    fp.SetExcludedFromBOM(True)
    fp.SetExcludedFromPosFiles(True)

    pitch = 1.27
    # 5 pads arranged horizontally along X: 1=SWDIO, 2=SWDCLK, 3=nRST, 4=+3V0_DIG, 5=GND
    for idx in range(5):
        pad = pcbnew.PAD(fp)
        pad.SetNumber(str(idx + 1))
        pad.SetAttribute(pcbnew.PAD_ATTRIB_SMD)
        pad.SetShape(pcbnew.PAD_SHAPE_CIRCLE if idx > 0 else pcbnew.PAD_SHAPE_RECT)
        pad.SetSize(pcbnew.VECTOR2I(mm(0.85), mm(0.85)))
        px = (idx - 2) * pitch
        pad.SetPosition(pcbnew.VECTOR2I(mm(px), mm(0.0)))
        ls = pcbnew.LSET()
        ls.AddLayer(pcbnew.F_Cu)
        ls.AddLayer(pcbnew.F_Mask)
        pad.SetLayerSet(ls)
        fp.Add(pad)

    # Courtyard rectangle (local coordinates)
    crtyd = pcbnew.PCB_SHAPE(fp)
    crtyd.SetShape(pcbnew.SHAPE_T_RECT)
    crtyd.SetLayer(pcbnew.F_CrtYd)
    crtyd.SetStart(pcbnew.VECTOR2I(mm(-3.25), mm(-0.85)))
    crtyd.SetEnd(pcbnew.VECTOR2I(mm(3.25), mm(0.85)))
    crtyd.SetWidth(mm(0.05))
    fp.Add(crtyd)

    # Silkscreen reference
    ref = fp.Reference()
    ref.SetTextSize(pcbnew.VECTOR2I(mm(0.6), mm(0.6)))
    ref.SetTextThickness(mm(0.12))
    ref.SetPosition(pcbnew.VECTOR2I(mm(0.0), mm(-1.3)))
    ref.SetVisible(True)
    fp.Value().SetVisible(False)

    fp.SetPosition(pt(x, y))
    board.Add(fp)
    return fp


def configure_board_settings(board):
    ds = board.GetDesignSettings()
    ds.SetCopperLayerCount(4)
    ds.SetBoardThickness(mm(1.6))
    # Bottom-left board corner (100, 145) -> positive Quadrant-I coordinates (0..60, 0..45 mm) for JLCPCB Gerbers & CPL
    ds.SetAuxOrigin(pt(BX0, BY1))
    ds.SetGridOrigin(pt(BX0, BY0))

    # Keep In1.Cu (GND) as pure unbroken power plane; In2.Cu hosts split +3V0_ANA/+3V0_DIG pours + sparse signal crossovers
    board.SetLayerType(pcbnew.F_Cu, pcbnew.LT_SIGNAL)
    board.SetLayerType(pcbnew.In1_Cu, pcbnew.LT_POWER)
    board.SetLayerType(pcbnew.In2_Cu, pcbnew.LT_SIGNAL)
    board.SetLayerType(pcbnew.B_Cu, pcbnew.LT_SIGNAL)

    ds.m_TrackMinWidth = mm(MIN_TRACK_W)
    ds.m_MinClearance = mm(MIN_CLEARANCE)
    ds.m_ViasMinSize = mm(VIA_DIAM)
    ds.m_MinThroughDrill = mm(VIA_DRILL)
    ds.m_ViasMinAnnularWidth = mm(0.09)
    ds.m_CopperEdgeClearance = mm(EDGE_CLEARANCE)
    ds.m_HoleClearance = mm(0.20)
    ds.m_HoleToHoleMin = mm(0.25)
    ds.m_SilkClearance = mm(0.10)
    ds.m_MinSilkTextHeight = mm(0.50)
    ds.m_MinSilkTextThickness = mm(0.10)
    ds.m_SolderMaskMinWidth = mm(0.0)
    ds.m_SolderMaskToCopperClearance = mm(0.05)

    # Default netclass settings
    nc_default = ds.m_NetSettings.m_DefaultNetClass
    nc_default.SetClearance(mm(MIN_CLEARANCE))
    nc_default.SetTrackWidth(mm(DEFAULT_TRACK_W))
    nc_default.SetViaDiameter(mm(VIA_DIAM))
    nc_default.SetViaDrill(mm(VIA_DRILL))


def add_keepout_zone(board, x0, y0, x1, y1, layers, tracks=True, vias=True, pads=True, pour=True):
    z = pcbnew.ZONE(board)
    z.SetIsRuleArea(True)
    z.SetDoNotAllowTracks(tracks)
    z.SetDoNotAllowVias(vias)
    z.SetDoNotAllowPads(pads)
    z.SetDoNotAllowCopperPour(pour)
    z.SetDoNotAllowFootprints(False)
    ls = pcbnew.LSET()
    for lyr in layers:
        ls.AddLayer(lyr)
    z.SetLayerSet(ls)
    outline = z.Outline()
    outline.NewOutline()
    for px, py in [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]:
        outline.Append(mm(px), mm(py))
    board.Add(z)
    return z


def add_copper_zone(board, net_name, layer, pts_mm, priority=0, clearance=0.18, min_width=0.18):
    z = pcbnew.ZONE(board)
    z.SetNet(board.FindNet(net_name))
    z.SetLayer(layer)
    z.SetAssignedPriority(priority)
    z.SetLocalClearance(mm(clearance))
    z.SetMinThickness(mm(min_width))
    z.SetThermalReliefGap(mm(0.20))
    z.SetThermalReliefSpokeWidth(mm(0.25))
    z.SetPadConnection(pcbnew.ZONE_CONNECTION_THERMAL)
    z.SetIslandRemovalMode(pcbnew.ISLAND_REMOVAL_MODE_ALWAYS)
    outline = z.Outline()
    outline.NewOutline()
    for px, py in pts_mm:
        outline.Append(mm(px), mm(py))
    board.Add(z)
    return z


def get_fp_courtyard_bbox(fp):
    """Return (x0, y0, x1, y1) in mm of footprint F.Courtyard in board coordinates."""
    xs, ys = [], []
    for g in fp.GraphicalItems():
        if g.GetLayerName() == "F.Courtyard":
            b = g.GetBoundingBox()
            xs.extend([b.GetLeft() / 1e6, b.GetRight() / 1e6])
            ys.extend([b.GetTop() / 1e6, b.GetBottom() / 1e6])
    if not xs:
        b = fp.GetBoundingBox()
        return (b.GetLeft() / 1e6, b.GetTop() / 1e6, b.GetRight() / 1e6, b.GetBottom() / 1e6)
    return (min(xs), min(ys), max(xs), max(ys))


def verify_floorplan(board):
    """Check zero courtyard overlaps and board containment."""
    boxes = {}
    for fp in board.GetFootprints():
        ref = fp.GetReference()
        boxes[ref] = get_fp_courtyard_bbox(fp)

    overlaps = []
    refs = sorted(boxes.keys())
    for i in range(len(refs)):
        r1 = refs[i]
        a0, b0, a1, b1 = boxes[r1]
        # Check board bounds (allow J2 USB-C front overhang up to 0.2 mm)
        tol_y1 = 0.35 if r1 == "J2" else 0.05
        if a0 < BX0 - 0.05 or b0 < BY0 - 0.05 or a1 > BX1 + 0.05 or b1 > BY1 + tol_y1:
            overlaps.append(f"OUT-OF-BOUNDS {r1}: ({a0:.2f},{b0:.2f})..({a1:.2f},{b1:.2f})")
        for j in range(i + 1, len(refs)):
            r2 = refs[j]
            c0, d0, c1, d1 = boxes[r2]
            ox = min(a1, c1) - max(a0, c0)
            oy = min(b1, d1) - max(b0, d0)
            if ox > 0.02 and oy > 0.02:
                overlaps.append(
                    f"OVERLAP {r1} ({a0:.2f},{b0:.2f}..{a1:.2f},{b1:.2f}) vs "
                    f"{r2} ({c0:.2f},{d0:.2f}..{c1:.2f},{d1:.2f}) by ({ox:.2f} x {oy:.2f} mm)"
                )
    if overlaps:
        for msg in overlaps:
            print("FLOORPLAN ERROR:", msg, file=sys.stderr)
        raise RuntimeError(f"Floorplan has {len(overlaps)} overlap/bounds issues")
    print(f"[verify] Floorplan OK: {len(refs)} footprints, 0 courtyard overlaps.")


def verify_netlist_assignment(board):
    """Ensure every net in NETLIST was assigned and no passive pin is left floating."""
    fp_map = {fp.GetReference(): fp for fp in board.GetFootprints()}
    assigned_pairs = set()

    for net_name, pins in NETLIST.items():
        net = board.FindNet(net_name)
        assert net is not None, f"Missing net {net_name}"
        for ref, pad_num in pins:
            assert ref in fp_map, f"Missing footprint {ref} referenced in net {net_name}"
            fp = fp_map[ref]
            matched = [p for p in fp.Pads() if p.GetName() == pad_num]
            assert matched, f"Footprint {ref} has no pad '{pad_num}' for net {net_name}"
            for p in matched:
                assert p.GetNetname() == net_name, f"{ref}.{pad_num} expected {net_name}, got {p.GetNetname()}"
            assigned_pairs.add((ref, pad_num))

    # Check all 2-pin passives have both pins assigned
    for ref, fp in fp_map.items():
        if ref[0] in ("R", "C", "L") or ref == "FB1":
            for p in fp.Pads():
                assert p.GetNetCode() != 0, f"Floating passive pin {ref}.{p.GetName()}"
        if ref in ("U3", "U5", "U6", "U7", "U8", "Q1", "Q2", "Q3", "Q4", "D1", "SW1", "J1", "J3", "J4", "J5", "J6", "J7", "J8"):
            for p in fp.Pads():
                if p.GetName() not in ("", "MP"):
                    assert p.GetNetCode() != 0, f"Floating pin {ref}.{p.GetName()}"

    print(f"[verify] Netlist OK: {len(NETLIST)} nets, {len(assigned_pairs)} pin-net assignments verified.")


def write_kicad_pro(pro_path):
    """Write clean KiCad 8 project file (JSON, no comments) with JLCPCB 4-layer DRC rules."""
    pro = {
        "board": {
            "3dviewports": [],
            "design_settings": {
                "defaults": {
                    "board_outline_line_width": 0.15,
                    "copper_line_width": DEFAULT_TRACK_W,
                    "copper_text_italic": False,
                    "copper_text_size_h": 1.0,
                    "copper_text_size_v": 1.0,
                    "copper_text_thickness": 0.15,
                    "copper_text_upright": True,
                    "courtyard_line_width": 0.05,
                    "dimension_precision": 4,
                    "dimension_units": 3,
                    "fab_line_width": 0.10,
                    "fab_text_italic": False,
                    "fab_text_size_h": 1.0,
                    "fab_text_size_v": 1.0,
                    "fab_text_thickness": 0.15,
                    "fab_text_upright": True,
                    "other_line_width": 0.15,
                    "other_text_italic": False,
                    "other_text_size_h": 1.0,
                    "other_text_size_v": 1.0,
                    "other_text_thickness": 0.15,
                    "other_text_upright": True,
                    "pads": {
                        "drill": 0.8,
                        "height": 1.5,
                        "width": 1.5,
                    },
                    "silk_line_width": 0.12,
                    "silk_text_italic": False,
                    "silk_text_size_h": 0.7,
                    "silk_text_size_v": 0.7,
                    "silk_text_thickness": 0.12,
                    "silk_text_upright": True,
                    "zones": {
                        "min_clearance": 0.18,
                    },
                },
                "diff_pair_dimensions": [],
                "drc_exclusions": [],
                "meta": {"version": 2},
                "rule_severities": {
                    "annular_width": "error",
                    "clearance": "error",
                    "connection_width": "warning",
                    "copper_edge_clearance": "error",
                    "copper_sliver": "warning",
                    "courtyards_overlap": "error",
                    "diff_pair_gap_out_of_range": "error",
                    "diff_pair_uncoupled_length_too_long": "error",
                    "drill_out_of_range": "error",
                    "duplicate_footprints": "warning",
                    "extra_footprint": "warning",
                    "footprint": "warning",
                    "footprint_symbol_mismatch": "warning",
                    "footprint_type_mismatch": "warning",
                    "hole_clearance": "error",
                    "hole_near_hole": "error",
                    "holes_co_located": "warning",
                    "invalid_outline": "error",
                    "isolated_copper": "warning",
                    "item_on_disabled_layer": "error",
                    "items_not_allowed": "error",
                    "length_out_of_range": "error",
                    "lib_footprint_issues": "warning",
                    "lib_footprint_mismatch": "warning",
                    "malformed_courtyard": "error",
                    "microvia_drill_out_of_range": "error",
                    "missing_courtyard": "ignore",
                    "missing_footprint": "warning",
                    "net_conflict": "warning",
                    "npth_inside_courtyard": "ignore",
                    "padstack": "warning",
                    "pth_inside_courtyard": "ignore",
                    "shorting_items": "error",
                    "silk_edge_clearance": "warning",
                    "silk_over_copper": "warning",
                    "silk_overlap": "warning",
                    "skew_out_of_range": "error",
                    "solder_mask_bridge": "warning",
                    "starved_thermal": "error",
                    "text_height": "warning",
                    "text_thickness": "warning",
                    "through_hole_pad_without_hole": "error",
                    "too_many_vias": "error",
                    "track_dangling": "warning",
                    "track_width": "error",
                    "tracks_crossing": "error",
                    "unconnected_items": "error",
                    "unresolved_variable": "error",
                    "via_dangling": "warning",
                    "via_diameter": "error",
                    "zones_intersect": "error",
                },
                "rules": {
                    "max_error": 0.005,
                    "min_clearance": MIN_CLEARANCE,
                    "min_connection": 0.0,
                    "min_copper_edge_clearance": EDGE_CLEARANCE,
                    "min_hole_clearance": 0.20,
                    "min_hole_to_hole": 0.25,
                    "min_microvia_diameter": 0.2,
                    "min_microvia_drill": 0.1,
                    "min_resolved_spokes": 2,
                    "min_silk_clearance": 0.1,
                    "min_text_height": 0.5,
                    "min_text_thickness": 0.08,
                    "min_through_hole_diameter": VIA_DRILL,
                    "min_track_width": MIN_TRACK_W,
                    "min_via_annular_width": 0.09,
                    "min_via_diameter": VIA_DIAM,
                    "solder_mask_clearance": 0.05,
                    "solder_mask_min_width": 0.0,
                    "solder_mask_to_copper_clearance": 0.0,
                    "use_height_for_length_calcs": True,
                },
                "teardrop_options": [
                    {
                        "td_onpaduation": False,
                        "td_onroundshapesonly": False,
                        "td_ontrackend": False,
                        "td_onviapad": False,
                    }
                ],
                "teardrop_parameters": [],
                "track_widths": [0.0, 0.127, 0.2, 0.25, 0.35, 0.5],
                "via_dimensions": [
                    {"diameter": 0.0, "drill": 0.0},
                    {"diameter": VIA_DIAM, "drill": VIA_DRILL},
                ],
                "zones_allow_external_fillets": False,
            },
            "layer_presets": [],
            "viewports": [],
        },
        "boards": [],
        "cvpcb": {"equivalence_files": []},
        "libraries": {"pinned_footprint_libs": [], "pinned_symbol_libs": []},
        "meta": {"filename": os.path.basename(pro_path), "version": 1},
        "net_settings": {
            "classes": [
                {
                    "bus_width": 12,
                    "clearance": MIN_CLEARANCE,
                    "diff_pair_gap": 0.2,
                    "diff_pair_via_gap": 0.25,
                    "diff_pair_width": 0.2,
                    "line_style": 0,
                    "microvia_diameter": 0.3,
                    "microvia_drill": 0.1,
                    "name": "Default",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": DEFAULT_TRACK_W,
                    "via_diameter": VIA_DIAM,
                    "via_drill": VIA_DRILL,
                    "wire_width": 6,
                },
                {
                    "bus_width": 12,
                    "clearance": 0.15,
                    "diff_pair_gap": 0.2,
                    "diff_pair_via_gap": 0.25,
                    "diff_pair_width": 0.2,
                    "line_style": 0,
                    "microvia_diameter": 0.3,
                    "microvia_drill": 0.1,
                    "name": "Power",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": POWER_TRACK_W,
                    "via_diameter": VIA_DIAM,
                    "via_drill": VIA_DRILL,
                    "wire_width": 6,
                },
            ],
            "meta": {"version": 3},
            "net_colors": None,
            "netclass_assignments": {n: "Power" for n in sorted(POWER_NETS)},
            "netclass_patterns": [],
        },
        "pcbnew": {"last_paths": {}, "page_layout_descr_file": ""},
        "schematic": {"drawing": {}, "meta": {"version": 1}},
        "sheets": [],
        "text_variables": {},
    }
    with open(pro_path, "w", encoding="utf-8") as f:
        json.dump(pro, f, indent=2)
        f.write("\n")


def point_in_poly(x, y, poly):
    inside = False
    n = len(poly)
    for i in range(n):
        x1, y1 = poly[i]
        x2, y2 = poly[(i + 1) % n]
        if ((y1 > y) != (y2 > y)) and (x < (x2 - x1) * (y - y1) / (y2 - y1 + 1e-12) + x1):
            inside = not inside
    return inside


def get_plane_polygons():
    m = 0.40
    gnd_poly = [(BX0 + m, BY0 + m), (BX1 - m, BY0 + m), (BX1 - m, BY1 - m), (BX0 + m, BY1 - m)]
    ana_poly = [
        (BX0 + m, BY0 + m),
        (141.0, BY0 + m),
        (141.0, 114.5),
        (134.0, 114.5),
        (134.0, 135.2),
        (BX0 + m, 135.2),
    ]
    dig_poly = [
        (141.6, BY0 + m),
        (BX1 - m, BY0 + m),
        (BX1 - m, BY1 - m),
        (124.0, BY1 - m),
        (124.0, 135.8),
        (134.6, 135.8),
        (134.6, 115.1),
        (141.6, 115.1),
    ]
    return gnd_poly, ana_poly, dig_poly


def add_plane_zones(board):
    """Add In1.Cu unified solid GND plane + In2.Cu split +3V0_ANA / +3V0_DIG zones + B.Cu GND pour."""
    gnd_poly, ana_poly, dig_poly = get_plane_polygons()

    add_copper_zone(board, "GND", pcbnew.In1_Cu, gnd_poly, priority=0, clearance=0.18, min_width=0.18)
    add_copper_zone(board, "GND", pcbnew.B_Cu, gnd_poly, priority=0, clearance=0.20, min_width=0.20)
    add_copper_zone(board, "+3V0_ANA", pcbnew.In2_Cu, ana_poly, priority=1, clearance=0.20, min_width=0.20)
    add_copper_zone(board, "+3V0_DIG", pcbnew.In2_Cu, dig_poly, priority=1, clearance=0.20, min_width=0.20)


def fanout_plane_nets(board):
    """Pre-route short low-inductance fanout stubs + vias from GND/+3V0_ANA/+3V0_DIG pads into In1.Cu/In2.Cu planes.
    Returns dict {net_name: set of (ref, pad_num) still needing Freerouting}."""
    gnd_poly, ana_poly, dig_poly = get_plane_polygons()
    plane_polys = {"GND": gnd_poly, "+3V0_ANA": ana_poly, "+3V0_DIG": dig_poly}

    # Collect all pads as obstacles: (x, y, hx, hy, net_name, ref, pad_num, is_pth)
    all_pads = []
    for fp in board.GetFootprints():
        ref = fp.GetReference()
        for p in fp.Pads():
            pos = p.GetPosition()
            bbox = p.GetBoundingBox()
            is_pth = p.GetAttribute() in (pcbnew.PAD_ATTRIB_PTH, pcbnew.PAD_ATTRIB_NPTH)
            all_pads.append((
                pos.x / 1e6,
                pos.y / 1e6,
                bbox.GetWidth() / 2e6,
                bbox.GetHeight() / 2e6,
                p.GetNetname(),
                ref,
                p.GetName(),
                is_pth,
                p,
            ))

    # Collect footprint keepouts (especially U1 internal keepouts)
    keepout_rects = [(ANT_KO_X0, ANT_KO_Y0, ANT_KO_X1, ANT_KO_Y1)]
    for fp in board.GetFootprints():
        for z in fp.Zones():
            if z.GetIsRuleArea():
                b = z.GetBoundingBox()
                keepout_rects.append((b.GetLeft() / 1e6, b.GetTop() / 1e6, b.GetRight() / 1e6, b.GetBottom() / 1e6))

    placed_vias = []  # (x, y, net_name)
    placed_segs = []  # (x1, y1, x2, y2, net_name)

    def seg_dist_pt(px, py, x1, y1, x2, y2):
        dx, dy = x2 - x1, y2 - y1
        l2 = dx * dx + dy * dy
        if l2 < 1e-9:
            return math.hypot(px - x1, py - y1)
        t = max(0.0, min(1.0, ((px - x1) * dx + (py - y1) * dy) / l2))
        return math.hypot(px - (x1 + t * dx), py - (y1 + t * dy))

    def via_and_stub_ok(px, py, vx, vy, net_name, poly, track_w=0.18):
        # Must stay well inside board edge and plane polygon
        if not point_in_rect(vx, vy, BX0 + 0.65, BY0 + 0.65, BX1 - 0.65, BY1 - 0.65):
            return False
        # Verify via + clearance sits inside the net's plane polygon (check 5 sample points)
        for ox, oy in [(0, 0), (0.35, 0), (-0.35, 0), (0, 0.35), (0, -0.35)]:
            if not point_in_poly(vx + ox, vy + oy, poly):
                return False
        # Must not enter any keepout
        for kx0, ky0, kx1, ky1 in keepout_rects:
            if point_in_rect(vx, vy, kx0, ky0, kx1, ky1, margin=VIA_DIAM / 2.0 + 0.15):
                return False
            # Also check stub midpoint
            mx, my = (px + vx) / 2.0, (py + vy) / 2.0
            if point_in_rect(mx, my, kx0, ky0, kx1, ky1, margin=track_w / 2.0 + 0.14):
                return False
        # Mounting hole drill clearance
        for _, hx, hy in MOUNTING_HOLES:
            if math.hypot(vx - hx, vy - hy) < 2.2:
                return False
        # Check against ALL pads of different nets (and PTH holes of any net)
        for ox, oy, hx, hy, onet, oref, opad, o_pth, _ in all_pads:
            # Distance from via center to pad bbox
            dx = max(0.0, abs(vx - ox) - hx)
            dy = max(0.0, abs(vy - oy) - hy)
            d_via = math.hypot(dx, dy)
            if o_pth:
                # Drill-to-drill clearance
                if math.hypot(vx - ox, vy - oy) < 0.90:
                    return False
            if onet != net_name:
                if d_via < VIA_DIAM / 2.0 + 0.16:
                    return False
                # Stub-to-pad clearance (sample along stub)
                for s in (0.25, 0.5, 0.75, 1.0):
                    sx = px + s * (vx - px)
                    sy = py + s * (vy - py)
                    sdx = max(0.0, abs(sx - ox) - hx)
                    sdy = max(0.0, abs(sy - oy) - hy)
                    if math.hypot(sdx, sdy) < track_w / 2.0 + 0.15:
                        return False
            else:
                # Same-net SMD pad: avoid via-in-pad (keep via outside pad slightly or accept clean offset)
                if d_via < 0.05:
                    return False
        # Check against already placed vias (both new via AND new stub!)
        for ovx, ovy, onet in placed_vias:
            min_d = (VIA_DIAM + 0.22) if onet != net_name else (VIA_DIAM + 0.12)
            if math.hypot(vx - ovx, vy - ovy) < min_d:
                return False
            if onet != net_name:
                if seg_dist_pt(ovx, ovy, px, py, vx, vy) < VIA_DIAM / 2.0 + track_w / 2.0 + 0.16:
                    return False
        # Check against already placed stubs of different nets
        for x1, y1, x2, y2, onet in placed_segs:
            if onet == net_name:
                continue
            if seg_dist_pt(vx, vy, x1, y1, x2, y2) < VIA_DIAM / 2.0 + track_w / 2.0 + 0.16:
                return False
            for s in (0.25, 0.5, 0.75):
                sx = px + s * (vx - px)
                sy = py + s * (vy - py)
                if seg_dist_pt(sx, sy, x1, y1, x2, y2) < track_w + 0.16:
                    return False
        return True

    # Preferred search directions & radii
    # For U2 (centered at 121.0, 123.5), prefer inward toward U2 center so external escape channels stay wide open!
    u2_cx, u2_cy = 121.0, 123.5
    u1_cx, u1_cy = 151.65, 120.0

    remaining = {n: [] for n in plane_polys}
    connected_count = {n: 0 for n in plane_polys}
    anchor_vias = {n: [] for n in plane_polys}

    for net_name, poly in plane_polys.items():
        net = board.FindNet(net_name)
        pads = [entry for entry in all_pads if entry[4] == net_name]
        for px, py, hx, hy, _, ref, pad_num, is_pth, pad_obj in pads:
            if is_pth:
                # PTH pad already connects directly to In1.Cu/In2.Cu plane!
                connected_count[net_name] += 1
                continue

            # Check if an already-placed same-net via is within 1.1 mm and directly reachable with a short F.Cu trace!
            reused = False
            for ovx, ovy, onet in placed_vias:
                if onet != net_name:
                    continue
                if math.hypot(px - ovx, py - ovy) <= 1.25:
                    # Verify stub to existing via doesn't clip any other-net pad or keepout
                    ok = True
                    for s in (0.2, 0.4, 0.6, 0.8):
                        sx = px + s * (ovx - px)
                        sy = py + s * (ovy - py)
                        for ox, oy, ohx, ohy, pnet, _, _, _, _ in all_pads:
                            if pnet == net_name:
                                continue
                            sdx = max(0.0, abs(sx - ox) - ohx)
                            sdy = max(0.0, abs(sy - oy) - ohy)
                            if math.hypot(sdx, sdy) < 0.09 + 0.15:
                                ok = False
                                break
                        if not ok:
                            break
                        for x1, y1, x2, y2, snet in placed_segs:
                            if snet != net_name and seg_dist_pt(sx, sy, x1, y1, x2, y2) < 0.34:
                                ok = False
                                break
                        if not ok:
                            break
                    if ok:
                        tr = pcbnew.PCB_TRACK(board)
                        tr.SetStart(pt(px, py))
                        tr.SetEnd(pt(ovx, ovy))
                        tr.SetWidth(mm(0.18))
                        tr.SetLayer(pcbnew.F_Cu)
                        tr.SetNet(net)
                        tr.SetLocked(True)
                        board.Add(tr)
                        placed_segs.append((px, py, ovx, ovy, net_name))
                        connected_count[net_name] += 1
                        reused = True
                        break
            if reused:
                continue

            # Build candidate via positions around (px, py)
            cands = []
            if ref == "U2":
                # Inward toward U2 center first (spaced slightly inward so adjacent pin vias never pinch)
                ang0 = math.atan2(u2_cy - py, u2_cx - px)
                for dist in (1.45, 1.85, 2.25, 2.65, 3.05):
                    for da in (0, 12, -12, 24, -24, 36, -36, 48, -48, 60, -60, 75, -75):
                        a = ang0 + math.radians(da)
                        cands.append((px + dist * math.cos(a), py + dist * math.sin(a)))
            elif ref == "U1":
                # Prefer inward toward U1's empty interior (X=146.5..150.5) so west/north escape channels stay wide open!
                ang0 = math.atan2(u1_cy - py, (u1_cx - 2.5) - px)
                for dist in (1.10, 1.40, 1.75, 2.10):
                    for da in (0, 20, -20, 40, -40, 60, -60, 90, -90, 135, -135, 180):
                        a = ang0 + math.radians(da)
                        cands.append((px + dist * math.cos(a), py + dist * math.sin(a)))
            else:
                for dist in (0.75, 0.95, 1.15, 1.40, 1.70, 2.00):
                    for deg in range(0, 360, 20):
                        a = math.radians(deg)
                        cands.append((px + dist * math.cos(a), py + dist * math.sin(a)))

            found = None
            for vx, vy in cands:
                if via_and_stub_ok(px, py, vx, vy, net_name, poly, track_w=0.18):
                    found = (vx, vy)
                    break

            if found:
                vx, vy = found
                tr = pcbnew.PCB_TRACK(board)
                tr.SetStart(pt(px, py))
                tr.SetEnd(pt(vx, vy))
                tr.SetWidth(mm(0.18))
                tr.SetLayer(pcbnew.F_Cu)
                tr.SetNet(net)
                tr.SetLocked(True)
                board.Add(tr)

                via = pcbnew.PCB_VIA(board)
                via.SetPosition(pt(vx, vy))
                via.SetWidth(mm(VIA_DIAM))
                via.SetDrill(mm(VIA_DRILL))
                via.SetViaType(pcbnew.VIATYPE_THROUGH)
                via.SetNet(net)
                via.SetLocked(True)
                board.Add(via)

                placed_vias.append((vx, vy, net_name))
                placed_segs.append((px, py, vx, vy, net_name))
                anchor_vias[net_name].append((vx, vy))
                connected_count[net_name] += 1
            else:
                remaining[net_name].append((ref, pad_num))

    for n in plane_polys:
        print(f"[fanout] {n}: {connected_count[n]} pads plane-connected, {len(remaining[n])} remaining: {remaining[n]}")

    # Pre-escape U1 (Raytac MDBT50Q) 4 trapped middle inner-row signal pads into U1's empty interior
    u1_fp = board.FindFootprintByReference("U1")
    u1_escapes = [
        ("21", 147.85, 118.80),  # AFE_SPI_MISO
        ("23", 147.00, 119.60),  # AFE_CLK
        ("25", 147.85, 120.40),  # HANDLE_DET
        ("27", 147.00, 121.20),  # WAKE_IRQ
    ]
    esc_count = 0
    for pnum, vx, vy in u1_escapes:
        p = u1_fp.FindPadByNumber(pnum)
        net = p.GetNet()
        px, py = p.GetPosition().x / 1e6, p.GetPosition().y / 1e6
        tr = pcbnew.PCB_TRACK(board)
        tr.SetStart(pt(px, py))
        tr.SetEnd(pt(vx, vy))
        tr.SetWidth(mm(DEFAULT_TRACK_W))
        tr.SetLayer(pcbnew.F_Cu)
        tr.SetNet(net)
        tr.SetLocked(True)
        board.Add(tr)

        via = pcbnew.PCB_VIA(board)
        via.SetPosition(pt(vx, vy))
        via.SetWidth(mm(VIA_DIAM))
        via.SetDrill(mm(VIA_DRILL))
        via.SetViaType(pcbnew.VIATYPE_THROUGH)
        via.SetNet(net)
        via.SetLocked(True)
        board.Add(via)
        esc_count += 1
    print(f"[fanout] Pre-escaped {esc_count} U1 inner-row signal pads into U1 interior.")
    return remaining


def point_in_rect(x, y, x0, y0, x1, y1, margin=0.0):
    return (x0 - margin) <= x <= (x1 + margin) and (y0 - margin) <= y <= (y1 + margin)


def add_gnd_stitching_vias(board):
    """Place clearance-checked GND stitching vias across perimeter, around U2/U1, and analog/digital boundary."""
    gnd_net = board.FindNet("GND")
    # Collect existing obstacles (pads, tracks, vias, mounting holes)
    obstacles_pts = []  # (x, y, radius_mm)
    for fp in board.GetFootprints():
        for p in fp.Pads():
            pos = p.GetPosition()
            sz = p.GetSize()
            r = max(sz.x, sz.y) / 2e6 + 0.45
            obstacles_pts.append((pos.x / 1e6, pos.y / 1e6, r))
    for tr in board.GetTracks():
        if isinstance(tr, pcbnew.PCB_VIA):
            pos = tr.GetPosition()
            obstacles_pts.append((pos.x / 1e6, pos.y / 1e6, tr.GetWidth() / 2e6 + 0.50))

    # Track segments for distance check
    segs = []
    for tr in board.GetTracks():
        if not isinstance(tr, pcbnew.PCB_VIA):
            s, e = tr.GetStart(), tr.GetEnd()
            segs.append((s.x / 1e6, s.y / 1e6, e.x / 1e6, e.y / 1e6, tr.GetWidth() / 2e6 + 0.42))

    def seg_dist(px, py, x1, y1, x2, y2):
        dx, dy = x2 - x1, y2 - y1
        l2 = dx * dx + dy * dy
        if l2 < 1e-9:
            return math.hypot(px - x1, py - y1)
        t = max(0.0, min(1.0, ((px - x1) * dx + (py - y1) * dy) / l2))
        return math.hypot(px - (x1 + t * dx), py - (y1 + t * dy))

    candidates = []
    # 1. Under U2 (AFE4300PNR) center thermal/quiet AGND cluster
    for gx in [118.0, 121.0, 124.0]:
        for gy in [120.5, 123.5, 126.5]:
            candidates.append((gx, gy))
    # 2. RF boundary fence along west side of U1 antenna keepout (X=154.9) & top/bottom edges
    for gy in [113.2, 114.5, 126.5, 127.8]:
        candidates.append((154.8, gy))
    for gx in [108.0, 116.0, 124.0, 132.0, 140.0, 148.0, 152.5]:
        candidates.append((gx, 101.2))
        candidates.append((gx, 143.8))
    # 3. Analog / digital boundary stitching (X=134.3)
    for gy in [115.5, 119.0, 123.0, 127.0, 131.5, 134.5]:
        candidates.append((134.3, gy))
    # 4. West & east edges
    for gy in [108.5, 115.0, 122.0, 129.0, 136.5]:
        candidates.append((101.2, gy))
    for gy in [108.5, 110.5, 129.5, 135.5]:
        candidates.append((158.8, gy))

    placed = 0
    for cx, cy in candidates:
        # Respect board edge clearance
        if not point_in_rect(cx, cy, BX0 + 0.8, BY0 + 0.8, BX1 - 0.8, BY1 - 0.8):
            continue
        # Respect antenna keepout + margin
        if point_in_rect(cx, cy, ANT_KO_X0, ANT_KO_Y0, ANT_KO_X1, ANT_KO_Y1, margin=0.6):
            continue
        # Respect U1 internal keepout zones (around 151.65, 120.0)
        if point_in_rect(cx, cy, 143.5, 114.0, 160.0, 126.0, margin=0.2):
            continue
        # Check mounting holes (6.4 mm standoff clearance -> 3.5 mm radius)
        if any(math.hypot(cx - hx, cy - hy) < 3.6 for _, hx, hy in MOUNTING_HOLES):
            continue
        # Check pads & existing vias
        if any(math.hypot(cx - ox, cy - oy) < r for ox, oy, r in obstacles_pts):
            continue
        # Check routed segments
        if any(seg_dist(cx, cy, x1, y1, x2, y2) < r for x1, y1, x2, y2, r in segs):
            continue

        via = pcbnew.PCB_VIA(board)
        via.SetPosition(pt(cx, cy))
        via.SetWidth(mm(VIA_DIAM))
        via.SetDrill(mm(VIA_DRILL))
        via.SetViaType(pcbnew.VIATYPE_THROUGH)
        via.SetNet(gnd_net)
        board.Add(via)
        obstacles_pts.append((cx, cy, VIA_DIAM / 2.0 + 0.6))
        placed += 1

    print(f"[stitch] Placed {placed} clearance-verified GND stitching vias.")
    return placed


def build_unrouted_board(pcb_path, pro_path, dsn_path):
    board = pcbnew.BOARD()
    configure_board_settings(board)
    add_edge_cuts(board)

    # Create all nets
    for net_name in NETLIST:
        net = pcbnew.NETINFO_ITEM(board, net_name)
        board.Add(net)

    # Load and place all components
    fp_map = {}
    for ref, fp_key, val, x, y, rot in COMPONENTS:
        lib, name = FP_LIBS[fp_key]
        fp = pcbnew.FootprintLoad(os.path.join(FP_ROOT, f"{lib}.pretty"), name)
        if fp is None:
            raise RuntimeError(f"Failed to load footprint {lib}:{name}")
        fp.SetReference(ref)
        fp.SetValue(val)
        fp.SetPosition(pt(x, y))
        fp.SetOrientationDegrees(rot)
        # Keep silkscreen clean and compact; avoid silk-over-pad warnings
        ref_field = fp.Reference()
        ref_field.SetTextSize(pcbnew.VECTOR2I(mm(0.60), mm(0.60)))
        ref_field.SetTextThickness(mm(0.11))
        # Hide dense passive silkscreen references on tiny 0402/0603/SOT parts or move cleanly?
        # Keep key IC/connector references visible; keep Fab layer reference/value intact for assembly
        if ref in ("U1", "U2", "U3", "U6", "U7", "J2", "J4", "J5", "J8"):
            ref_field.SetVisible(True)
        elif ref == "SW1":
            ref_field.SetVisible(True)
            ref_field.SetPosition(pt(x, y + 3.45))
        else:
            ref_field.SetVisible(False)
        fp.Value().SetVisible(False)
        board.Add(fp)
        fp_map[ref] = fp

    # Place J6 (5-pad 1.27 mm SWD edge pogo header)
    fp_map["J6"] = make_j6_swd_footprint(board, *J6_POS)

    # Place 4x M2.5 mounting holes (excluded from BOM & CPL)
    lib, name = FP_LIBS["MHOLE25"]
    for href, hx, hy in MOUNTING_HOLES:
        fp = pcbnew.FootprintLoad(os.path.join(FP_ROOT, f"{lib}.pretty"), name)
        fp.SetReference(href)
        fp.SetValue("M2.5")
        fp.SetPosition(pt(hx, hy))
        fp.SetExcludedFromBOM(True)
        fp.SetExcludedFromPosFiles(True)
        fp.Reference().SetVisible(False)
        fp.Value().SetVisible(False)
        board.Add(fp)
        fp_map[href] = fp

    # Assign every net to its exact pads
    for net_name, pins in NETLIST.items():
        net = board.FindNet(net_name)
        for ref, pad_num in pins:
            fp = fp_map[ref]
            matched = [p for p in fp.Pads() if p.GetName() == pad_num]
            if not matched:
                raise RuntimeError(f"No pad '{pad_num}' on {ref} for net {net_name}")
            for p in matched:
                p.SetNet(net)

    # Verify floorplan and netlist before exporting
    verify_floorplan(board)
    verify_netlist_assignment(board)

    # Pre-fanout GND, +3V0_ANA, +3V0_DIG pads straight into In1.Cu / In2.Cu planes
    remaining_plane = fanout_plane_nets(board)
    plane_routed_nets = {n for n, rem in remaining_plane.items() if not rem}

    # Add board-level all-layer antenna keep-out under U1 ceramic chip antenna
    add_keepout_zone(
        board,
        ANT_KO_X0,
        ANT_KO_Y0,
        ANT_KO_X1,
        ANT_KO_Y1,
        [pcbnew.F_Cu, pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu],
    )

    # Add clean silkscreen title & OLED B.Fab guide
    add_board_text(board, "MA BIA SCALE REV2", 147.0, 101.4, pcbnew.F_SilkS, size=0.65, thickness=0.11)
    add_board_text(board, "ANT KO", 158.0, 120.0, pcbnew.F_SilkS, size=0.65, thickness=0.11, rot=90)
    add_oled_bfab_outline(board)

    # Write KiCad 8 project file & unrouted (plane-fanned-out) PCB
    write_kicad_pro(pro_path)
    pcbnew.SaveBoard(pcb_path, board)
    print(f"[pre] Saved unrouted board: {pcb_path}")

    # Export Specctra DSN for Freerouting; strip In1.Cu and In2.Cu layers AND already plane-connected
    # nets so Freerouting routes strictly the remaining signal nets cleanly on F.Cu + B.Cu!
    ok = pcbnew.ExportSpecctraDSN(board, dsn_path)
    if not ok:
        raise RuntimeError(f"ExportSpecctraDSN failed for {dsn_path}")
    prepare_signal_dsn(dsn_path, plane_routed_nets)
    print(f"[pre] Exported Specctra DSN (F.Cu/B.Cu signal routing, skipped planes={sorted(plane_routed_nets)}): {dsn_path} ({os.path.getsize(dsn_path)} bytes)")


def remove_sexpr_matching(txt, prefixes, predicate):
    """Remove balanced s-expressions starting with any prefix in prefixes where predicate(block) is True."""
    out = []
    i = 0
    n = len(txt)
    while i < n:
        if txt[i] == "(":
            matched = False
            for pfx in prefixes:
                if txt.startswith(pfx, i):
                    matched = True
                    break
            if matched:
                depth = 0
                j = i
                while j < n:
                    if txt[j] == "(":
                        depth += 1
                    elif txt[j] == ")":
                        depth -= 1
                        if depth == 0:
                            j += 1
                            break
                    j += 1
                block = txt[i:j]
                if predicate(block):
                    i = j
                    continue
        out.append(txt[i])
        i += 1
    return "".join(out)


def prepare_signal_dsn(dsn_path, plane_routed_nets):
    """Strip In1.Cu from DSN (leaving F.Cu=0, In2.Cu=1, B.Cu=2) and remove already-plane-connected nets from routing."""
    import re

    with open(dsn_path, "r", encoding="utf-8") as f:
        txt = f.read()

    # Remove (layer In1.Cu ...) so In1.Cu stays a 100% solid unbroken GND reference plane
    txt = remove_sexpr_matching(txt, ["(layer In1.Cu"], lambda b: True)
    # Re-index In2.Cu -> 1, B.Cu -> 2
    txt = re.sub(
        r"(\(layer In2\.Cu\s*\(type [^)]+\)\s*\(property\s*\(index )\d+(\)\s*\)\s*\))",
        r"\g<1>1\g<2>",
        txt,
    )
    txt = re.sub(
        r"(\(layer B\.Cu\s*\(type [^)]+\)\s*\(property\s*\(index )\d+(\)\s*\)\s*\))",
        r"\g<1>2\g<2>",
        txt,
    )
    # Remove keepout/shape references to In1.Cu
    txt = remove_sexpr_matching(
        txt,
        ["(keepout ", "(shape "],
        lambda b: (" In1.Cu " in b),
    )
    # For any net 100% connected via pre-placed plane fanout vias, empty its (pins) so Freerouting
    # treats those locked fanout vias/stubs as obstacles and routes strictly the remaining signal nets!
    if plane_routed_nets:
        for nname in plane_routed_nets:
            esc = re.escape(nname)
            txt = re.sub(
                rf"\(net\s+(?:\"{esc}\"|{esc})\s*\(pins[^)]*\)\s*\)",
                f'(net "{nname}" (pins))',
                txt,
            )

    with open(dsn_path, "w", encoding="utf-8") as f:
        f.write(txt)


def import_routed_ses(pcb_path, ses_path):
    board = pcbnew.LoadBoard(pcb_path)
    ok = pcbnew.ImportSpecctraSES(board, ses_path)
    if not ok:
        raise RuntimeError(f"ImportSpecctraSES failed for {ses_path}")

    # Ensure every via is explicitly through-hole (F.Cu - B.Cu), and prune any unused pre-escape signal vias
    plane_nets = {"GND", "+3V0_ANA", "+3V0_DIG"}
    all_tracks = list(board.GetTracks())
    segs = [t for t in all_tracks if not isinstance(t, pcbnew.PCB_VIA)]
    for tr in all_tracks:
        if isinstance(tr, pcbnew.PCB_VIA):
            tr.SetViaType(pcbnew.VIATYPE_THROUGH)
            if tr.IsLocked() and tr.GetNetname() not in plane_nets:
                vp = tr.GetPosition()
                layers_touching = set()
                touching_segs = []
                for s in segs:
                    if s.GetNetCode() != tr.GetNetCode():
                        continue
                    if s.GetStart() == vp or s.GetEnd() == vp:
                        layers_touching.add(s.GetLayer())
                        touching_segs.append(s)
                if len(layers_touching) < 2:
                    board.Remove(tr)
                    for s in touching_segs:
                        if s.IsLocked():
                            board.Remove(s)

    # Add In1.Cu unified solid GND plane + In2.Cu split +3V0_ANA / +3V0_DIG zones + B.Cu GND pour
    add_plane_zones(board)

    # Add clearance-checked GND stitching vias
    add_gnd_stitching_vias(board)

    # Fill all copper zones
    filler = pcbnew.ZONE_FILLER(board)
    filler.Fill(board.Zones())

    # Stats
    tracks = [t for t in board.GetTracks() if not isinstance(t, pcbnew.PCB_VIA)]
    vias = [t for t in board.GetTracks() if isinstance(t, pcbnew.PCB_VIA)]
    pcbnew.SaveBoard(pcb_path, board)
    print(f"[post] Saved routed board: {pcb_path} ({len(tracks)} track segments, {len(vias)} vias)")


def main():
    parser = argparse.ArgumentParser(description="Build MA BIA Smart Scale KiCad 8 PCB")
    parser.add_argument("--stage", choices=["pre", "post", "all"], default="all")
    parser.add_argument(
        "--pcb",
        default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "ma_scale.kicad_pcb"),
    )
    parser.add_argument("--dsn", default="/tmp/ma_scale.dsn")
    parser.add_argument("--ses", default="/tmp/ma_scale.ses")
    parser.add_argument("--java", default="/home/vayun/maos/prebuilts/jdk/jdk21/linux-x86/bin/java")
    parser.add_argument("--freerouting", default="/home/vayun/bin/freerouting.jar")
    parser.add_argument("--mp", type=int, default=40)
    args = parser.parse_args()

    pro_path = os.path.splitext(args.pcb)[0] + ".kicad_pro"

    if args.stage in ("pre", "all"):
        build_unrouted_board(args.pcb, pro_path, args.dsn)

    if args.stage == "all":
        cmd = [
            args.java,
            "-Djava.awt.headless=true",
            "-jar",
            args.freerouting,
            "-de",
            args.dsn,
            "-do",
            args.ses,
            "-mp",
            str(args.mp),
            "--gui.enabled=false",
            "-da",
        ]
        print("[route] Running Freerouting:", " ".join(cmd))
        subprocess.run(cmd, check=True)

    if args.stage in ("post", "all"):
        import_routed_ses(args.pcb, args.ses)


if __name__ == "__main__":
    main()
