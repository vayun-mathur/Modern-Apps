#!/usr/bin/env python3
"""YouPipe on-device AI trainer (v3).

Trains tiny hashed logistic-regression segment classifiers over caption
windows, evaluates them with segment-level IoU precision/recall/F1 on a
held-out video split, and exports youpipe_ai.bin.

Feature extraction here is the reference implementation; the Kotlin runtime
(TrainedModels/SponsorSegmentDetector) mirrors it bit-for-bit. See
youpipe/tools/ai-train/README.md for the format and the sync contract.
"""
import argparse, html, json, math, os, random, re, struct, sys
import numpy as np

DATA = os.environ.get("YOUPIPE_AI_DATA", os.path.join(os.path.dirname(os.path.abspath(__file__)), "data"))
HAND_DATA = os.environ.get("YOUPIPE_AI_HAND_DATA", os.path.join(os.path.dirname(os.path.abspath(__file__)), "handlabeled"))
CATEGORIES = ["sponsor", "selfpromo", "interaction", "intro", "outro", "preview", "music_offtopic", "filler"]
WINDOW_S = 10.0

# ---------------------------------------------------------------- hashing
def fnv_bucket(feature: str, buckets: int) -> int:
    h = -3750763034362895579
    for ch in feature:
        h ^= ord(ch)
        h = (h * 1099511628211) & 0xFFFFFFFFFFFFFFFF
        if h >= 1 << 63:
            h -= 1 << 64
    return (h & 0x7FFFFFFFFFFFFFFF) % buckets

TOKEN_RE = re.compile(r"[^a-z0-9']+")
def tokenize(text: str):
    return [t for t in TOKEN_RE.split(text.lower()) if len(t) >= 2]

# ---------------------------------------------------------------- captions
TS_RE = re.compile(r"(\d+):(\d\d):(\d\d)\.(\d+) --> (\d+):(\d\d):(\d\d)\.(\d+)")
TAG_RE = re.compile(r"<[^>]+>")
def parse_vtt(path):
    cues, lines = [], open(path, encoding="utf-8", errors="ignore").read().splitlines()
    i = 0
    while i < len(lines):
        m = TS_RE.search(lines[i])
        if not m:
            i += 1; continue
        g = [int(x) for x in m.groups()]
        start = ((g[0] * 60 + g[1]) * 60 + g[2]) + g[3] / 1000.0
        end = ((g[4] * 60 + g[5]) * 60 + g[6]) + g[7] / 1000.0
        text = ""
        i += 1
        while i < len(lines) and lines[i].strip():
            text = (text + " " + html.unescape(TAG_RE.sub("", lines[i])).strip()).strip(); i += 1
        if text:
            cues.append({"start": start, "end": end, "text": text})
    # collapse rolling-caption repeats like the Kotlin VttParser
    out = []
    for c in cues:
        if out and c["text"].startswith(out[-1]["text"]):
            suffix = c["text"][len(out[-1]["text"]):].strip()
            if suffix:
                out.append({"start": c["start"], "end": c["end"], "text": suffix})
        elif not out or c["text"] != out[-1]["text"]:
            out.append(c)
    return out

def windows_of(cues):
    wins, start, end, texts = [], None, None, []
    for cue in cues:
        if start is None:
            start = cue["start"]
        if cue["start"] - start >= WINDOW_S and texts:
            wins.append({"start": start, "end": end, "text": " ".join(texts)})
            start, texts = cue["start"], []
        texts.append(cue["text"]); end = max(end or 0, cue["end"])
    if texts:
        wins.append({"start": start, "end": end, "text": " ".join(texts)})
    for w in wins:
        w["cues"] = [c for c in cues if c["end"] > w["start"] and c["start"] < w["end"]]
    return wins

# ---------------------------------------------------------------- features
def context_tokens(win, duration, prev_end, bigram_counts):
    toks = tokenize(win["text"])
    feats = []
    center = (win["start"] + win["end"]) / 2.0
    feats.append(f"x:pos{min(9, int(10 * center / max(duration, 1.0)))}")
    span = max(win["end"] - win["start"], 1.0)
    wps = len(toks) / span
    feats.append("x:wps" + ("0" if wps < 2 else "1" if wps < 3.5 else "2" if wps < 5 else "3" if wps < 6.5 else "4"))
    letters = [c for c in win["text"] if c.isalpha()]
    caps = sum(1 for c in letters if c.isupper()) / max(len(letters), 1)
    feats.append("x:caps" + ("0" if caps < 0.05 else "1" if caps < 0.2 else "2" if caps < 0.5 else "3"))
    if any("[music]" in c["text"].lower() or "♪" in c["text"] for c in win["cues"]):
        feats.append("x:music")
    gap = 0.0 if prev_end is None else win["start"] - prev_end
    feats.append("x:gap" + ("0" if gap < 0.5 else "1" if gap < 1.5 else "2" if gap < 3 else "3"))
    bigrams = list(zip(toks, toks[1:]))
    rep = (sum(1 for b in bigrams if bigram_counts.get(b, 0) > 1) / max(len(bigrams), 1)) if bigrams else 0.0
    feats.append("x:rep" + ("0" if rep < 0.1 else "1" if rep < 0.3 else "2"))
    feats.append("x:dur" + ("0" if duration < 300 else "1" if duration < 900 else "2" if duration < 1800 else "3"))
    return feats

SELF_NOUNS = {"store", "shop", "merch", "membership", "members", "channel", "course",
              "newsletter", "storefront", "patreon", "programs", "program", "site", "website"}
COMMON_TOKENS = {"the", "and", "with", "for", "official", "channel", "youtube", "video", "videos"}

def v4_context_tokens(win, channel):
    """First-party / channel context tokens (mode 'v4', on top of v3).

    x:selfoffer — first-person possessive near an own-offer noun (my store,
    our membership...): first-party promotion, the classic sponsor FP.
    x:channame — a channel-name token is spoken in the window: creators
    name their own channel/store far more than a sponsor's brand.
    Mirrored in Kotlin SponsorSegmentDetector.contextFeatures.
    """
    toks = tokenize(win["text"])
    feats = []
    if any(t in ("my", "our") for t in toks) and any(t in SELF_NOUNS for t in toks):
        feats.append("x:selfoffer")
    if channel:
        chan = [t for t in tokenize(channel) if len(t) >= 3 and t not in COMMON_TOKENS]
        if chan and any(t in chan for t in toks):
            feats.append("x:channame")
    return feats

def feature_counts(win, duration, prev_end, bigram_counts, mode, channel=None):
    """mode: 'v2' (4096 uni/bi), 'v3' (+trigrams, char-grams, context) or
    'v4' (v3 + first-party/channel context tokens)."""
    toks = tokenize(win["text"])
    feats = [f"w:{t}" for t in toks]
    feats += [f"b:{a} {b}" for a, b in zip(toks, toks[1:])]
    if mode in ("v3", "v4"):
        feats += [f"t:{a} {b} {c}" for a, b, c in zip(toks, toks[1:], toks[2:])]
        for t in toks:
            if len(t) >= 4:
                feats += [f"c:{t[i:i+4]}" for i in range(len(t) - 3)]
        feats += context_tokens(win, duration, prev_end, bigram_counts)
        if mode == "v4":
            feats += v4_context_tokens(win, channel)
    counts = {}
    for f in feats:
        counts[f] = counts.get(f, 0) + 1
    return counts  # raw counts; scaling happens in design()

def video_bigram_counts(wins):
    from collections import Counter
    c = Counter()
    for w in wins:
        toks = tokenize(w["text"])
        for b in set(zip(toks, toks[1:])):
            c[b] += 1
    return c

# ---------------------------------------------------------------- dataset
def load_dataset(data_dir=DATA, hand=False):
    videos = []
    if not os.path.isdir(data_dir):
        return videos
    for f in sorted(os.listdir(data_dir)):
        if not f.endswith(".json"):
            continue
        meta = json.load(open(os.path.join(data_dir, f)))
        if "videoID" not in meta:
            continue
        vid = meta["videoID"]
        vtts = [x for x in os.listdir(data_dir) if x.startswith(vid) and x.endswith(".vtt")]
        if not vtts:
            continue
        cues = parse_vtt(os.path.join(data_dir, vtts[0]))
        duration = meta.get("duration") or (cues[-1]["end"] if cues else 0)
        if not cues or not duration:
            continue
        wins = windows_of(cues)
        bg = video_bigram_counts(wins)
        prev = None
        for w in wins:
            w["ctx"] = {"duration": duration, "prev_end": prev, "bg": bg}
            prev = w["end"]
            w["labels"] = set()
            wmid = (w["start"] + w["end"]) / 2
            for s in meta["segments"]:
                overlap = max(0.0, min(w["end"], s["end"]) - max(w["start"], s["start"]))
                if overlap >= 0.5 * (w["end"] - w["start"]):
                    w["labels"].add(s["category"])
        channel = meta.get("channel")
        if not channel:
            chmap_f = os.path.join(data_dir, "channels.json")
            if os.path.exists(chmap_f):
                channel = json.load(open(chmap_f)).get(vid)
        videos.append({"id": vid, "title": meta.get("title"), "channel": channel, "duration": duration,
                       "cues": cues, "wins": wins, "gt": meta["segments"], "hand": hand})
    return videos

def split_videos(videos, seed=42):
    idx = list(range(len(videos))); random.Random(seed).shuffle(idx)
    n = len(idx); ntr, nva = int(0.70 * n), int(0.15 * n)
    return ([videos[i] for i in idx[:ntr]], [videos[i] for i in idx[ntr:ntr + nva]],
            [videos[i] for i in idx[ntr + nva:]])

def split_with_hand(orig, hand, seed=42):
    """Original videos keep the exact seed-42 70/15/15 split (held-out test
    is unchanged); hand-labeled videos are train/validation only (85/15,
    seed 43), never test, so the held-out metric stays honest."""
    train, val, test = split_videos(orig, seed=seed)
    idx = list(range(len(hand))); random.Random(43).shuffle(idx)
    nva = max(1, int(0.15 * len(idx))) if len(idx) >= 7 else 0
    val_hand = [hand[i] for i in idx[:nva]]
    train_hand = [hand[i] for i in idx[nva:]]
    return train + train_hand, val + val_hand, test

# ---------------------------------------------------------------- model
def design(videos, cats, mode, buckets):
    rows, ys = [], {c: [] for c in cats}
    for v in videos:
        for w in v["wins"]:
            rows.append(feature_counts(w, v["duration"], w["ctx"]["prev_end"], w["ctx"]["bg"], mode, v.get("channel")))
            for c in cats:
                ys[c].append(1.0 if c in w["labels"] else 0.0)
    X = np.zeros((len(rows), buckets), dtype=np.float32)
    for i, r in enumerate(rows):
        for f, val in r.items():
            X[i, fnv_bucket(f, buckets)] += val
    if mode in ("v3", "v4"):
        # log-count + L2 row norm: keeps per-feature signal strong despite
        # the much larger v3 feature count (mirrored in Kotlin hashCounts).
        X = np.where(X > 0, 1.0 + np.log(np.maximum(X, 1.0)), 0.0).astype(np.float32)
        X /= np.maximum(np.linalg.norm(X, axis=1, keepdims=True), 1e-9)
    else:
        X /= np.maximum(X.sum(axis=1, keepdims=True), 1e-9)
    return X, {c: np.array(y) for c, y in ys.items()}

def train_lr(X, y, epochs=300, lr=0.2, l2=3e-4, seed=0):
    rng = np.random.default_rng(seed)
    w = np.zeros(X.shape[1], dtype=np.float64); b = 0.0
    pos = max(y.sum(), 1.0); neg = len(y) - pos
    pw = min(math.sqrt(neg / pos), 10.0)
    sw = np.where(y > 0, pw, 1.0)
    mw = np.zeros_like(w); vw = np.zeros_like(w); mb = vb = 0.0
    Xd = X.astype(np.float64)
    for ep in range(1, epochs + 1):
        z = Xd @ w + b
        p = 1 / (1 + np.exp(-np.clip(z, -30, 30)))
        err = (p - y) * sw
        gw = Xd.T @ err / len(y) + l2 * w; gb = err.mean()
        mw = 0.9 * mw + 0.1 * gw; vw = 0.999 * vw + 0.001 * gw * gw
        mb = 0.9 * mb + 0.1 * gb; vb = 0.999 * vb + 0.001 * gb * gb
        w -= lr * (mw / (1 - 0.9 ** ep)) / (np.sqrt(vw / (1 - 0.999 ** ep)) + 1e-8)
        b -= lr * (mb / (1 - 0.9 ** ep)) / (math.sqrt(vb / (1 - 0.999 ** ep)) + 1e-8)
    return w.astype(np.float32), float(b)

def predict(X, w, b):
    return 1 / (1 + np.exp(-np.clip(X.astype(np.float64) @ w + b, -30, 30)))

# ---------------------------------------------------------------- decoding
MIN_DUR = {"sponsor": 12.0, "selfpromo": 12.0}
def decode(scores, wins, hi, lo_ratio=0.6, min_dur=8.0, merge_gap=15.0):
    s = list(scores)
    if len(s) >= 3:
        s = [s[0]] + [0.25 * s[i - 1] + 0.5 * s[i] + 0.25 * s[i + 1] for i in range(1, len(s) - 1)] + [s[-1]]
    lo = hi * lo_ratio
    segs, i = [], 0
    while i < len(s):
        if s[i] >= hi:
            j = i
            while j + 1 < len(s) and s[j + 1] >= lo:
                j += 1
            segs.append([wins[i]["start"], wins[j]["end"], float(np.mean(s[i:j + 1]))])
            i = j + 1
        else:
            i += 1
    # mirror the Kotlin runtime: min-duration filter, merge, filter again
    segs = [x for x in segs if x[1] - x[0] >= min_dur]
    merged = []
    for sgm in segs:
        if merged and sgm[0] - merged[-1][1] <= merge_gap:
            merged[-1][1] = sgm[1]
        else:
            merged.append(list(sgm))
    return [tuple(x) for x in merged if x[1] - x[0] >= min_dur]

def decode_adaptive(scores, wins, hi, lo_ratio=0.6, min_dur=8.0, merge_gap=15.0,
                    short_dur=5.0, short_conf=0.85):
    """Duration-aware decode: a segment shorter than min_dur survives when
    its mean smoothed score is very high (>= short_conf), so sub-12s sponsor
    flashes are not filtered purely for length."""
    s = list(scores)
    if len(s) >= 3:
        s = [s[0]] + [0.25 * s[i - 1] + 0.5 * s[i] + 0.25 * s[i + 1] for i in range(1, len(s) - 1)] + [s[-1]]
    lo = hi * lo_ratio
    segs, i = [], 0
    while i < len(s):
        if s[i] >= hi:
            j = i
            while j + 1 < len(s) and s[j + 1] >= lo:
                j += 1
            segs.append([wins[i]["start"], wins[j]["end"], float(np.mean(s[i:j + 1]))])
            i = j + 1
        else:
            i += 1
    def keep(x):
        dur = x[1] - x[0]
        return dur >= min_dur or (dur >= short_dur and x[2] >= short_conf)
    segs = [x for x in segs if keep(x)]
    merged = []
    for sgm in segs:
        if merged and sgm[0] - merged[-1][1] <= merge_gap:
            merged[-1][1] = sgm[1]
        else:
            merged.append(list(sgm))
    return [tuple(x) for x in merged if keep(x)]

_CUE_CACHE = {}
def cue_scores(video, w, b, mode, buckets):
    key = (video["id"], mode, buckets, id(w))
    if key in _CUE_CACHE:
        return _CUE_CACHE[key]
    """Per-cue probabilities: each cue scored with its neighbours' text
    (prev + cue + next) so single short cues have some context."""
    cues = video["cues"]
    rows = []
    for i, c in enumerate(cues):
        text = " ".join(x["text"] for x in cues[max(0, i - 1):i + 2])
        win = {"start": c["start"], "end": c["end"], "text": text, "cues": [c]}
        rows.append(feature_counts(win, video["duration"], None, video["wins"][0]["ctx"]["bg"] if video["wins"] else {}, mode, video.get("channel")))
    X = np.zeros((len(rows), buckets), dtype=np.float32)
    for i, r in enumerate(rows):
        for f, val in r.items():
            X[i, fnv_bucket(f, buckets)] += val
    if mode in ("v3", "v4"):
        X = np.where(X > 0, 1.0 + np.log(np.maximum(X, 1.0)), 0.0).astype(np.float32)
        X /= np.maximum(np.linalg.norm(X, axis=1, keepdims=True), 1e-9)
    else:
        X /= np.maximum(X.sum(axis=1, keepdims=True), 1e-9)
    out = predict(X, w, b)
    _CUE_CACHE[key] = out
    return out

def refine_boundaries(segs, video, csc, lo, max_shift=10.0):
    """Snap segment edges at cue level: trim edge cues scoring below lo,
    extend into neighbouring cues scoring >= lo, at most max_shift sec."""
    cues = video["cues"]
    if not cues or csc is None:
        return segs
    out = []
    for (s, e, conf) in segs:
        idx = [i for i, c in enumerate(cues) if c["end"] > s and c["start"] < e]
        if not idx:
            out.append((s, e, conf)); continue
        i0, i1 = idx[0], idx[-1]
        while i1 > i0 and csc[i1] < lo and cues[i1]["start"] >= e - max_shift:
            i1 -= 1
        while i0 < i1 and csc[i0] < lo and cues[i0]["end"] <= s + max_shift:
            i0 += 1
        while i0 > 0 and csc[i0 - 1] >= lo and s - cues[i0 - 1]["start"] <= max_shift:
            i0 -= 1
        while i1 + 1 < len(cues) and csc[i1 + 1] >= lo and cues[i1 + 1]["end"] - e <= max_shift:
            i1 += 1
        out.append((cues[i0]["start"], cues[i1]["end"], conf))
    return out

def decode_old(scores, wins, threshold, min_dur):
    segs, cur = [], None
    for sc, w in zip(scores, wins):
        if sc >= threshold:
            if cur and w["start"] - cur[1] <= 3.0:
                cur[1] = w["end"]
            else:
                if cur: segs.append(tuple(cur))
                cur = [w["start"], w["end"]]
    if cur: segs.append(tuple(cur))
    return [s for s in segs if s[1] - s[0] >= min_dur]

def seg_metrics(pred_by_video, gt_by_video, cat, iou_thr=0.3):
    tp = fp = fn = 0; examples = []
    for vid, preds in pred_by_video.items():
        gts = [(g["start"], g["end"]) for g in gt_by_video[vid] if g["category"] == cat]
        used = set()
        for (ps, pe, conf) in preds:
            best, bi = 0.0, -1
            for k, (gs, ge) in enumerate(gts):
                inter = max(0.0, min(pe, ge) - max(ps, gs)); union = max(pe, ge) - min(ps, gs)
                iou = inter / union if union > 0 else 0
                if iou > best: best, bi = iou, k
            if best >= iou_thr and bi not in used:
                tp += 1; used.add(bi)
            else:
                fp += 1
                if len(examples) < 3: examples.append((vid, "FP", round(ps), round(pe)))
        for k in range(len(gts)):
            if k not in used:
                fn += 1
                if len(examples) < 6: examples.append((vid, "FN", round(gts[k][0]), round(gts[k][1])))
    p = tp / max(tp + fp, 1); r = tp / max(tp + fn, 1); f1 = 2 * p * r / max(p + r, 1e-9)
    return {"P": round(p, 3), "R": round(r, 3), "F1": round(f1, 3), "tp": tp, "fp": fp, "fn": fn, "errors": examples}

# ---------------------------------------------------------------- old bin
def read_bin(path):
    data = open(path, "rb").read(); off = 0
    def take(fmt):
        nonlocal off; v = struct.unpack_from("<" + fmt, data, off); off += struct.calcsize("<" + fmt); return v
    magic = data[:4]; off = 4
    version, count = take("hh")
    cats = {}
    buckets_by_cat = {}
    for _ in range(count):
        (nl,) = take("b"); name = data[off:off + nl].decode(); off += nl
        if version == 3:
            (buckets, bias, thr) = take("iff")
        else:
            buckets = 4096; bias, thr = take("ff")
        w = np.frombuffer(data, "<f4", buckets, off).copy(); off += buckets * 4
        cats[name] = (bias, thr, w); buckets_by_cat[name] = buckets
    if version == 3:
        cb_buckets, bias, thr = take("iff")
    else:
        cb_buckets = 4096; bias, thr = take("ff")
    cb = np.frombuffer(data, "<f4", cb_buckets, off).copy(); off += cb_buckets * 4
    title = np.frombuffer(data, "<f4", 8, off).copy(); off += 32
    kp = np.frombuffer(data, "<f4", cb_buckets, off).copy()
    return {"version": version, "cats": cats, "buckets": buckets_by_cat,
            "clickbait": (bias, thr, cb), "clickbait_buckets": cb_buckets,
            "title": title, "keyphrase": kp}

def write_bin_v3(path, seg_models, shipped):
    """seg_models: {cat: (bias, thr, weights, buckets)}; clickbait/title/keyphrase copied."""
    out = bytearray(b"YPAI"); out += struct.pack("<hh", 3, len(seg_models))
    for name in CATEGORIES:
        bias, thr, w, buckets = seg_models[name]
        out += struct.pack("<b", len(name)) + name.encode() + struct.pack("<if", buckets, bias) + struct.pack("<f", thr)
        out += w.astype("<f4").tobytes()
    bias, thr, cb = shipped["clickbait"]
    out += struct.pack("<if", 4096, bias) + struct.pack("<f", thr) + cb.astype("<f4").tobytes()
    out += shipped["title"].astype("<f4").tobytes() + shipped["keyphrase"].astype("<f4").tobytes()
    open(path, "wb").write(bytes(out))
    return len(out)

# ---------------------------------------------------------------- main
def make_decoder(kind, mode, buckets, model_by_cat):
    """Return f(scores, wins, thr, cat, video) -> segments for a decode kind."""
    def run(sc, wins, thr, cat, video):
        if kind == "base":
            return decode(sc, wins, thr, min_dur=MIN_DUR.get(cat, 8.0))
        if kind == "adaptive":
            return decode_adaptive(sc, wins, thr, min_dur=MIN_DUR.get(cat, 8.0))
        # refine / adaptive+refine: cue-level boundary pass after window decode
        segs = (decode_adaptive(sc, wins, thr, min_dur=MIN_DUR.get(cat, 8.0))
                if kind == "adaptive+refine" else decode(sc, wins, thr, min_dur=MIN_DUR.get(cat, 8.0)))
        if video is None or cat not in model_by_cat:
            return segs
        w, b = model_by_cat[cat][0], model_by_cat[cat][1]
        csc = cue_scores(video, w, b, mode, buckets)
        return refine_boundaries(segs, video, csc, thr * 0.6)
    return run

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--old-bin", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "src/main/assets/youpipe_ai.bin"))
    ap.add_argument("--out", default="")
    ap.add_argument("--features", default="v3", choices=["v2", "v3", "v4"],
                    help="v4 is experiment-only: the Kotlin runtime does not emit its context tokens, so never export a v4-features bin")
    ap.add_argument("--decode", default="adaptive+refine",
                    choices=["base", "adaptive", "refine", "adaptive+refine"])
    ap.add_argument("--no-hand", action="store_true", help="ignore handlabeled/ (ablation)")
    args = ap.parse_args()
    mode = args.features
    buckets = 4096 if mode == "v2" else 16384
    orig = load_dataset()
    hand = [] if args.no_hand else load_dataset(HAND_DATA, hand=True)
    videos = orig + hand
    print(f"videos={len(videos)} (orig={len(orig)} hand={len(hand)}) windows={sum(len(v['wins']) for v in videos)}")
    train, val, test = split_with_hand(orig, hand)
    print(f"split train={len(train)} val={len(val)} test={len(test)} test_ids={[v['id'] for v in test]}")
    shipped = read_bin(args.old_bin)
    gt_test = {v["id"]: v["gt"] for v in test}; gt_val = {v["id"]: v["gt"] for v in val}

    def eval_config(name, emode, ebuckets, models, decoder, videoset, gt):
        X, _ = design(videoset, CATEGORIES, emode, ebuckets)
        res = {}
        for cat in CATEGORIES:
            if cat not in models: continue
            w, b, thr = models[cat][0], models[cat][1], models[cat][2]
            preds, off = {}, 0
            for v in videoset:
                n = len(v["wins"]); sc = predict(X[off:off + n], w, b); off += n
                mbc = {cat: models[cat]} if decoder else {}
                preds[v["id"]] = (decoder(sc, v["wins"], thr, cat, v) if decoder
                                  else decode(sc, v["wins"], thr, min_dur=MIN_DUR.get(cat, 8.0)))
            res[cat] = seg_metrics(preds, gt, cat)
        print(f"== {name}")
        for cat, m in res.items(): print(f"  {cat:14s} P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']} {m['errors'][:2]}")
        return res

    # Shipped-bin baseline on THIS test split (v3 bin: v3 features, base decode;
    # v2 bin: v2 features, old decode). This is the honest before-number when
    # the corpus was re-fetched and the split therefore differs from v3's.
    if shipped.get("version") == 3:
        shipped_models = {}
        for c, (bias, thr, w) in shipped["cats"].items():
            shipped_models[c] = (w, bias, thr) if shipped["buckets"].get(c, 4096) > 4096 else (w, bias, thr)
        # per-cat bucket counts differ; evaluate sponsor only in its own space
        baseA = {}
        for cat in CATEGORIES:
            if cat not in shipped["cats"]: continue
            bias, thr, w = shipped["cats"][cat]
            cb = shipped["buckets"].get(cat, 4096)
            cmode = "v3" if cb > 4096 else "v2"
            X, _ = design(test, CATEGORIES, cmode, cb)
            preds, off = {}, 0
            for v in test:
                n = len(v["wins"]); sc = predict(X[off:off + n], w, bias); off += n
                preds[v["id"]] = decode(sc, v["wins"], thr, min_dur=MIN_DUR.get(cat, 8.0))
            baseA[cat] = seg_metrics(preds, gt_test, cat)
        print("== BASELINE shipped-bin on this test split")
        for cat, m in baseA.items(): print(f"  {cat:14s} P={m['P']:.3f} R={m['R']:.3f} F1={m['F1']:.3f} tp={m['tp']} fp={m['fp']} fn={m['fn']}")
    else:
        shipped_models = {c: (v[2], v[0], v[1]) for c, v in shipped["cats"].items()}
        old_dec = lambda sc, wins, thr, cat, video=None: [(s, e, 0.0) for s, e in decode_old(sc, wins, thr, 18.0 if cat in ("sponsor", "selfpromo") else 8.0)]
        baseA = eval_config("BASELINE shipped-bin v2+old-decode TEST", "v2", 4096, shipped_models, old_dec, test, gt_test)

    # Train the chosen feature mode; tune hi + decode kind on VALIDATION only.
    Xtr, ytr = design(train, CATEGORIES, mode, buckets)
    Xva, _ = design(val, CATEGORIES, mode, buckets)
    models = {}
    val_scores = {}
    for cat in CATEGORIES:
        if ytr[cat].sum() < 20: continue
        w, b = train_lr(Xtr, ytr[cat])
        val_scores[cat] = (w, float(b))
        best = (0.5, -1, args.decode)
        for kind in ("base", "adaptive", "refine", "adaptive+refine"):
            dec = make_decoder(kind, mode, buckets, {cat: (w, float(b))})
            for hi in np.arange(0.20, 0.92, 0.05):
                preds, off = {}, 0
                for v in val:
                    n = len(v["wins"]); sc = predict(Xva[off:off + n], w, b); off += n
                    preds[v["id"]] = dec(sc, v["wins"], float(hi), cat, v)
                m = seg_metrics(preds, gt_val, cat)
                if m["F1"] > best[1]: best = (float(hi), m["F1"], kind)
        models[cat] = (w, float(b), best[0], best[1], best[2])
        print(f"{mode} {cat}: poswin={int(ytr[cat].sum())} hi={best[0]:.2f} valF1={best[1]:.3f} decode={best[2]}")
    # Per-category decode kinds chosen on validation; test evaluated once.
    def test_decoder(sc, wins, thr, cat, video):
        kind = models[cat][4] if cat in models else "base"
        return make_decoder(kind, mode, buckets, models)(sc, wins, thr, cat, video)
    results = eval_config(f"NEW {mode} TEST (val-chosen decode)", mode, buckets, models, test_decoder, test, gt_test)
    val_res = eval_config(f"NEW {mode} VAL", mode, buckets, models, test_decoder, val, gt_val)

    if args.out:
        seg = {}
        for cat in CATEGORIES:
            if cat in models and models[cat][3] > 0:
                w, b, thr = models[cat][0], models[cat][1], models[cat][2]
                seg[cat] = (b, thr, w, buckets)
            elif cat in models:
                w, b, thr = models[cat][0], models[cat][1], models[cat][2]
                seg[cat] = (b, 0.92, w, buckets)
            else:
                bias, thr, w = shipped["cats"][cat]
                seg[cat] = (bias, 0.92, w, shipped.get("buckets", {}).get(cat, 4096))
        size = write_bin_v3(args.out, seg, shipped)
        print(f"exported {args.out} bytes={size}")
        json.dump({"baseline_shipped": baseA, "new": results, "val": val_res,
                   "features": mode, "decode_by_cat": {c: models[c][4] for c in models},
                   "thresholds": {c: models[c][2] for c in models},
                   "dataset": {"orig_videos": len(orig), "hand_videos": len(hand),
                               "train": len(train), "val": len(val), "test": len(test),
                               "test_ids": [v["id"] for v in test]}},
                  open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "metrics.json"), "w"), indent=1)

if __name__ == "__main__":
    main()
