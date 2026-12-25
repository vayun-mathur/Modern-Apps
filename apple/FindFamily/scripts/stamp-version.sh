#!/usr/bin/env bash
# stamp-version.sh [Info.plist] [version.txt]
# Writes Modern-Apps version.txt into the app's Info.plist (in place):
#   CFBundleVersion            = line 1 (numeric code, e.g. 20261105)
#   CFBundleShortVersionString = line 2 minus leading "v" and trailing letters,
#                                with +10 added to the major version
#                                (v2.7.1 -> 12.7.1, v2.6.11b -> 12.6.11, v3.0.0 -> 13.0.0),
#                                keeping App Store versions strictly above 4.1 while
#                                staying deterministically mapped to version.txt
#                                (Apple only accepts dot-separated integers).
# Run on a throwaway checkout (the release builder clones fresh).
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
PLIST="${1:-$HERE/FindFamilyiOS/Info.plist}"
VERSION_FILE="${2:-$HERE/../../version.txt}"

CODE=$(sed -n '1p' "$VERSION_FILE" | tr -d '[:space:]')
NAME=$(sed -n '2p' "$VERSION_FILE" | tr -d '[:space:]')
RAW_SHORT=$(printf '%s' "$NAME" | sed -E 's/^v//; s/[^0-9.]+$//')

[[ "$CODE" =~ ^[0-9]+$ ]] || { echo "stamp-version: bad version code '$CODE'" >&2; exit 1; }
[[ "$RAW_SHORT" =~ ^[0-9]+(\.[0-9]+){0,2}$ ]] || { echo "stamp-version: cannot map '$NAME' to an Apple version" >&2; exit 1; }

if [[ "$RAW_SHORT" == *.* ]]; then
  MAJOR="${RAW_SHORT%%.*}"
  REST=".${RAW_SHORT#*.}"
else
  MAJOR="$RAW_SHORT"
  REST=""
fi
SHORT="$((10#$MAJOR + 10))${REST}"

python3 - "$PLIST" "$SHORT" "$CODE" <<'EOF'
import plistlib, sys
path, short, code = sys.argv[1:]
with open(path, "rb") as f:
    info = plistlib.load(f)
info["CFBundleShortVersionString"] = short
info["CFBundleVersion"] = code
with open(path, "wb") as f:
    plistlib.dump(info, f)
EOF

echo "stamp-version: $SHORT ($CODE) -> $PLIST"
