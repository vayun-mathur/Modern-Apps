import concurrent.futures, json, os, re, subprocess, sys, urllib.request, urllib.parse
PROXY="http://[::1]:18080"
os.environ.update(http_proxy=PROXY, https_proxy=PROXY)
YTDLP=os.path.join(os.path.dirname(os.path.abspath(__file__)),"yt-dlp")
OUT=os.path.join(os.path.dirname(os.path.abspath(__file__)),"data")
QUERIES=["tech review 2024","smartphone review","pc build guide","gaming setup tour","cooking tutorial recipe","fitness workout program","personal finance tips","travel vlog guide","diy home improvement","makeup tutorial","car review test drive","video essay analysis","science explained","history documentary explained","productivity tools review","crypto investing explained","language learning lesson","photography tutorial","music production tutorial","book review summary"]
def search_ids(q):
    r=subprocess.run([YTDLP,"--js-runtimes","node","--flat-playlist","--print","id",f"ytsearch25:{q}"],capture_output=True,text=True,timeout=180)
    return [l.strip() for l in r.stdout.splitlines() if re.fullmatch(r"[A-Za-z0-9_-]{11}",l.strip())]
def sb_segments(vid):
    url="https://sponsor.ajay.app/api/skipSegments?"+urllib.parse.urlencode({"videoID":vid,"categories":json.dumps(["sponsor","selfpromo","interaction","intro","outro","preview","music_offtopic","filler"])})
    try:
        with urllib.request.urlopen(url,timeout=20) as r: return json.load(r)
    except Exception: return None
def captions(vid):
    dest=os.path.join(OUT,f"{vid}.vtt")
    if os.path.exists(dest): return dest
    r=subprocess.run([YTDLP,"--js-runtimes","node","--skip-download","--write-auto-subs","--write-subs","--sub-langs","en.*","--sub-format","vtt","-o",os.path.join(OUT,f"{vid}.%(ext)s"),f"https://www.youtube.com/watch?v={vid}"],capture_output=True,text=True,timeout=240)
    for f in os.listdir(OUT):
        if f.startswith(vid) and f.endswith(".vtt"): return os.path.join(OUT,f)
    return None
def title_of(vid):
    r=subprocess.run([YTDLP,"--js-runtimes","node","--skip-download","--print","%(title)s\t%(duration)s",f"https://www.youtube.com/watch?v={vid}"],capture_output=True,text=True,timeout=120)
    p=r.stdout.strip().split("\t"); return (p[0], float(p[1])) if len(p)==2 and p[1] not in ("NA","") else (None,None)
ids=[]
for q in QUERIES:
    try: ids+=search_ids(q)
    except Exception as e: print("search fail",q,e,flush=True)
ids=list(dict.fromkeys(ids)); print("candidate ids",len(ids),flush=True)
meta={}
with concurrent.futures.ThreadPoolExecutor(16) as ex:
    for vid,segs in zip(ids, ex.map(sb_segments, ids)):
        if segs: meta[vid]=segs
print("with segments",len(meta),flush=True)
# keep up to 200 with segments; negatives: captioned videos without segments handled in trainer sampling (same pool, sb empty unknown due to 404 vs error -> treat None as unknown, only explicit [] impossible; skip negatives from this pool)
picked=list(meta)[:220]
ok=0
with concurrent.futures.ThreadPoolExecutor(6) as ex:
    for vid,cap in zip(picked, ex.map(captions,picked)):
        if not cap: continue
        t,d=title_of(vid)
        json.dump({"videoID":vid,"title":t,"duration":d,"segments":[{"category":s["category"],"start":s["segment"][0],"end":s["segment"][1]} for s in meta[vid]]}, open(os.path.join(OUT,f"{vid}.json"),"w"))
        ok+=1; print("ok",ok,vid,flush=True)
print("DONE captioned",ok)
