#!/usr/bin/env python3
"""Evaluate the SHIPPED v3 bin's sponsor model with each decode kind:
tune threshold on validation, report test. No retraining."""
import os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import train_models as T

orig = T.load_dataset()
hand = T.load_dataset(T.HAND_DATA, hand=True)
train, val, test = T.split_with_hand(orig, hand)
shipped = T.read_bin(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "src/main/assets/youpipe_ai.bin"))
gt_val = {v["id"]: v["gt"] for v in val}
gt_test = {v["id"]: v["gt"] for v in test}

for cat in ("sponsor", "selfpromo"):
    bias, thr0, w = shipped["cats"][cat]
    buckets = shipped["buckets"].get(cat, 4096)
    mode = "v3" if buckets > 4096 else "v2"
    print(f"--- {cat} shipped thr={thr0} buckets={buckets} mode={mode}")
    for kind in ("base", "adaptive", "refine", "adaptive+refine"):
        dec = T.make_decoder(kind, mode, buckets, {cat: (w, bias)})
        best = (thr0, -1)
        for name, videoset, gt in (("val", val, gt_val), ("test", test, gt_test)):
            X, _ = T.design(videoset, T.CATEGORIES, mode, buckets)
            if name == "val":
                for hi in np.arange(0.20, 0.92, 0.05):
                    preds, off = {}, 0
                    for v in videoset:
                        n = len(v["wins"]); sc = T.predict(X[off:off + n], w, bias); off += n
                        preds[v["id"]] = dec(sc, v["wins"], float(hi), cat, v)
                    m = T.seg_metrics(preds, gt, cat)
                    if m["F1"] > best[1]: best = (float(hi), m["F1"])
                print(f"  {kind:18s} val-tuned hi={best[0]:.2f} valF1={best[1]:.3f}")
            else:
                hi = best[0]
                preds, off = {}, 0
                for v in videoset:
                    n = len(v["wins"]); sc = T.predict(X[off:off + n], w, bias); off += n
                    preds[v["id"]] = dec(sc, v["wins"], hi, cat, v)
                m = T.seg_metrics(preds, gt, cat)
                print(f"  {kind:18s} TEST hi={hi:.2f} P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']} {m['errors'][:3]}")
        # also shipped threshold itself
    # shipped threshold + base decode for reference
    dec = T.make_decoder("base", mode, buckets, {cat: (w, bias)})
    X, _ = T.design(test, T.CATEGORIES, mode, buckets)
    preds, off = {}, 0
    for v in test:
        n = len(v["wins"]); sc = T.predict(X[off:off + n], w, bias); off += n
        preds[v["id"]] = dec(sc, v["wins"], thr0, cat, v)
    m = T.seg_metrics(preds, gt_test, cat)
    print(f"  shipped-thr base TEST P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']}")
