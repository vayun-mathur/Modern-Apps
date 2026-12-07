#!/usr/bin/env python3
"""Mine candidate videos for hand-labeling (Phase 1, youpipe AI v4).

Two pools:
  hardneg  — search-driven: reviews/unboxings/travel/hauls/setup tours,
             i.e. sponsor-ADJACENT content. No SponsorBlock consultation.
  shortflash — SponsorBlock is used ONLY to select videos that contain a
             short (<15 s) sponsor segment; labeling afterwards is done
             from the captions alone (selection method disclosed in
             handlabeled/README.md).

Downloads English captions + metadata (title/channel/duration) into
hand_new/ as <id>.en.vtt + <id>.stub.json, and writes a readable
<id>.txt transcript (mm:ss per cue) for the labeling pass.
Needs ./yt-dlp beside it and the proxy in http_proxy.
"""
import json, os, re, subprocess, sys, urllib.parse, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
YTDLP = os.path.join(HERE, "yt-dlp")
OUT = os.path.join(HERE, "hand_new")
os.makedirs(OUT, exist_ok=True)
os.environ.setdefault("http_proxy", "http://[::1]:18080")
os.environ.setdefault("https_proxy", "http://[::1]:18080")

HARDNEG_QUERIES = [
    "product review honest review 2025", "unboxing first impressions review",
    "travel vlog city guide tips", "my desk setup tour 2025",
    "amazon haul favorites", "skincare routine products I use",
    "what's in my bag everyday carry", "home office tour setup",
    "coffee setup tour home barista", "gaming room tour setup",
    "van life tour build", "apartment tour favorites",
]
SHORT_QUERIES = [
    "tech review 2025", "gadget review 2025", "app review tutorial",
    "gaming news 2025", "science news explained",
]

def run(args, timeout=240):
    return subprocess.run(args, capture_output=True, text=True, timeout=timeout)

def search_ids(q, n=12):
    r = run([YTDLP, "--js-runtimes", "node", "--flat-playlist", "--print", "%(id)s\t%(channel)s\t%(duration)s",
             f"ytsearch{n}:{q}"], 180)
    out = []
    for line in r.stdout.splitlines():
        p = line.split("\t")
        if len(p) == 3 and re.fullmatch(r"[A-Za-z0-9_-]{11}", p[0]):
            try: dur = float(p[2])
            except Exception: dur = 0
            if 180 <= dur <= 2400:
                out.append((p[0], p[1], dur))
    return out

def sb_short_sponsors(vid):
    url = "https://sponsor.ajay.app/api/skipSegments?" + urllib.parse.urlencode(
        {"videoID": vid, "categories": json.dumps(["sponsor"])})
    try:
        with urllib.request.urlopen(url, timeout=15) as r:
            segs = json.load(r)
        return [(s["segment"][0], s["segment"][1]) for s in segs
                if s["segment"][1] - s["segment"][0] < 15.0]
    except Exception:
        return None

def captions(vid):
    dest_prefix = os.path.join(OUT, vid)
    for f in os.listdir(OUT):
        if f.startswith(vid) and f.endswith(".vtt"):
            return os.path.join(OUT, f)
    run([YTDLP, "--js-runtimes", "node", "--skip-download", "--write-auto-subs",
         "--write-subs", "--sub-langs", "en.*", "--sub-format", "vtt",
         "-o", dest_prefix + ".%(ext)s", f"https://www.youtube.com/watch?v={vid}"])
    for f in os.listdir(OUT):
        if f.startswith(vid) and f.endswith(".vtt"):
            return os.path.join(OUT, f)
    return None

def meta_of(vid):
    r = run([YTDLP, "--js-runtimes", "node", "--skip-download", "--print",
             "%(title)s\t%(channel)s\t%(duration)s", f"https://www.youtube.com/watch?v={vid}"], 120)
    p = r.stdout.strip().split("\t")
    if len(p) == 3:
        try: return p[0], p[1], float(p[2])
        except Exception: pass
    return None, None, None

TS = re.compile(r"(\d+):(\d\d):(\d\d)\.(\d+) -->")

def transcript_txt(vtt, txt):
    lines = open(vtt, encoding="utf-8", errors="ignore").read().splitlines()
    out, i = [], 0
    seen = ""
    while i < len(lines):
        m = TS.search(lines[i])
        if not m:
            i += 1; continue
        g = [int(x) for x in m.groups()]
        t = (g[0] * 60 + g[1]) * 60 + g[2] + g[3] / 1000.0
        i += 1; text = ""
        while i < len(lines) and lines[i].strip():
            text = (text + " " + re.sub(r"<[^>]+>", "", lines[i]).strip()).strip(); i += 1
        if text and text != seen:
            out.append(f"[{int(t//60):02d}:{int(t%60):02d}] {text}")
            seen = text
    open(txt, "w").write("\n".join(out))

def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else "hardneg"
    existing = set()
    for d in (os.path.join(HERE, "handlabeled"), OUT):
        if os.path.isdir(d):
            existing |= {f[:11] for f in os.listdir(d) if f.endswith(".json")}
    picked = []
    if mode == "hardneg":
        cands = []
        for q in HARDNEG_QUERIES:
            try: cands += search_ids(q)
            except Exception as e: print("search fail", q, e, flush=True)
        seen = set()
        for vid, ch, dur in cands:
            if vid in seen or vid in existing: continue
            seen.add(vid); picked.append(vid)
            if len(picked) >= 60: break
    else:
        cands = []
        for q in SHORT_QUERIES:
            try: cands += search_ids(q, 20)
            except Exception as e: print("search fail", q, e, flush=True)
        seen = set()
        for vid, ch, dur in cands:
            if vid in seen or vid in existing: continue
            seen.add(vid)
            short = sb_short_sponsors(vid)
            if short:
                picked.append(vid); print("shortflash candidate", vid, short, flush=True)
            if len(picked) >= 30: break
    print("candidates", len(picked), flush=True)
    ok = 0
    for vid in picked:
        cap = captions(vid)
        if not cap: continue
        t, ch, dur = meta_of(vid)
        if not t: continue
        json.dump({"videoID": vid, "title": t, "channel": ch, "duration": dur,
                   "pool": mode, "segments": []},
                  open(os.path.join(OUT, f"{vid}.stub.json"), "w"))
        transcript_txt(cap, os.path.join(OUT, f"{vid}.txt"))
        ok += 1; print("ok", ok, vid, t[:60], flush=True)
    print("DONE", mode, ok)

if __name__ == "__main__":
    main()
