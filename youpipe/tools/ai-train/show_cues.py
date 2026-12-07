#!/usr/bin/env python3
"""Print clean (trainer-parsed) cues for a video: [mm:ss] text per cue."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from train_models import parse_vtt

vid = sys.argv[1]
base = os.path.join(os.path.dirname(os.path.abspath(__file__)), "hand_new")
vtt = [f for f in os.listdir(base) if f.startswith(vid) and f.endswith(".vtt")][0]
for c in parse_vtt(os.path.join(base, vtt)):
    print(f"[{int(c['start']//60):02d}:{int(c['start']%60):02d}] {c['text']}")
