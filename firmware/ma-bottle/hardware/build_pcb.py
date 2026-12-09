#!/usr/bin/env python3
"""
Reproducible KiCad 8 4-Layer PCB Generator for Board 4:
MA Smart Water Bottle Lid (ST VL53L8CX + u-blox ANNA-B402-00B, 42.0 mm dia).

Run via:
    kicad-python firmware/ma-bottle/hardware/build_pcb.py

Pipeline:
    1. Parse & cross-check firmware/ma-bottle/hardware/netlist.txt
    2. Build 42.0 mm circular 4-layer PCB (F.Cu, In1.Cu GND, In2.Cu +3V0_RAIL, B.Cu)
       with verified official KiCad 8 footprints + exact datasheet custom footprints
       (u-blox ANNA-B402-00B LGA-56, ST VL53L8CXV0GC/1 LGA-16+EP, Everlight 19-337
       RGB 1616, pogo/wire pads).
    3. Place all 69 electrical footprints (68 populated + R5 DNP) + 4x M2 NPTH holes
       with automated courtyard, edge, and keep-out validation.
    4. Pre-route critical locked RF traces (ANNA-B402 Pin 6<->5 ANT bridge and
       Pin 2<->3 Appendix B.2 counterpoise) + GND stitching vias.
    5. Export Specctra DSN -> autoroute with Freerouting CLI -> import SES.
    6. Add In1.Cu GND zone & In2.Cu +3V0_RAIL zone (respecting North BLE antenna
       all-layer keep-out), fill zones, save ma_bottle.kicad_pcb + ma_bottle.kicad_pro.
    7. Run mandatory KiCad DRC + export JLCPCB Gerbers/drills zip, synced
       cpl_jlcpcb.csv, and top/bottom SVGs into firmware/ma-bottle/hardware/fab/.
"""

import argparse
import csv
import json
import math
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

import pcbnew

# ---------------------------------------------------------------------------
# Paths & Constants
# ---------------------------------------------------------------------------
HW_DIR = Path(__file__).resolve().parent
NETLIST_PATH = HW_DIR / "netlist.txt"
BOM_PATH = HW_DIR / "bom_jlcpcb.csv"
OUT_DIR = HW_DIR
FAB_DIR = OUT_DIR / "fab"
CPL_PATH = OUT_DIR / "cpl_jlcpcb.csv"
PCB_PATH = OUT_DIR / "ma_bottle.kicad_pcb"
PRO_PATH = OUT_DIR / "ma_bottle.kicad_pro"

FP_ROOT = Path("/usr/share/kicad/footprints")

CX, CY = 100.0, 100.0
BOARD_RADIUS = 21.0  # 42.0 mm diameter circular PCB
BOARD_THICKNESS = 1.0  # mm (per netlist.txt & lid_shell.scad)

# 4x M2 mounting holes at R = 17.5 mm, 45/135/225/315 deg (matches lid_shell.scad)
MOUNT_HOLES = [
    ("H1", CX + 17.5 * math.cos(math.radians(-45)), CY + 17.5 * math.sin(math.radians(-45))),
    ("H2", CX + 17.5 * math.cos(math.radians(-135)), CY + 17.5 * math.sin(math.radians(-135))),
    ("H3", CX + 17.5 * math.cos(math.radians(135)), CY + 17.5 * math.sin(math.radians(135))),
    ("H4", CX + 17.5 * math.cos(math.radians(45)), CY + 17.5 * math.sin(math.radians(45))),
]

# Design rules (JLCPCB 4-layer 1.0 mm standard: 0.09/0.09 mm capable, 0.20/0.40 mm via)
TRACK_MIN_MM = 0.10
TRACK_DEF_MM = 0.10
TRACK_PWR_MM = 0.22
CLEARANCE_MM = 0.101
VIA_DIA_MM = 0.40
VIA_DRILL_MM = 0.20
EDGE_CLEAR_MM = 0.30
HOLE_CLEAR_MM = 0.20

# Power nets that get wider default tracks
POWER_NETS = {
    "GND",
    "+3V0_RAIL",
    "VBAT_CELL",
    "VBUS_EXT",
    "VBUS_5V",
    "BUCK_LX1",
    "BUCK_LX2",
    "TOF_AVDD_3V3",
    "TOF_1V8",
}

# Pin-name aliases between netlist.txt and KiCad official footprint pad names
PAD_ALIASES = {
    # Diodes (KiCad Diode_SMD: 1 = Cathode K, 2 = Anode A)
    ("D1", "K"): "1",
    ("D1", "A"): "2",
    ("D2", "K"): "1",
    ("D2", "A"): "2",
    ("D3", "K"): "1",
    ("D3", "A"): "2",
    # MOSFETs (SOT-323 BSS138W & SOT-23 SI2301CDS: 1=G, 2=S, 3=D)
    ("Q1", "G"): "1",
    ("Q1", "S"): "2",
    ("Q1", "D"): "3",
    ("Q2", "G"): "1",
    ("Q2", "S"): "2",
    ("Q2", "D"): "3",
    ("Q3", "G"): "1",
    ("Q3", "S"): "2",
    ("Q3", "D"): "3",
    # TPS63900DSKR WSON-10-1EP: EP thermal pad is pad "11"
    ("U4", "EP"): "11",
    # LiPo wire pads
    ("BT1", "POS"): "1",
    ("BT1", "NEG"): "2",
}


def mm(val: float) -> int:
    return pcbnew.FromMM(val)


def pt(x: float, y: float) -> pcbnew.VECTOR2I:
    return pcbnew.VECTOR2I(mm(x), mm(y))


# ---------------------------------------------------------------------------
# Netlist Parser (verifies 100% coverage of netlist.txt)
# ---------------------------------------------------------------------------
def parse_netlist(path: Path) -> dict[str, list[tuple[str, str]]]:
    """Parse netlist.txt into {net_name: [(ref, pad_name), ...]}."""
    nets: dict[str, list[tuple[str, str]]] = {}
    token_re = re.compile(r"([A-Z]+[0-9]+)\.([A-Za-z0-9_]+)")
    for raw in path.read_text().splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or ":" not in line:
            continue
        net_name, rhs = line.split(":", 1)
        net_name = net_name.strip()
        # Strip parenthetical notes cleanly (handles nested/spaced comments)
        cleaned = re.sub(r"\([^)]*\)", "", rhs)
        pins = []
        for m in token_re.finditer(cleaned):
            ref, pad = m.group(1), m.group(2)
            pad = PAD_ALIASES.get((ref, pad), pad)
            pins.append((ref, pad))
        if not pins:
            raise ValueError(f"Net {net_name} parsed zero pins from: {line}")
        nets[net_name] = pins
    return nets


# ---------------------------------------------------------------------------
# Footprint Builders (Custom Datasheet Footprints + Official KiCad Loader)
# ---------------------------------------------------------------------------
def _add_smd_pad(
    fp: pcbnew.FOOTPRINT,
    name: str,
    x: float,
    y: float,
    sx: float,
    sy: float,
    shape=pcbnew.PAD_SHAPE_ROUNDRECT,
    rrect_ratio: float = 0.25,
    paste: bool = True,
    mask: bool = True,
) -> pcbnew.PAD:
    pad = pcbnew.PAD(fp)
    pad.SetName(name)
    pad.SetAttribute(pcbnew.PAD_ATTRIB_SMD)
    pad.SetShape(shape)
    if shape == pcbnew.PAD_SHAPE_ROUNDRECT:
        pad.SetRoundRectRadiusRatio(rrect_ratio)
    pad.SetPosition(pt(x, y))
    pad.SetSize(pt(sx, sy))
    lset = pcbnew.LSET(pcbnew.F_Cu)
    if paste:
        lset.AddLayer(pcbnew.F_Paste)
    if mask:
        lset.AddLayer(pcbnew.F_Mask)
    pad.SetLayerSet(lset)
    fp.Add(pad)
    return pad


def _add_pth_pad(
    fp: pcbnew.FOOTPRINT,
    name: str,
    x: float,
    y: float,
    sx: float,
    sy: float,
    drill: float,
    shape=pcbnew.PAD_SHAPE_CIRCLE,
) -> pcbnew.PAD:
    pad = pcbnew.PAD(fp)
    pad.SetName(name)
    pad.SetAttribute(pcbnew.PAD_ATTRIB_PTH)
    pad.SetShape(shape)
    pad.SetPosition(pt(x, y))
    pad.SetSize(pt(sx, sy))
    pad.SetDrillSize(pt(drill, drill))
    pad.SetLayerSet(pcbnew.LSET.AllCuMask())
    lset = pad.GetLayerSet()
    lset.AddLayer(pcbnew.F_Mask)
    lset.AddLayer(pcbnew.B_Mask)
    pad.SetLayerSet(lset)
    fp.Add(pad)
    return pad


def _add_fp_rect(fp: pcbnew.FOOTPRINT, x1: float, y1: float, x2: float, y2: float, layer: int, width: float = 0.12):
    corners = [(x1, y1), (x2, y1), (x2, y2), (x1, y2)]
    for i in range(4):
        a, b = corners[i], corners[(i + 1) % 4]
        seg = pcbnew.PCB_SHAPE(fp)
        seg.SetShape(pcbnew.SHAPE_T_SEGMENT)
        seg.SetStart(pt(a[0], a[1]))
        seg.SetEnd(pt(b[0], b[1]))
        seg.SetLayer(layer)
        seg.SetWidth(mm(width))
        fp.Add(seg)


def _add_fp_line(fp: pcbnew.FOOTPRINT, x1: float, y1: float, x2: float, y2: float, layer: int, width: float = 0.12):
    seg = pcbnew.PCB_SHAPE(fp)
    seg.SetShape(pcbnew.SHAPE_T_SEGMENT)
    seg.SetStart(pt(x1, y1))
    seg.SetEnd(pt(x2, y2))
    seg.SetLayer(layer)
    seg.SetWidth(mm(width))
    fp.Add(seg)


def _add_fp_circle(fp: pcbnew.FOOTPRINT, cx: float, cy: float, r: float, layer: int, width: float = 0.12, filled: bool = False):
    c = pcbnew.PCB_SHAPE(fp)
    c.SetShape(pcbnew.SHAPE_T_CIRCLE)
    c.SetCenter(pt(cx, cy))
    c.SetEnd(pt(cx + r, cy))
    c.SetLayer(layer)
    c.SetWidth(mm(width))
    c.SetFilled(filled)
    fp.Add(c)


def _configure_fp_text(fp: pcbnew.FOOTPRINT, ref: str, val: str, ref_y: float = -1.2, show_silk: bool = False):
    fp.SetReference(ref)
    fp.SetValue(val)
    ref_obj = fp.Reference()
    ref_obj.SetTextSize(pt(0.6, 0.6))
    ref_obj.SetTextThickness(mm(0.12))
    ref_obj.SetPosition(pt(0.0, ref_y))
    ref_obj.SetLayer(pcbnew.F_SilkS if show_silk else pcbnew.F_Fab)
    ref_obj.SetVisible(show_silk)
    val_obj = fp.Value()
    val_obj.SetTextSize(pt(0.5, 0.5))
    val_obj.SetTextThickness(mm(0.10))
    val_obj.SetLayer(pcbnew.F_Fab)
    val_obj.SetVisible(False)


def make_fp_anna_b402(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """
    u-blox ANNA-B402-00B (UBX-20032372) — 56-pad LGA, 6.5 x 6.5 mm.
    - Outer ring (36 pads, 9 per side, 0.55 mm pitch, centers at +/-2.85 mm):
      North (y=-2.85, x=-2.20..+2.20): 1..9 (1=ANT_PCB, 2/3=ANT_GND1/2, 5=ANT_INT, 6=ANT, 9=VCC)
      East  (x=+2.85, y=-2.20..+2.20): 10..18
      South (y=+2.85, x=+2.20..-2.20): 19..27
      West  (x=-2.85, y=+2.20..-2.20): 28..36 (34=USBDP, 35=USBDM at top-left)
    - Inner ring (16 pads, 4 per side, 0.80 mm pitch, centers at +/-1.95 mm):
      North inner (y=-1.95): 37..40
      East  inner (x=+1.95): 41..44 (41=SWDCLK, 42=SWDIO, 43/44=GND)
      South inner (y=+1.95): 45..48 (45/46=GND, 48=TOF_INT_3V0)
      West  inner (x=-1.95): 49..52 (50=ACCEL_INT1, 52=LED_R_n)
    - Center 2x2 exposed GND pads (53..56) at (+/-0.65, +/-0.65), 0.85 x 0.85 mm.
    """
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("MA_Bottle", "u-blox_ANNA-B402_LGA-56_6.5x6.5mm"))
    fp.SetAttributes(pcbnew.FP_SMD)

    # Outer ring: 36 pads (pad 0.24 x 0.48 mm oriented radially -> 0.31 mm gap for 0.10/0.101 mm escape)
    p = 0.55
    coords = []
    # 1..9 North (left to right)
    for i in range(9):
        coords.append((str(1 + i), -2.20 + i * p, -2.85, 0.24, 0.48))
    # 10..18 East (top to bottom)
    for i in range(9):
        coords.append((str(10 + i), 2.85, -2.20 + i * p, 0.48, 0.24))
    # 19..27 South (right to left)
    for i in range(9):
        coords.append((str(19 + i), 2.20 - i * p, 2.85, 0.24, 0.48))
    # 28..36 West (bottom to top)
    for i in range(9):
        coords.append((str(28 + i), -2.85, 2.20 - i * p, 0.48, 0.24))

    # Inner ring: 16 pads (0.32 x 0.32 mm, 0.80 mm pitch -> 0.84 mm via channel to center EGP)
    inner_pos = [-1.20, -0.40, 0.40, 1.20]
    for i, v in enumerate(inner_pos):
        coords.append((str(37 + i), v, -1.95, 0.32, 0.32))
    for i, v in enumerate(inner_pos):
        coords.append((str(41 + i), 1.95, v, 0.32, 0.32))
    for i, v in enumerate(reversed(inner_pos)):
        coords.append((str(45 + i), v, 1.95, 0.32, 0.32))
    for i, v in enumerate(reversed(inner_pos)):
        coords.append((str(49 + i), -1.95, v, 0.32, 0.32))

    # Center 2x2 GND pads: 53..56 (0.75 x 0.75 mm at +/-0.58 -> outer edge 0.955 mm)
    for name, cx, cy in [("53", -0.58, -0.58), ("54", 0.58, -0.58), ("55", 0.58, 0.58), ("56", -0.58, 0.58)]:
        coords.append((name, cx, cy, 0.75, 0.75))

    for name, x, y, sx, sy in coords:
        _add_smd_pad(fp, name, x, y, sx, sy, pcbnew.PAD_SHAPE_ROUNDRECT, 0.20)

    # Body on F.Fab (6.5 x 6.5 mm), courtyard (6.8 x 6.8 mm, stays strictly south of y=84.80 keepout!)
    _add_fp_rect(fp, -3.25, -3.25, 3.25, 3.25, pcbnew.F_Fab, 0.10)
    _add_fp_rect(fp, -3.40, -3.40, 3.40, 3.40, pcbnew.F_CrtYd, 0.05)
    # Silkscreen corner ticks + Pin 1 dot (well outside pads)
    for sx, sy in [(-3.35, -3.35), (3.35, -3.35), (3.35, 3.35), (-3.35, 3.35)]:
        dx = 0.6 if sx < 0 else -0.6
        dy = 0.6 if sy < 0 else -0.6
        _add_fp_line(fp, sx, sy, sx + dx, sy, pcbnew.F_SilkS, 0.12)
        _add_fp_line(fp, sx, sy, sx, sy + dy, pcbnew.F_SilkS, 0.12)
    _add_fp_circle(fp, -3.65, -3.10, 0.18, pcbnew.F_SilkS, 0.12, filled=True)
    return fp


def make_fp_vl53l8cx(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """
    ST VL53L8CXV0GC/1 (DS14161 Rev 7) — 16-pad Optical LGA + center thermal pad B4.
    Body: 6.40 x 3.00 mm (built on F.Cu then flipped to B.Cu at placement).
    - Row A (A1..A7): 7 pads at 0.75 mm pitch along y = +1.15 mm (A1 at +2.25 .. A7 at -2.25)
    - Row C (C1..C7): 7 pads at 0.75 mm pitch along y = -1.15 mm (C1 at +2.25 .. C7 at -2.25)
    - Side pads: B1 at (+2.80, 0.00), B7 at (-2.80, 0.00)
    - Center thermal pad: B4 at (0.00, 0.00), 3.40 x 1.10 mm
    """
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("MA_Bottle", "ST_LGA-16_6.4x3.0mm"))
    fp.SetAttributes(pcbnew.FP_SMD)

    xs = [2.25 - i * 0.75 for i in range(7)]  # col 1..7 -> +2.25 .. -2.25
    for idx, x in enumerate(xs, start=1):
        _add_smd_pad(fp, f"A{idx}", x, 1.15, 0.45, 0.55, pcbnew.PAD_SHAPE_ROUNDRECT, 0.20)
        _add_smd_pad(fp, f"C{idx}", x, -1.15, 0.45, 0.55, pcbnew.PAD_SHAPE_ROUNDRECT, 0.20)

    _add_smd_pad(fp, "B1", 2.80, 0.00, 0.55, 0.45, pcbnew.PAD_SHAPE_ROUNDRECT, 0.20)
    _add_smd_pad(fp, "B7", -2.80, 0.00, 0.55, 0.45, pcbnew.PAD_SHAPE_ROUNDRECT, 0.20)
    _add_smd_pad(fp, "B4", 0.00, 0.00, 3.40, 1.10, pcbnew.PAD_SHAPE_RECT, 0.0)

    # Body 6.40 x 3.00 mm on Fab, courtyard 6.80 x 3.40 mm
    _add_fp_rect(fp, -3.20, -1.50, 3.20, 1.50, pcbnew.F_Fab, 0.10)
    _add_fp_rect(fp, -3.40, -1.70, 3.40, 1.70, pcbnew.F_CrtYd, 0.05)
    # Optical aperture markers on Fab (Tx/Rx at x = +/-1.65 mm)
    _add_fp_circle(fp, -1.65, 0.0, 0.60, pcbnew.F_Fab, 0.08)
    _add_fp_circle(fp, 1.65, 0.0, 0.70, pcbnew.F_Fab, 0.08)
    # Silkscreen corner marks + A1 dot
    for sx, sy in [(-3.35, -1.65), (3.35, -1.65), (3.35, 1.65), (-3.35, 1.65)]:
        dx = 0.5 if sx < 0 else -0.5
        dy = 0.4 if sy < 0 else -0.4
        _add_fp_line(fp, sx, sy, sx + dx, sy, pcbnew.F_SilkS, 0.12)
        _add_fp_line(fp, sx, sy, sx, sy + dy, pcbnew.F_SilkS, 0.12)
    _add_fp_circle(fp, 3.55, 1.35, 0.15, pcbnew.F_SilkS, 0.12, filled=True)
    return fp


def make_fp_led_1616_6p(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """
    Everlight 19-337/R6GHBHC-A01/2T — 1.6 x 1.6 mm 6-pin RGB SMD LED.
    Left col (x=-0.725): 1 (R_A), 3 (G_A), 5 (B_A) — wired common anode (+3V0_RAIL)
    Right col (x=+0.725): 2 (R_K), 4 (G_K), 6 (B_K) — cathodes to R16/R17/R18
    Pitch: 0.55 mm Y, pad 0.70 x 0.34 mm (0.21 mm vertical gap).
    """
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("MA_Bottle", "LED_RGB_1616_6P"))
    fp.SetAttributes(pcbnew.FP_SMD)

    rows = [(-0.55, "1", "2"), (0.00, "3", "4"), (0.55, "5", "6")]
    for y, p_left, p_right in rows:
        _add_smd_pad(fp, p_left, -0.725, y, 0.70, 0.34, pcbnew.PAD_SHAPE_ROUNDRECT, 0.20)
        _add_smd_pad(fp, p_right, 0.725, y, 0.70, 0.34, pcbnew.PAD_SHAPE_ROUNDRECT, 0.20)

    _add_fp_rect(fp, -0.80, -0.80, 0.80, 0.80, pcbnew.F_Fab, 0.08)
    _add_fp_rect(fp, -1.25, -0.95, 1.25, 0.95, pcbnew.F_CrtYd, 0.05)
    _add_fp_line(fp, -1.15, -0.92, 1.15, -0.92, pcbnew.F_SilkS, 0.12)
    _add_fp_line(fp, -1.15, 0.92, 1.15, 0.92, pcbnew.F_SilkS, 0.12)
    _add_fp_circle(fp, -1.35, -0.55, 0.12, pcbnew.F_SilkS, 0.10, filled=True)
    return fp


def make_fp_pogo_2pin_254(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """J1: 2-Pin Magnetic Pogo Charge Contacts (2.54 mm vertical pitch, 2.0 mm dia SMD pads)."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("MA_Bottle", "Pogo_2Pin_2.54mm"))
    fp.SetAttributes(pcbnew.FP_SMD | pcbnew.FP_EXCLUDE_FROM_POS_FILES)
    _add_smd_pad(fp, "1", 0.0, -1.27, 2.00, 2.00, pcbnew.PAD_SHAPE_CIRCLE, paste=False)
    _add_smd_pad(fp, "2", 0.0, 1.27, 2.00, 2.00, pcbnew.PAD_SHAPE_CIRCLE, paste=False)
    _add_fp_rect(fp, -1.25, -2.52, 1.25, 2.52, pcbnew.F_CrtYd, 0.05)
    _add_fp_rect(fp, -1.15, -2.42, 1.15, 2.42, pcbnew.F_Fab, 0.10)
    return fp


def make_fp_swd_5x127(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """J2: 5-Pad SWD Debug/Flash Edge Connector (1.27 mm vertical pitch, $0 BOM SMD pads)."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("MA_Bottle", "Pogo_5x1.27mm"))
    fp.SetAttributes(pcbnew.FP_SMD | pcbnew.FP_EXCLUDE_FROM_BOM | pcbnew.FP_EXCLUDE_FROM_POS_FILES)
    for i in range(5):
        y = (i - 2) * 1.27
        _add_smd_pad(fp, str(i + 1), 0.0, y, 0.85, 0.85, pcbnew.PAD_SHAPE_CIRCLE, paste=False)
    _add_fp_rect(fp, -0.65, -3.20, 0.65, 3.20, pcbnew.F_CrtYd, 0.05)
    _add_fp_rect(fp, -0.55, -3.10, 0.55, 3.10, pcbnew.F_Fab, 0.10)
    return fp


def make_fp_wirepads_smd(board: pcbnew.BOARD, name: str, pitch: float) -> pcbnew.FOOTPRINT:
    """2-Pin SMD wire solder pads (BT1 2.0 mm pitch, J3 2.54 mm pitch)."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("MA_Bottle", name))
    fp.SetAttributes(pcbnew.FP_SMD | pcbnew.FP_EXCLUDE_FROM_POS_FILES)
    _add_smd_pad(fp, "1", -pitch / 2.0, 0.0, 1.40, 1.90, pcbnew.PAD_SHAPE_ROUNDRECT, 0.15)
    _add_smd_pad(fp, "2", pitch / 2.0, 0.0, 1.40, 1.90, pcbnew.PAD_SHAPE_ROUNDRECT, 0.15)
    hx = pitch / 2.0 + 0.90
    _add_fp_rect(fp, -hx, -1.15, hx, 1.15, pcbnew.F_CrtYd, 0.05)
    _add_fp_rect(fp, -hx + 0.1, -1.05, hx - 0.1, 1.05, pcbnew.F_Fab, 0.10)
    return fp


def make_fp_wirepads_th(board: pcbnew.BOARD, name: str, pitch: float = 2.0) -> pcbnew.FOOTPRINT:
    """TH1: 2-Pin Through-Hole wire solder pads for waterproof NTC probe (0.9 mm drill, 1.55 mm pad)."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("MA_Bottle", name))
    fp.SetAttributes(pcbnew.FP_THROUGH_HOLE | pcbnew.FP_EXCLUDE_FROM_POS_FILES)
    _add_pth_pad(fp, "1", -pitch / 2.0, 0.0, 1.55, 1.55, 0.90, pcbnew.PAD_SHAPE_ROUNDRECT)
    _add_pth_pad(fp, "2", pitch / 2.0, 0.0, 1.55, 1.55, 0.90, pcbnew.PAD_SHAPE_CIRCLE)
    hx = pitch / 2.0 + 0.95
    _add_fp_rect(fp, -hx, -0.95, hx, 0.95, pcbnew.F_CrtYd, 0.05)
    _add_fp_rect(fp, -hx + 0.1, -0.85, hx - 0.1, 0.85, pcbnew.F_Fab, 0.10)
    return fp


def load_official_fp(lib: str, mod: str) -> pcbnew.FOOTPRINT:
    fp = pcbnew.FootprintLoad(str(FP_ROOT / lib), mod)
    if fp is None:
        raise RuntimeError(f"Failed to load official footprint {lib}:{mod}")
    # Strip default silkscreen reference text clutter (keep tidy Fab text, avoids silk-over-pad DRC)
    fp.Reference().SetVisible(False)
    fp.Reference().SetLayer(pcbnew.F_Fab)
    fp.Value().SetVisible(False)
    fp.Value().SetLayer(pcbnew.F_Fab)
    # Remove any extra user/fab text items that can trigger silk warnings
    for g in list(fp.GraphicalItems()):
        if isinstance(g, pcbnew.PCB_TEXT):
            g.SetVisible(False)
    return fp


def build_footprint(board: pcbnew.BOARD, kind: str) -> pcbnew.FOOTPRINT:
    if kind == "ANNA_B402":
        return make_fp_anna_b402(board)
    if kind == "VL53L8CX":
        return make_fp_vl53l8cx(board)
    if kind == "LED_1616":
        return make_fp_led_1616_6p(board)
    if kind == "POGO_2P":
        return make_fp_pogo_2pin_254(board)
    if kind == "SWD_5P":
        return make_fp_swd_5x127(board)
    if kind == "WIRE_2P_2MM":
        return make_fp_wirepads_smd(board, "WirePads_2Pin_2mm", 2.0)
    if kind == "WIRE_2P_254":
        return make_fp_wirepads_smd(board, "WirePads_2Pin_2.54mm", 2.54)
    if kind == "TH_2P_2MM":
        return make_fp_wirepads_th(board, "TH_2Pin_WirePads", 2.0)
    if kind == "BQ25101":
        fp = load_official_fp("Package_BGA.pretty", "Texas_DSBGA-6_0.95x1.488mm_Layout2x3_P0.4mm")
        # TI SLUSBV8C YFP0006: 0.23 mm NSMD land + 0.03 mm mask clearance -> 0.11 mm solder mask dam
        fp.SetLocalSolderMaskMargin(mm(0.03))
        for p in fp.Pads():
            if p.GetName():
                p.SetSize(pt(0.23, 0.23))
                p.SetLocalSolderMaskMargin(mm(0.03))
        return fp

    official_map = {
        "LIS2DH12": ("Package_LGA.pretty", "LGA-12_2x2mm_P0.5mm"),
        "TPS63900": ("Package_SON.pretty", "WSON-10-1EP_2.5x2.5mm_P0.5mm_EP1.2x2mm"),
        "SOT23_5": ("Package_TO_SOT_SMD.pretty", "SOT-23-5"),
        "VSSOP8": ("Package_SO.pretty", "VSSOP-8_2.3x2mm_P0.5mm"),
        "L_2016": ("Inductor_SMD.pretty", "L_Murata_DFE201610P"),
        "SOD523": ("Diode_SMD.pretty", "D_SOD-523"),
        "SOD123F": ("Diode_SMD.pretty", "D_SOD-123F"),
        "SOD323": ("Diode_SMD.pretty", "D_SOD-323"),
        "SOT323": ("Package_TO_SOT_SMD.pretty", "SOT-323_SC-70"),
        "SOT23": ("Package_TO_SOT_SMD.pretty", "SOT-23"),
        "C_1206": ("Capacitor_SMD.pretty", "C_1206_3216Metric"),
        "C_0603": ("Capacitor_SMD.pretty", "C_0603_1608Metric"),
        "C_0402": ("Capacitor_SMD.pretty", "C_0402_1005Metric"),
        "R_0402": ("Resistor_SMD.pretty", "R_0402_1005Metric"),
        "M2_HOLE": ("MountingHole.pretty", "MountingHole_2.2mm_M2"),
    }
    lib, mod = official_map[kind]
    return load_official_fp(lib, mod)


# ---------------------------------------------------------------------------
# Placement Table: (ref, kind, value, x_mm, y_mm, rot_deg, side, dnp)
# ---------------------------------------------------------------------------
PLACEMENTS = [
    # --- Active ICs & Sensors ---
    ("U1", "ANNA_B402", "ANNA-B402-00B", 100.00, 88.25, 0, "F", False),
    ("U2", "VL53L8CX", "VL53L8CXV0GC/1", 100.00, 100.00, 0, "B", False),
    ("U3", "LIS2DH12", "LIS2DH12TR", 100.00, 95.00, 0, "F", False),
    ("U4", "TPS63900", "TPS63900DSKR", 87.00, 98.50, 0, "F", False),
    ("U5", "BQ25101", "BQ25101YFPR", 87.60, 103.50, 0, "F", False),
    ("U6", "SOT23_5", "TLV75518PDBVR", 93.80, 95.80, 0, "F", False),
    ("U7", "SOT23_5", "TLV75533PDBVR", 93.80, 102.00, 0, "F", False),
    ("U8", "VSSOP8", "PCA9306DCUR", 106.80, 95.60, 0, "F", False),
    ("U9", "VSSOP8", "PCA9306DCUR", 106.80, 100.60, 0, "F", False),
    # --- Inductor, Diodes, Transistors, LED ---
    ("L1", "L_2016", "2.2uH 2.4A", 83.20, 98.50, 0, "F", False),
    ("D1", "SOD523", "ESD5Z6.0T1G", 110.80, 95.50, 90, "F", False),
    ("D2", "SOD123F", "PMEG2010AEH-QX", 110.80, 100.20, 90, "F", False),
    ("D3", "SOD323", "BZT52C3V3S", 110.80, 105.00, 90, "F", False),
    ("Q1", "SOT323", "BSS138W", 98.80, 108.50, 0, "F", False),
    ("Q2", "SOT323", "BSS138W", 95.00, 111.30, 0, "F", False),
    ("Q3", "SOT23", "SI2301CDS", 91.20, 108.80, 0, "F", False),
    ("LED1", "LED_1616", "19-337/R6GHBHC", 100.00, 100.00, 0, "F", False),
    # --- Capacitors (Top F.Cu) ---
    ("C1", "C_1206", "100uF 6.3V", 84.80, 94.00, 0, "F", False),
    ("C2", "C_0603", "22uF 10V", 83.80, 102.00, 0, "F", False),
    ("C3", "C_0603", "22uF 10V", 89.60, 94.00, 0, "F", False),
    ("C4", "C_0603", "10uF 10V", 83.80, 105.00, 0, "F", False),
    ("C5", "C_0402", "4.7uF 10V", 93.80, 105.00, 0, "F", False),
    ("C6", "C_0402", "100nF", 105.00, 88.50, 90, "F", False),
    ("C9", "C_0402", "100nF", 97.40, 95.00, 90, "F", False),
    ("C10", "C_0402", "100nF", 89.80, 103.50, 90, "F", False),
    ("C11", "C_0402", "100nF", 106.80, 93.00, 0, "F", False),
    ("C12", "C_0603", "10uF 10V", 103.50, 108.00, 0, "F", False),
    ("C13", "C_0402", "4.7uF 10V", 93.80, 92.80, 0, "F", False),
    ("C14", "C_0402", "100nF", 93.80, 91.20, 0, "F", False),
    ("C16", "C_0402", "100nF", 106.80, 103.20, 0, "F", False),
    # --- Capacitors (Bottom B.Cu, strictly outside 7.8x4.4 mm optical collar) ---
    ("C7", "C_0402", "100nF", 94.60, 99.10, 0, "B", False),
    ("C8", "C_0402", "100nF", 105.40, 99.60, 0, "B", False),
    ("C15", "C_0402", "100nF", 105.40, 104.10, 0, "B", False),
    # --- Resistors & NTC (Top F.Cu) ---
    ("R1", "R_0402", "2.2k", 102.60, 94.20, 0, "F", False),
    ("R2", "R_0402", "2.2k", 102.60, 95.60, 0, "F", False),
    ("R3", "R_0402", "10k", 96.60, 98.30, 0, "F", False),
    ("R4", "R_0402", "47k", 102.60, 103.00, 0, "F", False),
    ("R5", "R_0402", "10k DNP", 98.80, 112.50, 0, "F", True),
    ("R6", "R_0402", "10k 0.1%", 98.80, 106.00, 0, "F", False),
    ("R7", "R_0402", "100k", 95.00, 107.20, 0, "F", False),
    ("R8", "R_0402", "100k", 95.00, 108.80, 0, "F", False),
    ("R9", "R_0402", "100k", 113.50, 104.80, 90, "F", False),
    ("R10", "R_0402", "100k", 115.00, 104.80, 90, "F", False),
    ("R11", "R_0402", "1.1k", 87.60, 106.00, 0, "F", False),
    ("R13", "R_0402", "20.5k", 90.00, 96.40, 90, "F", False),
    ("R14", "R_0402", "13.3k", 90.00, 100.60, 90, "F", False),
    ("R15", "R_0402", "1.0k 0.1%", 103.50, 110.00, 0, "F", False),
    ("R16", "R_0402", "1.0k", 102.60, 98.70, 0, "F", False),
    ("R17", "R_0402", "1.5k", 102.60, 100.00, 0, "F", False),
    ("R18", "R_0402", "1.5k", 102.60, 101.30, 0, "F", False),
    ("R19", "R_0402", "0R", 90.00, 98.50, 90, "F", False),
    ("R20", "R_0402", "1M", 91.20, 106.00, 0, "F", False),
    ("R21", "R_0402", "1M", 103.50, 111.60, 0, "F", False),
    ("R22", "R_0402", "200k", 106.80, 91.40, 0, "F", False),
    ("R28", "R_0402", "47k", 102.60, 104.60, 0, "F", False),
    ("R31", "R_0402", "200k", 106.80, 104.80, 0, "F", False),
    ("TH2", "R_0402", "10k NTC JEITA", 98.80, 111.00, 0, "F", False),
    # --- Resistors (Bottom B.Cu, strictly outside 7.8x4.4 mm optical collar) ---
    ("R23", "R_0402", "47k", 105.40, 96.60, 0, "B", False),
    ("R24", "R_0402", "47k", 105.40, 98.10, 0, "B", False),
    ("R25", "R_0402", "47k", 94.60, 97.40, 0, "B", False),
    ("R26", "R_0402", "47k", 94.60, 102.50, 0, "B", False),
    ("R27", "R_0402", "47k", 94.60, 100.80, 0, "B", False),
    ("R29", "R_0402", "2.2k", 105.40, 101.10, 0, "B", False),
    ("R30", "R_0402", "2.2k", 105.40, 102.60, 0, "B", False),
    # --- Wire Pads & Pogo Contacts (aligned with lid_shell.scad) ---
    ("J1", "POGO_2P", "Magnetic-2P-4mm", 113.50, 100.00, 0, "F", False),
    ("J2", "SWD_5P", "SWD-5P", 116.80, 100.00, 0, "F", False),
    ("BT1", "WIRE_2P_2MM", "LP502025-250mAh", 94.50, 115.20, 0, "F", False),
    ("TH1", "TH_2P_2MM", "103AT-11 NTC", 100.00, 115.60, 0, "F", False),
    ("J3", "WIRE_2P_254", "316L-SS-TDS", 105.60, 115.20, 0, "F", False),
]


# ---------------------------------------------------------------------------
# Board Construction Helpers
# ---------------------------------------------------------------------------
def add_edge_circle(board: pcbnew.BOARD, cx: float, cy: float, r: float):
    c = pcbnew.PCB_SHAPE(board)
    c.SetShape(pcbnew.SHAPE_T_CIRCLE)
    c.SetCenter(pt(cx, cy))
    c.SetEnd(pt(cx + r, cy))
    c.SetLayer(pcbnew.Edge_Cuts)
    c.SetWidth(mm(0.15))
    board.Add(c)


def add_graphic_circle(board: pcbnew.BOARD, cx: float, cy: float, r: float, layer: int, width: float = 0.12):
    c = pcbnew.PCB_SHAPE(board)
    c.SetShape(pcbnew.SHAPE_T_CIRCLE)
    c.SetCenter(pt(cx, cy))
    c.SetEnd(pt(cx + r, cy))
    c.SetLayer(layer)
    c.SetWidth(mm(width))
    board.Add(c)


def add_graphic_text(board: pcbnew.BOARD, text: str, x: float, y: float, layer: int, size: float = 0.7, thickness: float = 0.12, mirrored: bool = False):
    t = pcbnew.PCB_TEXT(board)
    t.SetText(text)
    t.SetPosition(pt(x, y))
    t.SetLayer(layer)
    t.SetTextSize(pt(size, size))
    t.SetTextThickness(mm(thickness))
    t.SetMirrored(mirrored)
    board.Add(t)


def add_track(board: pcbnew.BOARD, x1: float, y1: float, x2: float, y2: float, width: float, layer: int, net: pcbnew.NETINFO_ITEM, locked: bool = False):
    trk = pcbnew.PCB_TRACK(board)
    trk.SetStart(pt(x1, y1))
    trk.SetEnd(pt(x2, y2))
    trk.SetWidth(mm(width))
    trk.SetLayer(layer)
    trk.SetNet(net)
    trk.SetLocked(locked)
    board.Add(trk)
    return trk


def add_via(board: pcbnew.BOARD, x: float, y: float, net: pcbnew.NETINFO_ITEM, dia: float = VIA_DIA_MM, drill: float = VIA_DRILL_MM, locked: bool = False):
    v = pcbnew.PCB_VIA(board)
    v.SetPosition(pt(x, y))
    v.SetWidth(mm(dia))
    v.SetDrill(mm(drill))
    v.SetViaType(pcbnew.VIATYPE_THROUGH)
    v.SetLayerPair(pcbnew.F_Cu, pcbnew.B_Cu)
    v.SetNet(net)
    v.SetLocked(locked)
    board.Add(v)
    return v


def north_keepout_pts() -> list[tuple[float, float]]:
    """
    All-layer RF antenna keep-out strictly NORTH of U1 (y <= 84.80) and
    strictly inside R = 20.40 mm circular boundary (0.60 mm inside Edge.Cuts).
    """
    r_ko = BOARD_RADIUS - 0.60  # 20.40 mm
    xs = [94.50, 95.50, 96.75, 98.25, 100.00, 101.75, 103.25, 104.50, 105.50]
    arc = [(x, round(CY - math.sqrt(r_ko * r_ko - (x - CX) ** 2), 3)) for x in xs]
    return [(94.50, 84.80)] + arc + [(105.50, 84.80)]


def add_keepout_zone(board: pcbnew.BOARD, pts: list[tuple[float, float]], layers: list[int],
                     no_tracks=True, no_vias=True, no_pads=True, no_pour=True, no_fp=False):
    z = pcbnew.ZONE(board)
    z.SetIsRuleArea(True)
    lset = pcbnew.LSET()
    for l in layers:
        lset.AddLayer(l)
    z.SetLayerSet(lset)
    z.SetDoNotAllowTracks(no_tracks)
    z.SetDoNotAllowVias(no_vias)
    z.SetDoNotAllowPads(no_pads)
    z.SetDoNotAllowCopperPour(no_pour)
    z.SetDoNotAllowFootprints(no_fp)
    outline = z.Outline()
    outline.NewOutline()
    for x, y in pts:
        outline.Append(mm(x), mm(y))
    board.Add(z)
    return z


def add_copper_zone(board: pcbnew.BOARD, net: pcbnew.NETINFO_ITEM, layer: int, radius: float = BOARD_RADIUS - 0.35, n_pts: int = 72):
    z = pcbnew.ZONE(board)
    z.SetNet(net)
    z.SetLayer(layer)
    z.SetLocalClearance(mm(0.15))
    z.SetMinThickness(mm(0.15))
    z.SetThermalReliefGap(mm(0.20))
    z.SetThermalReliefSpokeWidth(mm(0.20))
    z.SetIslandRemovalMode(pcbnew.ISLAND_REMOVAL_MODE_ALWAYS)
    outline = z.Outline()
    outline.NewOutline()
    for i in range(n_pts):
        ang = 2.0 * math.pi * i / n_pts
        outline.Append(mm(CX + radius * math.cos(ang)), mm(CY + radius * math.sin(ang)))
    board.Add(z)
    return z


def write_kicad_pro(path: Path):
    """Write clean KiCad 8 project file (JSON, no ;; comments) with JLCPCB 4-layer DRC rules."""
    pro = {
        "board": {
            "3dviewports": [],
            "design_settings": {
                "defaults": {
                    "board_outline_line_width": 0.15,
                    "copper_line_width": TRACK_DEF_MM,
                    "copper_text_size_h": 1.0,
                    "copper_text_size_v": 1.0,
                    "copper_text_thickness": 0.15,
                    "fab_line_width": 0.10,
                    "fab_text_size_h": 0.6,
                    "fab_text_size_v": 0.6,
                    "fab_text_thickness": 0.10,
                    "silk_line_width": 0.12,
                    "silk_text_size_h": 0.6,
                    "silk_text_size_v": 0.6,
                    "silk_text_thickness": 0.12,
                },
                "rules": {
                    "min_clearance": CLEARANCE_MM,
                    "min_copper_edge_clearance": EDGE_CLEAR_MM,
                    "min_hole_clearance": HOLE_CLEAR_MM,
                    "min_hole_to_hole": 0.25,
                    "min_microvia_diameter": 0.20,
                    "min_microvia_drill": 0.10,
                    "min_resolved_spokes": 2,
                    "min_silk_clearance": 0.05,
                    "min_text_height": 0.5,
                    "min_text_thickness": 0.08,
                    "min_through_hole_diameter": 0.20,
                    "min_track_width": TRACK_MIN_MM,
                    "min_via_annular_width": 0.09,
                    "min_via_diameter": VIA_DIA_MM,
                    "solder_mask_clearance": 0.0,
                    "solder_mask_min_width": 0.08,
                    "use_height_for_length_calcs": True,
                },
                "drc_exclusions": [],
                "meta": {"version": 2},
                "rule_severities": {
                    "silk_over_copper": "warning",
                    "silk_overlap": "warning",
                    "solder_mask_bridge": "warning",
                    "starved_thermal": "warning",
                },
            },
            "layer_presets": [],
        },
        "meta": {"filename": "ma_bottle.kicad_pro", "version": 1},
        "net_settings": {
            "classes": [
                {
                    "bus_width": 12,
                    "clearance": CLEARANCE_MM,
                    "diff_pair_gap": 0.2,
                    "diff_pair_via_gap": 0.2,
                    "diff_pair_width": 0.15,
                    "name": "Default",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": TRACK_DEF_MM,
                    "via_diameter": VIA_DIA_MM,
                    "via_drill": VIA_DRILL_MM,
                    "wire_width": 6,
                },
                {
                    "bus_width": 12,
                    "clearance": CLEARANCE_MM,
                    "diff_pair_gap": 0.2,
                    "diff_pair_via_gap": 0.2,
                    "diff_pair_width": 0.15,
                    "name": "Power",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": TRACK_PWR_MM,
                    "via_diameter": VIA_DIA_MM,
                    "via_drill": VIA_DRILL_MM,
                    "wire_width": 6,
                },
            ],
            "meta": {"version": 3},
            "net_colors": None,
            "netclass_assignments": {n: "Power" for n in sorted(POWER_NETS)},
            "netclass_patterns": [],
        },
    }
    path.write_text(json.dumps(pro, indent=2) + "\n")


# ---------------------------------------------------------------------------
# Main Build & Autoroute Pipeline
# ---------------------------------------------------------------------------
def build_board() -> tuple[pcbnew.BOARD, dict[str, list[tuple[str, str]]]]:
    nets_spec = parse_netlist(NETLIST_PATH)
    print(f"Parsed {len(nets_spec)} nets from {NETLIST_PATH.name}")

    board = pcbnew.BOARD()
    board.SetFileName(str(PCB_PATH))

    # 4-layer stackup (1.0 mm FR4)
    board.SetCopperLayerCount(4)
    ds = board.GetDesignSettings()
    ds.SetCopperLayerCount(4)
    ds.SetBoardThickness(mm(BOARD_THICKNESS))
    ds.m_TrackMinWidth = mm(TRACK_MIN_MM)
    ds.m_ViasMinSize = mm(VIA_DIA_MM)
    ds.m_MinThroughDrill = mm(VIA_DRILL_MM)
    ds.m_ViasMinAnnularWidth = mm(0.09)
    ds.m_CopperEdgeClearance = mm(EDGE_CLEAR_MM)
    ds.m_HoleClearance = mm(HOLE_CLEAR_MM)
    ds.m_HoleToHoleMin = mm(0.25)
    ds.m_MinClearance = mm(CLEARANCE_MM)
    ds.m_SolderMaskMargin = mm(0.0)
    ds.m_SolderMaskMinWidth = mm(0.08)

    # Set inner layer types to signal (mixed) so Freerouting can use all 4 layers cleanly
    # while In1.Cu carries GND pour and In2.Cu carries +3V0_RAIL pour
    board.SetLayerType(pcbnew.F_Cu, pcbnew.LT_SIGNAL)
    board.SetLayerType(pcbnew.In1_Cu, pcbnew.LT_MIXED)
    board.SetLayerType(pcbnew.In2_Cu, pcbnew.LT_MIXED)
    board.SetLayerType(pcbnew.B_Cu, pcbnew.LT_SIGNAL)

    # Net classes
    default_nc = ds.m_NetSettings.m_DefaultNetClass
    default_nc.SetTrackWidth(mm(TRACK_DEF_MM))
    default_nc.SetClearance(mm(CLEARANCE_MM))
    default_nc.SetViaDiameter(mm(VIA_DIA_MM))
    default_nc.SetViaDrill(mm(VIA_DRILL_MM))

    # Create all nets
    net_objs: dict[str, pcbnew.NETINFO_ITEM] = {}
    for code, net_name in enumerate(nets_spec.keys(), start=1):
        ni = pcbnew.NETINFO_ITEM(board, net_name, code)
        board.Add(ni)
        net_objs[net_name] = ni

    # Circular 42.0 mm diameter board outline
    add_edge_circle(board, CX, CY, BOARD_RADIUS)

    # 4x M2 Mounting holes (NPTH 2.2 mm) + standoff alignment rings on Fab
    for href, hx, hy in MOUNT_HOLES:
        fp = build_footprint(board, "M2_HOLE")
        fp.SetReference(href)
        fp.SetValue("M2_Mount")
        fp.SetAttributes(pcbnew.FP_EXCLUDE_FROM_BOM | pcbnew.FP_EXCLUDE_FROM_POS_FILES)
        fp.SetPosition(pt(hx, hy))
        board.Add(fp)
        add_graphic_circle(board, hx, hy, 2.30, pcbnew.F_Fab, 0.10)
        add_graphic_circle(board, hx, hy, 2.30, pcbnew.B_Fab, 0.10)

    # Place all electrical components
    fp_by_ref: dict[str, pcbnew.FOOTPRINT] = {}
    for ref, kind, val, x, y, rot, side, dnp in PLACEMENTS:
        fp = build_footprint(board, kind)
        fp.SetReference(ref)
        fp.SetValue(val)
        fp.Reference().SetLayer(pcbnew.F_Fab)
        fp.Reference().SetVisible(False)
        fp.Value().SetLayer(pcbnew.F_Fab)
        fp.Value().SetVisible(False)
        board.Add(fp)
        fp.SetPosition(pt(x, y))
        if rot:
            fp.SetOrientationDegrees(float(rot))
        if side == "B":
            fp.Flip(pt(x, y), False)
        if dnp:
            fp.SetDNP(True)
            fp.SetExcludedFromPosFiles(True)
            fp.SetExcludedFromBOM(True)
        fp_by_ref[ref] = fp

    # Verify EVERY net & pin in netlist.txt is present and assigned
    assigned_count = 0
    for net_name, pins in nets_spec.items():
        ni = net_objs[net_name]
        for ref, pad_name in pins:
            if ref not in fp_by_ref:
                raise KeyError(f"Net {net_name}: missing component {ref} in PLACEMENTS")
            fp = fp_by_ref[ref]
            matched = [p for p in fp.Pads() if p.GetName() == pad_name]
            if not matched:
                avail = sorted({p.GetName() for p in fp.Pads() if p.GetName()})
                raise KeyError(f"Net {net_name}: {ref} has no pad '{pad_name}' (available: {avail})")
            for p in matched:
                p.SetNet(ni)
                assigned_count += 1
    print(f"Assigned {assigned_count} pads across {len(nets_spec)} nets (100% netlist coverage)")

    # Keep-out zones
    # 1) All-layer North BLE Antenna Keep-out (strictly North of U1, inside R=20.40 mm)
    ko_pts = north_keepout_pts()
    add_keepout_zone(
        board,
        ko_pts,
        [pcbnew.F_Cu, pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu],
        no_tracks=True,
        no_vias=True,
        no_pads=True,
        no_pour=True,
        no_fp=False,
    )

    # 2) Bottom optical gasket collar keep-out (7.8 x 4.4 mm matching lid_shell.scad)
    # Tracks & pads allowed so U2 escapes horizontally on B.Cu; vias & copper pour blocked.
    add_keepout_zone(
        board,
        [(96.10, 97.80), (103.90, 97.80), (103.90, 102.20), (96.10, 102.20)],
        [pcbnew.B_Cu],
        no_tracks=False,
        no_vias=True,
        no_pads=False,
        no_pour=True,
        no_fp=False,
    )

    # Pre-route locked RF traces on U1 (F.Cu):
    # 1) Direct 50-ohm bridge Pin 6 (ANT) <-> Pin 5 (ANT_INT)
    u1 = fp_by_ref["U1"]
    u1_pads = {p.GetName(): p.GetPosition() for p in u1.Pads()}
    p5, p6 = u1_pads["5"], u1_pads["6"]
    add_track(
        board,
        pcbnew.ToMM(p5.x), pcbnew.ToMM(p5.y),
        pcbnew.ToMM(p6.x), pcbnew.ToMM(p6.y),
        0.30, pcbnew.F_Cu, net_objs["BLE_ANT_FEED"], locked=True,
    )
    # 2) Appendix B.2 Edge Counterpoise Strip connecting Pin 2 (ANT_GND1) <-> Pin 3 (ANT_GND2)
    p2, p3 = u1_pads["2"], u1_pads["3"]
    add_track(
        board,
        pcbnew.ToMM(p2.x), pcbnew.ToMM(p2.y),
        pcbnew.ToMM(p3.x), pcbnew.ToMM(p3.y),
        0.35, pcbnew.F_Cu, net_objs["BLE_ANT_EDGE_GND"], locked=True,
    )

    # Pre-connect U1 center 2x2 GND pads (53, 54, 55, 56) with cross straps + 4 GND vias to In1.Cu
    gnd_net = net_objs["GND"]
    for a, b in [("53", "54"), ("54", "55"), ("55", "56"), ("56", "53")]:
        pa, pb = u1_pads[a], u1_pads[b]
        add_track(
            board,
            pcbnew.ToMM(pa.x), pcbnew.ToMM(pa.y),
            pcbnew.ToMM(pb.x), pcbnew.ToMM(pb.y),
            0.30, pcbnew.F_Cu, gnd_net, locked=True,
        )
    for pad_id in ("53", "54", "55", "56"):
        pp = u1_pads[pad_id]
        add_via(board, pcbnew.ToMM(pp.x), pcbnew.ToMM(pp.y), gnd_net, locked=True)

    # Pre-add 2 thermal GND vias inside U4.EP (TPS63900 exposed pad)
    u4_ep = [p for p in fp_by_ref["U4"].Pads() if p.GetName() == "11"][0].GetPosition()
    add_via(board, pcbnew.ToMM(u4_ep.x), pcbnew.ToMM(u4_ep.y) - 0.45, gnd_net, locked=True)
    add_via(board, pcbnew.ToMM(u4_ep.x), pcbnew.ToMM(u4_ep.y) + 0.45, gnd_net, locked=True)

    # Pre-connect U2 (VL53L8CX on B.Cu) thermal pad B4 straight to adjacent C3 GND pad (orthogonal, non-blocking)
    u2_pads = {p.GetName(): p.GetPosition() for p in fp_by_ref["U2"].Pads()}
    c3 = u2_pads["C3"]
    add_track(
        board,
        pcbnew.ToMM(c3.x), pcbnew.ToMM(u2_pads["B4"].y),
        pcbnew.ToMM(c3.x), pcbnew.ToMM(c3.y),
        0.25, pcbnew.B_Cu, gnd_net, locked=True,
    )

    # Documentation graphics & Fab alignment rings (matches lid_shell.scad)
    add_graphic_circle(board, CX, CY, 6.0, pcbnew.B_Fab, 0.12)  # 12 mm dia PC window
    add_graphic_text(board, "MA BOTTLE v1", 100.0, 82.0, pcbnew.F_SilkS, 0.70, 0.12)
    add_graphic_text(board, "ANT KEEPOUT", 100.0, 83.4, pcbnew.F_SilkS, 0.60, 0.12)
    add_graphic_text(board, "5V+", 113.5, 97.1, pcbnew.F_SilkS, 0.55, 0.10)
    add_graphic_text(board, "GND", 113.5, 102.9, pcbnew.F_SilkS, 0.55, 0.10)
    add_graphic_text(board, "SWD", 116.8, 95.9, pcbnew.F_SilkS, 0.55, 0.10)
    add_graphic_text(board, "BAT+  BAT-", 94.5, 117.0, pcbnew.F_SilkS, 0.55, 0.10)
    add_graphic_text(board, "NTC", 100.0, 117.3, pcbnew.F_SilkS, 0.55, 0.10)
    add_graphic_text(board, "TDS", 105.6, 117.0, pcbnew.F_SilkS, 0.55, 0.10)
    add_graphic_text(board, "U2 VL53L8CX", 100.0, 105.6, pcbnew.B_SilkS, 0.70, 0.12, mirrored=True)
    add_graphic_text(board, "12mm OPTICAL WINDOW", 100.0, 93.2, pcbnew.B_SilkS, 0.60, 0.12, mirrored=True)

    # Copper pour zones (In1.Cu GND, In2.Cu +3V0_RAIL, B.Cu GND) are added in fill_and_save()
    # AFTER Freerouting so the autorouter uses all 4 copper layers freely without plane stalls.
    return board, nets_spec


def _point_seg_dist(px: float, py: float, x1: float, y1: float, x2: float, y2: float) -> float:
    dx, dy = x2 - x1, y2 - y1
    l2 = dx * dx + dy * dy
    if l2 <= 1e-12:
        return math.hypot(px - x1, py - y1)
    t = max(0.0, min(1.0, ((px - x1) * dx + (py - y1) * dy) / l2))
    return math.hypot(px - (x1 + t * dx), py - (y1 + t * dy))


def add_post_route_gnd_stitching_vias(board: pcbnew.BOARD) -> int:
    """Add perimeter GND stitching vias AFTER routing, skipping any spot near traces/pads/vias."""
    gnd_net = board.FindNet("GND")
    existing_vias = [
        (pcbnew.ToMM(t.GetPosition().x), pcbnew.ToMM(t.GetPosition().y), pcbnew.ToMM(t.GetWidth()) / 2.0)
        for t in board.GetTracks()
        if isinstance(t, pcbnew.PCB_VIA)
    ]
    existing_tracks = [
        (
            pcbnew.ToMM(t.GetStart().x),
            pcbnew.ToMM(t.GetStart().y),
            pcbnew.ToMM(t.GetEnd().x),
            pcbnew.ToMM(t.GetEnd().y),
            pcbnew.ToMM(t.GetWidth()) / 2.0,
        )
        for t in board.GetTracks()
        if isinstance(t, pcbnew.PCB_TRACK) and not isinstance(t, pcbnew.PCB_VIA)
    ]
    existing_pads = []
    for fp in board.GetFootprints():
        for p in fp.Pads():
            pos = p.GetPosition()
            sz = p.GetSize()
            r = max(pcbnew.ToMM(sz.x), pcbnew.ToMM(sz.y)) / 2.0
            existing_pads.append((pcbnew.ToMM(pos.x), pcbnew.ToMM(pos.y), r))

    via_r = VIA_DIA_MM / 2.0
    min_clr = 0.28
    added = 0
    stitch_r = BOARD_RADIUS - 1.35  # R = 19.65 mm
    for deg in range(-55, 236, 18):
        vx = round(CX + stitch_r * math.cos(math.radians(deg)), 3)
        vy = round(CY + stitch_r * math.sin(math.radians(deg)), 3)
        if vy < 85.5:
            continue
        if any(math.hypot(vx - hx, vy - hy) < 3.2 for _, hx, hy in MOUNT_HOLES):
            continue
        if any(math.hypot(vx - ex, vy - ey) < via_r + er + min_clr for ex, ey, er in existing_vias):
            continue
        if any(math.hypot(vx - px, vy - py) < via_r + pr + min_clr for px, py, pr in existing_pads):
            continue
        if any(_point_seg_dist(vx, vy, x1, y1, x2, y2) < via_r + hw + min_clr for x1, y1, x2, y2, hw in existing_tracks):
            continue
        add_via(board, vx, vy, gnd_net, locked=True)
        existing_vias.append((vx, vy, via_r))
        added += 1
    print(f"Added {added} cleared perimeter GND stitching vias")
    return added


def run_freerouting(max_passes: int = 20):
    """Reload board, fill planes, export DSN, invoke Freerouting CLI, import SES."""
    with tempfile.TemporaryDirectory(prefix="ma_bottle_route_") as tmpdir:
        dsn_path = Path(tmpdir) / "ma_bottle.dsn"
        ses_path = Path(tmpdir) / "ma_bottle.ses"

        # Reload board so ZONE_FILLER works safely on KiCad 8 SWIG objects
        board = pcbnew.LoadBoard(str(PCB_PATH))
        pcbnew.ZONE_FILLER(board).Fill(board.Zones())
        if not pcbnew.ExportSpecctraDSN(board, str(dsn_path)):
            raise RuntimeError("ExportSpecctraDSN failed")
        print(f"Exported Specctra DSN ({dsn_path.stat().st_size} bytes)")

        java_bin = "/home/vayun/maos/prebuilts/jdk/jdk21/linux-x86/bin/java"
        jar_path = "/home/vayun/bin/freerouting.jar"
        cmd = [
            java_bin,
            "-Djava.awt.headless=true",
            f"-Djava.io.tmpdir={tmpdir}",
            f"-Duser.home={tmpdir}",
            "-jar",
            jar_path,
            "-de",
            str(dsn_path),
            "-do",
            str(ses_path),
            "-mp",
            str(max_passes),
            "--gui.enabled=false",
            "-da",
        ]
        print(f"Running Freerouting CLI (max_passes={max_passes})...")
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=600)
        if res.returncode != 0 or not ses_path.exists():
            print("STDOUT:", res.stdout[-2000:])
            print("STDERR:", res.stderr[-2000:])
            raise RuntimeError(f"Freerouting failed (rc={res.returncode})")
        print(f"Freerouting finished: SES {ses_path.stat().st_size} bytes")

        if not pcbnew.ImportSpecctraSES(board, str(ses_path)):
            raise RuntimeError("ImportSpecctraSES failed")
        return board


def fill_and_save(board: pcbnew.BOARD):
    """Add In1.Cu GND, In2.Cu +3V0_RAIL, and B.Cu GND copper pours + cleared stitching vias, fill, save."""
    add_post_route_gnd_stitching_vias(board)
    gnd_net = board.FindNet("GND")
    v30_net = board.FindNet("+3V0_RAIL")
    # Add copper zones (avoiding duplicate zones if re-run)
    existing_copper_layers = {z.GetLayer() for z in board.Zones() if not z.GetIsRuleArea()}
    if pcbnew.In1_Cu not in existing_copper_layers:
        add_copper_zone(board, gnd_net, pcbnew.In1_Cu)
    if pcbnew.In2_Cu not in existing_copper_layers:
        add_copper_zone(board, v30_net, pcbnew.In2_Cu)
    if pcbnew.B_Cu not in existing_copper_layers:
        add_copper_zone(board, gnd_net, pcbnew.B_Cu)
    pcbnew.SaveBoard(str(PCB_PATH), board)
    # Reload cleanly before final ZONE_FILLER to ensure fresh connectivity & polygons
    board = pcbnew.LoadBoard(str(PCB_PATH))
    pcbnew.ZONE_FILLER(board).Fill(board.Zones())
    pcbnew.SaveBoard(str(PCB_PATH), board)
    write_kicad_pro(PRO_PATH)
    # Sanity check: ensure no ;; comments exist in saved files
    for p in (PCB_PATH, PRO_PATH):
        txt = p.read_text()
        if ";;" in txt:
            raise RuntimeError(f"Forbidden ';;' comment found in {p}")
    tracks = [t for t in board.GetTracks() if isinstance(t, pcbnew.PCB_TRACK) and not isinstance(t, pcbnew.PCB_VIA)]
    vias = [t for t in board.GetTracks() if isinstance(t, pcbnew.PCB_VIA)]
    print(f"Saved {PCB_PATH.name} ({PCB_PATH.stat().st_size} B): {len(tracks)} track segments, {len(vias)} vias")
    return len(tracks), len(vias)


def export_fab_and_drc():
    """Run KiCad CLI DRC, Gerbers/drills zip, synced JLCPCB CPL, and SVG renders."""
    FAB_DIR.mkdir(parents=True, exist_ok=True)
    drc_json = FAB_DIR / "drc_report.json"

    # 1) Mandatory DRC
    res = subprocess.run(
        [
            "kicad-cli",
            "pcb",
            "drc",
            "--severity-all",
            "--format",
            "json",
            "--output",
            str(drc_json),
            str(PCB_PATH),
        ],
        capture_output=True,
        text=True,
    )
    if not drc_json.exists():
        raise RuntimeError(f"DRC failed to produce report: {res.stderr}")
    report = json.loads(drc_json.read_text())
    violations = report.get("violations", [])
    unconnected = report.get("unconnected_items", [])
    errors = [v for v in violations if v.get("severity") == "error"]
    warnings = [v for v in violations if v.get("severity") == "warning"]
    print(f"DRC: errors={len(errors)}, warnings={len(warnings)}, unconnected_items={len(unconnected)}")
    if errors:
        by_type: dict[str, int] = {}
        for e in errors:
            by_type[e["type"]] = by_type.get(e["type"], 0) + 1
        print("  Error breakdown:", by_type)
        for e in errors[:10]:
            print(f"    [ERR] {e['type']}: {e['description']}")
    if unconnected:
        for u in unconnected[:10]:
            print(f"    [UNCONN] {u.get('description')}")

    # 2) Gerbers + Excellon Drills -> zip
    gerber_tmp = Path(tempfile.mkdtemp(prefix="ma_bottle_gerbers_"))
    try:
        subprocess.run(
            [
                "kicad-cli",
                "pcb",
                "export",
                "gerbers",
                "--output",
                str(gerber_tmp) + "/",
                "--layers",
                "F.Cu,In1.Cu,In2.Cu,B.Cu,F.Paste,B.Paste,F.SilkS,B.SilkS,F.Mask,B.Mask,Edge.Cuts",
                "--subtract-soldermask",
                str(PCB_PATH),
            ],
            check=True,
        )
        subprocess.run(
            [
                "kicad-cli",
                "pcb",
                "export",
                "drill",
                "--output",
                str(gerber_tmp) + "/",
                "--format",
                "excellon",
                "--excellon-units",
                "mm",
                "--excellon-separate-th",
                "--generate-map",
                "--map-format",
                "gerberx2",
                str(PCB_PATH),
            ],
            check=True,
        )
        zip_path = FAB_DIR / "ma_bottle_gerbers.zip"
        with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            for f in sorted(gerber_tmp.iterdir()):
                if f.is_file():
                    zf.write(f, f.name)
        print(f"Exported {zip_path.name} ({zip_path.stat().st_size} bytes)")
    finally:
        shutil.rmtree(gerber_tmp, ignore_errors=True)

    # 3) Real synced JLCPCB CPL from kicad-cli pcb export pos
    raw_pos = Path(tempfile.mktemp(suffix=".csv"))
    try:
        subprocess.run(
            [
                "kicad-cli",
                "pcb",
                "export",
                "pos",
                "--output",
                str(raw_pos),
                "--side",
                "both",
                "--format",
                "csv",
                "--units",
                "mm",
                "--smd-only",
                "--exclude-dnp",
                str(PCB_PATH),
            ],
            check=True,
        )
        rows = []
        with raw_pos.open(newline="") as f:
            reader = csv.DictReader(f)
            for r in reader:
                side_str = "Top" if r["Side"].lower() == "top" else "Bottom"
                rot_val = float(r["Rot"]) % 360.0
                rot_str = f"{int(round(rot_val))}" if abs(rot_val - round(rot_val)) < 1e-3 else f"{rot_val:.2f}"
                rows.append([
                    r["Ref"],
                    f"{float(r['PosX']):.2f}mm",
                    f"{float(r['PosY']):.2f}mm",
                    side_str,
                    rot_str,
                ])
        # Sort nicely by ref prefix + number
        def _ref_key(row):
            m = re.match(r"([A-Za-z]+)(\d+)", row[0])
            return (m.group(1), int(m.group(2))) if m else (row[0], 0)

        rows.sort(key=_ref_key)
        with CPL_PATH.open("w", newline="") as f:
            w = csv.writer(f, lineterminator="\n")
            w.writerow(["Designator", "Mid X", "Mid Y", "Layer", "Rotation"])
            w.writerows(rows)
        print(f"Synced {CPL_PATH.name} ({len(rows)} SMD rows)")
    finally:
        if raw_pos.exists():
            raw_pos.unlink()

    # 4) Top & Bottom SVG renders
    subprocess.run(
        [
            "kicad-cli",
            "pcb",
            "export",
            "svg",
            "--output",
            str(FAB_DIR / "ma_bottle_top.svg"),
            "--layers",
            "F.Cu,F.SilkS,F.Mask,Edge.Cuts",
            "--page-size-mode",
            "2",
            "--exclude-drawing-sheet",
            str(PCB_PATH),
        ],
        check=True,
    )
    subprocess.run(
        [
            "kicad-cli",
            "pcb",
            "export",
            "svg",
            "--output",
            str(FAB_DIR / "ma_bottle_bottom.svg"),
            "--layers",
            "B.Cu,B.SilkS,B.Mask,Edge.Cuts",
            "--mirror",
            "--page-size-mode",
            "2",
            "--exclude-drawing-sheet",
            str(PCB_PATH),
        ],
        check=True,
    )
    print("Exported ma_bottle_top.svg and ma_bottle_bottom.svg")
    return len(errors), len(warnings), len(unconnected)


def main():
    global OUT_DIR, FAB_DIR, CPL_PATH, PCB_PATH, PRO_PATH
    ap = argparse.ArgumentParser(description="Build & route MA Smart Water Bottle Lid KiCad 8 PCB")
    ap.add_argument("--out-dir", type=Path, default=HW_DIR, help="Output directory for PCB/fab files")
    ap.add_argument("--stage", choices=["all", "pre", "post"], default="all", help="Pipeline stage")
    ap.add_argument("--dsn", type=Path, default=None, help="Specctra DSN path (pre stage)")
    ap.add_argument("--ses", type=Path, default=None, help="Specctra SES path (post stage)")
    ap.add_argument("--passes", type=int, default=int(os.environ.get("FREEROUTING_PASSES", "15")), help="Freerouting max passes")
    args = ap.parse_args()

    OUT_DIR = args.out_dir.resolve()
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    FAB_DIR = OUT_DIR / "fab"
    CPL_PATH = OUT_DIR / "cpl_jlcpcb.csv"
    PCB_PATH = OUT_DIR / "ma_bottle.kicad_pcb"
    PRO_PATH = OUT_DIR / "ma_bottle.kicad_pro"

    if args.stage == "pre":
        board, _ = build_board()
        if not pcbnew.SaveBoard(str(PCB_PATH), board):
            raise RuntimeError(f"SaveBoard failed for {PCB_PATH}")
        board = pcbnew.LoadBoard(str(PCB_PATH))
        pcbnew.ZONE_FILLER(board).Fill(board.Zones())
        dsn_path = args.dsn or (OUT_DIR / "ma_bottle.dsn")
        if not pcbnew.ExportSpecctraDSN(board, str(dsn_path)):
            raise RuntimeError("ExportSpecctraDSN failed")
        print(f"Pre-stage complete: {PCB_PATH} & {dsn_path} ({dsn_path.stat().st_size} B)")
        return

    if args.stage == "post":
        ses_path = args.ses or (OUT_DIR / "ma_bottle.ses")
        board = pcbnew.LoadBoard(str(PCB_PATH))
        if not pcbnew.ImportSpecctraSES(board, str(ses_path)):
            raise RuntimeError(f"ImportSpecctraSES failed for {ses_path}")
        fill_and_save(board)
        errs, warns, unconn = export_fab_and_drc()
        if errs != 0 or unconn != 0:
            print(f"FAIL: DRC not clean (errors={errs}, unconnected={unconn})", file=sys.stderr)
            sys.exit(1)
        print("SUCCESS: DRC clean (0 errors, 0 unconnected)!")
        return

    # Full all-in-one pipeline
    board, _ = build_board()
    if not pcbnew.SaveBoard(str(PCB_PATH), board):
        raise RuntimeError(f"SaveBoard failed for {PCB_PATH}")
    board = run_freerouting(max_passes=args.passes)
    fill_and_save(board)
    errs, warns, unconn = export_fab_and_drc()
    if errs != 0 or unconn != 0:
        print(f"FAIL: DRC not clean (errors={errs}, unconnected={unconn})", file=sys.stderr)
        sys.exit(1)
    print("SUCCESS: DRC clean (0 errors, 0 unconnected)!")


if __name__ == "__main__":
    main()
