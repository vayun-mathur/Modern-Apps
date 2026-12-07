#!/usr/bin/env python3
"""Print sponsor-evidence hits + head/tail for each hand_new transcript."""
import glob, os, re, sys

PAT = re.compile(r"sponsor|thank(s| you) to|brought to you|use (my |the |code|link)|code [a-z0-9]|discount|percent off|% off|link (in|below|down)|description|affiliate|check out|sign up|free trial|vpn|nord|surfshark|expressvpn|skillshare|brilliant|ground news|rocket money|established titles| Squarespace|shopify|audible|kindle|merch|store|membership|patreon|join (my|the)|subscribe|like (the|this) video|comment below|bell", re.I)

for path in sorted(glob.glob(os.path.join(os.path.dirname(__file__), "hand_new", "*.txt"))):
    lines = open(path).read().splitlines()
    vid = os.path.basename(path)[:11]
    print(f"\n### {vid} cues={len(lines)} last={lines[-1][:6] if lines else '?'}")
    hits = [l for l in lines if PAT.search(l)]
    for h in hits[:40]:
        print("  HIT", h[:180])
    if len(hits) > 40: print(f"  ... +{len(hits)-40} hits")
    print("  HEAD:", " | ".join(l[7:80] for l in lines[:3]))
    print("  TAIL:", " | ".join(l[7:80] for l in lines[-3:]))
