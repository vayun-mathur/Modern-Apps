# YouPipe AI trainer

Offline trainer for the on-device models in `youpipe/src/main/assets/youpipe_ai.bin`.
Nothing here runs on device; it produces the weights the Kotlin runtime
(`domain/TrainedModels.kt`, `domain/SponsorSegmentDetector.kt`) loads.

## Pipeline

1. `fetch_dataset.py` — collects YouTube ids via yt-dlp search, keeps videos
   with SponsorBlock segments, downloads English captions (yt-dlp, needs the
   `yt-dlp` binary beside it and an HTTP proxy in `http_proxy`). Writes
   `<id>.json` (SponsorBlock ground truth) + `<id>.*.vtt` per video into
   `data/` (set `YOUPIPE_AI_DATA` elsewhere; data is never committed).
2. `train_models.py --old-bin <shipped.bin> --out <new.bin>` — video-level
   70/15/15 split (seed 42) of the SponsorBlock corpus, trains per-category
   logistic regressions, tunes thresholds on validation, evaluates
   segment-level IoU P/R/F1 per category on the held-out test split, and
   exports format v3. Writes `metrics.json` beside it. `--old-bin` may be
   the shipped v2 bin (adds the old-decode baseline) or the current v3 bin
   (baseline skipped; compare the v3 runs before/after on the same test
   split — the test video ids are printed and recorded in `metrics.json`).

## Hand-labeled data

`handlabeled/` is a small hand-made dataset (40 videos, captions included,
committed because it is small and is itself the asset; the bulk `data/`
corpus stays uncommitted). It was labeled by reading transcripts directly,
without consulting SponsorBlock labels, under the rules in
`handlabeled/README.md`. The trainer loads it automatically
(`YOUPIPE_AI_HAND_DATA` overrides the location) and assigns its videos
85/15 to train/validation only (seed 43) — never to the held-out test
split — so adding it cannot leak into the reported metric. To extend it:
fetch English captions for a new video, label its segments at cue
granularity with a per-segment rationale, add `<id>.json` + `<id>.en.vtt`
here, and re-run the trainer with the original corpus in
`YOUPIPE_AI_DATA`.

## Format v3

`YPAI`, version 3. Per segment category: name, bucket count, bias,
threshold, float32 weights. Then clickbait (same layout), 8 title-ranker
weights, keyphrase log-odds. Categories trained with enough data use
16384 buckets and the v3 feature set; clickbait/keyphrase and rare
categories keep their shipped 4096-bucket v2 weights verbatim, so
clickbait/title behaviour cannot regress. Categories that never match on
validation are exported with a 0.92 precision gate instead of flooding
false positives.

## Feature sync contract

Trainer and Kotlin must stay bit-identical: FNV-1a hashing, tokenization,
word uni/bi/tri-grams, character 4-grams, the `x:` context tokens
(position, speech rate, caps, music, gap, repetition, duration), v3
log-count + L2 normalization, window building, smoothing, hysteresis
(lo = 0.6 * threshold), minimum durations and cue-edge snapping.
`AiDetectionTest` pins hash buckets at both bucket counts; any change on
one side requires the same change on the other and a re-run here.
