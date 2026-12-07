#!/usr/bin/env python3
"""Sponsor/selfpromo competition on shipped weights: sponsor windows where
the selfpromo score beats the sponsor score (x ratio) are suppressed before
sponsor decoding. Ratio tuned on validation, reported on test."""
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
    buckets = shipped["buckets"][cat]
    X, _ = T.design(videoset, T.CATEGORIES, "v3", buckets)
    out, off = {}, 0
    for v in videoset:
        n = len(v["wins"]); out[v["id"]] = (T.predict(X[off:off + n], w, bias), v); off += n
    return out

for name, videoset in (("val", val), ("test", test)):
    gt = {v["id"]: v["gt"] for v in videoset}
    sp = scores("sponsor", videoset); se = scores("selfpromo", videoset)
    for ratio in (None, 0.8, 1.0, 1.2):
        for hi in (0.25, 0.35):
            preds = {}
            for vid, (sc, v) in sp.items():
                sc2 = sc.copy()
                if ratio is not None:
                    sc2 = np.where(se[vid][0] > sc * ratio, 0.0, sc2)
                preds[vid] = T.decode(sc2, v["wins"], hi, min_dur=T.MIN_DUR.get("sponsor", 8.0))
            m = T.seg_metrics(preds, gt, "sponsor")
            print(f"{name} ratio={ratio} hi={hi}: P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']}")
    # GT sponsor durations
    durs = [round(g["end"] - g["start"], 1) for v in videoset for g in v["gt"] if g["category"] == "sponsor"]
    print(f"{name} sponsor GT durations: {sorted(durs)}")
