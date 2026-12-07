# Hand-labeled segment dataset

Forty videos hand-labeled from their English captions by an agent reading
the transcripts directly. SponsorBlock labels were not consulted while
labeling; they were used only afterwards for a spot-check (below). Each
`<videoID>.json` sits beside the caption file `<videoID>.en.vtt` it was
labeled from, in the same per-video format the trainer reads for the main
dataset (`videoID`, `title`, `duration`, `segments[]` with `category`,
`start`, `end` in seconds at caption-cue granularity). Every positive
segment also carries a `rationale` naming the brand and the evidence
phrase (sponsor code, link, "our sponsor", own-store/membership pitch).

Counts: 89 videos, 125 segments — sponsor 31 (in 23 videos), selfpromo
27, interaction 45, intro 9, outro 11, preview 2, filler 0,
music_offtopic 0. Sixty-six videos have no sponsor segment; they are
valuable negatives and are kept deliberately. The 2026-12 v4 batch
(49 videos, 48 segments: sponsor 15 in 10 videos, selfpromo 14,
interaction 19) is weighted to sponsor-adjacent hard negatives —
product reviews, unboxings, travel vlogs, hauls and setup tours chosen
by search, labeled from captions with SponsorBlock not consulted — and
includes sub-15s sponsor flashes (a 4s discount-code reminder, a 5s
opening sponsor name-drop, an 8s affiliate code, an 11s sponsor
mention). Explicit "not sponsored" / "non-sponsored channel" videos
are labeled sponsor-negative on purpose.

## Labeling rules

- `sponsor`: a distinct third-party promotion inside the video — explicit
  "sponsor / sponsored by" disclosure, a brand read with a code, URL or
  "link in the description", or a sent-product pitch with a discount code.
  A whole review of a product is not a sponsor segment without that
  evidence; only the pitch itself is marked.
- `selfpromo`: the creator's own store, brand, memberships, affiliate
  links/codes where the creator earns, or plugs for their own videos.
- `interaction`: an explicit ask to like, subscribe, comment, share or
  hit the bell.
- `intro` / `outro`: opening greeting/premise and closing thanks/sign-off.
- `preview`: a recap or tease of episode content (used for the podcast
  recaps here).
- `filler` / `music_offtopic`: none were marked — the caption sets had no
  segment that was honestly only filler or music, and categories are not
  forced.
- Boundaries are snapped to caption cues. A second pass re-read every
  label and trimmed cues of pre/post content.

## SponsorBlock spot-check (after labeling, labels not edited to match)

Five sponsor-bearing videos were compared with SponsorBlock community
segments afterwards. All 7 sponsor segments in those videos had a
SponsorBlock sponsor segment at IoU >= 0.3 (IoUs 0.88, 0.62, 0.93, 0.60,
0.32, 0.44, 0.79). Differences are boundary style, not presence: these
labels cover the full pitch including its lead-in, while SponsorBlock
sometimes splits one read into short pieces (e.g. Surfshark in
`BtmUJDueMP4` is two short SponsorBlock segments inside one pitch here).
A sponsor-negative check (`sfyL4BswUeE`) also agreed: no SponsorBlock
sponsor segment.

## Training use

`train_models.py` loads this directory automatically
(`YOUPIPE_AI_HAND_DATA` overrides it). Hand-labeled videos are split
85/15 train/validation with seed 43 and are never placed in the held-out
test split, which stays the original SponsorBlock corpus split (seed 42),
so before/after metrics are comparable.
