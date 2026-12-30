#!/usr/bin/env bash
# Runs all 7 deterministic parser/protocol fuzz smoke suites (Kotlin + Rust).
#
# Environment overrides:
#   FUZZ_ITERS=<N>             Override iteration count for every target
#                              (unset = per-target built-in defaults:
#                              5000 / 5000 / 5000 / 3000 / 3000 / 3000 / 1500).
#   FUZZ_PROFILE=release|debug Cargo build profile for Rust targets (default: release).
#   JAVA_HOME / ANDROID_HOME   Respected if already set; sensible defaults applied if absent.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

if [[ -d "$HOME/.cargo/bin" && ":$PATH:" != *":$HOME/.cargo/bin:"* ]]; then
    export PATH="$HOME/.cargo/bin:$PATH"
fi

if [[ -z "${JAVA_HOME:-}" && -d "/home/vayun/maos/prebuilts/jdk/jdk21/linux-x86" ]]; then
    export JAVA_HOME="/home/vayun/maos/prebuilts/jdk/jdk21/linux-x86"
fi

if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Android/Sdk" ]]; then
    export ANDROID_HOME="$HOME/Android/Sdk"
fi

FUZZ_PROFILE="${FUZZ_PROFILE:-release}"
case "$FUZZ_PROFILE" in
    release)
        CARGO_PROFILE_ARGS=(--release)
        ;;
    debug)
        CARGO_PROFILE_ARGS=()
        ;;
    *)
        echo "ERROR: unsupported FUZZ_PROFILE='$FUZZ_PROFILE' (expected 'release' or 'debug')" >&2
        exit 2
        ;;
esac

GRADLE_FUZZ_ARGS=()
if [[ -n "${FUZZ_ITERS:-}" ]]; then
    if [[ ! "$FUZZ_ITERS" =~ ^[1-9][0-9]*$ ]]; then
        echo "ERROR: FUZZ_ITERS must be a positive integer, got '$FUZZ_ITERS'" >&2
        exit 2
    fi
    export FUZZ_ITERS
    GRADLE_FUZZ_ARGS+=("-Dfuzz.iters=$FUZZ_ITERS")
    FUZZ_ITERS_DESC="$FUZZ_ITERS"
else
    unset FUZZ_ITERS
    FUZZ_ITERS_DESC="default per target"
fi

run_step() {
    local idx="$1"
    local label="$2"
    shift 2
    local step_start=$SECONDS
    echo ""
    echo "[$idx/7] $label"
    "$@"
    echo "[$idx/7] OK ($((SECONDS - step_start))s)"
}

SECONDS=0
echo "=== Running 7 fuzz smoke targets (profile=$FUZZ_PROFILE, iters=$FUZZ_ITERS_DESC) ==="

run_step 1 ":library:network — Http2HpackFuzzTest" \
    ./gradlew \
        -PformFactor=phone \
        ${GRADLE_FUZZ_ARGS[@]+"${GRADLE_FUZZ_ARGS[@]}"} \
        :library:network:testDevUnitTest \
        --rerun \
        --tests com.vayunmathur.library.network.Http2HpackFuzzTest

run_step 2 ":appstore — PlayAndGrpcFuzzTest" \
    ./gradlew \
        -PformFactor=phone \
        ${GRADLE_FUZZ_ARGS[@]+"${GRADLE_FUZZ_ARGS[@]}"} \
        :appstore:testDevUnitTest \
        --rerun \
        --tests com.vayunmathur.appstore.data.PlayAndGrpcFuzzTest \
        -x :appstore:testDevUnitTestNative

run_step 3 ":watch (watch_tls) — tests/fuzz_tls.rs" \
    cargo test -p watch_tls --locked ${CARGO_PROFILE_ARGS[@]+"${CARGO_PROFILE_ARGS[@]}"} --test fuzz_tls

run_step 4 ":uniflix (uniflix_js) — tests/fuzz_js.rs" \
    cargo test -p uniflix_js --locked ${CARGO_PROFILE_ARGS[@]+"${CARGO_PROFILE_ARGS[@]}"} --test fuzz_js

run_step 5 ":code (code_git) — tests/fuzz_git.rs" \
    cargo test -p code_git --locked ${CARGO_PROFILE_ARGS[@]+"${CARGO_PROFILE_ARGS[@]}"} --test fuzz_git

run_step 6 ":weather (weather_om) — tests/fuzz_om.rs" \
    cargo test -p weather_om --locked ${CARGO_PROFILE_ARGS[@]+"${CARGO_PROFILE_ARGS[@]}"} --test fuzz_om

run_pdf_fuzz() {
    cargo test -p pdf_render --locked ${CARGO_PROFILE_ARGS[@]+"${CARGO_PROFILE_ARGS[@]}"} --test fuzz_pdf
    cargo test -p pdf_render --locked ${CARGO_PROFILE_ARGS[@]+"${CARGO_PROFILE_ARGS[@]}"} --lib fuzz_render
}

run_step 7 ":pdf (pdf_render) — tests/fuzz_pdf.rs + src/fuzz_render_tests.rs" \
    run_pdf_fuzz

echo ""
echo "=== All 7 fuzz targets passed in ${SECONDS}s ==="
