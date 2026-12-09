#!/usr/bin/env python3
"""
Reproducible KiCad 8 PCB generator for Board 1: MA Wi-Fi Matter Hub
(u-blox IRIS-W106-10B, 35.0 x 42.0 mm 4-layer FR4 PCB, JLCPCB rules).

Run via `kicad-python` (inside docker.io/kicad/kicad:8.0):
  1) kicad-python firmware/matter-hub/hardware/build_pcb.py --stage=unrouted
  2) java -Djava.awt.headless=true -jar /home/vayun/bin/freerouting.jar \
       -de /tmp/matter_hub.dsn -do /tmp/matter_hub.ses -mp 40 --gui.enabled=false -da
  3) kicad-python firmware/matter-hub/hardware/build_pcb.py --stage=finalize \
       --ses=/tmp/matter_hub.ses
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path
from typing import Dict, List, Tuple

import pcbnew

FP_ROOT = "/usr/share/kicad/footprints"

# Board geometry: 35.0 x 42.0 mm centered at (100.0, 100.0)
BOARD_X0 = 82.5
BOARD_Y0 = 79.0
BOARD_X1 = 117.5
BOARD_Y1 = 121.0
BOARD_W = BOARD_X1 - BOARD_X0
BOARD_H = BOARD_Y1 - BOARD_Y0

# JLCPCB 4-layer (JLC04161H-7628) design rules (mm)
MIN_TRACK_MM = 0.127
MIN_CLEARANCE_MM = 0.127
DEFAULT_TRACK_MM = 0.14
DEFAULT_CLEARANCE_MM = 0.13
DEFAULT_VIA_DIA_MM = 0.45
DEFAULT_VIA_DRILL_MM = 0.25
POWER_TRACK_MM = 0.40
POWER_VIA_DIA_MM = 0.50
POWER_VIA_DRILL_MM = 0.25
USB_TRACK_MM = 0.25
USB_DIFF_GAP_MM = 0.15
EDGE_CLEARANCE_MM = 0.30

# IRIS-W106-10B mechanical specification (UBX-23002331-R07 Table 16 / Fig. 3-4)
# Body: 14.6 mm (W) x 20.9 mm (L) x 2.11 mm (H).
# Top view with PCB antenna flush at top edge (Y=79.0, -Y):
#   Columns N..A (skipping I) run left (-X) to right (+X), 13 columns, 1.00 mm pitch
#   Rows 1..20 (skipping 13, 17, 18) run bottom (+Y) to top (-Y), 1.00 mm pitch
IRIS_W = 14.6
IRIS_H = 20.9
IRIS_CX = 100.0
IRIS_CY = BOARD_Y0 + IRIS_H / 2.0  # 89.45 mm
IRIS_COLS = ["N", "M", "L", "K", "J", "H", "G", "F", "E", "D", "C", "B", "A"]
IRIS_PITCH = 1.00
IRIS_PAD_SZ = 0.55  # NSMD rounded-rect pad (0.45 mm gap -> cleanly routes 0.14 mm track + 2x0.13 mm cl)

# Physical LGA pad matrix of IRIS-W106-10B (UBX-23002331-R07 Fig. 3 & Table 2)
IRIS_PADS_BY_COL: Dict[str, List[int]] = {
    "A": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15, 16, 19, 20],
    "B": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15, 16, 20],
    "C": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15, 16],
    "D": [1, 2, 3, 14, 15, 16],
    "E": [1, 2, 3, 14, 15, 16],
    "F": [1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 14, 15, 16],
    "G": [1, 2, 3, 14, 15, 16],
    "H": [1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 14, 15, 16],
    "J": [1, 2, 3, 14, 15, 16],
    "K": [1, 2, 3, 14, 15, 16],
    "L": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15, 16],
    "M": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15, 16, 20],
    "N": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15, 16, 19, 20],
}

# Verified netlist (1:1 with firmware/matter-hub/hardware/netlist.txt)
# Note: J1 (USB_C_Receptacle_HRO_TYPE-C-31-M-12) names all 4 shield THT pads "S1".
#       D1 (FM-B2020RGBA-HG) uses pads 1=CA, 2=B_K, 3=G_K, 4=R_K.
NETS: Dict[str, List[Tuple[str, str]]] = {
    "VBUS_5V": [
        ("J1", "A4"), ("J1", "B4"), ("J1", "A9"), ("J1", "B9"),
        ("U3", "5"), ("C15", "1"), ("U2", "3"), ("U2", "2"),
        ("C3", "1"), ("U1", "E3"), ("C5", "1"),
    ],
    "USB_CC1": [("J1", "A5"), ("R1", "1")],
    "USB_CC2": [("J1", "B5"), ("R2", "1")],
    "USB_DP_CON": [("J1", "A6"), ("J1", "B6"), ("U3", "1")],
    "USB_DP": [("U3", "6"), ("U1", "F1")],
    "USB_DM_CON": [("J1", "A7"), ("J1", "B7"), ("U3", "3")],
    "USB_DM": [("U3", "4"), ("U1", "E1")],
    "BUCK_SW": [("U2", "5"), ("L1", "1"), ("C14", "1")],
    "BUCK_BST": [("U2", "6"), ("C14", "2")],
    "+3V3_SYS": [
        ("L1", "2"), ("U2", "1"), ("C1", "1"), ("C2", "1"), ("C4", "1"), ("C7", "1"),
        ("U1", "H1"), ("U1", "H2"), ("U1", "H3"),
        ("R3", "1"), ("R4", "1"), ("D1", "1"),
        ("U4", "8"), ("C13", "1"), ("C9", "1"), ("J2", "1"),
    ],
    "IRIS_VIO": [("U1", "L6"), ("U1", "L8"), ("C10", "1")],
    "IRIS_1V8": [("U1", "L7"), ("C6", "1")],
    "N_RESET": [("U1", "L5"), ("R3", "2"), ("C8", "1"), ("J2", "3")],
    "SWD_CLK": [("U1", "A6"), ("J2", "4")],
    "SWD_DIO": [("U1", "B5"), ("J2", "2")],
    "CFG_SWD_EN": [("U1", "A7"), ("R10", "1")],
    "CFG_ISP_BOOT": [("U1", "N12"), ("TP_ISP_BOOT", "1"), ("R11", "1")],
    "UART_TX": [("U1", "A10"), ("TP_TX", "1")],
    "UART_RX": [("U1", "B9"), ("TP_RX", "1")],
    "LED_B_K": [("D1", "2"), ("R5", "1")],
    "LED_B": [("R5", "2"), ("U1", "M8")],
    "LED_G_K": [("D1", "3"), ("R6", "1")],
    "LED_G": [("R6", "2"), ("U1", "N8")],
    "LED_R_K": [("D1", "4"), ("R7", "1")],
    "LED_R": [("R7", "2"), ("U1", "M7")],
    "BTN_USER": [("U1", "N4"), ("SW1", "1"), ("SW1", "2"), ("D2", "1")],
    "QSPI_CLK": [("U1", "A2"), ("U4", "6")],
    "QSPI_CE": [("U1", "A5"), ("U4", "1"), ("R4", "2")],
    "QSPI_D0": [("U1", "B4"), ("U4", "5")],
    "QSPI_D1": [("U1", "A4"), ("U4", "2")],
    "QSPI_D2": [("U1", "B3"), ("U4", "3")],
    "QSPI_D3": [("U1", "A3"), ("U4", "7")],
    "XTAL_32K_I": [("U1", "J1"), ("Y1", "1"), ("C11", "1")],
    "XTAL_32K_O": [("U1", "J2"), ("Y1", "2"), ("C12", "1")],
    "GND": [
        ("J1", "A1"), ("J1", "B1"), ("J1", "A12"), ("J1", "B12"), ("J1", "S1"),
        ("U2", "4"), ("U3", "2"), ("U4", "4"), ("D2", "2"),
        ("SW1", "3"), ("SW1", "4"),
        ("R1", "2"), ("R2", "2"), ("R10", "2"), ("R11", "2"),
        ("C1", "2"), ("C2", "2"), ("C3", "2"), ("C4", "2"), ("C5", "2"),
        ("C6", "2"), ("C7", "2"), ("C8", "2"), ("C9", "2"), ("C10", "2"),
        ("C11", "2"), ("C12", "2"), ("C13", "2"), ("C15", "2"),
        ("J2", "5"), ("TP_GND", "1"),
        # All 54 u-blox IRIS-W106-10B R07 GND pads (48 body + 6 antenna extension)
        ("U1", "A15"), ("U1", "A19"), ("U1", "A20"),
        ("U1", "B15"), ("U1", "B16"), ("U1", "B20"),
        ("U1", "C3"), ("U1", "C15"),
        ("U1", "D14"), ("U1", "D15"), ("U1", "D16"),
        ("U1", "E14"), ("U1", "E15"), ("U1", "E16"),
        ("U1", "F5"), ("U1", "F6"), ("U1", "F7"), ("U1", "F8"),
        ("U1", "F9"), ("U1", "F10"), ("U1", "F11"),
        ("U1", "F14"), ("U1", "F15"), ("U1", "F16"),
        ("U1", "G1"), ("U1", "G2"), ("U1", "G3"),
        ("U1", "G14"), ("U1", "G15"), ("U1", "G16"),
        ("U1", "H5"), ("U1", "H6"), ("U1", "H7"), ("U1", "H8"),
        ("U1", "H9"), ("U1", "H10"), ("U1", "H11"),
        ("U1", "H14"), ("U1", "H15"), ("U1", "H16"),
        ("U1", "J14"), ("U1", "J15"), ("U1", "J16"),
        ("U1", "K14"), ("U1", "K15"), ("U1", "K16"),
        ("U1", "L3"), ("U1", "L15"),
        ("U1", "M15"), ("U1", "M16"), ("U1", "M20"),
        ("U1", "N15"), ("U1", "N19"), ("U1", "N20"),
    ],
}

POWER_NETS = {"+3V3_SYS", "VBUS_5V", "BUCK_SW"}
USB_DIFF_NETS = {"USB_DP", "USB_DM", "USB_DP_CON", "USB_DM_CON"}


def mm(v: float) -> int:
    return pcbnew.FromMM(v)


def pt(x: float, y: float) -> pcbnew.VECTOR2I:
    return pcbnew.VECTOR2I(mm(x), mm(y))


def iris_pad_local(col: str, row: int) -> Tuple[float, float]:
    """Return pad (x, y) in mm relative to U1 footprint origin (center of 14.6 x 20.9 mm body)."""
    ci = IRIS_COLS.index(col)  # 0=N (-6.0 mm) .. 12=A (+6.0 mm)
    x = (ci - 6) * IRIS_PITCH
    # Row 1 at bottom (+Y): 0.90 mm from bottom edge (+10.45 mm) -> +9.55 mm
    # Row 20 at top (-Y): 1.00 mm from top edge (-10.45 mm) -> -9.45 mm
    y = 9.55 - (row - 1) * IRIS_PITCH
    return (round(x, 3), round(y, 3))


def add_fp_rect(fp: pcbnew.FOOTPRINT, x0: float, y0: float, x1: float, y1: float, layer: int, width: float) -> None:
    rect = pcbnew.PCB_SHAPE(fp)
    rect.SetShape(pcbnew.SHAPE_T_RECT)
    rect.SetLayer(layer)
    rect.SetStart(pt(x0, y0))
    rect.SetEnd(pt(x1, y1))
    rect.SetWidth(mm(width))
    rect.SetFilled(False)
    fp.Add(rect)


def add_fp_line(fp: pcbnew.FOOTPRINT, x0: float, y0: float, x1: float, y1: float, layer: int, width: float) -> None:
    line = pcbnew.PCB_SHAPE(fp)
    line.SetShape(pcbnew.SHAPE_T_SEGMENT)
    line.SetLayer(layer)
    line.SetStart(pt(x0, y0))
    line.SetEnd(pt(x1, y1))
    line.SetWidth(mm(width))
    fp.Add(line)


def add_smd_pad(
    fp: pcbnew.FOOTPRINT,
    number: str,
    x: float,
    y: float,
    sx: float,
    sy: float,
    roundrect: bool = True,
) -> pcbnew.PAD:
    pad = pcbnew.PAD(fp)
    pad.SetNumber(number)
    pad.SetAttribute(pcbnew.PAD_ATTRIB_SMD)
    if roundrect:
        pad.SetShape(pcbnew.PAD_SHAPE_ROUNDRECT)
        pad.SetRoundRectCornerRadius(0.25)
    else:
        pad.SetShape(pcbnew.PAD_SHAPE_RECT)
    pad.SetPosition(pt(x, y))
    pad.SetSize(pcbnew.VECTOR2I(mm(sx), mm(sy)))
    pad.SetLayerSet(pad.SMDMask())
    fp.Add(pad)
    return pad


def style_fp_texts(fp: pcbnew.FOOTPRINT, ref: str, val: str, ref_offset: Tuple[float, float] = (0.0, 0.0), hide_ref: bool = False) -> None:
    fp.SetReference(ref)
    fp.SetValue(val)
    r = fp.Reference()
    r.SetLayer(pcbnew.F_SilkS)
    r.SetTextSize(pcbnew.VECTOR2I(mm(0.75), mm(0.75)))
    r.SetTextThickness(mm(0.12))
    r.SetKeepUpright(True)
    r.SetVisible(not hide_ref)
    if ref_offset != (0.0, 0.0):
        r.SetPosition(pt(ref_offset[0], ref_offset[1]))
    v = fp.Value()
    v.SetLayer(pcbnew.F_Fab)
    v.SetTextSize(pcbnew.VECTOR2I(mm(0.75), mm(0.75)))
    v.SetTextThickness(mm(0.12))
    v.SetVisible(False)


def build_iris_w106_fp(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """Create exact u-blox IRIS-W106-10B (14.6 x 20.9 mm) LGA footprint (UBX-23002331-R07)."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("RF_Module", "u-blox_IRIS-W106-10B"))
    fp.SetAttributes(pcbnew.FP_SMD)

    # All 153 physical LGA pads (NSMD rounded-rect)
    for col, rows in IRIS_PADS_BY_COL.items():
        for row in rows:
            px, py = iris_pad_local(col, row)
            add_smd_pad(fp, f"{col}{row}", px, py, IRIS_PAD_SZ, IRIS_PAD_SZ, roundrect=True)

    # Fab outline (14.6 x 20.9 mm) + shield/antenna boundary line at Y = -6.35 mm (4.1 mm antenna zone)
    hw, hh = IRIS_W / 2.0, IRIS_H / 2.0
    add_fp_rect(fp, -hw, -hh, hw, hh, pcbnew.F_Fab, 0.10)
    add_fp_line(fp, -hw, -hh + 4.1, hw, -hh + 4.1, pcbnew.F_Fab, 0.10)
    # Pin A1 chamfer mark at bottom-right (+X, +Y) on F.Fab
    add_fp_line(fp, hw - 1.2, hh, hw, hh - 1.2, pcbnew.F_Fab, 0.12)

    # Silkscreen corner ticks outside pad area (away from pads & top board edge)
    s_hw = hw + 0.15
    s_hh = hh + 0.15
    # Bottom edge silkscreen + left/right lower corners
    add_fp_line(fp, -s_hw, s_hh, s_hw, s_hh, pcbnew.F_SilkS, 0.12)
    add_fp_line(fp, -s_hw, s_hh - 2.0, -s_hw, s_hh, pcbnew.F_SilkS, 0.12)
    add_fp_line(fp, s_hw, s_hh - 2.0, s_hw, s_hh, pcbnew.F_SilkS, 0.12)
    # Pin A1 dot on silkscreen
    dot = pcbnew.PCB_SHAPE(fp)
    dot.SetShape(pcbnew.SHAPE_T_CIRCLE)
    dot.SetLayer(pcbnew.F_SilkS)
    dot.SetCenter(pt(s_hw + 0.35, s_hh - 0.35))
    dot.SetEnd(pt(s_hw + 0.50, s_hh - 0.35))
    dot.SetWidth(mm(0.15))
    dot.SetFilled(True)
    fp.Add(dot)

    # Courtyard
    add_fp_rect(fp, -(hw + 0.25), -hh, hw + 0.25, hh + 0.25, pcbnew.F_CrtYd, 0.05)
    style_fp_texts(fp, "U1", "IRIS-W106-10B", ref_offset=(0.0, 0.0), hide_ref=True)
    return fp


def build_led_2020_fp(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """Create NATIONSTAR FM-B2020RGBA-HG 2.1 x 2.1 mm 4-pin Common Anode RGB LED footprint.
    Pinout (top view): 1=CA (top-left, chamfer), 2=B_K (top-right), 3=G_K (bottom-right), 4=R_K (bottom-left).
    """
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("LED_SMD", "LED_2020_RGB_FM-B2020RGBA-HG"))
    fp.SetAttributes(pcbnew.FP_SMD)

    add_smd_pad(fp, "1", -0.625, -0.575, 0.75, 0.65, roundrect=True)  # CA (+3V3_SYS)
    add_smd_pad(fp, "2",  0.625, -0.575, 0.75, 0.65, roundrect=True)  # B_K
    add_smd_pad(fp, "3",  0.625,  0.575, 0.75, 0.65, roundrect=True)  # G_K
    add_smd_pad(fp, "4", -0.625,  0.575, 0.75, 0.65, roundrect=True)  # R_K

    add_fp_rect(fp, -1.05, -1.05, 1.05, 1.05, pcbnew.F_Fab, 0.10)
    add_fp_line(fp, -1.05, -0.55, -0.55, -1.05, pcbnew.F_Fab, 0.10)  # Pin 1 chamfer
    # Pin 1 silkscreen dot outside courtyard
    dot = pcbnew.PCB_SHAPE(fp)
    dot.SetShape(pcbnew.SHAPE_T_CIRCLE)
    dot.SetLayer(pcbnew.F_SilkS)
    dot.SetCenter(pt(-1.35, -0.95))
    dot.SetEnd(pt(-1.22, -0.95))
    dot.SetWidth(mm(0.12))
    dot.SetFilled(True)
    fp.Add(dot)
    add_fp_rect(fp, -1.30, -1.25, 1.30, 1.25, pcbnew.F_CrtYd, 0.05)
    style_fp_texts(fp, "D1", "FM-B2020RGBA-HG", ref_offset=(0.0, -1.75), hide_ref=True)
    return fp


def build_sw_ts1187a_fp(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """Create XKB TS-1187A-B-A-B 5.1 x 5.1 mm 4-pin SMD tactile switch footprint.
    Body: 5.1 x 5.1 mm, lead span 6.5 mm, pitch 3.7 mm (1-2 internally shorted, 3-4 internally shorted).
    """
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("Button_Switch_SMD", "SW_SPST_TS-1187A-B-A-B_5.1x5.1mm"))
    fp.SetAttributes(pcbnew.FP_SMD)

    add_smd_pad(fp, "1", -2.85, -1.85, 1.40, 0.90, roundrect=True)
    add_smd_pad(fp, "2",  2.85, -1.85, 1.40, 0.90, roundrect=True)
    add_smd_pad(fp, "3", -2.85,  1.85, 1.40, 0.90, roundrect=True)
    add_smd_pad(fp, "4",  2.85,  1.85, 1.40, 0.90, roundrect=True)

    add_fp_rect(fp, -2.55, -2.55, 2.55, 2.55, pcbnew.F_Fab, 0.10)
    # Actuator circle on Fab
    act = pcbnew.PCB_SHAPE(fp)
    act.SetShape(pcbnew.SHAPE_T_CIRCLE)
    act.SetLayer(pcbnew.F_Fab)
    act.SetCenter(pt(0.0, 0.0))
    act.SetEnd(pt(1.0, 0.0))
    act.SetWidth(mm(0.10))
    fp.Add(act)
    # Silkscreen top & bottom bars (clear of pads)
    add_fp_line(fp, -2.0, -2.70, 2.0, -2.70, pcbnew.F_SilkS, 0.12)
    add_fp_line(fp, -2.0,  2.70, 2.0,  2.70, pcbnew.F_SilkS, 0.12)
    add_fp_rect(fp, -3.75, -2.80, 3.75, 2.80, pcbnew.F_CrtYd, 0.05)
    style_fp_texts(fp, "SW1", "TS-1187A-B-A-B", ref_offset=(0.0, 0.0), hide_ref=True)
    return fp


def load_kicad_fp(
    board: pcbnew.BOARD,
    lib: str,
    name: str,
    ref: str,
    val: str,
    x: float,
    y: float,
    rot_deg: float = 0.0,
    dnp: bool = False,
    hide_ref: bool = True,
) -> pcbnew.FOOTPRINT:
    fp = pcbnew.FootprintLoad(os.path.join(FP_ROOT, lib), name)
    if fp is None:
        raise RuntimeError(f"Failed to load footprint {lib}/{name}")
    fp.SetPosition(pt(x, y))
    fp.SetOrientationDegrees(rot_deg)
    fp.SetReference(ref)
    fp.SetValue(val)
    fp.Reference().SetVisible(not hide_ref)
    fp.Reference().SetTextSize(pcbnew.VECTOR2I(mm(0.7), mm(0.7)))
    fp.Reference().SetTextThickness(mm(0.12))
    fp.Value().SetVisible(False)
    if dnp:
        fp.SetDNP(True)
    # Clean any silkscreen overhanging PCB edge on edge-mounted USB-C
    if ref == "J1":
        for item in list(fp.GraphicalItems()):
            if item.GetLayer() == pcbnew.F_SilkS:
                bb = item.GetBoundingBox()
                if pcbnew.ToMM(bb.GetBottom()) > BOARD_Y1 - 0.15:
                    fp.Remove(item)
    board.Add(fp)
    return fp


def add_track(board: pcbnew.BOARD, x0: float, y0: float, x1: float, y1: float, width_mm: float, layer: int, net: pcbnew.NETINFO_ITEM) -> None:
    tr = pcbnew.PCB_TRACK(board)
    tr.SetStart(pt(x0, y0))
    tr.SetEnd(pt(x1, y1))
    tr.SetWidth(mm(width_mm))
    tr.SetLayer(layer)
    tr.SetNet(net)
    board.Add(tr)


def add_via(board: pcbnew.BOARD, x: float, y: float, dia_mm: float, drill_mm: float, net: pcbnew.NETINFO_ITEM) -> None:
    via = pcbnew.PCB_VIA(board)
    via.SetPosition(pt(x, y))
    via.SetWidth(mm(dia_mm))
    via.SetDrill(mm(drill_mm))
    via.SetViaType(pcbnew.VIATYPE_THROUGH)
    via.SetLayerPair(pcbnew.F_Cu, pcbnew.B_Cu)
    via.SetNet(net)
    board.Add(via)


def add_zone_polygon(
    board: pcbnew.BOARD,
    points: List[Tuple[float, float]],
    layers: List[int],
    net: pcbnew.NETINFO_ITEM | None,
    keepout: bool = False,
    clearance_mm: float = 0.20,
    min_thickness_mm: float = 0.15,
    thermal_gap_mm: float = 0.25,
    thermal_bridge_mm: float = 0.25,
    direct_connect: bool = False,
) -> pcbnew.ZONE:
    z = pcbnew.ZONE(board)
    if len(layers) == 1:
        z.SetLayer(layers[0])
    else:
        ls = pcbnew.LSET()
        for lyr in layers:
            ls.AddLayer(lyr)
        z.SetLayerSet(ls)

    outline = z.Outline()
    outline.NewOutline()
    for px, py in points:
        outline.Append(mm(px), mm(py))

    if keepout:
        z.SetIsRuleArea(True)
        z.SetDoNotAllowTracks(True)
        z.SetDoNotAllowVias(True)
        z.SetDoNotAllowPads(True)
        z.SetDoNotAllowCopperPour(True)
        z.SetDoNotAllowFootprints(False)
    else:
        assert net is not None
        z.SetNet(net)
        z.SetLocalClearance(mm(clearance_mm))
        z.SetMinThickness(mm(min_thickness_mm))
        z.SetThermalReliefGap(mm(thermal_gap_mm))
        z.SetThermalReliefSpokeWidth(mm(thermal_bridge_mm))
        if direct_connect:
            z.SetPadConnection(pcbnew.ZONE_CONNECTION_FULL)
        else:
            z.SetPadConnection(pcbnew.ZONE_CONNECTION_THERMAL)

    board.Add(z)
    return z


def write_kicad_pro(pro_path: Path) -> None:
    """Write KiCad 8 project file (.kicad_pro) with JLCPCB 4-layer design rules & netclasses."""
    proj = {
        "board": {
            "3dviewports": [],
            "design_settings": {
                "defaults": {
                    "board_outline_line_width": 0.15,
                    "copper_line_width": DEFAULT_TRACK_MM,
                    "copper_text_italic": False,
                    "copper_text_size_h": 1.0,
                    "copper_text_size_v": 1.0,
                    "copper_text_thickness": 0.15,
                    "copper_text_upright": False,
                    "courtyard_line_width": 0.05,
                    "dimension_precision": 4,
                    "dimension_units": 3,
                    "dimensions": {
                        "arrow_length": 1270000,
                        "extension_offset": 500000,
                        "keep_text_aligned": True,
                        "suppress_zeroes": False,
                        "text_position": 0,
                        "units_format": 1,
                    },
                    "fab_line_width": 0.1,
                    "fab_text_italic": False,
                    "fab_text_size_h": 0.8,
                    "fab_text_size_v": 0.8,
                    "fab_text_thickness": 0.12,
                    "fab_text_upright": False,
                    "other_line_width": 0.1,
                    "other_text_italic": False,
                    "other_text_size_h": 1.0,
                    "other_text_size_v": 1.0,
                    "other_text_thickness": 0.15,
                    "other_text_upright": False,
                    "pads": {
                        "drill": 0.762,
                        "height": 1.524,
                        "width": 1.524,
                    },
                    "silk_line_width": 0.12,
                    "silk_text_italic": False,
                    "silk_text_size_h": 0.8,
                    "silk_text_size_v": 0.8,
                    "silk_text_thickness": 0.12,
                    "silk_text_upright": True,
                    "zones": {"min_clearance": 0.2},
                },
                "diff_pair_dimensions": [
                    {"gap": USB_DIFF_GAP_MM, "via_gap": 0.25, "width": USB_TRACK_MM}
                ],
                "drc_exclusions": [],
                "meta": {"version": 2},
                "rule_severities": {
                    "annular_width": "error",
                    "clearance": "error",
                    "connection_width": "warning",
                    "copper_edge_clearance": "error",
                    "copper_sliver": "warning",
                    "courtyards_overlap": "error",
                    "diff_pair_gap_out_of_range": "warning",
                    "diff_pair_uncoupled_length_too_long": "warning",
                    "drill_out_of_range": "error",
                    "duplicate_footprints": "warning",
                    "extra_footprint": "ignore",
                    "footprint": "ignore",
                    "footprint_symbol_mismatch": "ignore",
                    "footprint_type_mismatch": "ignore",
                    "hole_clearance": "error",
                    "hole_near_hole": "error",
                    "holes_co_located": "error",
                    "invalid_outline": "error",
                    "isolated_copper": "warning",
                    "item_on_disabled_layer": "error",
                    "items_not_allowed": "error",
                    "length_out_of_range": "warning",
                    "lib_footprint_issues": "ignore",
                    "lib_footprint_mismatch": "ignore",
                    "malformed_courtyard": "error",
                    "microvia_drill_out_of_range": "error",
                    "missing_courtyard": "ignore",
                    "missing_footprint": "ignore",
                    "net_conflict": "warning",
                    "npth_inside_courtyard": "ignore",
                    "padstack": "warning",
                    "pth_inside_courtyard": "ignore",
                    "shorting_items": "error",
                    "silk_edge_clearance": "warning",
                    "silk_over_copper": "warning",
                    "silk_overlap": "warning",
                    "skew_out_of_range": "warning",
                    "solder_mask_bridge": "error",
                    "starved_thermal": "warning",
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
                    "min_clearance": MIN_CLEARANCE_MM,
                    "min_connection": 0.0,
                    "min_copper_edge_clearance": EDGE_CLEARANCE_MM,
                    "min_hole_clearance": 0.20,
                    "min_hole_to_hole": 0.25,
                    "min_microvia_diameter": 0.2,
                    "min_microvia_drill": 0.1,
                    "min_resolved_spokes": 2,
                    "min_silk_clearance": 0.0,
                    "min_text_height": 0.6,
                    "min_text_thickness": 0.08,
                    "min_through_hole_diameter": 0.25,
                    "min_track_width": MIN_TRACK_MM,
                    "min_via_annular_width": 0.10,
                    "min_via_diameter": DEFAULT_VIA_DIA_MM,
                    "solder_mask_clearance": 0.04,
                    "solder_mask_min_width": 0.0,
                    "solder_mask_to_copper_clearance": 0.0,
                    "use_height_for_length_calcs": True,
                },
                "track_widths": [0.0, 0.127, 0.18, 0.25, 0.40],
                "via_dimensions": [
                    {"diameter": 0.0, "drill": 0.0},
                    {"diameter": DEFAULT_VIA_DIA_MM, "drill": DEFAULT_VIA_DRILL_MM},
                    {"diameter": POWER_VIA_DIA_MM, "drill": POWER_VIA_DRILL_MM},
                ],
            },
        },
        "meta": {"filename": pro_path.name, "version": 1},
        "net_settings": {
            "classes": [
                {
                    "bus_width": 12,
                    "clearance": DEFAULT_CLEARANCE_MM,
                    "diff_pair_gap": 0.2,
                    "diff_pair_via_gap": 0.25,
                    "diff_pair_width": 0.2,
                    "line_style": 0,
                    "microvia_diameter": 0.3,
                    "microvia_drill": 0.1,
                    "name": "Default",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": DEFAULT_TRACK_MM,
                    "via_diameter": DEFAULT_VIA_DIA_MM,
                    "via_drill": DEFAULT_VIA_DRILL_MM,
                    "wire_width": 6,
                },
                {
                    "bus_width": 12,
                    "clearance": DEFAULT_CLEARANCE_MM,
                    "diff_pair_gap": 0.2,
                    "diff_pair_via_gap": 0.25,
                    "diff_pair_width": 0.2,
                    "line_style": 0,
                    "microvia_diameter": 0.3,
                    "microvia_drill": 0.1,
                    "name": "Power",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": POWER_TRACK_MM,
                    "via_diameter": POWER_VIA_DIA_MM,
                    "via_drill": POWER_VIA_DRILL_MM,
                    "wire_width": 6,
                },
                {
                    "bus_width": 12,
                    "clearance": DEFAULT_CLEARANCE_MM,
                    "diff_pair_gap": USB_DIFF_GAP_MM,
                    "diff_pair_via_gap": 0.25,
                    "diff_pair_width": USB_TRACK_MM,
                    "line_style": 0,
                    "microvia_diameter": 0.3,
                    "microvia_drill": 0.1,
                    "name": "USB_DIFF",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": USB_TRACK_MM,
                    "via_diameter": DEFAULT_VIA_DIA_MM,
                    "via_drill": DEFAULT_VIA_DRILL_MM,
                    "wire_width": 6,
                },
            ],
            "meta": {"version": 3},
            "net_colors": None,
            "netclass_assignments": {
                **{n: ["Power"] for n in sorted(POWER_NETS)},
                **{n: ["USB_DIFF"] for n in sorted(USB_DIFF_NETS)},
            },
            "netclass_patterns": [],
        },
        "pcbnew": {"last_paths": {}, "page_layout_descr_file": ""},
    }
    pro_path.write_text(json.dumps(proj, indent=2) + "\n", encoding="utf-8")


def patch_dsn_netclasses(dsn_path: Path) -> None:
    """Split exported kicad_default class into kicad_default (0.18mm), Power (0.40mm), and USB_DIFF (0.25mm)."""
    import re

    text = dsn_path.read_text(encoding="utf-8")
    all_nets = sorted(NETS.keys())
    default_nets = [n for n in all_nets if n not in POWER_NETS and n not in USB_DIFF_NETS]
    power_nets = sorted(POWER_NETS)
    usb_nets = sorted(USB_DIFF_NETS)

    def fmt_class(name: str, nets: List[str], via_name: str, width_um: int, clearance_um: int) -> str:
        nets_str = " ".join(nets)
        return (
            f"    (class {name} {nets_str}\n"
            f"      (circuit\n"
            f"        (use_via \"{via_name}\")\n"
            f"      )\n"
            f"      (rule\n"
            f"        (width {width_um})\n"
            f"        (clearance {clearance_um})\n"
            f"      )\n"
            f"    )"
        )

    replacement = "\n".join([
        fmt_class("kicad_default", default_nets, "Via[0-3]_450:250_um", int(DEFAULT_TRACK_MM * 1000), int(DEFAULT_CLEARANCE_MM * 1000)),
        fmt_class("Power", power_nets, "Via[0-3]_450:250_um", int(POWER_TRACK_MM * 1000), int(DEFAULT_CLEARANCE_MM * 1000)),
        fmt_class("USB_DIFF", usb_nets, "Via[0-3]_450:250_um", int(USB_TRACK_MM * 1000), int(DEFAULT_CLEARANCE_MM * 1000)),
    ])

    pattern = re.compile(
        r"    \(class kicad_default .*?\n    \)",
        re.DOTALL,
    )
    new_text, count = pattern.subn(replacement, text, count=1)
    if count != 1:
        raise RuntimeError(f"Expected 1 kicad_default class block in DSN, found {count}")
    dsn_path.write_text(new_text, encoding="utf-8")


def build_unrouted(pcb_path: Path, pro_path: Path, dsn_path: Path) -> None:
    write_kicad_pro(pro_path)

    board = pcbnew.BOARD()
    board.SetFileName(str(pcb_path))
    board.SetCopperLayerCount(4)

    # Configure JLCPCB 4-layer design settings on board object (used by Specctra DSN export)
    ds = board.GetDesignSettings()
    ds.SetBoardThickness(mm(1.6))
    ds.m_TrackMinWidth = mm(MIN_TRACK_MM)
    ds.m_MinClearance = mm(MIN_CLEARANCE_MM)
    ds.m_ViasMinSize = mm(DEFAULT_VIA_DIA_MM)
    ds.m_MinThroughDrill = mm(DEFAULT_VIA_DRILL_MM)
    ds.m_ViasMinAnnularWidth = mm(0.10)
    ds.m_CopperEdgeClearance = mm(EDGE_CLEARANCE_MM)
    ds.m_HoleClearance = mm(0.20)
    ds.m_HoleToHoleMin = mm(0.25)
    ds.m_SolderMaskExpansion = mm(0.04)
    ds.m_AllowSoldermaskBridgesInFPs = False

    # Configure default netclass on board object; Power & USB_DIFF load from matter_hub.kicad_pro on reload
    ns = ds.m_NetSettings
    default_nc = ns.m_DefaultNetClass
    default_nc.SetTrackWidth(mm(DEFAULT_TRACK_MM))
    default_nc.SetClearance(mm(DEFAULT_CLEARANCE_MM))
    default_nc.SetViaDiameter(mm(DEFAULT_VIA_DIA_MM))
    default_nc.SetViaDrill(mm(DEFAULT_VIA_DRILL_MM))

    # Create all nets from NETS table
    net_objs: Dict[str, pcbnew.NETINFO_ITEM] = {}
    for idx, net_name in enumerate(NETS.keys(), start=1):
        ni = pcbnew.NETINFO_ITEM(board, net_name, idx)
        board.Add(ni)
        net_objs[net_name] = ni

    # Board outline on Edge.Cuts (35.0 x 42.0 mm)
    outline = pcbnew.PCB_SHAPE(board)
    outline.SetShape(pcbnew.SHAPE_T_RECT)
    outline.SetLayer(pcbnew.Edge_Cuts)
    outline.SetStart(pt(BOARD_X0, BOARD_Y0))
    outline.SetEnd(pt(BOARD_X1, BOARD_Y1))
    outline.SetWidth(mm(0.15))
    outline.SetFilled(False)
    board.Add(outline)

    # Board title silkscreen on bottom side (away from pads)
    btxt = pcbnew.PCB_TEXT(board)
    btxt.SetText("MA MATTER HUB r1 (IRIS-W106-10B)")
    btxt.SetLayer(pcbnew.B_SilkS)
    btxt.SetPosition(pt(100.0, 108.0))
    btxt.SetTextSize(pcbnew.VECTOR2I(mm(1.0), mm(1.0)))
    btxt.SetTextThickness(mm(0.15))
    btxt.SetMirrored(True)
    board.Add(btxt)

    # --- Place custom footprints ---
    fps: Dict[str, pcbnew.FOOTPRINT] = {}

    u1 = build_iris_w106_fp(board)
    u1.SetPosition(pt(IRIS_CX, IRIS_CY))
    board.Add(u1)
    fps["U1"] = u1

    d1 = build_led_2020_fp(board)
    d1.SetPosition(pt(100.0, 105.5))  # Matches enclosure.scad light-pipe hole (0.0, -5.5)
    board.Add(d1)
    fps["D1"] = d1

    sw1 = build_sw_ts1187a_fp(board)
    sw1.SetPosition(pt(113.2, 98.0))  # Matches enclosure.scad pinhole (+13.2, +2.0)
    sw1.SetOrientationDegrees(90.0)
    board.Add(sw1)
    fps["SW1"] = sw1

    # --- Place official KiCad library footprints ---
    # Power & USB
    fps["J1"] = load_kicad_fp(
        board, "Connector_USB.pretty", "USB_C_Receptacle_HRO_TYPE-C-31-M-12",
        "J1", "TYPE-C-31-M-12", 100.0, 117.35, 0.0
    )
    fps["U3"] = load_kicad_fp(
        board, "Package_TO_SOT_SMD.pretty", "SOT-23-6",
        "U3", "USBLC6-2SC6", 100.0, 109.7, 90.0  # +90 deg: straight 1->6 DP, 3->4 DM feedthrough
    )
    fps["C15"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C15", "100nF", 96.8, 109.7, 90.0
    )
    fps["R1"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0402_1005Metric",
        "R1", "5.1k", 93.6, 114.2, 90.0
    )
    fps["R2"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0402_1005Metric",
        "R2", "5.1k", 106.4, 114.2, 90.0
    )

    # Buck converter quadrant (bottom-right, under enclosure.scad vent slots)
    fps["U2"] = load_kicad_fp(
        board, "Package_TO_SOT_SMD.pretty", "TSOT-23-6",
        "U2", "AP63203WU-7", 111.5, 108.5, 0.0
    )
    fps["C3"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0603_1608Metric",
        "C3", "10uF", 108.2, 108.5, 90.0
    )
    fps["C14"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C14", "100nF", 115.2, 108.0, 90.0
    )
    fps["L1"] = load_kicad_fp(
        board, "Inductor_SMD.pretty", "L_Changjiang_FXL0420",
        "L1", "2.2uH", 113.4, 113.5, 0.0
    )
    fps["C1"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0805_2012Metric",
        "C1", "22uF", 114.2, 118.2, 0.0
    )
    fps["C2"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0805_2012Metric",
        "C2", "22uF", 109.2, 118.2, 0.0
    )

    # Button ESD diode directly adjacent to SW1
    fps["D2"] = load_kicad_fp(
        board, "Diode_SMD.pretty", "D_SOD-323",
        "D2", "SLPESD3V3L1BA", 113.2, 103.2, 0.0
    )

    # Optional DNP 8MB QSPI PSRAM (right side, <=10 mm from U1 A2-A5/B3-B4)
    fps["U4"] = load_kicad_fp(
        board, "Package_SO.pretty", "SOIC-8_3.9x4.9mm_P1.27mm",
        "U4", "APS6404L-3SQR-SN", 112.5, 90.0, 0.0, dnp=True
    )
    fps["R4"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0402_1005Metric",
        "R4", "10k", 110.0, 85.8, 0.0
    )
    fps["C9"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C9", "100nF", 113.0, 85.8, 0.0
    )
    fps["C13"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C13", "1uF", 115.6, 85.8, 0.0
    )
    fps["R10"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0402_1005Metric",
        "R10", "4.7k", 108.8, 93.8, 90.0
    )

    # Local U1 decoupling & RGB resistors & 32.768 kHz crystal (center-bottom)
    fps["C4"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0603_1608Metric",
        "C4", "10uF", 98.5, 101.6, 0.0
    )
    fps["C7"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C7", "100nF", 101.6, 101.6, 0.0
    )
    fps["C5"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C5", "1uF", 104.2, 101.6, 0.0
    )
    fps["R5"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0402_1005Metric",
        "R5", "150R", 103.2, 104.3, 0.0
    )
    fps["R6"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0402_1005Metric",
        "R6", "150R", 103.2, 105.7, 0.0
    )
    fps["R7"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0603_1608Metric",
        "R7", "470R", 103.8, 107.4, 0.0
    )
    fps["Y1"] = load_kicad_fp(
        board, "Crystal.pretty", "Crystal_SMD_3215-2Pin_3.2x1.5mm",
        "Y1", "32.768kHz", 94.8, 104.2, 0.0
    )
    fps["C11"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0603_1608Metric",
        "C11", "18pF", 93.1, 106.7, 0.0
    )
    fps["C12"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0603_1608Metric",
        "C12", "18pF", 96.3, 106.7, 0.0
    )

    # Left wing: IRIS VIO/1V8/PDn passives, ISP boot pad + DNP R11, Tag-Connect SWD, UART TPs
    fps["TP_ISP_BOOT"] = load_kicad_fp(
        board, "TestPoint.pretty", "TestPoint_Pad_D1.0mm",
        "TP_ISP_BOOT", "ISP_BOOT", 85.5, 86.5, 0.0
    )
    fps["R11"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0402_1005Metric",
        "R11", "4.7k_DNP", 89.5, 86.5, 0.0, dnp=True
    )
    fps["C10"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C10", "100nF", 90.2, 89.2, 180.0
    )
    fps["C6"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C6", "1uF", 90.2, 91.2, 180.0
    )
    fps["R3"] = load_kicad_fp(
        board, "Resistor_SMD.pretty", "R_0402_1005Metric",
        "R3", "10k", 90.2, 93.2, 0.0
    )
    fps["C8"] = load_kicad_fp(
        board, "Capacitor_SMD.pretty", "C_0402_1005Metric",
        "C8", "100nF", 90.2, 95.2, 180.0
    )
    fps["J2"] = load_kicad_fp(
        board, "Connector.pretty", "Tag-Connect_TC2050-IDC-NL_2x05_P1.27mm_Vertical",
        "J2", "TC2050-IDC-NL", 86.0, 99.0, 90.0, dnp=True
    )
    fps["TP_TX"] = load_kicad_fp(
        board, "TestPoint.pretty", "TestPoint_Pad_D1.0mm",
        "TP_TX", "UART_TX", 85.0, 112.0, 0.0
    )
    fps["TP_RX"] = load_kicad_fp(
        board, "TestPoint.pretty", "TestPoint_Pad_D1.0mm",
        "TP_RX", "UART_RX", 87.5, 112.0, 0.0
    )
    fps["TP_GND"] = load_kicad_fp(
        board, "TestPoint.pretty", "TestPoint_Pad_D1.0mm",
        "TP_GND", "GND", 90.0, 112.0, 0.0
    )

    # --- Assign EVERY net from NETS to its exact physical pads ---
    assigned_count = 0
    for net_name, pins in NETS.items():
        ni = net_objs[net_name]
        for ref, pad_num in pins:
            if ref not in fps:
                raise KeyError(f"Unknown footprint ref '{ref}' in net '{net_name}'")
            matched = [p for p in fps[ref].Pads() if p.GetNumber() == pad_num]
            if not matched:
                avail = sorted({p.GetNumber() for p in fps[ref].Pads()})
                raise KeyError(f"Pad '{pad_num}' not found on {ref}; available={avail}")
            for p in matched:
                if p.GetNetCode() != 0 and p.GetNetname() != net_name:
                    raise RuntimeError(
                        f"Pad {ref}.{pad_num} double-assigned: {p.GetNetname()} vs {net_name}"
                    )
                p.SetNet(ni)
                assigned_count += 1

    # Verify explicit NC pins are strictly unassigned
    nc_pins = [
        ("U1", "M12"), ("U1", "N14"), ("U1", "M14"),
        ("U1", "B6"), ("U1", "A8"), ("U1", "B7"), ("U1", "F2"),
        ("J1", "A8"), ("J1", "B8"),
    ]
    for ref, pad_num in nc_pins:
        for p in fps[ref].Pads():
            if p.GetNumber() == pad_num:
                assert p.GetNetCode() == 0, f"NC pin {ref}.{pad_num} was assigned net {p.GetNetname()}"

    # --- All-layer antenna copper keep-out strictly under IRIS-W106 internal PCB antenna ---
    # Clears all 6 antenna-extension GND pads (N19/N20/M20 on left, B20/A20/A19 on right)
    # and all row-16 pads (Y=84.0) by >= 0.25 mm while keeping 0 copper under the antenna trace.
    ant_keepout_poly = [
        (95.55, BOARD_Y0),
        (104.45, BOARD_Y0),
        (104.45, 81.55),
        (106.55, 81.55),
        (106.55, 83.45),
        (93.45, 83.45),
        (93.45, 81.55),
        (95.55, 81.55),
    ]
    add_zone_polygon(
        board,
        ant_keepout_poly,
        [pcbnew.F_Cu, pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu],
        net=None,
        keepout=True,
    )

    # --- Solid In1.Cu GND plane (extends >=10 mm on left, right, and below U1; notched at antenna) ---
    gnd_net = net_objs["GND"]
    v33_net = net_objs["+3V3_SYS"]
    inset = 0.35  # > 0.30 mm edge clearance
    add_zone_polygon(
        board,
        [
            (BOARD_X0 + inset, BOARD_Y0 + inset),
            (BOARD_X1 - inset, BOARD_Y0 + inset),
            (BOARD_X1 - inset, BOARD_Y1 - inset),
            (BOARD_X0 + inset, BOARD_Y1 - inset),
        ],
        [pcbnew.In1_Cu],
        net=gnd_net,
        clearance_mm=0.18,
        min_thickness_mm=0.15,
        thermal_gap_mm=0.20,
        thermal_bridge_mm=0.25,
        direct_connect=True,
    )

    # --- In2.Cu +3V3_SYS power plane (strictly below antenna region) ---
    add_zone_polygon(
        board,
        [
            (BOARD_X0 + inset, 84.5),
            (BOARD_X1 - inset, 84.5),
            (BOARD_X1 - inset, BOARD_Y1 - inset),
            (BOARD_X0 + inset, BOARD_Y1 - inset),
        ],
        [pcbnew.In2_Cu],
        net=v33_net,
        clearance_mm=0.20,
        min_thickness_mm=0.15,
        thermal_gap_mm=0.20,
        thermal_bridge_mm=0.25,
        direct_connect=True,
    )

    # --- Pre-routed low-inductance GND straps & stitching vias for U1's 54 GND pads ---
    def u1_abs(col: str, row: int) -> Tuple[float, float]:
        lx, ly = iris_pad_local(col, row)
        return (round(IRIS_CX + lx, 3), round(IRIS_CY + ly, 3))

    # 1) Center thermal/GND columns F5..F11 & H5..H11 bridged to stitching vias down empty col G (X=100.0)
    for row in range(5, 11):
        add_track(board, *u1_abs("F", row), *u1_abs("F", row + 1), 0.30, pcbnew.F_Cu, gnd_net)
        add_track(board, *u1_abs("H", row), *u1_abs("H", row + 1), 0.30, pcbnew.F_Cu, gnd_net)
    for row in (5, 7, 9, 11):
        gx, gy = u1_abs("G", row)
        add_via(board, gx, gy, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
        add_track(board, *u1_abs("H", row), gx, gy, 0.30, pcbnew.F_Cu, gnd_net)
        add_track(board, *u1_abs("F", row), gx, gy, 0.30, pcbnew.F_Cu, gnd_net)

    # 2) Upper GND array (rows 14..16) strapped horizontally & vertically + vias in empty row 13 (Y=87.0)
    for r in (14, 15, 16):
        cols_in_row = [c for c in IRIS_COLS if ("U1", f"{c}{r}") in NETS["GND"]]
        for i in range(len(cols_in_row) - 1):
            c0, c1 = cols_in_row[i], cols_in_row[i + 1]
            if abs(IRIS_COLS.index(c0) - IRIS_COLS.index(c1)) == 1:
                add_track(board, *u1_abs(c0, r), *u1_abs(c1, r), 0.30, pcbnew.F_Cu, gnd_net)
    for c in IRIS_COLS:
        for r in (14, 15):
            if ("U1", f"{c}{r}") in NETS["GND"] and ("U1", f"{c}{r + 1}") in NETS["GND"]:
                add_track(board, *u1_abs(c, r), *u1_abs(c, r + 1), 0.30, pcbnew.F_Cu, gnd_net)
    for c in ("K", "H", "G", "F", "D"):
        vx, vy = u1_abs(c, 13)  # Row 13 (Y=87.0) is empty -> 1.0 mm clear of rows 12 & 14
        add_via(board, vx, vy, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
        add_track(board, *u1_abs(c, 14), vx, vy, 0.30, pcbnew.F_Cu, gnd_net)

    # 3) Bottom center GND column G1..G3 bridged to via at empty G4 (100.0, 96.0)
    add_track(board, *u1_abs("G", 1), *u1_abs("G", 2), 0.30, pcbnew.F_Cu, gnd_net)
    add_track(board, *u1_abs("G", 2), *u1_abs("G", 3), 0.30, pcbnew.F_Cu, gnd_net)
    vx, vy = u1_abs("G", 4)
    add_via(board, vx, vy, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
    add_track(board, *u1_abs("G", 3), vx, vy, 0.30, pcbnew.F_Cu, gnd_net)

    # 4) C3 and L3 GND pads strapped straight to vias in empty D4 / K4
    vx, vy = u1_abs("D", 4)
    add_via(board, vx, vy, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
    add_track(board, *u1_abs("C", 3), vx, vy, 0.25, pcbnew.F_Cu, gnd_net)
    vx, vy = u1_abs("K", 4)
    add_via(board, vx, vy, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
    add_track(board, *u1_abs("L", 3), vx, vy, 0.25, pcbnew.F_Cu, gnd_net)

    # 5) All 6 antenna-extension GND pads (N19/N20/M20 and A19/A20/B20) bonded to left/right GND wings
    add_track(board, *u1_abs("N", 19), *u1_abs("N", 20), 0.35, pcbnew.F_Cu, gnd_net)
    add_track(board, *u1_abs("N", 20), *u1_abs("M", 20), 0.35, pcbnew.F_Cu, gnd_net)
    add_via(board, 92.6, 80.0, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
    add_via(board, 92.6, 81.0, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
    add_track(board, *u1_abs("N", 20), 92.6, 80.0, 0.35, pcbnew.F_Cu, gnd_net)
    add_track(board, *u1_abs("N", 19), 92.6, 81.0, 0.35, pcbnew.F_Cu, gnd_net)

    add_track(board, *u1_abs("A", 19), *u1_abs("A", 20), 0.35, pcbnew.F_Cu, gnd_net)
    add_track(board, *u1_abs("A", 20), *u1_abs("B", 20), 0.35, pcbnew.F_Cu, gnd_net)
    add_via(board, 107.4, 80.0, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
    add_via(board, 107.4, 81.0, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)
    add_track(board, *u1_abs("A", 20), 107.4, 80.0, 0.35, pcbnew.F_Cu, gnd_net)
    add_track(board, *u1_abs("A", 19), 107.4, 81.0, 0.35, pcbnew.F_Cu, gnd_net)

    # 6) U1 +Vin (H1-H2-H3) strapped directly to a power via at empty H4 into In2.Cu +3V3_SYS plane
    add_track(board, *u1_abs("H", 1), *u1_abs("H", 2), 0.40, pcbnew.F_Cu, v33_net)
    add_track(board, *u1_abs("H", 2), *u1_abs("H", 3), 0.40, pcbnew.F_Cu, v33_net)
    vx, vy = u1_abs("H", 4)
    add_via(board, vx, vy, POWER_VIA_DIA_MM, POWER_VIA_DRILL_MM, v33_net)
    add_track(board, *u1_abs("H", 3), vx, vy, 0.40, pcbnew.F_Cu, v33_net)

    # 6b) U1.E3 (VBUS_5V) escaped straight up into empty E4 via so 0.40 mm power trace clears row 1-2 pads
    vbus_net = net_objs["VBUS_5V"]
    vx, vy = u1_abs("E", 4)
    add_via(board, vx, vy, POWER_VIA_DIA_MM, POWER_VIA_DRILL_MM, vbus_net)
    add_track(board, *u1_abs("E", 3), vx, vy, 0.40, pcbnew.F_Cu, vbus_net)

    # 6c) USB-C J1 symmetric DP1/DP2 (A6<->B6) & DN1/DN2 (A7<->B7) bridges under connector body
    # J1 at (100.0, 117.35): B7=(99.25,113.305), A6=(99.75,113.305), A7=(100.25,113.305), B6=(100.75,113.305)
    usb_dm_con = net_objs["USB_DM_CON"]
    usb_dp_con = net_objs["USB_DP_CON"]
    add_via(board, 99.25, 114.80, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, usb_dm_con)
    add_via(board, 100.25, 114.80, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, usb_dm_con)
    add_track(board, 99.25, 113.305, 99.25, 114.80, 0.18, pcbnew.F_Cu, usb_dm_con)
    add_track(board, 100.25, 113.305, 100.25, 114.80, 0.18, pcbnew.F_Cu, usb_dm_con)
    add_track(board, 99.25, 114.80, 100.25, 114.80, USB_TRACK_MM, pcbnew.B_Cu, usb_dm_con)

    add_via(board, 99.75, 115.65, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, usb_dp_con)
    add_via(board, 100.75, 115.65, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, usb_dp_con)
    add_track(board, 99.75, 113.305, 99.75, 115.65, 0.18, pcbnew.F_Cu, usb_dp_con)
    add_track(board, 100.75, 113.305, 100.75, 115.65, 0.18, pcbnew.F_Cu, usb_dp_con)
    add_track(board, 99.75, 115.65, 100.75, 115.65, USB_TRACK_MM, pcbnew.B_Cu, usb_dp_con)

    # 7) Perimeter & lateral GND-wing stitching vias (for RF counterpoise & EMI shielding)
    stitch_pts = [
        # Left 10.2 mm GND wing (top & left perimeter)
        (84.0, 80.5), (86.5, 80.5), (89.0, 80.5), (91.2, 80.5),
        (84.0, 83.0), (86.5, 83.0), (89.0, 83.0), (91.2, 83.0),
        (83.8, 89.5), (83.8, 107.5), (83.8, 115.5), (83.8, 119.5),
        (87.5, 119.5), (91.5, 119.5),
        # Right 10.2 mm GND wing (top & right perimeter)
        (108.8, 80.5), (111.0, 80.5), (113.5, 80.5), (116.0, 80.5),
        (108.8, 83.0), (111.0, 83.0), (113.5, 83.0), (116.0, 83.0),
        (116.2, 105.0), (116.2, 110.5), (116.2, 119.5),
    ]
    for sx, sy in stitch_pts:
        add_via(board, sx, sy, DEFAULT_VIA_DIA_MM, DEFAULT_VIA_DRILL_MM, gnd_net)

    # Save unrouted board, reload so KiCad binds .kicad_pro netclasses, then export Specctra DSN
    pcbnew.SaveBoard(str(pcb_path), board)
    board = pcbnew.LoadBoard(str(pcb_path))
    ok = pcbnew.ExportSpecctraDSN(board, str(dsn_path))
    if not ok:
        raise RuntimeError(f"ExportSpecctraDSN failed for {dsn_path}")
    patch_dsn_netclasses(dsn_path)

    print(
        f"[unrouted] Saved {pcb_path} ({len(board.GetFootprints())} footprints, "
        f"{len(NETS)} nets, {assigned_count} pad-net assignments, "
        f"DSN -> {dsn_path})"
    )


def finalize_routed(pcb_path: Path, ses_path: Path) -> None:
    board = pcbnew.LoadBoard(str(pcb_path))
    if board is None:
        raise RuntimeError(f"Failed to load {pcb_path}")

    ok = pcbnew.ImportSpecctraSES(board, str(ses_path))
    if not ok:
        raise RuntimeError(f"ImportSpecctraSES failed for {ses_path}")

    # Add B.Cu GND pour post-routing so Freerouting uses B.Cu freely and stitching vias bond L2+L4
    has_bcu_gnd = any(
        (not z.GetIsRuleArea()) and z.GetLayer() == pcbnew.B_Cu
        for z in board.Zones()
    )
    if not has_bcu_gnd:
        gnd_net = board.FindNet("GND")
        inset = 0.35
        add_zone_polygon(
            board,
            [
                (BOARD_X0 + inset, BOARD_Y0 + inset),
                (BOARD_X1 - inset, BOARD_Y0 + inset),
                (BOARD_X1 - inset, BOARD_Y1 - inset),
                (BOARD_X0 + inset, BOARD_Y1 - inset),
            ],
            [pcbnew.B_Cu],
            net=gnd_net,
            clearance_mm=0.20,
            min_thickness_mm=0.15,
            thermal_gap_mm=0.20,
            thermal_bridge_mm=0.25,
            direct_connect=True,
        )

    # Fill all copper zones (In1.Cu GND, In2.Cu +3V3_SYS, B.Cu GND)
    filler = pcbnew.ZONE_FILLER(board)
    filler.Fill(board.Zones())

    # Update connectivity & save
    board.BuildConnectivity()
    pcbnew.SaveBoard(str(pcb_path), board)

    tracks = [t for t in board.GetTracks() if isinstance(t, pcbnew.PCB_TRACK) and not isinstance(t, pcbnew.PCB_VIA)]
    vias = [t for t in board.GetTracks() if isinstance(t, pcbnew.PCB_VIA)]
    conn = board.GetConnectivity()
    unconnected = conn.GetUnconnectedCount(False)
    print(
        f"[finalize] Saved {pcb_path}: {len(tracks)} track segments, "
        f"{len(vias)} vias, {unconnected} unconnected ratsnest items"
    )


def main() -> int:
    parser = argparse.ArgumentParser(description="Build MA Wi-Fi Matter Hub KiCad 8 PCB")
    parser.add_argument("--stage", choices=["unrouted", "finalize"], required=True)
    parser.add_argument("--out-dir", default=str(Path(__file__).resolve().parent))
    parser.add_argument("--dsn", default="/tmp/matter_hub.dsn")
    parser.add_argument("--ses", default="/tmp/matter_hub.ses")
    args = parser.parse_args()

    out_dir = Path(args.out_dir)
    pcb_path = out_dir / "matter_hub.kicad_pcb"
    pro_path = out_dir / "matter_hub.kicad_pro"

    if args.stage == "unrouted":
        build_unrouted(pcb_path, pro_path, Path(args.dsn))
    elif args.stage == "finalize":
        finalize_routed(pcb_path, Path(args.ses))
    return 0


if __name__ == "__main__":
    sys.exit(main())
