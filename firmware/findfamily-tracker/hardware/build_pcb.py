#!/usr/bin/env python3
"""
Reproducible KiCad 8 PCB generator for Board 2:
FindFamily AirTag-Sized UWB+BLE Tag (Murata Type 2AB LBUA5QJ2AB-828, 29.0 mm dia x 0.8 mm, 4-layer).

Run inside kicad-python (pcbnew 8.0.9):
    kicad-python firmware/findfamily-tracker/hardware/build_pcb.py [--route] [--export-fab]

When invoked with --route, exports Specctra DSN, invokes Freerouting CLI, imports SES,
fills all copper zones, and saves findfamily_airtag.kicad_pcb + findfamily_airtag.kicad_pro.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import os
import subprocess
import sys
import zipfile
from pathlib import Path

import pcbnew

MM = 1_000_000  # 1 mm in KiCad nm


def mm(v: float) -> int:
    return int(round(v * MM))


def pt(x: float, y: float) -> pcbnew.VECTOR2I:
    return pcbnew.VECTOR2I(mm(x), mm(y))


# Board geometry: 29.0 mm diameter circular 4-layer 0.8 mm PCB centered at (100, 100)
CX = 100.0
CY = 100.0
BOARD_R = 14.5

FP_LIB_BASE = "/usr/share/kicad/footprints"

# All 30 signal/power nets from netlist.txt
NET_NAMES = [
    "GND",
    "+3V0_RAIL",
    "VBAT_RAW",
    "BUCK_CFG1",
    "BUCK_CFG2",
    "BUCK_CFG3",
    "BUCK_LX1",
    "BUCK_LX2",
    "UWB_RF1_IN",
    "UWB_RF1_ANT",
    "UWB_RF2_TERM",
    "BLE_RF_IN",
    "BLE_RF_ANT",
    "SWD_DIO",
    "SWD_CLK",
    "N_RESET",
    "BTN_PAIR",
    "PIEZO_PWM",
    "PIEZO_EN",
    "PAM_CN1",
    "PAM_CP1",
    "PAM_CN2",
    "PAM_CP2",
    "PAM_VOUT",
    "PIEZO_OUT_P",
    "PIEZO_OUT_N",
    "VBAT_SENSE_EN",
    "VBAT_PFET_G",
    "VBAT_DIV_TOP",
    "VBAT_DIV_MID",
]

# Type 2AB (LBUA5QJ2AB-828) pin -> net map verified against SP-2AB-828_I & netlist.txt
TYPE2AB_GND_PINS = (
    [1, 16, 18, 19, 23, 26, 28, 31, 36, 38, 41, 47, 53, 62] + list(range(72, 98))
)
TYPE2AB_NETS: dict[str, str] = {str(p): "GND" for p in TYPE2AB_GND_PINS}
TYPE2AB_NETS.update(
    {
        "6": "VBAT_SENSE_EN",
        "7": "VBAT_DIV_MID",
        "17": "BLE_RF_IN",
        "24": "SWD_CLK",
        "25": "SWD_DIO",
        "27": "UWB_RF2_TERM",
        "35": "N_RESET",
        "37": "UWB_RF1_IN",
        "43": "+3V0_RAIL",
        "44": "+3V0_RAIL",
        "46": "+3V0_RAIL",
        "54": "PIEZO_PWM",
        "55": "PIEZO_EN",
        "56": "BTN_PAIR",
    }
)


def make_smd_pad(
    fp: pcbnew.FOOTPRINT,
    num: str,
    x: float,
    y: float,
    sx: float,
    sy: float,
    layer: int = pcbnew.F_Cu,
    shape: int = pcbnew.PAD_SHAPE_ROUNDRECT,
    paste: bool = True,
    mask: bool = True,
    rratio: float = 0.25,
) -> pcbnew.PAD:
    pad = pcbnew.PAD(fp)
    pad.SetNumber(num)
    pad.SetAttribute(pcbnew.PAD_ATTRIB_SMD)
    pad.SetShape(shape)
    pad.SetPosition(pt(x, y))
    pad.SetSize(pt(sx, sy))
    if shape == pcbnew.PAD_SHAPE_ROUNDRECT:
        pad.SetRoundRectRadiusRatio(rratio)
    lset = pcbnew.LSET()
    lset.AddLayer(layer)
    if layer == pcbnew.F_Cu:
        if paste:
            lset.AddLayer(pcbnew.F_Paste)
        if mask:
            lset.AddLayer(pcbnew.F_Mask)
    else:
        if paste:
            lset.AddLayer(pcbnew.B_Paste)
        if mask:
            lset.AddLayer(pcbnew.B_Mask)
    pad.SetLayerSet(lset)
    fp.Add(pad)
    return pad


def add_fp_rect(
    fp: pcbnew.FOOTPRINT,
    x0: float,
    y0: float,
    x1: float,
    y1: float,
    layer: int,
    width: float = 0.10,
) -> None:
    # Use 4 explicit segments so arbitrary footprint rotations transform all 4 vertices accurately
    for (ax, ay), (bx, by) in (
        ((x0, y0), (x1, y0)),
        ((x1, y0), (x1, y1)),
        ((x1, y1), (x0, y1)),
        ((x0, y1), (x0, y0)),
    ):
        add_fp_line(fp, ax, ay, bx, by, layer, width)


def add_fp_circle(
    fp: pcbnew.FOOTPRINT,
    cx: float,
    cy: float,
    r: float,
    layer: int,
    width: float = 0.10,
) -> None:
    circ = pcbnew.PCB_SHAPE(fp)
    circ.SetShape(pcbnew.SHAPE_T_CIRCLE)
    circ.SetCenter(pt(cx, cy))
    circ.SetEnd(pt(cx + r, cy))
    circ.SetLayer(layer)
    circ.SetWidth(mm(width))
    fp.Add(circ)


def add_fp_line(
    fp: pcbnew.FOOTPRINT,
    x0: float,
    y0: float,
    x1: float,
    y1: float,
    layer: int,
    width: float = 0.12,
) -> None:
    seg = pcbnew.PCB_SHAPE(fp)
    seg.SetShape(pcbnew.SHAPE_T_SEGMENT)
    seg.SetStart(pt(x0, y0))
    seg.SetEnd(pt(x1, y1))
    seg.SetLayer(layer)
    seg.SetWidth(mm(width))
    fp.Add(seg)


def configure_fp_text(
    fp: pcbnew.FOOTPRINT,
    ref: str,
    val: str,
    ref_xy: tuple[float, float] = (0.0, -1.2),
    val_xy: tuple[float, float] = (0.0, 1.2),
    ref_visible: bool = False,
    val_visible: bool = False,
    bottom: bool = False,
) -> None:
    fp.SetReference(ref)
    fp.SetValue(val)
    rf = fp.Reference()
    vf = fp.Value()
    rf.SetLayer(pcbnew.B_SilkS if bottom else pcbnew.F_SilkS)
    vf.SetLayer(pcbnew.B_Fab if bottom else pcbnew.F_Fab)
    rf.SetTextSize(pt(0.60, 0.60))
    rf.SetTextThickness(mm(0.12))
    vf.SetTextSize(pt(0.50, 0.50))
    vf.SetTextThickness(mm(0.10))
    rf.SetPosition(fp.GetPosition() + pt(ref_xy[0], ref_xy[1]))
    vf.SetPosition(fp.GetPosition() + pt(val_xy[0], val_xy[1]))
    rf.SetVisible(ref_visible)
    vf.SetVisible(val_visible)
    if bottom:
        rf.SetMirrored(True)
        vf.SetMirrored(True)


def build_type2ab_fp(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """
    Murata Type 2AB (LBUA5QJ2AB-828) 97-pad LGA footprint (10.50 x 8.30 mm).
    Verified against SP-2AB-828_I:
      - Outline: 10.50 x 8.30 mm (T1 = 1.44 mm max)
      - Perimeter pads 1..71: 0.30 x 0.45 mm nominal (0.28 x 0.45 on 17-pin edge for >=0.157 mm gap)
        * 1..16 (16 pins, local West x=-5.00, y=-3.50..+3.50, pitch 0.4667 mm)
        * 17..35 (19 pins, local South y=+3.90, x=-4.50..+4.50, pitch 0.500 mm)
        * 36..52 (17 pins, local East x=+5.00, y=+3.50..-3.50, pitch 0.4375 mm)
        * 53..71 (19 pins, local North y=-3.90, x=+4.50..-4.50, pitch 0.500 mm)
      - Center thermal/GND array 72..97 (26 pads): 6x4 + 2 symmetric grid, 0.65 x 0.55 mm
    """
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("FindFamily", "Murata_Type2AB_10.5x8.3mm"))
    fp.SetAttributes(pcbnew.FP_SMD)

    add_fp_rect(fp, -5.25, -4.15, 5.25, 4.15, pcbnew.F_Fab, 0.10)
    add_fp_rect(fp, -5.45, -4.35, 5.45, 4.35, pcbnew.F_CrtYd, 0.05)

    # Corner silkscreen ticks outside copper pads (never touching pads or pin-1 dot)
    for sx in (-1, 1):
        for sy in (-1, 1):
            cx, cy = sx * 5.38, sy * 4.28
            add_fp_line(fp, cx, cy, cx - sx * 0.35, cy, pcbnew.F_SilkS, 0.12)
            add_fp_line(fp, cx, cy, cx, cy - sy * 0.30, pcbnew.F_SilkS, 0.12)
    # Pin 1 indicator dot on F.SilkS clear of corner ticks and adjacent components
    add_fp_circle(fp, -5.00, -4.42, 0.10, pcbnew.F_SilkS, 0.12)

    # Pins 1..16 (local West)
    for i in range(16):
        y = -3.50 + i * (7.00 / 15.0)
        make_smd_pad(fp, str(1 + i), -5.00, y, 0.45, 0.28, shape=pcbnew.PAD_SHAPE_RECT)

    # Pins 17..35 (local South)
    for i in range(19):
        x = -4.50 + i * 0.50
        make_smd_pad(fp, str(17 + i), x, 3.90, 0.30, 0.45, shape=pcbnew.PAD_SHAPE_RECT)

    # Pins 36..52 (local East)
    for i in range(17):
        y = 3.50 - i * (7.00 / 16.0)
        make_smd_pad(fp, str(36 + i), 5.00, y, 0.45, 0.28, shape=pcbnew.PAD_SHAPE_RECT)

    # Pins 53..71 (local North)
    for i in range(19):
        x = 4.50 - i * 0.50
        make_smd_pad(fp, str(53 + i), x, -3.90, 0.30, 0.45, shape=pcbnew.PAD_SHAPE_RECT)

    # Center thermal/GND array 72..97 (26 pads: 6x4 + 2)
    pid = 72
    for row_y in (-1.60, -0.80, 0.00, 0.80):
        for col_x in (-2.50, -1.50, -0.50, 0.50, 1.50, 2.50):
            make_smd_pad(fp, str(pid), col_x, row_y, 0.65, 0.55, shape=pcbnew.PAD_SHAPE_RECT)
            pid += 1
    for col_x in (-0.50, 0.50):
        make_smd_pad(fp, str(pid), col_x, 1.60, 0.65, 0.55, shape=pcbnew.PAD_SHAPE_RECT)
        pid += 1
    assert pid == 98

    return fp


def build_pogo_5p_fp(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("FindFamily", "Pogo_5x1.27mm"))
    fp.SetAttributes(pcbnew.FP_EXCLUDE_FROM_POS_FILES | pcbnew.FP_EXCLUDE_FROM_BOM)
    add_fp_rect(fp, -3.15, -0.70, 3.15, 0.70, pcbnew.F_Fab, 0.10)
    add_fp_rect(fp, -3.30, -0.85, 3.30, 0.85, pcbnew.F_CrtYd, 0.05)
    for i in range(5):
        x = -2.54 + i * 1.27
        make_smd_pad(
            fp,
            str(i + 1),
            x,
            0.0,
            0.85,
            1.20,
            layer=pcbnew.F_Cu,
            shape=pcbnew.PAD_SHAPE_OVAL,
            paste=False,
            mask=True,
        )
    return fp


def build_keystone_110_fp(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """Keystone 110TR 3.5 x 3.5 x 3.2 mm SMD side-rim leaf contact on B.Cu."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("FindFamily", "Keystone_110_3.5x3.5mm"))
    fp.SetLayer(pcbnew.B_Cu)
    fp.SetAttributes(pcbnew.FP_SMD)
    add_fp_rect(fp, -1.75, -1.75, 1.75, 1.75, pcbnew.B_Fab, 0.10)
    add_fp_rect(fp, -1.90, -1.90, 1.90, 1.90, pcbnew.B_CrtYd, 0.05)
    make_smd_pad(
        fp,
        "1",
        0.0,
        0.0,
        3.50,
        3.50,
        layer=pcbnew.B_Cu,
        shape=pcbnew.PAD_SHAPE_ROUNDRECT,
        paste=True,
        mask=True,
        rratio=0.20,
    )
    return fp


def build_cr2032_neg_fp(board: pcbnew.BOARD) -> pcbnew.FOOTPRINT:
    """CR2032 14.0 mm dia ENIG negative contact pad on B.Cu."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("FindFamily", "CR2032_NegPad_14mm"))
    fp.SetLayer(pcbnew.B_Cu)
    fp.SetAttributes(pcbnew.FP_EXCLUDE_FROM_POS_FILES | pcbnew.FP_EXCLUDE_FROM_BOM)
    add_fp_circle(fp, 0.0, 0.0, 10.0, pcbnew.B_Fab, 0.15)  # 20.0 mm CR2032 cell outline
    add_fp_circle(fp, 0.0, 0.0, 7.2, pcbnew.B_CrtYd, 0.05)
    make_smd_pad(
        fp,
        "1",
        0.0,
        0.0,
        14.00,
        14.00,
        layer=pcbnew.B_Cu,
        shape=pcbnew.PAD_SHAPE_CIRCLE,
        paste=False,
        mask=True,
    )
    return fp


def build_antenna_feed_fp(board: pcbnew.BOARD, name: str, sx: float, sy: float) -> pcbnew.FOOTPRINT:
    """Explicit copper feed launch pad for certified PCB antenna (WB003 / JS-1055)."""
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID("FindFamily", name))
    fp.SetAttributes(pcbnew.FP_EXCLUDE_FROM_POS_FILES | pcbnew.FP_EXCLUDE_FROM_BOM)
    add_fp_rect(fp, -sx / 2 - 0.15, -sy / 2 - 0.15, sx / 2 + 0.15, sy / 2 + 0.15, pcbnew.F_CrtYd, 0.05)
    make_smd_pad(
        fp,
        "1",
        0.0,
        0.0,
        sx,
        sy,
        layer=pcbnew.F_Cu,
        shape=pcbnew.PAD_SHAPE_RECT,
        paste=False,
        mask=False,  # unmasked RF launch pad
    )
    return fp


def load_kicad_fp(board: pcbnew.BOARD, lib: str, name: str) -> pcbnew.FOOTPRINT:
    fp = pcbnew.FootprintLoad(f"{FP_LIB_BASE}/{lib}", name)
    if fp is None:
        raise RuntimeError(f"Failed to load footprint {lib}/{name}")
    fp.SetParent(board)
    # Strip F.SilkS lines that are too close to pads on fine-pitch/dense parts to prevent silkscreen-over-pad DRC warnings
    if name in (
        "WSON-10-1EP_2.5x2.5mm_P0.5mm_EP1.2x2mm",
        "QFN-16-1EP_3x3mm_P0.5mm_EP1.7x1.7mm",
        "C_0402_1005Metric",
        "R_0402_1005Metric",
        "C_0603_1608Metric",
        "C_1206_3216Metric",
        "L_Murata_DFE201610P",
        "SOT-23",
    ):
        to_remove = [g for g in fp.GraphicalItems() if g.GetLayer() == pcbnew.F_SilkS]
        for g in to_remove:
            fp.Remove(g)
        # Keep clean pin-1 dot on ICs/transistors well outside pads
        if name.startswith("WSON-10"):
            add_fp_circle(fp, -1.75, -1.35, 0.12, pcbnew.F_SilkS, 0.12)
        elif name.startswith("QFN-16"):
            add_fp_circle(fp, -1.75, -1.75, 0.12, pcbnew.F_SilkS, 0.12)
        elif name == "SOT-23":
            add_fp_circle(fp, -1.55, -1.45, 0.08, pcbnew.F_SilkS, 0.10)
    return fp


def circle_poly(cx: float, cy: float, r: float, n: int = 72) -> list[tuple[float, float]]:
    return [
        (cx + r * math.cos(2 * math.pi * i / n), cy + r * math.sin(2 * math.pi * i / n))
        for i in range(n)
    ]


def clip_rect_to_circle(
    x0: float, y0: float, x1: float, y1: float, cx: float, cy: float, r: float, n_arc: int = 24
) -> list[tuple[float, float]]:
    """Return a clean polygon for the intersection of rectangle [x0,x1]x[y0,y1] with circle (cx,cy,r)."""
    # Sample perimeter densely and filter/project onto circle boundary
    pts: list[tuple[float, float]] = []
    # Build polygon by clipping circle polygon against the 4 half-planes (Sutherland-Hodgman)
    poly = circle_poly(cx, cy, r, n=128)

    def clip_edge(
        p_list: list[tuple[float, float]], inside_fn, intersect_fn
    ) -> list[tuple[float, float]]:
        if not p_list:
            return []
        out: list[tuple[float, float]] = []
        prev = p_list[-1]
        prev_in = inside_fn(prev)
        for curr in p_list:
            curr_in = inside_fn(curr)
            if curr_in:
                if not prev_in:
                    out.append(intersect_fn(prev, curr))
                out.append(curr)
            elif prev_in:
                out.append(intersect_fn(prev, curr))
            prev, prev_in = curr, curr_in
        return out

    def ix_x(a, b, xv):
        t = (xv - a[0]) / (b[0] - a[0])
        return (xv, a[1] + t * (b[1] - a[1]))

    def ix_y(a, b, yv):
        t = (yv - a[1]) / (b[1] - a[1])
        return (a[0] + t * (b[0] - a[0]), yv)

    poly = clip_edge(poly, lambda p: p[0] >= x0, lambda a, b: ix_x(a, b, x0))
    poly = clip_edge(poly, lambda p: p[0] <= x1, lambda a, b: ix_x(a, b, x1))
    poly = clip_edge(poly, lambda p: p[1] >= y0, lambda a, b: ix_y(a, b, y0))
    poly = clip_edge(poly, lambda p: p[1] <= y1, lambda a, b: ix_y(a, b, y1))
    return poly


def add_keepout_zone(
    board: pcbnew.BOARD,
    pts_mm: list[tuple[float, float]],
    layers: list[int],
    no_tracks: bool = True,
    no_vias: bool = True,
    no_pads: bool = True,
    no_pour: bool = True,
    no_footprints: bool = False,
) -> pcbnew.ZONE:
    z = pcbnew.ZONE(board)
    lset = pcbnew.LSET()
    for lyr in layers:
        lset.AddLayer(lyr)
    z.SetLayerSet(lset)
    z.SetIsRuleArea(True)
    z.SetDoNotAllowTracks(no_tracks)
    z.SetDoNotAllowVias(no_vias)
    z.SetDoNotAllowPads(no_pads)
    z.SetDoNotAllowCopperPour(no_pour)
    z.SetDoNotAllowFootprints(no_footprints)
    outline = z.Outline()
    outline.NewOutline()
    for x, y in pts_mm:
        outline.Append(mm(x), mm(y))
    board.Add(z)
    return z


def add_copper_zone(
    board: pcbnew.BOARD,
    net: pcbnew.NETINFO_ITEM,
    layer: int,
    pts_mm: list[tuple[float, float]],
    priority: int = 0,
    clearance_mm: float = 0.15,
    min_width_mm: float = 0.15,
    thermal_gap_mm: float = 0.20,
    thermal_bridge_mm: float = 0.25,
) -> pcbnew.ZONE:
    z = pcbnew.ZONE(board)
    z.SetNet(net)
    z.SetLayer(layer)
    z.SetAssignedPriority(priority)
    z.SetLocalClearance(mm(clearance_mm))
    z.SetMinThickness(mm(min_width_mm))
    z.SetThermalReliefGap(mm(thermal_gap_mm))
    z.SetThermalReliefSpokeWidth(mm(thermal_bridge_mm))
    z.SetPadConnection(pcbnew.ZONE_CONNECTION_THERMAL)
    z.SetIslandRemovalMode(pcbnew.ISLAND_REMOVAL_MODE_ALWAYS)
    outline = z.Outline()
    outline.NewOutline()
    for x, y in pts_mm:
        outline.Append(mm(x), mm(y))
    board.Add(z)
    return z


def add_track(
    board: pcbnew.BOARD,
    net: pcbnew.NETINFO_ITEM,
    layer: int,
    x0: float,
    y0: float,
    x1: float,
    y1: float,
    width_mm: float,
    locked: bool = False,
) -> pcbnew.PCB_TRACK:
    tr = pcbnew.PCB_TRACK(board)
    tr.SetNet(net)
    tr.SetLayer(layer)
    tr.SetStart(pt(x0, y0))
    tr.SetEnd(pt(x1, y1))
    tr.SetWidth(mm(width_mm))
    tr.SetLocked(locked)
    board.Add(tr)
    return tr


def add_via(
    board: pcbnew.BOARD,
    net: pcbnew.NETINFO_ITEM,
    x: float,
    y: float,
    size_mm: float = 0.40,
    drill_mm: float = 0.20,
    locked: bool = False,
) -> pcbnew.PCB_VIA:
    via = pcbnew.PCB_VIA(board)
    via.SetNet(net)
    via.SetPosition(pt(x, y))
    via.SetWidth(mm(size_mm))
    via.SetDrill(mm(drill_mm))
    via.SetViaType(pcbnew.VIATYPE_THROUGH)
    via.SetLayerPair(pcbnew.F_Cu, pcbnew.B_Cu)
    via.SetLocked(locked)
    board.Add(via)
    return via


def pad_world_xy(fp: pcbnew.FOOTPRINT, pad_num: str) -> tuple[float, float]:
    for p in fp.Pads():
        if p.GetNumber() == pad_num:
            pos = p.GetPosition()
            return pos.x / MM, pos.y / MM
    raise KeyError(f"{fp.GetReference()}.{pad_num} not found")


def assign_nets(
    fp: pcbnew.FOOTPRINT, net_map: dict[str, str], nets: dict[str, pcbnew.NETINFO_ITEM]
) -> None:
    for pad in fp.Pads():
        pnum = pad.GetNumber()
        if pnum in net_map:
            pad.SetNet(nets[net_map[pnum]])


def fp_rotated_rect_corners(
    x: float, y: float, hx: float, hy: float, deg: float
) -> list[tuple[float, float]]:
    rad = math.radians(-deg)  # KiCad positive rotation is CCW on Y-down screen
    c, s = math.cos(rad), math.sin(rad)
    return [
        (x + sx * hx * c - sy * hy * s, y + sx * hx * s + sy * hy * c)
        for sx, sy in ((-1, -1), (1, -1), (1, 1), (-1, 1))
    ]


def polys_overlap(a: list[tuple[float, float]], b: list[tuple[float, float]], eps: float = 0.005) -> bool:
    """Separating Axis Theorem (SAT) overlap test for two convex polygons."""
    for poly in (a, b):
        n = len(poly)
        for i in range(n):
            p1, p2 = poly[i], poly[(i + 1) % n]
            ax, ay = -(p2[1] - p1[1]), (p2[0] - p1[0])
            norm = math.hypot(ax, ay)
            if norm < 1e-9:
                continue
            ax, ay = ax / norm, ay / norm
            pa = [p[0] * ax + p[1] * ay for p in a]
            pb = [p[0] * ax + p[1] * ay for p in b]
            if max(pa) <= min(pb) + eps or max(pb) <= min(pa) + eps:
                return False
    return True


def check_courtyards_and_edges(board: pcbnew.BOARD) -> None:
    """Verify zero courtyard overlaps (exact rotated OBBs) and all pads/courtyards inside R=14.5 mm."""
    polys: dict[int, list[tuple[str, list[tuple[float, float]]]]] = {pcbnew.F_Cu: [], pcbnew.B_Cu: []}
    errors: list[str] = []

    for fp in board.GetFootprints():
        ref = fp.GetReference()
        lyr = fp.GetLayer()
        cy_lyr = pcbnew.F_CrtYd if lyr == pcbnew.F_Cu else pcbnew.B_CrtYd
        pos = fp.GetPosition()
        fx, fy = pos.x / MM, pos.y / MM
        deg = fp.GetOrientationDegrees()
        # Temporarily measure unrotated local courtyard bbox by rotating points back
        # Use KiCad's exact world-space geometry for courtyard segments/rects/circles
        pts_world = []
        for gi in fp.GraphicalItems():
            if gi.GetLayer() == cy_lyr:
                sh = gi.GetShape()
                if sh == pcbnew.SHAPE_T_CIRCLE:
                    r = gi.GetRadius() / MM
                    pts_world += [(fx - r, fy - r), (fx + r, fy - r), (fx + r, fy + r), (fx - r, fy + r)]
                elif sh == pcbnew.SHAPE_T_RECT and hasattr(gi, "GetRectCorners"):
                    for c_pt in gi.GetRectCorners():
                        pts_world.append((c_pt.x / MM, c_pt.y / MM))
                else:
                    for p_v in (gi.GetStart(), gi.GetEnd()):
                        pts_world.append((p_v.x / MM, p_v.y / MM))
        if pts_world:
            # Project onto footprint local axes to get exact tight rotated OBB
            rad_f = math.radians(-deg)
            ux, uy = math.cos(rad_f), math.sin(rad_f)
            vx, vy = -uy, ux
            us = [(px - fx) * ux + (py - fy) * uy for px, py in pts_world]
            vs = [(px - fx) * vx + (py - fy) * vy for px, py in pts_world]
            u0, u1, v0, v1 = min(us), max(us), min(vs), max(vs)
            corners = [
                (fx + u * ux + v * vx, fy + u * uy + v * vy)
                for u, v in ((u0, v0), (u1, v0), (u1, v1), (u0, v1))
            ]
            polys[lyr].append((ref, corners))
            if ref != "BT1_NEG":
                for cx_p, cy_p in corners:
                    r = math.hypot(cx_p - CX, cy_p - CY)
                    if r > BOARD_R - 0.05:
                        errors.append(
                            f"COURTYARD EDGE: {ref} corner ({cx_p:.2f},{cy_p:.2f}) r={r:.2f} > {BOARD_R-0.05:.2f}"
                        )
        # Check every copper pad strictly inside R = BOARD_R - 0.30
        for p in fp.Pads():
            if not p.GetNumber():
                continue
            ppos = p.GetPosition()
            px, py = ppos.x / MM, ppos.y / MM
            psz = p.GetSize()
            hx, hy = psz.x / (2 * MM), psz.y / (2 * MM)
            pdeg = p.GetOrientationDegrees()
            if p.GetShape() == pcbnew.PAD_SHAPE_CIRCLE:
                r = math.hypot(px - CX, py - CY) + hx
                if r > BOARD_R - 0.30:
                    errors.append(f"PAD EDGE: {ref}.{p.GetNumber()} r={r:.2f} > {BOARD_R-0.30:.2f}")
            else:
                for cpx, cpy in fp_rotated_rect_corners(px, py, hx, hy, pdeg):
                    r = math.hypot(cpx - CX, cpy - CY)
                    if r > BOARD_R - 0.30:
                        errors.append(
                            f"PAD EDGE: {ref}.{p.GetNumber()} ({cpx:.2f},{cpy:.2f}) r={r:.2f} > {BOARD_R-0.30:.2f}"
                        )

    for lyr, plist in polys.items():
        for i in range(len(plist)):
            r1, pa = plist[i]
            for j in range(i + 1, len(plist)):
                r2, pb = plist[j]
                if polys_overlap(pa, pb):
                    errors.append(
                        f"OVERLAP ({'F' if lyr==pcbnew.F_Cu else 'B'}): {r1} vs {r2}"
                    )

    if errors:
        print("GEOMETRY CHECK FAILURES:")
        for e in errors:
            print("  !", e)
        sys.exit(2)
    print(f"Geometry check PASSED: {len(board.GetFootprints())} footprints, 0 overlaps, 0 edge violations.")


def write_kicad_pro(pro_path: Path) -> None:
    """Write a clean KiCad 8 .kicad_pro with JLCPCB 4-layer design rules (no comments)."""
    pro = {
        "board": {
            "3dviewports": [],
            "design_settings": {
                "defaults": {
                    "board_outline_line_width": 0.15,
                    "copper_line_width": 0.15,
                    "copper_text_size_h": 1.0,
                    "copper_text_size_v": 1.0,
                    "copper_text_thickness": 0.15,
                    "silk_line_width": 0.12,
                    "silk_text_size_h": 0.6,
                    "silk_text_size_v": 0.6,
                    "silk_text_thickness": 0.12,
                },
                "rules": {
                    "min_clearance": 0.11,
                    "min_copper_edge_clearance": 0.30,
                    "min_hole_clearance": 0.20,
                    "min_hole_to_hole": 0.25,
                    "min_microvia_diameter": 0.20,
                    "min_microvia_drill": 0.10,
                    "min_silk_clearance": 0.10,
                    "min_text_height": 0.50,
                    "min_text_thickness": 0.08,
                    "min_through_hole_diameter": 0.15,
                    "min_track_width": 0.10,
                    "min_via_annular_width": 0.08,
                    "min_via_diameter": 0.35,
                    "solder_mask_clearance": 0.05,
                    "solder_mask_min_width": 0.0,
                },
                "rule_severities": {
                    "silk_over_copper": "warning",
                    "silk_overlap": "warning",
                    "silk_edge_clearance": "warning",
                    "courtyards_overlap": "error",
                    "copper_edge_clearance": "error",
                    "clearance": "error",
                    "shorting_items": "error",
                    "unconnected_items": "error",
                    "tracks_crossing": "error",
                    "track_dangling": "error",
                    "via_dangling": "error",
                    "zone_has_empty_net": "error",
                    "starved_thermal": "warning",
                },
            },
            "layer_presets": [],
        },
        "meta": {"filename": pro_path.name, "version": 1},
        "net_settings": {
            "classes": [
                {
                    "bus_width": 12,
                    "clearance": 0.12,
                    "diff_pair_gap": 0.15,
                    "diff_pair_via_gap": 0.25,
                    "diff_pair_width": 0.15,
                    "line_style": 0,
                    "microvia_diameter": 0.3,
                    "microvia_drill": 0.1,
                    "name": "Default",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": 0.13,
                    "via_diameter": 0.40,
                    "via_drill": 0.20,
                    "wire_width": 6,
                },
                {
                    "bus_width": 12,
                    "clearance": 0.14,
                    "diff_pair_gap": 0.20,
                    "diff_pair_via_gap": 0.25,
                    "diff_pair_width": 0.20,
                    "line_style": 0,
                    "microvia_diameter": 0.3,
                    "microvia_drill": 0.1,
                    "name": "Power",
                    "pcb_color": "rgba(0, 0, 0, 0.000)",
                    "schematic_color": "rgba(0, 0, 0, 0.000)",
                    "track_width": 0.25,
                    "via_diameter": 0.40,
                    "via_drill": 0.20,
                    "wire_width": 6,
                },
            ],
            "meta": {"version": 3},
            "netclass_assignments": {
                "+3V0_RAIL": ["Power"],
                "VBAT_RAW": ["Power"],
                "BUCK_LX1": ["Power"],
                "BUCK_LX2": ["Power"],
                "PIEZO_OUT_P": ["Power"],
                "PIEZO_OUT_N": ["Power"],
            },
        },
    }
    pro_path.write_text(json.dumps(pro, indent=2) + "\n", encoding="utf-8")


def build_board(pcb_path: Path) -> pcbnew.BOARD:
    board = pcbnew.NewBoard(str(pcb_path))
    board.SetCopperLayerCount(4)

    # Configure board design settings (JLCPCB 4-layer 0.8 mm)
    ds = board.GetDesignSettings()
    ds.SetBoardThickness(mm(0.80))
    ds.SetAuxOrigin(pt(CX, CY))
    ds.SetGridOrigin(pt(CX, CY))
    ds.m_MinClearance = mm(0.11)
    ds.m_TrackMinWidth = mm(0.10)
    ds.m_ViasMinSize = mm(0.35)
    ds.m_ViasMinAnnularWidth = mm(0.08)
    ds.m_MinThroughDrill = mm(0.15)
    ds.m_CopperEdgeClearance = mm(0.30)
    ds.m_HoleClearance = mm(0.20)
    ds.m_HoleToHoleMin = mm(0.25)
    ds.m_SolderMaskMargin = mm(0.05)
    ds.m_SolderMaskMinWidth = mm(0.0)
    ds.m_SilkClearance = mm(0.10)
    ds.m_MinSilkTextHeight = mm(0.50)
    ds.m_MinSilkTextThickness = mm(0.08)

    # Configure default netclass for Freerouting DSN export
    default_nc = ds.m_NetSettings.m_DefaultNetClass
    default_nc.SetClearance(mm(0.12))
    default_nc.SetTrackWidth(mm(0.13))
    default_nc.SetViaDiameter(mm(0.40))
    default_nc.SetViaDrill(mm(0.20))

    # Add nets
    nets: dict[str, pcbnew.NETINFO_ITEM] = {}
    for i, name in enumerate(NET_NAMES, start=1):
        ni = pcbnew.NETINFO_ITEM(board, name, i)
        board.Add(ni)
        nets[name] = ni

    # Circular board outline (Edge.Cuts): 29.0 mm diameter (R = 14.5 mm)
    edge = pcbnew.PCB_SHAPE(board)
    edge.SetShape(pcbnew.SHAPE_T_CIRCLE)
    edge.SetCenter(pt(CX, CY))
    edge.SetEnd(pt(CX + BOARD_R, CY))
    edge.SetLayer(pcbnew.Edge_Cuts)
    edge.SetWidth(mm(0.15))
    board.Add(edge)

    # ------------------------------------------------------------------
    # Antenna keep-outs & Murata AN-ZZ2AB-001 s7 L2 (In1.Cu) RF voids
    # ------------------------------------------------------------------
    # 1) North UWB (WB003) antenna keep-out:
    #    - All-layer keepout over radiator area (kx = 94.7..107.0, ky = 85.5..91.8, clear of J1 NW pogo pads)
    #    - Inner+Bottom keepout extending to ky = 93.0 (clears metal under feed pad too)
    uwb_all = clip_rect_to_circle(94.7, 85.5, 107.0, 91.8, CX, CY, BOARD_R - 0.35)
    add_keepout_zone(
        board,
        uwb_all,
        [pcbnew.F_Cu, pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu],
        no_tracks=True,
        no_vias=True,
        no_pads=True,
        no_pour=True,
    )
    uwb_sub = clip_rect_to_circle(94.7, 91.8, 107.0, 93.0, CX, CY, BOARD_R - 0.35)
    add_keepout_zone(
        board,
        uwb_sub,
        [pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu],
        no_tracks=True,
        no_vias=True,
        no_pads=True,
        no_pour=True,
    )

    # 2) East BLE (JS-1055) antenna keep-out (90 deg orthogonal to North UWB):
    #    - All-layer keepout over radiator area (kx = 110.2..114.5, ky = 93.5..103.5)
    #    - Inner+Bottom keepout extending to kx = 109.0 (clears metal under feed pad)
    ble_all = clip_rect_to_circle(110.2, 93.5, 114.5, 103.5, CX, CY, BOARD_R - 0.35)
    add_keepout_zone(
        board,
        ble_all,
        [pcbnew.F_Cu, pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu],
        no_tracks=True,
        no_vias=True,
        no_pads=True,
        no_pour=True,
    )
    ble_sub = clip_rect_to_circle(109.0, 93.5, 110.2, 103.5, CX, CY, BOARD_R - 0.35)
    add_keepout_zone(
        board,
        ble_sub,
        [pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu],
        no_tracks=True,
        no_vias=True,
        no_pads=True,
        no_pour=True,
    )

    # 3) Murata AN-ZZ2AB-001 s7 MANDATORY L2 (In1.Cu) GND void beneath 50-ohm RF microstrips
    #    so reference ground sits >= 0.45 mm below F.Cu (on In2.Cu at 0.545 mm / B.Cu at 0.76 mm).
    #    Tightly hugs the 50-ohm microstrips so adjacent shunt-cap GND pads & U1 GND pins drop vias freely.
    uwb_l2_void = [
        (94.00, 92.80),
        (97.35, 92.80),
        (97.35, 94.30),
        (94.75, 94.30),
        (94.75, 96.15),
        (94.00, 96.15),
    ]
    add_keepout_zone(
        board,
        uwb_l2_void,
        [pcbnew.In1_Cu],
        no_tracks=True,
        no_vias=True,
        no_pads=True,
        no_pour=True,
    )
    ble_l2_void = [(104.30, 94.05), (109.10, 94.05), (109.10, 95.05), (104.30, 95.05)]
    add_keepout_zone(
        board,
        ble_l2_void,
        [pcbnew.In1_Cu],
        no_tracks=True,
        no_vias=True,
        no_pads=True,
        no_pour=True,
    )

    # 4) Murata AN-ZZ2AB-001 s7 MANDATORY F.Mask opening strictly over the 6.5/8 GHz UWB 50-ohm feed segment
    #    (sized strictly inside the UWB_RF1_ANT microstrip between R_RF2.2 and ANT1 so it never bridges GND!)
    mask_open = pcbnew.PCB_SHAPE(board)
    mask_open.SetShape(pcbnew.SHAPE_T_RECT)
    mask_open.SetStart(pt(96.55, 92.85))
    mask_open.SetEnd(pt(96.95, 93.45))
    mask_open.SetLayer(pcbnew.F_Mask)
    mask_open.SetWidth(mm(0.02))
    mask_open.SetFilled(True)
    board.Add(mask_open)

    # Silkscreen annotations inside safe areas (clear of pads and board edge)
    def add_silk_text(txt: str, x: float, y: float, angle: float = 0.0, layer: int = pcbnew.F_SilkS):
        t = pcbnew.PCB_TEXT(board)
        t.SetText(txt)
        t.SetPosition(pt(x, y))
        t.SetLayer(layer)
        t.SetTextSize(pt(0.60, 0.60))
        t.SetTextThickness(mm(0.12))
        t.SetTextAngleDegrees(angle)
        if layer == pcbnew.B_SilkS:
            t.SetMirrored(True)
        board.Add(t)

    add_silk_text("ANT1 WB003", 100.0, 88.8, 0.0, pcbnew.F_SilkS)
    add_silk_text("ANT2 BLE", 111.7, 98.5, 90.0, pcbnew.F_SilkS)

    # ------------------------------------------------------------------
    # Component Placement (all coordinates verified against airtag_shell.scad)
    # ------------------------------------------------------------------
    fps: dict[str, pcbnew.FOOTPRINT] = {}

    def place(
        ref: str,
        val: str,
        fp: pcbnew.FOOTPRINT,
        x: float,
        y: float,
        rot: float,
        net_map: dict[str, str],
        bottom: bool = False,
        dnp: bool = False,
    ) -> pcbnew.FOOTPRINT:
        fp.SetPosition(pt(x, y))
        fp.SetOrientationDegrees(rot)
        configure_fp_text(fp, ref, val, bottom=bottom)
        if dnp:
            fp.SetDNP(True)
            fp.SetExcludedFromPosFiles(True)
            fp.SetExcludedFromBOM(True)
        assign_nets(fp, net_map, nets)
        board.Add(fp)
        fps[ref] = fp
        return fp

    # U1: Murata Type 2AB (180 deg aligns VDD->West, ANT1->NW/North, BT_ANT->NE/East, SWD->North/NW, Piezo/Btn->South)
    place("U1", "LBUA5QJ2AB-828", build_type2ab_fp(board), 100.00, 99.00, 180.0, TYPE2AB_NETS)

    # Fixed mechanical components matching airtag_shell.scad EXACTLY:
    # BZ1: [0, -8.4] -> (100.00, 108.40)
    place(
        "BZ1",
        "PKMCS0909E4000-R1",
        load_kicad_fp(board, "Buzzer_Beeper.pretty", "Buzzer_Murata_PKMCS0909E"),
        100.00,
        108.40,
        0.0,
        {"1": "PIEZO_OUT_P", "2": "PIEZO_OUT_N"},
    )
    # SW1: [+7.2, -2.4] -> (107.20, 102.40), rot 90 keeps X within 105.52..108.88 (clear of U1 and BLE keepout!)
    place(
        "SW1",
        "B3U-1000P",
        load_kicad_fp(board, "Button_Switch_SMD.pretty", "SW_SPST_B3U-1000P"),
        107.20,
        102.40,
        90.0,
        {"1": "BTN_PAIR", "2": "GND"},
    )
    # BT1_NEG: [-1.0, -3.0] -> (99.00, 103.00) on B.Cu
    place(
        "BT1_NEG",
        "CR2032_NEG_ENIG_14mm",
        build_cr2032_neg_fp(board),
        99.00,
        103.00,
        0.0,
        {"1": "GND"},
        bottom=True,
    )
    # BT1_POS: [+9.77, -5.89] -> (109.77, 105.89) on B.Cu
    place(
        "BT1_POS",
        "Keystone_110TR",
        build_keystone_110_fp(board),
        109.77,
        105.89,
        0.0,
        {"1": "VBAT_RAW"},
        bottom=True,
    )

    # U4: PAM8904JER (U-QFN3030-16 3x3mm) in SE quadrant beside BZ1 & SW1
    place(
        "U4",
        "PAM8904JER",
        load_kicad_fp(board, "Package_DFN_QFN.pretty", "QFN-16-1EP_3x3mm_P0.5mm_EP1.7x1.7mm"),
        107.50,
        107.00,
        0.0,
        {
            "1": "PIEZO_EN",
            "2": "PIEZO_EN",
            "3": "PIEZO_PWM",
            "5": "PAM_CN1",
            "6": "GND",
            "7": "PIEZO_OUT_N",
            "9": "PIEZO_OUT_P",
            "10": "PAM_CN2",
            "11": "PAM_CP1",
            "13": "PAM_VOUT",
            "14": "PAM_CP2",
            "15": "+3V0_RAIL",
            "17": "GND",
        },
    )
    # PAM8904 charge-pump & bypass caps
    place(
        "C10",
        "1uF_25V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        106.35,
        109.68,
        0.0,
        {"1": "PAM_CP1", "2": "PAM_CN1"},
    )
    place(
        "C11",
        "1uF_25V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        108.35,
        109.68,
        0.0,
        {"1": "PAM_CP2", "2": "PAM_CN2"},
    )
    place(
        "C12",
        "2.2uF_16V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0603_1608Metric"),
        110.50,
        105.40,
        90.0,
        {"1": "PAM_VOUT", "2": "GND"},
    )
    place(
        "C13",
        "2.2uF_16V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0603_1608Metric"),
        106.85,
        111.00,
        0.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )

    # North UWB RF pi-match + ANT1 feed + ANT2 49.9R termination
    # C_UWB1 pad 1 (UWB_RF1_IN) on East (+X) facing R_RF2, pad 2 (GND) on West (-X) outside L2 void
    place(
        "C_UWB1",
        "DNP",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        94.25,
        93.80,
        180.0,
        {"1": "UWB_RF1_IN", "2": "GND"},
        dnp=True,
    )
    place(
        "R_RF2",
        "0R",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        96.25,
        93.80,
        0.0,
        {"1": "UWB_RF1_IN", "2": "UWB_RF1_ANT"},
    )
    place(
        "C_UWB2",
        "DNP",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        98.25,
        93.80,
        0.0,
        {"1": "UWB_RF1_ANT", "2": "GND"},
        dnp=True,
    )
    place(
        "ANT1",
        "WB003_UWB_FEED",
        build_antenna_feed_fp(board, "WB003_Feed", 1.00, 0.80),
        96.75,
        92.40,
        0.0,
        {"1": "UWB_RF1_ANT"},
    )
    place(
        "R_TERM",
        "49.9R_1%",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        100.30,
        93.80,
        0.0,
        {"1": "UWB_RF2_TERM", "2": "GND"},
    )

    # East BLE RF pi-match + ANT2 feed
    # Both shunt caps sit North of the y=94.55 RF line: pad 1 (RF) South, pad 2 (GND) North outside L2 void!
    place(
        "C_BT1",
        "DNP",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        106.00,
        93.10,
        90.0,
        {"1": "BLE_RF_IN", "2": "GND"},
        dnp=True,
    )
    place(
        "R_RF1",
        "0R",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        107.45,
        94.55,
        0.0,
        {"1": "BLE_RF_IN", "2": "BLE_RF_ANT"},
    )
    place(
        "C_BT2",
        "DNP",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        108.45,
        93.10,
        90.0,
        {"1": "BLE_RF_ANT", "2": "GND"},
        dnp=True,
    )
    place(
        "ANT2",
        "JS1055_BLE_FEED",
        build_antenna_feed_fp(board, "JS1055_Feed", 0.80, 1.00),
        109.50,
        94.55,
        0.0,
        {"1": "BLE_RF_ANT"},
    )

    # Q1 (BSS138 N-FET) on East strip directly beside U1.6 (VBAT_SENSE_EN)
    place(
        "Q1",
        "BSS138",
        load_kicad_fp(board, "Package_TO_SOT_SMD.pretty", "SOT-23"),
        107.25,
        97.90,
        90.0,
        {"1": "VBAT_SENSE_EN", "2": "GND", "3": "VBAT_PFET_G"},
    )

    # West Power Supply Cluster: U2 (TPS63900DSKR) rotated 180 so LX1/LX2/VIN/VOUT face L1 & C5/C6
    place(
        "U2",
        "TPS63900DSKR",
        load_kicad_fp(board, "Package_SON.pretty", "WSON-10-1EP_2.5x2.5mm_P0.5mm_EP1.2x2mm"),
        90.65,
        99.45,
        180.0,
        {
            "1": "VBAT_RAW",
            "2": "VBAT_RAW",
            "3": "BUCK_CFG1",
            "4": "BUCK_CFG2",
            "5": "BUCK_CFG3",
            "6": "+3V0_RAIL",
            "7": "BUCK_LX2",
            "8": "GND",
            "9": "BUCK_LX1",
            "10": "VBAT_RAW",
            "11": "GND",
        },
    )
    place(
        "L1",
        "2.2uH",
        load_kicad_fp(board, "Inductor_SMD.pretty", "L_Murata_DFE201610P"),
        87.45,
        99.45,
        0.0,
        {"1": "BUCK_LX1", "2": "BUCK_LX2"},
    )
    place(
        "C5",
        "22uF_6.3V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0603_1608Metric"),
        87.60,
        97.10,
        0.0,
        {"1": "VBAT_RAW", "2": "GND"},
    )
    place(
        "C6",
        "22uF_6.3V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0603_1608Metric"),
        91.35,
        97.10,
        0.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )
    place(
        "R5",
        "20.5k_1%",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        92.55,
        95.75,
        0.0,
        {"1": "BUCK_CFG1", "2": "GND"},
    )
    place(
        "R6",
        "1.87k_1%",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        90.55,
        95.75,
        0.0,
        {"1": "BUCK_CFG2", "2": "GND"},
    )
    place(
        "R7",
        "13.3k_1%",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        88.55,
        95.75,
        0.0,
        {"1": "BUCK_CFG3", "2": "GND"},
    )

    # Local 100nF decoupling right beside U1 VDD pins (43/44/46 on U1 West edge)
    place(
        "C7",
        "100nF",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        93.80,
        97.35,
        90.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )
    place(
        "C8",
        "100nF",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        93.80,
        99.25,
        90.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )
    place(
        "C9",
        "100nF",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_0402_1005Metric"),
        93.80,
        101.55,
        90.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )

    # 4x 100uF 1206 MLCC Pulse Reservoir Bank
    place(
        "C1",
        "100uF_6.3V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_1206_3216Metric"),
        92.20,
        103.65,
        0.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )
    place(
        "C2",
        "100uF_6.3V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_1206_3216Metric"),
        92.20,
        106.10,
        0.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )
    place(
        "C3",
        "100uF_6.3V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_1206_3216Metric"),
        92.20,
        108.55,
        0.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )
    place(
        "C4",
        "100uF_6.3V",
        load_kicad_fp(board, "Capacitor_SMD.pretty", "C_1206_3216Metric"),
        90.80,
        94.08,
        0.0,
        {"1": "+3V0_RAIL", "2": "GND"},
    )

    # High-side gated VBAT divider: Q2 (AO3401A P-FET), R_PU (1M), R3/R4 (100k)
    place(
        "Q2",
        "AO3401A",
        load_kicad_fp(board, "Package_TO_SOT_SMD.pretty", "SOT-23"),
        88.10,
        102.95,
        90.0,
        {"1": "VBAT_PFET_G", "2": "VBAT_RAW", "3": "VBAT_DIV_TOP"},
    )
    place(
        "R_PU",
        "1M_1%",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        88.45,
        105.45,
        0.0,
        {"1": "VBAT_RAW", "2": "VBAT_PFET_G"},
    )
    place(
        "R3",
        "100k_1%",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        88.70,
        106.50,
        0.0,
        {"1": "VBAT_DIV_TOP", "2": "VBAT_DIV_MID"},
    )
    place(
        "R4",
        "100k_1%",
        load_kicad_fp(board, "Resistor_SMD.pretty", "R_0402_1005Metric"),
        89.20,
        108.05,
        90.0,
        {"1": "VBAT_DIV_MID", "2": "GND"},
    )

    # J1: 5-pad 1.27 mm SWD pogo edge in NW quadrant (exact fit clear of C4 & edge)
    place(
        "J1",
        "SWD_POGO_5P",
        build_pogo_5p_fp(board),
        91.75,
        90.30,
        32.0,
        {"1": "SWD_DIO", "2": "SWD_CLK", "3": "N_RESET", "4": "+3V0_RAIL", "5": "GND"},
    )

    # Run mathematical courtyard & edge clearance verification before routing
    check_courtyards_and_edges(board)

    # ------------------------------------------------------------------
    # Copper Zones:
    #   In1.Cu = GND plane (automatically voided under antennas & 50-ohm RF lines)
    #   In2.Cu = +3V0_RAIL plane (priority 0) + dedicated RF GND reference islands (priority 1)
    # ------------------------------------------------------------------
    zone_outline = circle_poly(CX, CY, BOARD_R - 0.35, n=96)
    add_copper_zone(board, nets["GND"], pcbnew.In1_Cu, zone_outline, priority=0)
    add_copper_zone(board, nets["+3V0_RAIL"], pcbnew.In2_Cu, zone_outline, priority=0)
    # Dedicated In2.Cu GND reference islands directly beneath the two 50-ohm RF corridors (priority 1),
    # extended slightly beyond the L2 void edges so dedicated GND stitching vias tie them solidly to In1.Cu GND!
    uwb_l3_gnd = [
        (93.40, 92.80),
        (99.20, 92.80),
        (99.20, 94.40),
        (94.80, 94.40),
        (94.80, 96.25),
        (93.40, 96.25),
    ]
    ble_l3_gnd = [(104.20, 92.80), (109.10, 92.80), (109.10, 95.25), (104.20, 95.25)]
    add_copper_zone(board, nets["GND"], pcbnew.In2_Cu, uwb_l3_gnd, priority=1, clearance_mm=0.18)
    add_copper_zone(board, nets["GND"], pcbnew.In2_Cu, ble_l3_gnd, priority=1, clearance_mm=0.18)

    # ------------------------------------------------------------------
    # Pre-place mandatory GND thermal/stitching vias & locked 50-ohm RF traces
    # ------------------------------------------------------------------
    # 1) Direct GND vias in U1 center thermal/GND pads (72..97) connected into an In1.Cu GND mesh
    #    so Freerouting sees the entire thermal array + EPADs + BT1_NEG as one pre-connected GND backbone!
    u1_center_pts = []
    for pnum in range(72, 98):
        px, py = pad_world_xy(fps["U1"], str(pnum))
        add_via(board, nets["GND"], px, py, 0.40, 0.20, locked=True)
        u1_center_pts.append((px, py))
    # Connect rows & columns of U1 center GND vias on In1.Cu
    for row_start in (0, 6, 12, 18):
        for c_i in range(5):
            a = u1_center_pts[row_start + c_i]
            b = u1_center_pts[row_start + c_i + 1]
            add_track(board, nets["GND"], pcbnew.In1_Cu, a[0], a[1], b[0], b[1], 0.25, locked=True)
    for col in range(6):
        for r_i in range(3):
            a = u1_center_pts[r_i * 6 + col]
            b = u1_center_pts[(r_i + 1) * 6 + col]
            add_track(board, nets["GND"], pcbnew.In1_Cu, a[0], a[1], b[0], b[1], 0.25, locked=True)
    # Connect bottom 2 pads (96, 97) to row above on In1.Cu
    add_track(board, nets["GND"], pcbnew.In1_Cu, u1_center_pts[24][0], u1_center_pts[24][1], u1_center_pts[25][0], u1_center_pts[25][1], 0.25, locked=True)
    add_track(board, nets["GND"], pcbnew.In1_Cu, u1_center_pts[24][0], u1_center_pts[24][1], u1_center_pts[20][0], u1_center_pts[20][1], 0.25, locked=True)
    add_track(board, nets["GND"], pcbnew.In1_Cu, u1_center_pts[25][0], u1_center_pts[25][1], u1_center_pts[21][0], u1_center_pts[21][1], 0.25, locked=True)

    # 2) Direct GND thermal vias in U2.EPAD (11) and U4.EPAD (17), linked on In1.Cu
    #    Keep U4 thermal vias on the West side of U4.EPAD so they stay >0.80 mm clear of BT1_POS on B.Cu!
    u2x, u2y = pad_world_xy(fps["U2"], "11")
    add_via(board, nets["GND"], u2x, u2y - 0.45, 0.40, 0.20, locked=True)
    add_via(board, nets["GND"], u2x, u2y + 0.45, 0.40, 0.20, locked=True)
    add_track(board, nets["GND"], pcbnew.In1_Cu, u2x, u2y - 0.45, u2x, u2y + 0.45, 0.25, locked=True)

    u4x, u4y = pad_world_xy(fps["U4"], "17")
    u4_vias = [(u4x - 0.45, u4y - 0.40), (u4x - 0.45, u4y + 0.40)]
    for vx, vy in u4_vias:
        add_via(board, nets["GND"], vx, vy, 0.40, 0.20, locked=True)
    add_track(board, nets["GND"], pcbnew.In1_Cu, u4_vias[0][0], u4_vias[0][1], u4_vias[1][0], u4_vias[1][1], 0.25, locked=True)

    # 3) Direct GND stitching vias in BT1_NEG (B.Cu 14 mm ENIG pad -> In1.Cu GND plane)
    #    plus stitching vias tying the two In2.Cu RF GND reference islands directly to In1.Cu GND!
    bt_stitch = [
        (98.5, 103.5),
        (101.5, 103.5),
        (98.5, 106.5),
        (101.5, 106.5),
        (98.5, 109.5),
        (101.5, 109.5),
        (98.80, 93.20),  # stitches UWB In2.Cu GND reference island to In1.Cu GND (well clear of C_UWB2.1!)
        (107.25, 93.20),  # stitches BLE In2.Cu GND reference island to In1.Cu GND (between C_BT1 & C_BT2, outside L2 void)
    ]
    for vx, vy in bt_stitch:
        add_via(board, nets["GND"], vx, vy, 0.40, 0.20, locked=True)

    # 3b) Direct +3V0_RAIL fanout via for U4.15 (VIN) into In2.Cu +3V0_RAIL plane (clear of SW1, U4.16, BT1_NEG, and BT1_POS)
    u4_15x, u4_15y = pad_world_xy(fps["U4"], "15")
    add_track(board, nets["+3V0_RAIL"], pcbnew.F_Cu, u4_15x, u4_15y, u4_15x, 104.88, 0.15, locked=True)
    add_track(board, nets["+3V0_RAIL"], pcbnew.F_Cu, u4_15x, 104.88, 106.25, 104.88, 0.15, locked=True)
    add_via(board, nets["+3V0_RAIL"], 106.25, 104.88, 0.40, 0.20, locked=True)

    # 3c) Direct GND fanout via for U1.47 centered in the wide gap between C8 (99.25) and C9 (101.55)
    u1_47x, u1_47y = pad_world_xy(fps["U1"], "47")
    add_track(board, nets["GND"], pcbnew.F_Cu, u1_47x, u1_47y, 94.30, 100.40, 0.15, locked=True)
    add_via(board, nets["GND"], 94.30, 100.40, 0.40, 0.20, locked=True)

    # 4) Locked 50-ohm RF traces on F.Cu directly above the In1.Cu L2 voids
    #    Exit U1.37 (95.00, 95.94) straight WEST to x=94.35 (well clear of U1.36 left edge 94.775!),
    #    then NORTH to y=93.80 and EAST into C_UWB1.1 (94.73, 93.80) -> R_RF2.1 -> R_RF2.2 -> ANT1.1
    u37x, u37y = pad_world_xy(fps["U1"], "37")
    cu1x, cu1y = pad_world_xy(fps["C_UWB1"], "1")
    rr21x, rr21y = pad_world_xy(fps["R_RF2"], "1")
    rr22x, rr22y = pad_world_xy(fps["R_RF2"], "2")
    cu2x, cu2y = pad_world_xy(fps["C_UWB2"], "1")
    a1x, a1y = pad_world_xy(fps["ANT1"], "1")

    add_track(board, nets["UWB_RF1_IN"], pcbnew.F_Cu, u37x, u37y, 94.38, u37y, 0.20, locked=True)
    add_track(board, nets["UWB_RF1_IN"], pcbnew.F_Cu, 94.38, u37y, 94.38, 94.65, 0.24, locked=True)
    add_track(board, nets["UWB_RF1_IN"], pcbnew.F_Cu, 94.38, 94.65, cu1x, 94.30, 0.28, locked=True)
    add_track(board, nets["UWB_RF1_IN"], pcbnew.F_Cu, cu1x, 94.30, cu1x, cu1y, 0.28, locked=True)
    add_track(board, nets["UWB_RF1_IN"], pcbnew.F_Cu, cu1x, cu1y, rr21x, rr21y, 0.35, locked=True)

    add_track(board, nets["UWB_RF1_ANT"], pcbnew.F_Cu, rr22x, rr22y, a1x, rr22y, 0.35, locked=True)
    add_track(board, nets["UWB_RF1_ANT"], pcbnew.F_Cu, a1x, rr22y, a1x, a1y, 0.45, locked=True)
    add_track(board, nets["UWB_RF1_ANT"], pcbnew.F_Cu, rr22x, rr22y, cu2x, cu2y, 0.30, locked=True)

    #    UWB_RF2_TERM: U1.27 -> R_TERM.1
    u27x, u27y = pad_world_xy(fps["U1"], "27")
    rt1x, rt1y = pad_world_xy(fps["R_TERM"], "1")
    add_track(board, nets["UWB_RF2_TERM"], pcbnew.F_Cu, u27x, u27y, rt1x, rt1y, 0.22, locked=True)

    #    BLE_RF_IN: U1.17 -> C_BT1.1 -> R_RF1.1
    u17x, u17y = pad_world_xy(fps["U1"], "17")
    cb1x, cb1y = pad_world_xy(fps["C_BT1"], "1")
    rr11x, rr11y = pad_world_xy(fps["R_RF1"], "1")
    rr12x, rr12y = pad_world_xy(fps["R_RF1"], "2")
    cb2x, cb2y = pad_world_xy(fps["C_BT2"], "1")
    a2x, a2y = pad_world_xy(fps["ANT2"], "1")

    add_track(board, nets["BLE_RF_IN"], pcbnew.F_Cu, u17x, u17y, u17x, rr11y, 0.22, locked=True)
    add_track(board, nets["BLE_RF_IN"], pcbnew.F_Cu, u17x, rr11y, rr11x, rr11y, 0.35, locked=True)
    add_track(board, nets["BLE_RF_IN"], pcbnew.F_Cu, cb1x, rr11y, cb1x, cb1y, 0.30, locked=True)

    add_track(board, nets["BLE_RF_ANT"], pcbnew.F_Cu, rr12x, rr12y, a2x, a2y, 0.45, locked=True)
    add_track(board, nets["BLE_RF_ANT"], pcbnew.F_Cu, cb2x, rr12y, cb2x, cb2y, 0.30, locked=True)

    board.Save(str(pcb_path))
    return board


def route_and_fill(pcb_path: Path, freerouting_cmd: list[str], max_passes: int = 40) -> None:
    dsn_path = Path("/tmp/findfamily_airtag.dsn")
    ses_path = Path("/tmp/findfamily_airtag.ses")
    for p in (dsn_path, ses_path):
        if p.exists():
            p.unlink()

    board = pcbnew.LoadBoard(str(pcb_path))
    ok = pcbnew.ExportSpecctraDSN(board, str(dsn_path))
    if not ok or not dsn_path.exists():
        raise RuntimeError("ExportSpecctraDSN failed")
    print(f"Exported DSN: {dsn_path} ({dsn_path.stat().st_size} bytes)")

    cmd = freerouting_cmd + [
        "-de",
        str(dsn_path),
        "-do",
        str(ses_path),
        "-mp",
        str(max_passes),
        "--gui.enabled=false",
        "-da",
    ]
    print("Running Freerouting:", " ".join(cmd))
    res = subprocess.run(cmd, check=False)
    if res.returncode != 0 or not ses_path.exists():
        raise RuntimeError(f"Freerouting failed (rc={res.returncode})")
    print(f"Freerouting complete: {ses_path} ({ses_path.stat().st_size} bytes)")

    board = pcbnew.LoadBoard(str(pcb_path))
    ok = pcbnew.ImportSpecctraSES(board, str(ses_path))
    if not ok:
        raise RuntimeError("ImportSpecctraSES failed")

    # Fill all copper zones
    filler = pcbnew.ZONE_FILLER(board)
    zones = board.Zones()
    filler.Fill(zones)

    board.Save(str(pcb_path))

    tracks = [t for t in board.GetTracks() if t.Type() == pcbnew.PCB_TRACE_T]
    vias = [t for t in board.GetTracks() if t.Type() == pcbnew.PCB_VIA_T]
    print(f"Saved routed & zone-filled PCB: {len(tracks)} track segments, {len(vias)} vias")


def export_fab(hw_dir: Path, pcb_path: Path) -> None:
    fab_dir = hw_dir / "fab"
    gerber_dir = fab_dir / "gerbers"
    gerber_dir.mkdir(parents=True, exist_ok=True)

    # 1) Export Gerbers (4 copper + masks + paste + silk + Edge.Cuts)
    layers = "F.Cu,In1.Cu,In2.Cu,B.Cu,F.Mask,B.Mask,F.Paste,B.Paste,F.SilkS,B.SilkS,Edge.Cuts"
    subprocess.run(
        [
            "kicad-cli",
            "pcb",
            "export",
            "gerbers",
            "--output",
            str(gerber_dir) + "/",
            "--layers",
            layers,
            "--use-drill-file-origin",
            "--no-protel-ext",
            str(pcb_path),
        ],
        check=True,
    )

    # 2) Export Excellon drill files
    subprocess.run(
        [
            "kicad-cli",
            "pcb",
            "export",
            "drill",
            "--output",
            str(gerber_dir) + "/",
            "--format",
            "excellon",
            "--excellon-units",
            "mm",
            "--drill-origin",
            "plot",
            "--generate-map",
            "--map-format",
            "gerberx2",
            str(pcb_path),
        ],
        check=True,
    )

    # 3) Zip Gerbers + drill files
    zip_path = fab_dir / "findfamily_airtag_gerbers.zip"
    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for f in sorted(gerber_dir.iterdir()):
            if f.is_file():
                zf.write(f, arcname=f.name)
    print(f"Wrote {zip_path} ({zip_path.stat().st_size} bytes)")

    # 4) Export JLCPCB CPL via kicad-cli pcb export pos and reformat to JLCPCB headers
    raw_pos = Path("/tmp/findfamily_airtag_pos.csv")
    subprocess.run(
        [
            "kicad-cli",
            "pcb",
            "export",
            "pos",
            "--output",
            str(raw_pos),
            "--format",
            "csv",
            "--units",
            "mm",
            "--side",
            "both",
            "--use-drill-file-origin",
            "--exclude-dnp",
            str(pcb_path),
        ],
        check=True,
    )
    cpl_path = hw_dir / "cpl_jlcpcb.csv"
    rows = []
    with raw_pos.open("r", encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        for r in reader:
            side = "Top" if r["Side"].strip().lower() == "top" else "Bottom"
            rot = float(r["Rot"]) % 360.0
            rot_str = str(int(round(rot))) if abs(rot - round(rot)) < 1e-3 else f"{rot:.2f}"
            rows.append(
                [
                    r["Ref"].strip(),
                    f"{float(r['PosX']):.2f}mm",
                    f"{float(r['PosY']):.2f}mm",
                    side,
                    rot_str,
                ]
            )
    with cpl_path.open("w", encoding="utf-8", newline="\n") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["Designator", "Mid X", "Mid Y", "Layer", "Rotation"])
        w.writerows(rows)
    print(f"Synced {cpl_path} ({len(rows)} populated SMT components)")

    # 5) Export Top & Bottom SVG renders
    subprocess.run(
        [
            "kicad-cli",
            "pcb",
            "export",
            "svg",
            "--output",
            str(fab_dir / "findfamily_airtag_top.svg"),
            "--layers",
            "F.Cu,F.Mask,F.SilkS,Edge.Cuts",
            "--page-size-mode",
            "2",
            str(pcb_path),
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
            str(fab_dir / "findfamily_airtag_bottom.svg"),
            "--layers",
            "B.Cu,B.Mask,B.SilkS,Edge.Cuts",
            "--mirror",
            "--page-size-mode",
            "2",
            str(pcb_path),
        ],
        check=True,
    )
    print("Exported top and bottom SVGs.")


def prune_dangling_tracks(board: pcbnew.BOARD) -> int:
    """Clean Freerouting SES artifacts: remove duplicate/collinear sub-segments, split T-junctions, prune dead ends."""
    removed_total = 0

    def pt_on_seg_interior(px: int, py: int, sx: int, sy: int, ex: int, ey: int, tol: int = 3000) -> bool:
        if math.hypot(px - sx, py - sy) <= 5000 or math.hypot(px - ex, py - ey) <= 5000:
            return False
        dx, dy = ex - sx, ey - sy
        l2 = dx * dx + dy * dy
        if l2 == 0:
            return False
        u = ((px - sx) * dx + (py - sy) * dy) / l2
        if u <= 0.0 or u >= 1.0:
            return False
        qx, qy = sx + u * dx, sy + u * dy
        return math.hypot(px - qx, py - qy) <= tol

    # Step 1: Deduplicate identical/reversed unlocked segments AND unlocked sub-segments contained inside a longer segment
    tracks = [t for t in board.GetTracks() if t.Type() == pcbnew.PCB_TRACE_T]
    tdata = [
        (tr, tr.GetNetCode(), tr.GetLayer(), tr.GetStart().x, tr.GetStart().y, tr.GetEnd().x, tr.GetEnd().y)
        for tr in tracks
    ]
    seen: set[tuple[int, int, tuple[int, int], tuple[int, int]]] = set()
    del_set: set[int] = set()
    for i, (tr, nc, lyr, sx, sy, ex, ey) in enumerate(tdata):
        p1 = (round(sx / 1000), round(sy / 1000))
        p2 = (round(ex / 1000), round(ey / 1000))
        key = (nc, lyr, min(p1, p2), max(p1, p2))
        if key in seen and not tr.IsLocked():
            del_set.add(i)
            continue
        seen.add(key)
        if not tr.IsLocked():
            li = math.hypot(ex - sx, ey - sy)
            for j, (_, onc, olyr, osx, osy, oex, oey) in enumerate(tdata):
                if j == i or j in del_set or onc != nc or olyr != lyr:
                    continue
                lj = math.hypot(oex - osx, oey - osy)
                if lj > li + 5000:
                    def on_or_end(px, py):
                        return (
                            math.hypot(px - osx, py - osy) <= 5000
                            or math.hypot(px - oex, py - oey) <= 5000
                            or pt_on_seg_interior(px, py, osx, osy, oex, oey, tol=3000)
                        )
                    if on_or_end(sx, sy) and on_or_end(ex, ey):
                        del_set.add(i)
                        break
    for i in sorted(del_set):
        board.Delete(tdata[i][0])
        removed_total += 1

    # Step 2: Split any track at interior T-junction endpoints so KiCad DRC sees clean shared vertices
    for _ in range(3):
        tracks = [t for t in board.GetTracks() if t.Type() == pcbnew.PCB_TRACE_T]
        tdata = [
            (tr, tr.GetNetCode(), tr.GetLayer(), tr.GetStart().x, tr.GetStart().y, tr.GetEnd().x, tr.GetEnd().y)
            for tr in tracks
        ]
        splits: dict[int, list[tuple[int, int]]] = {}
        for i, (_, nc, lyr, sx, sy, ex, ey) in enumerate(tdata):
            for px, py in ((sx, sy), (ex, ey)):
                for j, (_, onc, olyr, osx, osy, oex, oey) in enumerate(tdata):
                    if j == i or onc != nc or olyr != lyr:
                        continue
                    if pt_on_seg_interior(px, py, osx, osy, oex, oey, tol=3000):
                        splits.setdefault(j, []).append((px, py))
        if not splits:
            break
        for j, pts in splits.items():
            tr, nc, lyr, sx, sy, ex, ey = tdata[j]
            net = tr.GetNet()
            w = tr.GetWidth()
            locked = tr.IsLocked()
            # Project split points onto segment and sort along segment
            dx, dy = ex - sx, ey - sy
            l2 = dx * dx + dy * dy
            uniq = []
            for px, py in pts:
                u = ((px - sx) * dx + (py - sy) * dy) / l2
                if all(abs(u - uu) > 1e-4 for uu, _ in uniq):
                    uniq.append((u, (px, py)))
            uniq.sort(key=lambda it: it[0])
            chain = [(sx, sy)] + [p for _, p in uniq] + [(ex, ey)]
            board.Delete(tr)
            for (ax, ay), (bx, by) in zip(chain, chain[1:]):
                nt = pcbnew.PCB_TRACK(board)
                nt.SetNet(net)
                nt.SetLayer(lyr)
                nt.SetStart(pcbnew.VECTOR2I(ax, ay))
                nt.SetEnd(pcbnew.VECTOR2I(bx, by))
                nt.SetWidth(w)
                nt.SetLocked(locked)
                board.Add(nt)

    # Step 3: Iteratively remove unlocked dead-end leaf stubs (exact endpoint connectivity)
    for _ in range(10):
        tracks = [t for t in board.GetTracks() if t.Type() == pcbnew.PCB_TRACE_T]
        vias = [t for t in board.GetTracks() if t.Type() == pcbnew.PCB_VIA_T]

        pads_by_net_layer: dict[tuple[int, int], list[pcbnew.PAD]] = {}
        for fp in board.GetFootprints():
            for p in fp.Pads():
                nc = p.GetNetCode()
                if nc == 0:
                    continue
                ls = p.GetLayerSet()
                for lyr in (pcbnew.F_Cu, pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu):
                    if ls.Contains(lyr):
                        pads_by_net_layer.setdefault((nc, lyr), []).append(p)

        vias_by_net: dict[int, list[tuple[int, int]]] = {}
        for v in vias:
            vp = v.GetPosition()
            vias_by_net.setdefault(v.GetNetCode(), []).append((vp.x, vp.y))

        track_data = [
            (tr, tr.GetNetCode(), tr.GetLayer(), tr.GetStart().x, tr.GetStart().y, tr.GetEnd().x, tr.GetEnd().y)
            for tr in tracks
        ]

        def endpoint_connected(px: int, py: int, idx: int, nc: int, lyr: int) -> bool:
            for vx, vy in vias_by_net.get(nc, ()):
                if math.hypot(px - vx, py - vy) <= 5000:
                    return True
            pt_v = pcbnew.VECTOR2I(px, py)
            for p in pads_by_net_layer.get((nc, lyr), ()):
                if p.HitTest(pt_v, 1000):
                    return True
            for j, (_, onc, olyr, osx, osy, oex, oey) in enumerate(track_data):
                if j == idx:
                    continue
                if onc == nc and olyr == lyr:
                    if math.hypot(px - osx, py - osy) <= 5000 or math.hypot(px - oex, py - oey) <= 5000:
                        return True
            return False

        to_del = []
        for idx, (tr, nc, lyr, sx, sy, ex, ey) in enumerate(track_data):
            if tr.IsLocked():
                continue
            if not endpoint_connected(sx, sy, idx, nc, lyr) or not endpoint_connected(ex, ey, idx, nc, lyr):
                to_del.append(tr)
        if not to_del:
            break
        for tr in to_del:
            board.Delete(tr)
            removed_total += 1
    return removed_total


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--stage", choices=["build", "import-ses"], default="build")
    parser.add_argument("--out-dir", type=Path, default=None)
    parser.add_argument("--ses", type=Path, default=Path("/tmp/findfamily_airtag.ses"))
    parser.add_argument("--dsn", type=Path, default=Path("/tmp/findfamily_airtag.dsn"))
    args = parser.parse_args()

    hw_dir = args.out_dir if args.out_dir is not None else Path(__file__).resolve().parent
    hw_dir.mkdir(parents=True, exist_ok=True)
    pcb_path = hw_dir / "findfamily_airtag.kicad_pcb"
    pro_path = hw_dir / "findfamily_airtag.kicad_pro"

    if args.stage == "build":
        write_kicad_pro(pro_path)
        board = build_board(pcb_path)
        ok = pcbnew.ExportSpecctraDSN(board, str(args.dsn))
        if not ok or not args.dsn.exists():
            raise RuntimeError("ExportSpecctraDSN failed")
        # Inset the circular routing boundary in the DSN by 0.22 mm so Freerouting always leaves >=0.35 mm
        # copper-to-edge clearance against the real R=14.50 mm Edge.Cuts outline!
        dsn_txt = args.dsn.read_text(encoding="utf-8")
        import re
        def shrink_boundary(m: re.Match) -> str:
            nums = [float(v) for v in m.group(1).split()]
            out = []
            for i in range(0, len(nums), 2):
                x, y = nums[i], nums[i + 1]
                dx, dy = x - CX * 1000.0, y - (-CY * 1000.0)
                r = math.hypot(dx, dy)
                if r > 1.0:
                    scale = (r - 220.0) / r
                    x = CX * 1000.0 + dx * scale
                    y = -CY * 1000.0 + dy * scale
                out.append(f"{x:.1f} {y:.1f}")
            return "(boundary\n      (path pcb 0  " + "  ".join(out) + ")\n    )"
        dsn_txt2 = re.sub(
            r"\(boundary\s*\(path pcb 0\s+([0-9eE.+\-\s]+)\)\s*\)",
            shrink_boundary,
            dsn_txt,
            count=1,
        )
        args.dsn.write_text(dsn_txt2, encoding="utf-8")
        print(f"Built {pcb_path} + {pro_path} and exported {args.dsn} ({args.dsn.stat().st_size} bytes)")
    elif args.stage == "import-ses":
        board = pcbnew.LoadBoard(str(pcb_path))
        ok = pcbnew.ImportSpecctraSES(board, str(args.ses))
        if not ok:
            raise RuntimeError("ImportSpecctraSES failed")
        pruned = prune_dangling_tracks(board)
        filler = pcbnew.ZONE_FILLER(board)
        filler.Fill(board.Zones())
        board.Save(str(pcb_path))
        tracks = [t for t in board.GetTracks() if t.Type() == pcbnew.PCB_TRACE_T]
        vias = [t for t in board.GetTracks() if t.Type() == pcbnew.PCB_VIA_T]
        print(f"Imported SES (pruned {pruned} dangling stubs) & filled zones: {len(tracks)} tracks, {len(vias)} vias")


if __name__ == "__main__":
    main()
