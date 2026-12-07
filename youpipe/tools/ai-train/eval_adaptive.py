#!/usr/bin/env python3
"""Shipped sponsor weights: adaptive min-duration grid (short_conf) x
competition ratio, tuned on validation, reported on test."""
import os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import train_models as T

orig = T.load_dataset()
hand = T.load_dataset(T.HAND_DATA, hand=True)
train, val, test = T.split_with_hand(orig, hand)
shipped = T.read_bin(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "src/main/assets/youpipe_ai.bin"))

def scores(cat, videoset):
    bias, thr, w = shipped["cats"][cat]
    X, _ = T.design(videoset, T.CATEGORIES, "v3", shipped["buckets"][cat])
    out, off = {}, 0
    for v in videoset:
        n = len(v["wins"]); out[v["id"]] = (T.predict(X[off:off + n], w, bias), v); off += n
    return out

cache = {}
for name, videoset in (("val", val), ("test", test)):
    cache[name] = (scores("sponsor", videoset), scores("selfpromo", videoset),
                   {v["id"]: v["gt"] for v in videoset})

def run(name, hi, short_conf, ratio):
    sp, se, gt = cache[name]
    preds = {}
    for vid, (sc, v) in sp.items():
        sc2 = np.where(se[vid][0] > sc * ratio, 0.0, sc) if ratio else sc
        preds[vid] = T.decode_adaptive(sc2, v["wins"], hi, min_dur=12.0, short_conf=short_conf)
    return T.seg_metrics(preds, gt, "sponsor")

print("VAL grid (hi, short_conf, ratio):")
best = []
for hi in (0.25, 0.30, 0.35):
    for sconf in (0.60, 0.70, 0.80, 0.85, 1.01):
        for ratio in (None, 0.8):
            m = run("val", hi, sconf, ratio)
            best.append((m["F1"], hi, sconf, ratio, m))
            print(f"  hi={hi} sconf={sconf} ratio={ratio}: P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']}")
best.sort(reverse=True)
print("TEST for top-3 val configs:")
for f1, hi, sconf, ratio, _ in best[:3]:
    m = run("test", hi, sconf, ratio)
    print(f"  hi={hi} sconf={sconf} ratio={ratio} (valF1={f1:.3f}): P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']} {m['errors'][:3]}")
