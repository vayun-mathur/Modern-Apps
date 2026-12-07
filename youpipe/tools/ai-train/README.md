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
   70/15/15 split (seed 42), trains per-category logistic regressions,
   tunes thresholds on validation, evaluates segment-level IoU P/R/F1 on the
   held-out test split for the shipped bin (baseline) and the new models,
   and exports format v3. Writes `metrics.json` beside it.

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
