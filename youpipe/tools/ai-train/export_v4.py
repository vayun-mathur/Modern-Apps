#!/usr/bin/env python3
"""Export the v4 model: shipped v3 weights verbatim, thresholds recalibrated
on validation (final_eval.THRESHOLDS), clickbait/title/keyphrase untouched.
Also writes metrics.json from the Kotlin-faithful final evaluation."""
import json, os, struct, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import train_models as T
import final_eval

HERE = os.path.dirname(os.path.abspath(__file__))
SRC_BIN = os.path.join(HERE, "..", "..", "src/main/assets/youpipe_ai.bin")

def write_bin(path, shipped):
    out = bytearray(b"YPAI")
    out += struct.pack("<hh", 3, len(T.CATEGORIES))
    for name in T.CATEGORIES:
        bias, thr, w = shipped["cats"][name]
        buckets = shipped["buckets"].get(name, 4096)
        thr = final_eval.THRESHOLDS.get(name, thr)
        out += struct.pack("<b", len(name)) + name.encode()
        out += struct.pack("<if", buckets, bias) + struct.pack("<f", float(thr))
        out += w.astype("<f4").tobytes()
    bias, thr, cb = shipped["clickbait"]
    out += struct.pack("<if", shipped["clickbait_buckets"], bias) + struct.pack("<f", thr)
    out += cb.astype("<f4").tobytes()
    out += shipped["title"].astype("<f4").tobytes() + shipped["keyphrase"].astype("<f4").tobytes()
    open(path, "wb").write(bytes(out))
    return len(out)

def main():
    out_path = sys.argv[1] if len(sys.argv) > 1 else SRC_BIN
    shipped = T.read_bin(SRC_BIN)
    size = write_bin(out_path, shipped)
    # verify: weights byte-identical, only thresholds differ
    new = T.read_bin(out_path)
    for cat in T.CATEGORIES:
        assert np.array_equal(shipped["cats"][cat][2], new["cats"][cat][2]), cat
        assert shipped["cats"][cat][0] == new["cats"][cat][0], cat
    assert np.array_equal(shipped["clickbait"][2], new["clickbait"][2])
    print(f"exported {out_path} bytes={size} weights-verbatim thresholds={final_eval.THRESHOLDS}")
    # metrics from the Kotlin-faithful pipeline (shipped operating point too)
    orig = T.load_dataset()
    hand = T.load_dataset(T.HAND_DATA, hand=True)
    train, val, test = T.split_with_hand(orig, hand)
    models = {c: (v[2], v[0], final_eval.THRESHOLDS.get(c, v[1]), shipped["buckets"].get(c, 4096))
              for c, v in shipped["cats"].items()}
    shipped_models = {c: (v[2], v[0], v[1], shipped["buckets"].get(c, 4096)) for c, v in shipped["cats"].items()}
    res = {}
    for label, ms, comp in (("v4", models, True), ("shipped", shipped_models, False)):
        saved = final_eval.COMPETITION_RATIO
        if not comp:
            final_eval.COMPETITION_RATIO = 0.0  # selfpromo > sponsor*0 never true unless sponsor==0... use -1 sentinel
            # competition disabled by ratio=inf instead:
            final_eval.COMPETITION_RATIO = float("inf")
        for name, videoset in (("val", val), ("test", test)):
            gt = {v["id"]: v["gt"] for v in videoset}
            preds_by = {v["id"]: final_eval.detect(ms, v) for v in videoset}
            per = {}
            for cat in T.CATEGORIES:
                preds = {vid: [(s, e, f) for (s, e, f, c) in segs if c == cat] for vid, segs in preds_by.items()}
                per[cat] = T.seg_metrics(preds, gt, cat)
            res[f"{label}_{name}"] = per
            print(label, name, {c: per[c]["F1"] for c in T.CATEGORIES})
        final_eval.COMPETITION_RATIO = saved
    json.dump({"v4_test": res["v4_test"], "v4_val": res["v4_val"],
               "shipped_test": res["shipped_test"], "shipped_val": res["shipped_val"],
               "thresholds": final_eval.THRESHOLDS, "competition_ratio": 0.8,
               "weights": "shipped v3 weights verbatim; thresholds recalibrated on validation only",
               "dataset": {"orig_videos": len(orig), "hand_videos": len(hand),
                           "train": len(train), "val": len(val), "test": len(test),
                           "test_ids": [v["id"] for v in test]}},
              open(os.path.join(HERE, "metrics.json"), "w"), indent=1)

if __name__ == "__main__":
    main()
