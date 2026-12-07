#!/usr/bin/env python3
"""Print clean cues in [t0,t1] seconds for a hand_new/handlabeled video."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from train_models import parse_vtt

vid, t0, t1 = sys.argv[1], float(sys.argv[2]), float(sys.argv[3])
base = os.path.join(os.path.dirname(os.path.abspath(__file__)), sys.argv[4] if len(sys.argv) > 4 else "hand_new")
vtt = [f for f in os.listdir(base) if f.startswith(vid) and f.endswith(".vtt")][0]
for c in parse_vtt(os.path.join(base, vtt)):
    if c["end"] >= t0 and c["start"] <= t1:
        print(f"[{c['start']:.2f}] {c['text']}")
