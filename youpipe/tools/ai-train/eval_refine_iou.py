#!/usr/bin/env python3
"""Paired base-vs-refine analysis on shipped sponsor weights: per-GT best
IoU and segment F1 on val and test, at shipped and val-tuned thresholds."""
import os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import train_models as T

orig = T.load_dataset()
hand = T.load_dataset(T.HAND_DATA, hand=True)
train, val, test = T.split_with_hand(orig, hand)
shipped = T.read_bin(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "src/main/assets/youpipe_ai.bin"))
cat = "sponsor"
bias, thr0, w = shipped["cats"][cat]
buckets = shipped["buckets"][cat]

def ious(preds, gt):
    out = []
    for (gs, ge) in gt:
        best = 0.0
        for (ps, pe, _) in preds:
            inter = max(0.0, min(pe, ge) - max(ps, gs)); union = max(pe, ge) - min(ps, gs)
            best = max(best, inter / union if union > 0 else 0)
        out.append(best)
    return out

for name, videoset in (("val", val), ("test", test)):
    gt = {v["id"]: [(g["start"], g["end"]) for g in v["gt"] if g["category"] == cat] for v in videoset}
    X, _ = T.design(videoset, T.CATEGORIES, "v3", buckets)
    for hi in (0.25, 0.35):
        row = {}
        for kind in ("base", "refine"):
            dec = T.make_decoder(kind, "v3", buckets, {cat: (w, bias)})
            preds, off = {}, 0
            all_iou = []
            for v in videoset:
                n = len(v["wins"]); sc = T.predict(X[off:off + n], w, bias); off += n
                preds[v["id"]] = dec(sc, v["wins"], hi, cat, v)
                all_iou += ious(preds[v["id"]], gt[v["id"]])
            m = T.seg_metrics(preds, {k: [{"category": cat, "start": a, "end": b} for a, b in vv] for k, vv in gt.items()}, cat)
            row[kind] = (m, float(np.mean(all_iou)), sum(1 for x in all_iou if x >= 0.1))
        print(f"{name} hi={hi}: base F1={row['base'][0]['F1']:.3f} meanIoU={row['base'][1]:.3f} iou>=.1 {row['base'][2]}/{len(all_iou)} | "
              f"refine F1={row['refine'][0]['F1']:.3f} meanIoU={row['refine'][1]:.3f} iou>=.1 {row['refine'][2]}/{len(all_iou)}")
