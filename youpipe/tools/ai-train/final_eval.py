#!/usr/bin/env python3
"""Final v4 evaluation: shipped weights + recalibrated thresholds +
sponsor/selfpromo competition, through a Kotlin-faithful pipeline
(positional intro/outro gates, hysteresis decode, min durations,
merge+snap, higher-confidence-wins overlap resolution). Mirrors
SponsorSegmentDetector exactly; the numbers reported for v4."""
import os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import train_models as T

COMPETITION_RATIO = 0.8
THRESHOLDS = {"sponsor": 0.35, "selfpromo": 0.20, "interaction": 0.92, "intro": 0.92,
              "outro": 0.20, "preview": 0.20, "music_offtopic": 0.92, "filler": 0.92}
MIN_DUR = {"sponsor": 12.0, "selfpromo": 12.0}

def kotlin_decode(cat, scores, wins, thr):
    s = list(scores)
    if len(s) >= 3:
        s = [s[0]] + [0.25 * s[i - 1] + 0.5 * s[i] + 0.25 * s[i + 1] for i in range(1, len(s) - 1)] + [s[-1]]
    lo = thr * 0.6
    raw, i = [], 0
    while i < len(s):
        if s[i] >= thr:
            j = i
            while j + 1 < len(s) and s[j + 1] >= lo:
                j += 1
            raw.append([cat, wins[i]["start"], wins[j]["end"], float(np.mean(s[i:j + 1]))])
            i = j + 1
        else:
            i += 1
    mind = MIN_DUR.get(cat, 8.0)
    return [x for x in raw if x[2] - x[1] >= mind]

def merge_snap(segs, cues):
    edges = sorted({x for c in cues for x in (c["start"], c["end"])})
    def snap(t):
        return min(edges, key=lambda e: abs(e - t)) if edges else t
    merged = []
    for sgm in sorted(segs, key=lambda x: x[1]):
        if merged and merged[-1][0] == sgm[0] and 0 <= sgm[1] - merged[-1][2] <= 15.0:
            last = merged[-1]
            tot = (last[2] - last[1]) + (sgm[2] - sgm[1])
            conf = (last[3] * (last[2] - last[1]) + sgm[3] * (sgm[2] - sgm[1])) / tot if tot > 0 else sgm[3]
            merged[-1] = [last[0], last[1], sgm[2], conf]
        else:
            merged.append(list(sgm))
    out = []
    for cat, s, e, conf in merged:
        s, e = snap(s), snap(e)
        if e - s >= MIN_DUR.get(cat, 8.0):
            out.append((s, e, conf, cat))
    return sorted(out)

def detect(models_by_cat, video):
    wins = video["wins"]
    dur = video["duration"]
    scores = {}
    for cat, (w, b, thr, bk) in models_by_cat.items():
        Xrows = [T.feature_counts(win, dur, win["ctx"]["prev_end"], win["ctx"]["bg"],
                                  "v3" if models_by_cat[cat][3] > 4096 else "v2", video.get("channel"))
                 for win in wins]
        buckets = models_by_cat[cat][3]
        X = np.zeros((len(Xrows), buckets), dtype=np.float32)
        for i, r in enumerate(Xrows):
            for f, val in r.items():
                X[i, T.fnv_bucket(f, buckets)] += val
        if buckets > 4096:
            X = np.where(X > 0, 1.0 + np.log(np.maximum(X, 1.0)), 0.0).astype(np.float32)
            X /= np.maximum(np.linalg.norm(X, axis=1, keepdims=True), 1e-9)
        else:
            X /= np.maximum(X.sum(axis=1, keepdims=True), 1e-9)
        sc = T.predict(X, w, b)
        for i, win in enumerate(wins):
            if cat == "intro" and win["start"] > dur / 10 and win["start"] > 90.0:
                sc[i] = 0.0
            if cat == "outro" and win["end"] < dur - dur / 10 and win["end"] < dur - 90.0:
                sc[i] = 0.0
        scores[cat] = sc
    if "sponsor" in scores and "selfpromo" in scores:
        scores["sponsor"] = np.where(scores["selfpromo"] > scores["sponsor"] * COMPETITION_RATIO,
                                      0.0, scores["sponsor"])
    labeled = []
    for cat, (w, b, thr, bk) in models_by_cat.items():
        for seg in kotlin_decode(cat, scores[cat], wins, thr):
            labeled.append(seg)  # [cat, start, end, conf]
    # resolve overlaps: higher confidence wins (IoU > 0.5)
    kept = []
    for seg in sorted(labeled, key=lambda x: -x[3]):
        overlap = False
        for o in kept:
            inter = min(seg[2], o[2]) - max(seg[1], o[1])
            union = max(seg[2], o[2]) - min(seg[1], o[1])
            if union > 0 and inter / union > 0.5:
                overlap = True; break
        if not overlap:
            kept.append(seg)
    kept = [[c, s, e, f] for c, s, e, f in sorted(kept, key=lambda x: x[1])]
    return merge_snap(kept, video["cues"])

def main():
    orig = T.load_dataset()
    hand = T.load_dataset(T.HAND_DATA, hand=True)
    train, val, test = T.split_with_hand(orig, hand)
    shipped = T.read_bin(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "src/main/assets/youpipe_ai.bin"))
    models = {c: (v[2], v[0], THRESHOLDS.get(c, v[1]), shipped["buckets"].get(c, 4096))
              for c, v in shipped["cats"].items()}
    for name, videoset in (("VAL", val), ("TEST", test)):
        gt = {v["id"]: v["gt"] for v in videoset}
        preds_by = {v["id"]: detect(models, v) for v in videoset}
        print(f"== FINAL v4 (shipped weights, recalibrated, competition) {name}")
        for cat in T.CATEGORIES:
            preds = {vid: [(s, e, f) for (s, e, f, c) in segs if c == cat] for vid, segs in preds_by.items()}
            m = T.seg_metrics(preds, gt, cat)
            print(f"  {cat:14s} P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']} {m['errors'][:2]}")

if __name__ == "__main__":
    main()
