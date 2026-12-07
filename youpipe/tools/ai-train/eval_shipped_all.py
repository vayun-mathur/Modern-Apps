#!/usr/bin/env python3
"""Shipped bin, every category: paired base vs refine at the same thresholds
on validation, then val-tuned threshold -> test. No retraining."""
import os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import train_models as T

orig = T.load_dataset()
hand = T.load_dataset(T.HAND_DATA, hand=True)
train, val, test = T.split_with_hand(orig, hand)
shipped = T.read_bin(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "src/main/assets/youpipe_ai.bin"))
gt = {"val": {v["id"]: v["gt"] for v in val}, "test": {v["id"]: v["gt"] for v in test}}
sets = {"val": val, "test": test}

for cat in T.CATEGORIES:
    if cat not in shipped["cats"]:
        print(f"--- {cat}: not in bin"); continue
    bias, thr0, w = shipped["cats"][cat]
    buckets = shipped["buckets"].get(cat, 4096)
    mode = "v3" if buckets > 4096 else "v2"
    Xs = {name: T.design(vs, T.CATEGORIES, mode, buckets)[0] for name, vs in sets.items()}
    def run(name, kind, hi):
        dec = T.make_decoder(kind, mode, buckets, {cat: (w, bias)})
        preds, off = {}, 0
        for v in sets[name]:
            n = len(v["wins"]); sc = T.predict(Xs[name][off:off + n], w, bias); off += n
            preds[v["id"]] = dec(sc, v["wins"], float(hi), cat, v)
        return T.seg_metrics(preds, gt[name], cat)
    print(f"--- {cat} shipped_thr={thr0:.2f} mode={mode}")
    for kind in ("base", "refine"):
        best = (thr0, -1)
        for hi in np.arange(0.20, 0.92, 0.05):
            m = run("val", kind, hi)
            if m["F1"] > best[1]: best = (float(hi), m["F1"])
        m = run("test", kind, best[0])
        m0 = run("test", kind, thr0)
        print(f"  {kind:7s} valTuned hi={best[0]:.2f} valF1={best[1]:.3f} | TEST P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']} | shippedThr TEST F1={m0['F1']:.3f}")
