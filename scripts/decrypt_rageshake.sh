#!/usr/bin/env bash
# Decrypt a MARSPQC1 (ML-KEM-768 + AES-256-GCM) encrypted Rageshake report.
#
# Usage:
#   scripts/decrypt_rageshake.sh [--key <mlkem768-priv.der>] <encrypted.zip|payload.enc> [out.zip]
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export PATH="$HOME/.cargo/bin:$PATH"

BIN="$REPO_ROOT/target/release/rageshake_decrypt"
NEEDS_BUILD=0
if [[ ! -x "$BIN" ]]; then
  NEEDS_BUILD=1
elif [[ "$REPO_ROOT/scripts/rageshake_decrypt/Cargo.toml" -nt "$BIN" ]]; then
  NEEDS_BUILD=1
else
  while IFS= read -r src; do
    if [[ "$src" -nt "$BIN" ]]; then
      NEEDS_BUILD=1
      break
    fi
  done < <(find "$REPO_ROOT/scripts/rageshake_decrypt/src" "$REPO_ROOT/library/e2ee-p2p/src/main/rust/src" -name '*.rs')
fi

if [[ "$NEEDS_BUILD" -eq 1 ]]; then
  cargo build --release --manifest-path "$REPO_ROOT/Cargo.toml" -p rageshake_decrypt --quiet
fi

exec "$BIN" "$@"
