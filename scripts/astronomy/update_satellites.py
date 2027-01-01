#!/usr/bin/env python3
"""Refresh astronomy/src/main/assets/catalog/satellites.json from CelesTrak TLEs.

Usage (release-time offline catalog refresh; app itself has zero network access):
  python3 scripts/astronomy/update_satellites.py
  python3 scripts/astronomy/update_satellites.py --from-dir /tmp/celestrak
"""

from __future__ import annotations

import argparse
import datetime as dt
import glob
import json
import os
import sys
import time
import urllib.request
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_OUT = REPO_ROOT / "astronomy/src/main/assets/catalog/satellites.json"

CELESTRAK_GROUPS = [
    "stations",
    "visual",
    "science",
    "resource",
    "weather",
    "gps-ops",
    "galileo",
    "geo",
]

# Curated iconic satellites: (norad_id, display_name, category, std_mag, station_kept)
# Categories: station, telescope, earth_obs, navigation, geo
CURATED_SATELLITES: list[tuple[int, str, str, float, bool]] = [
    # Space Stations
    (25544, "ISS (ZARYA)", "station", -1.8, True),
    (48274, "CSS (TIANHE)", "station", -1.0, True),
    # Space Telescopes & Science
    (20580, "Hubble (HST)", "telescope", 1.5, False),
    (25867, "Chandra (CXO)", "telescope", 5.5, False),
    (25989, "XMM-Newton", "telescope", 5.5, False),
    (33053, "Fermi (GLAST)", "telescope", 3.5, False),
    (38358, "NuSTAR", "telescope", 5.0, False),
    (49954, "IXPE", "telescope", 5.5, False),
    (57800, "XRISM", "telescope", 3.0, False),
    (36395, "SDO", "telescope", 9.0, True),
    (29479, "Hinode (Solar-B)", "telescope", 4.5, False),
    (39197, "IRIS", "telescope", 5.0, False),
    (40930, "AstroSat", "telescope", 4.5, False),
    # Earth Observation & Bright Visual
    (25994, "Terra", "earth_obs", 2.5, True),
    (27424, "Aqua", "earth_obs", 2.5, True),
    (28376, "Aura", "earth_obs", 2.8, True),
    (49260, "Landsat 9", "earth_obs", 3.0, True),
    (39084, "Landsat 8", "earth_obs", 3.0, True),
    (40697, "Sentinel-2A", "earth_obs", 3.5, True),
    (42063, "Sentinel-2B", "earth_obs", 3.5, True),
    (39634, "Sentinel-1A", "earth_obs", 3.0, True),
    (41335, "Sentinel-3A", "earth_obs", 3.5, True),
    (43013, "NOAA-20 (JPSS-1)", "earth_obs", 3.0, True),
    (54234, "NOAA-21 (JPSS-2)", "earth_obs", 3.0, True),
    (38771, "MetOp-B", "earth_obs", 2.8, True),
    (43689, "MetOp-C", "earth_obs", 2.8, True),
    (27386, "Envisat", "earth_obs", 1.8, False),
    (16908, "AJISAI (EGS)", "earth_obs", 1.6, False),
    (8820, "LAGEOS 1", "earth_obs", 6.5, False),
    (22195, "LAGEOS 2", "earth_obs", 6.5, False),
    (53807, "BlueWalker 3", "earth_obs", 0.5, True),
    (36508, "CryoSat-2", "earth_obs", 4.0, True),
    (43613, "ICESat-2", "earth_obs", 3.5, True),
    (54754, "SWOT", "earth_obs", 3.0, True),
    (58928, "PACE", "earth_obs", 3.5, True),
    (41240, "Jason-3", "earth_obs", 4.5, True),
    (28931, "ALOS (Daichi)", "earth_obs", 2.2, False),
    (10967, "Seasat 1", "earth_obs", 2.5, False),
    # Navigation (MEO)
    (43873, "GPS III SV01 (PRN 04)", "navigation", 6.0, False),
    (44506, "GPS III SV02 (PRN 18)", "navigation", 6.0, False),
    (45854, "GPS III SV03 (PRN 23)", "navigation", 6.0, False),
    (48859, "GPS III SV05 (PRN 11)", "navigation", 6.0, False),
    (55268, "GPS III SV06 (PRN 28)", "navigation", 6.0, False),
    (62339, "GPS III SV07 (PRN 01)", "navigation", 6.0, False),
    (37846, "Galileo-1 (PFM)", "navigation", 6.5, False),
    (40544, "Galileo-7", "navigation", 6.5, False),
    (41859, "Galileo-15", "navigation", 6.5, False),
    (43564, "Galileo-25", "navigation", 6.5, False),
    (49809, "Galileo-27", "navigation", 6.5, False),
    (61182, "Galileo-32", "navigation", 6.5, False),
    # Geostationary & Molniya Weather
    (41866, "GOES-16", "geo", 11.5, True),
    (51850, "GOES-18", "geo", 11.5, True),
    (60133, "GOES-19", "geo", 11.5, True),
    (40732, "Meteosat-11 (MSG-4)", "geo", 11.5, True),
    (54743, "Meteosat-12 (MTG-I1)", "geo", 11.5, True),
    (41836, "Himawari-9", "geo", 11.5, True),
    (47719, "Arktika-M 1", "geo", 9.0, False),
]


def tle_checksum_ok(line: str) -> bool:
    if len(line) < 69 or not line[68].isdigit():
        return False
    total = 0
    for ch in line[:68]:
        if ch.isdigit():
            total += int(ch)
        elif ch == "-":
            total += 1
    return (total % 10) == int(line[68])


def tle_epoch_date(line1: str) -> str:
    yy = int(line1[18:20])
    year = 2000 + yy if yy < 57 else 1900 + yy
    doy = float(line1[20:32])
    base = dt.datetime(year, 1, 1, tzinfo=dt.timezone.utc) + dt.timedelta(days=doy - 1.0)
    return base.strftime("%Y-%m-%d")


def parse_tle_text(text: str, out: dict[int, tuple[str, str]]) -> None:
    lines = [ln.rstrip("\r\n") for ln in text.splitlines() if ln.strip()]
    i = 0
    while i < len(lines):
        if i + 2 < len(lines) and lines[i + 1].startswith("1 ") and lines[i + 2].startswith("2 "):
            l1, l2 = lines[i + 1], lines[i + 2]
            i += 3
        elif i + 1 < len(lines) and lines[i].startswith("1 ") and lines[i + 1].startswith("2 "):
            l1, l2 = lines[i], lines[i + 1]
            i += 2
        else:
            i += 1
            continue
        if not (tle_checksum_ok(l1) and tle_checksum_ok(l2)):
            continue
        norad = int(l1[2:7])
        if norad not in out:
            out[norad] = (l1[:69], l2[:69])


def fetch_url(url: str) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": ""})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return resp.read().decode("utf-8", errors="replace")


def load_tles(from_dir: str | None) -> dict[int, tuple[str, str]]:
    tles: dict[int, tuple[str, str]] = {}
    if from_dir:
        for path in sorted(glob.glob(os.path.join(from_dir, "*.tle"))):
            with open(path, encoding="utf-8", errors="replace") as f:
                parse_tle_text(f.read(), tles)
        return tles

    for grp in CELESTRAK_GROUPS:
        url = f"https://celestrak.org/NORAD/elements/gp.php?GROUP={grp}&FORMAT=tle"
        print(f"Fetching CelesTrak group {grp}...", file=sys.stderr)
        parse_tle_text(fetch_url(url), tles)
        time.sleep(1.5)

    for norad_id, _, _, _, _ in CURATED_SATELLITES:
        if norad_id not in tles:
            url = f"https://celestrak.org/NORAD/elements/gp.php?CATNR={norad_id}&FORMAT=tle"
            print(f"Fetching CelesTrak CATNR {norad_id}...", file=sys.stderr)
            try:
                parse_tle_text(fetch_url(url), tles)
            except Exception as exc:
                print(f"Warning: CATNR {norad_id} unavailable: {exc}", file=sys.stderr)
            time.sleep(1.0)
    return tles


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from-dir", help="Read cached *.tle files from a directory instead of fetching")
    parser.add_argument("--out", default=str(DEFAULT_OUT), help="Output JSON path")
    args = parser.parse_args()

    tles = load_tles(args.from_dir)
    entries = []
    missing = []
    epochs = []
    for norad_id, name, category, std_mag, station_kept in CURATED_SATELLITES:
        pair = tles.get(norad_id)
        if not pair:
            missing.append((norad_id, name))
            continue
        l1, l2 = pair
        ep = tle_epoch_date(l1)
        epochs.append(ep)
        entries.append(
            {
                "noradId": norad_id,
                "name": name,
                "category": category,
                "stdMag": std_mag,
                "stationKept": station_kept,
                "epochDate": ep,
                "tleLine1": l1,
                "tleLine2": l2,
            }
        )

    if missing:
        print(f"Warning: {len(missing)} curated satellites missing: {missing}", file=sys.stderr)
    if not entries:
        print("Error: no satellites matched!", file=sys.stderr)
        return 1

    catalog_epoch = max(epochs)
    payload = {
        "epochDate": catalog_epoch,
        "satellites": entries,
    }
    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {len(entries)} satellites (epoch {catalog_epoch}) to {out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
