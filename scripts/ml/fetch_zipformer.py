#!/usr/bin/env python3
"""Fetch and verify the Rewind streaming Zipformer en-20M INT8 ONNX (Stage A of the library/ml port).

Pins come from rewind/rewind-models.json (SHA-256 per file). This script only
downloads + verifies; the .maml conversion and Vulkan net are Stages B/C.
Usage: python scripts/ml/fetch_zipformer.py [--work DIR]
"""
import argparse, hashlib, json, os, sys, urllib.request

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
MANIFEST = os.path.join(ROOT, "rewind", "rewind-models.json")

def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--work", default="/tmp/rewind-models")
    args = ap.parse_args()
    os.makedirs(args.work, exist_ok=True)
    manifest = json.load(open(MANIFEST))
    ok = True
    for part, entry in manifest["asr"].items():
        if not isinstance(entry, dict): continue
        url, want = entry.get("url"), entry["sha256"]
        path = os.path.join(args.work, entry["file"])
        if not os.path.exists(path) and url:
            print(f"fetch {part}: {url}")
            urllib.request.urlretrieve(url, path)
        got = sha256(path) if os.path.exists(path) else "missing"
        status = "OK" if got == want else "MISMATCH"
        if got != want: ok = False
        print(f"{part}: {status} sha256={got}")
    print("architecture: 5 Zipformer stacks, d_out=512, 80-dim fbank, streaming chunk x=[N,39,80] (from ONNX graph inspection 2026-12-16)")
    sys.exit(0 if ok else 1)

if __name__ == "__main__":
    main()
