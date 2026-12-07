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
3. `final_eval.py` + `export_v4.py` — the current shipped configuration is
   not a retrain: it is the shipped v3 weights with thresholds
   recalibrated on validation and the sponsor/selfpromo competition rule
   (below). `final_eval.py` evaluates that exact configuration through a
   Kotlin-faithful pipeline (positional gates, hysteresis decode, minimum
   durations, merge/snap, overlap resolution, competition) and
   `export_v4.py` writes the recalibrated bin plus `metrics.json`,
   verifying the weights are byte-identical to the shipped ones.
   Helper evaluations: `eval_shipped_all.py` (per-category threshold /
   boundary-refinement comparison on shipped weights),
   `eval_competition.py`, `eval_adaptive.py`, `eval_refine_iou.py`.

## Current shipped configuration (v4)

Weights: the v3 logistic-regression weights, verbatim (16384-bucket
categories and the carried-over 4096-bucket clickbait/title/keyphrase
weights). A 2026-12 re-fetch of the SponsorBlock corpus (148 videos)
plus 89 hand-labeled videos retrained from scratch scores worse on
validation than the shipped weights (sponsor val F1 0.29 retrained vs
0.46 shipped), with and without the hand data, so no retrained weights
are shipped.

Thresholds are recalibrated per category on validation only
(`final_eval.THRESHOLDS`, recorded in `metrics.json`): sponsor 0.35,
selfpromo 0.20, outro 0.20, preview 0.20; interaction, intro,
music_offtopic and filler keep the 0.92 precision gate (they never
match, or flood, at lower thresholds on validation).

Competition: sponsor window scores are zeroed wherever the selfpromo
probability exceeds 0.8x the sponsor probability, before sponsor
decoding (mirrored in `SponsorSegmentDetector`). On validation this
takes sponsor F1 0.462 -> 0.514 at the 0.35 threshold with no recall
loss; first-party promotion is the top sponsor false-positive class.

Rejected on validation evidence (kept out): full retraining (above);
v4 first-party/channel context features (`x:selfoffer`, `x:channame` —
validation and test metrics identical to v3 features); duration-aware
short-segment decoding (validation grid flat or worse: sub-12s reads
are diluted inside 10 s windows, so single-window candidates that pass
are mostly false positives); cue-level boundary refinement (no
validation mean-IoU gain: 0.368 vs 0.364 at the shipped threshold).

Clickbait and the title ranker keep their carried-over weights and
threshold verbatim: no labeled clickbait corpus exists in this
directory to re-tune against, so there is no validation-supported
change and no regression by construction.

## Hand-labeled data

`handlabeled/` is a hand-made dataset (89 videos, captions included,
committed because it is small and is itself the asset; the bulk `data/`
corpus stays uncommitted). It was labeled by reading transcripts
directly, without consulting SponsorBlock labels, under the rules in
`handlabeled/README.md`. The trainer loads it automatically
(`YOUPIPE_AI_HAND_DATA` overrides the location) and assigns its videos
85/15 to train/validation only (seed 43) — never to the held-out test
split — so adding it cannot leak into the reported metric.
`mine_hand.py` fetches caption candidates for labeling (sponsor-adjacent
search pools; SponsorBlock is used only to *select* a short-segment
pool, never to label), `make_labels.py` writes labels at cue
granularity with a per-segment rationale, `region.py`/`show_cues.py`
print clean cues for boundary work. To extend it: fetch English
captions for a new video, label its segments at cue granularity with a
per-segment rationale, add `<id>.json` + `<id>.en.vtt` here, and re-run
the trainer with the original corpus in `YOUPIPE_AI_DATA`.

## Format v3

`YPAI`, version 3. Per segment category: name, bucket count, bias,
threshold, float32 weights. Then clickbait (same layout), 8 title-ranker
weights, keyphrase log-odds. Categories trained with enough data use
16384 buckets and the v3 feature set; clickbait/keyphrase and rare
categories keep their shipped 4096-bucket v2 weights verbatim, so
clickbait/title behaviour cannot regress. Categories that never match
on validation are exported with a 0.92 precision gate instead of
flooding false positives.

## Feature sync contract

Trainer and Kotlin must stay bit-identical: FNV-1a hashing, tokenization,
word uni/bi/tri-grams, character 4-grams, the `x:` context tokens
(position, speech rate, caps, music, gap, repetition, duration), v3
log-count + L2 normalization, window building, smoothing, hysteresis
(lo = 0.6 * threshold), minimum durations, cue-edge snapping, and the
sponsor/selfpromo competition rule. `AiDetectionTest` pins hash buckets
at both bucket counts; any change on one side requires the same change
on the other and a re-run here.
