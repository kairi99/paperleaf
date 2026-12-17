# Page detection baseline

Commands (from the repo root; Python venv as in `tools/requirements.txt`, JDK 21 via `tools/env.sh`):

```
# 1. Generate scenes, truth and model masks into build/detection-set/ (about 2.5 min, ~110 MB, git-ignored)
.venv/bin/python -I tools/make_detection_set.py

# 2. Evaluate the current pipeline; writes build/detection-eval/report.json (about 20 s)
./gradlew :imaging:test --tests '*DetectionEvalTest*' --rerun
```

Step 2 is skipped with a message if the set is missing. `--rerun` is needed because Gradle cannot see that the set
changed. Generator self-check: `.venv/bin/python -I tools/test_make_detection_set.py`. Both folders are under `build/`
and never committed.

## How it is measured
- Scenes: 304 at 640x480 (38 per group, run in LIVE mode) and 160 at 2000x1500 (20 per group, CAPTURE mode). Every
  scene is generated (no photos): a page (plain, ruled, printed text or table) warped onto a background, with its
  four true corners saved. Frames are JPEG q95. `lowcontrast` has the background only 6-14 grey levels below the paper.
- The ONNX model gets the whole frame squashed to 256x256, (x - 127.5) / 127.5. The mask is thresholded at 0.5 like
  `DocumentDetector` does, then goes through `detectDocumentQuad`.
- Corner error: detected corners are matched to the truth by the best cyclic ordering (either winding); error is the
  Euclidean distance per corner in source pixels (pixel edges as origin).
- **`score` is the number that judges a change.** Per scene: mean of the 4 corner errors, capped at 10% of the frame
  diagonal (64 px at 640x480, 250 px at 2000x1500); a miss (no quad) costs that same cap. `score` is the mean over all
  scenes of the group, and "p95 (all scenes)" is the 95th percentile of those per-scene values. A miss therefore never
  helps.
- "Detected-only" mean and p95 pool the corners of scenes that got a quad: they exclude misses and are uncapped, so
  they flatter a detector that gives up. Shown for information only. Miss rate is the share of scenes with no quad.
- Mean ms is the time of `detectDocumentQuad` only (JVM, no model); it is noisy, expect +-30%.
- The source image is not read by the current pipeline; `DetectionEvalTest.detect` receives its path for later stages.

## Known limits of the harness
- The model-input resize is cv2 `INTER_LINEAR` (no antialias), an approximation of the app's `ResizeOp`.
- The detector's contour coordinates are mask pixel indices with no half-pixel offset, a systematic bias of about 0.5
  mask pixel (about 1.2 px at 640x480). It belongs to the current pipeline and is measured as is; a later task fixes it.
- `edge` scenes cover single-side overflow (or exact touching) only; pages cut at a corner are not generated.

## Baseline (current pipeline, seed 20261210)

### LIVE (640x480)
| Group | Scenes | score | p95 (all scenes) | detected-only mean | detected-only p95 | Miss rate | Mean ms |
|---|---|---|---|---|---|---|---|
| clutter | 38 | 19.49 | 80.00 | 14.46 | 59.41 | 7.9% | 1.2 |
| curl | 38 | 3.40 | 6.39 | 3.40 | 6.18 | 0.0% | 1.2 |
| edge | 38 | 30.18 | 80.00 | 18.49 | 72.36 | 21.1% | 1.2 |
| lowcontrast | 38 | 8.55 | 22.44 | 8.55 | 27.78 | 0.0% | 1.2 |
| plain | 38 | 2.28 | 3.39 | 2.28 | 4.81 | 0.0% | 1.2 |
| ruled | 38 | 7.41 | 18.14 | 3.38 | 6.41 | 5.3% | 1.2 |
| shadow | 38 | 2.25 | 3.39 | 2.25 | 4.66 | 0.0% | 1.2 |
| tilt | 38 | 1.94 | 3.04 | 1.94 | 4.45 | 0.0% | 1.7 |
| all | 304 | 9.44 | 65.31 | 6.47 | 25.66 | 4.3% | 1.3 |

### CAPTURE (2000x1500)
| Group | Scenes | score | p95 (all scenes) | detected-only mean | detected-only p95 | Miss rate | Mean ms |
|---|---|---|---|---|---|---|---|
| clutter | 20 | 26.43 | 71.14 | 26.43 | 109.46 | 0.0% | 13.6 |
| curl | 20 | 13.11 | 20.26 | 13.11 | 24.98 | 0.0% | 10.5 |
| edge | 20 | 87.50 | 207.25 | 111.33 | 410.16 | 0.0% | 13.9 |
| lowcontrast | 20 | 23.37 | 49.21 | 23.37 | 78.40 | 0.0% | 12.7 |
| plain | 20 | 11.24 | 20.85 | 11.24 | 18.30 | 0.0% | 12.3 |
| ruled | 20 | 13.42 | 35.99 | 13.42 | 20.27 | 0.0% | 10.9 |
| shadow | 20 | 8.81 | 11.64 | 8.81 | 17.15 | 0.0% | 7.5 |
| tilt | 20 | 7.85 | 9.77 | 7.85 | 14.87 | 0.0% | 6.7 |
| all | 160 | 23.97 | 89.25 | 26.95 | 88.66 | 0.0% | 11.0 |

## After Task 2 (sub-pixel outline from the soft output)

What changed: the app and harness now hand the pipeline the model's 8-bit probabilities (`Mask.toProbabilityMat`)
instead of only the 0.5-binarised mask. LIVE finds the outline on the soft map at threshold 0.8; CAPTURE still
searches its 7 thresholds and minAreaRect fallback on the binary mask. Both then move each side onto the 0.9 level of
the probability map with sub-pixel precision (`quad/SubpixelRefine.kt`), and the half-pixel offset of the contour
coordinates is fixed. The harness feeds soft probabilities and calls `detectDocumentQuad`, as the app does.

### LIVE (640x480)
| Group | Scenes | score | p95 (all scenes) | detected-only mean | detected-only p95 | Miss rate | Mean ms |
|---|---|---|---|---|---|---|---|
| clutter | 38 | 15.66 | 80.00 | 12.20 | 55.40 | 5.3% | 1.9 |
| curl | 38 | 3.46 | 5.89 | 3.46 | 6.45 | 0.0% | 1.3 |
| edge | 38 | 28.45 | 80.00 | 29.19 | 158.57 | 10.5% | 1.2 |
| lowcontrast | 38 | 8.14 | 21.50 | 8.14 | 29.89 | 0.0% | 1.7 |
| plain | 38 | 1.66 | 2.97 | 1.66 | 3.35 | 0.0% | 0.9 |
| ruled | 38 | 4.10 | 5.68 | 4.10 | 8.00 | 0.0% | 1.2 |
| shadow | 38 | 1.77 | 2.76 | 1.77 | 3.97 | 0.0% | 1.3 |
| tilt | 38 | 1.75 | 2.65 | 1.75 | 3.83 | 0.0% | 1.4 |
| all | 304 | 8.12 | 43.22 | 7.46 | 28.66 | 2.0% | 1.4 |

### CAPTURE (2000x1500)
| Group | Scenes | score | p95 (all scenes) | detected-only mean | detected-only p95 | Miss rate | Mean ms |
|---|---|---|---|---|---|---|---|
| clutter | 20 | 21.87 | 68.28 | 21.87 | 109.39 | 0.0% | 13.5 |
| curl | 20 | 11.73 | 16.52 | 11.73 | 21.84 | 0.0% | 12.0 |
| edge | 20 | 85.13 | 206.57 | 109.06 | 420.04 | 0.0% | 14.1 |
| lowcontrast | 20 | 21.95 | 50.12 | 21.95 | 62.40 | 0.0% | 14.4 |
| plain | 20 | 8.31 | 17.49 | 8.31 | 16.77 | 0.0% | 10.0 |
| ruled | 20 | 12.65 | 34.04 | 12.65 | 25.84 | 0.0% | 9.0 |
| shadow | 20 | 6.02 | 8.83 | 6.02 | 12.10 | 0.0% | 8.7 |
| tilt | 20 | 6.04 | 8.95 | 6.04 | 12.43 | 0.0% | 6.8 |
| all | 160 | 21.71 | 87.10 | 24.70 | 87.20 | 0.0% | 11.1 |

### Options tried (score, LIVE all / CAPTURE all; baseline 9.44 / 23.97)
Note: the first soft-input rows were measured with a bug (8-bit input was rescaled by 255 and saturated); only the
fixed numbers are listed here.
- Half-pixel fix only (binary mask): confirmed bias of about 0.5 mask px (synthetic test `axisAlignedQuadHasNoHalfPixelShift`,
  the legacy path still shows it). Plain 2.28 to 1.84 alone.
- Refine at the 0.5 level: worse than before (plain 2.3 vs 1.84) and edge scenes lost their quad. Measured reason: on the
  generated scenes the model's 0.5 contour lies a median 0.55 mask px OUTSIDE the true edge (0.6: 0.45, 0.7: 0.32,
  0.8: 0.19, 0.9: 0.05), so the level is set to 0.9 (EDGE_LEVEL).
- LIVE initial threshold on the soft map, refine at 0.9 (LIVE all): 0.5 = 9.72, 0.7 = 8.73, 0.75 = 8.29, 0.8 = 8.12,
  0.85 = 8.70, 0.9 = 8.15 (but lowcontrast 8.97, worse than baseline 8.55). Multi-threshold with QuadScore: 0.5/0.7/0.9 =
  7.98, 0.7/0.9 = 7.99, 0.8/0.9 = 8.01, at 2.5 to 3.8 ms against 1.4 ms: over the +2 ms budget or not worth it.
  Single 0.8 chosen.
- CAPTURE search on the soft map (7 thresholds, QuadScore): all 22.14 but clutter 28.82 (baseline 26.43, worse);
  `0.9` alone 23.18, `0.5/0.7/0.9` 22.82. Search on the binary mask (unchanged behaviour) then refine on soft: 21.71, every
  group better. Chosen.

Caveat: the 0.9 level and the 0.55 px bias come from the generated scenes and the harness's own resize; check on real photos.

## After Task 3 (sides snapped to the paper's real edges in the image)

What changed: `detectDocumentQuad` takes the frame's luma (`gray`, 8-bit, any resolution with the frame's ratio: the app converts the analysis bitmap, the harness reads the scene JPEG as grey). After the mask-based and sub-pixel quad,
`quad/EdgeRefinement.kt` looks, at 24 positions along each side, within 1.5% of the short side, for sharp brightness steps along the side's normal.
A line that at least 60% of the positions agree on (within 1.5 px at 480 px, scaled with the frame; within 4 degrees of the old side) replaces the side.
Both edge directions are tried and the line nearest to the old side wins (a printed border inside the page has the other direction; a table edge beyond a weak paper edge is further away).
A side without such a line, or on the frame border, keeps its mask line. Corner moves over 4% of the diagonal, corners outside the frame and non-convex results fall back to the old quad.
The step windows (3 px and 6 px at 480 px) grow with the frame size, because edges are blurrier at 2 MP.
The harness passes the image to the same entry point as the app.

Fix round 1 (the tables below are after it; Task 3's first numbers are in the report): a candidate edge now needs paper-like grey just inside it (median of a strip well inside the mask line, tolerance max(6, 4 MAD)) and grey at least 0.4 of the step away from paper 3.5 and 5.5 px outside it, so table edges, shadow edges, printed borders and text strokes are not candidates. Among the lines most positions agree on (one vote per position), the outermost wins. The edge position is the middle of the step plateau.

### LIVE (640x480)
| Group | Scenes | score | p95 (all scenes) | detected-only mean | detected-only p95 | Miss rate | Mean ms |
|---|---|---|---|---|---|---|---|
| clutter | 38 | 14.34 | 80.00 | 10.78 | 57.50 | 5.3% | 2.2 |
| curl | 38 | 3.38 | 5.28 | 3.38 | 6.09 | 0.0% | 2.3 |
| edge | 38 | 27.62 | 80.00 | 28.20 | 156.71 | 10.5% | 3.3 |
| lowcontrast | 38 | 5.88 | 19.87 | 5.88 | 29.81 | 0.0% | 2.8 |
| plain | 38 | 0.97 | 1.13 | 0.97 | 1.36 | 0.0% | 2.2 |
| ruled | 38 | 1.99 | 1.15 | 1.99 | 1.34 | 0.0% | 2.5 |
| shadow | 38 | 1.11 | 1.60 | 1.11 | 1.96 | 0.0% | 2.4 |
| tilt | 38 | 1.02 | 1.17 | 1.02 | 1.48 | 0.0% | 2.1 |
| all | 304 | 7.04 | 42.14 | 6.35 | 28.62 | 2.0% | 2.5 |

### CAPTURE (2000x1500)
| Group | Scenes | score | p95 (all scenes) | detected-only mean | detected-only p95 | Miss rate | Mean ms |
|---|---|---|---|---|---|---|---|
| clutter | 20 | 16.17 | 65.25 | 16.17 | 109.37 | 0.0% | 17.1 |
| curl | 20 | 11.26 | 16.17 | 11.26 | 22.93 | 0.0% | 14.1 |
| edge | 20 | 81.49 | 205.27 | 105.41 | 420.87 | 0.0% | 14.3 |
| lowcontrast | 20 | 12.65 | 43.95 | 12.65 | 62.75 | 0.0% | 13.3 |
| plain | 20 | 3.26 | 3.53 | 3.26 | 1.85 | 0.0% | 12.0 |
| ruled | 20 | 5.26 | 30.47 | 5.26 | 12.20 | 0.0% | 11.6 |
| shadow | 20 | 2.47 | 5.94 | 2.47 | 10.02 | 0.0% | 10.6 |
| tilt | 20 | 1.05 | 1.31 | 1.05 | 1.66 | 0.0% | 10.3 |
| all | 160 | 16.70 | 82.91 | 19.69 | 87.17 | 0.0% | 12.9 |

Refinement alone (EdgeRefinementTest, median of 25 runs): about 1.6 ms at 640x480 (1.5 ms on a text-dense frame), about 2.7 ms at 2000x1500.

## After Task 4 (pages touching the frame edge, steadier outline)

What changed in the imaging module (`edge` group; Android display filter is not measured by this harness):
- Measured causes for `edge` (38 LIVE scenes): in 11 of 38 the model's mask is wrong where the page leaves the frame (it stops 10 to 100 px short of the border, is ragged, or closes the page early, IoU with the clipped truth 0.1 to 0.7), and in 11 more it has a notch of 20 to 30 px at the border (IoU 0.88 to 0.96, corner error 10 to 22 px). The pipeline then also (a) found no outline when only three sides were left (the contour has no edge along the frame border, because Canny sees none there), (b) snapped a side lying on the frame border to the nearest line inside the frame, and (c) rejected quads with a corner a pixel outside the frame. Pixel-accurate answers need the image, not the mask.
- The mask is put in a 3 px empty border before the contour is found, so a page cut by the frame has a closed outline. With only three sides, the nearest frame border is the fourth (LIVE only: CAPTURE keeps its minAreaRect fallback).
- Corners up to 5% outside the frame are clamped to it instead of rejected (`clampToFrame`, used before and after the sub-pixel step and by the edge snapping).
- A side lying on the frame border (both ends within 1% of the same border) keeps its line: neither refinement touches it.
- Edge snapping: a candidate more than 2 px inside the mask line needs the same grey just outside it as beyond the mask line (a printed band along the edge fails this).

### LIVE (640x480)
| Group | Scenes | score | p95 (all scenes) | detected-only mean | detected-only p95 | Miss rate | Mean ms |
|---|---|---|---|---|---|---|---|
| clutter | 38 | 14.37 | 80.00 | 13.54 | 65.66 | 2.6% | 3.2 |
| curl | 38 | 3.38 | 5.28 | 3.38 | 6.09 | 0.0% | 3.7 |
| edge | 38 | 25.33 | 80.00 | 27.19 | 152.01 | 7.9% | 3.7 |
| lowcontrast | 38 | 5.88 | 19.87 | 5.88 | 29.81 | 0.0% | 3.2 |
| plain | 38 | 0.97 | 1.13 | 0.97 | 1.36 | 0.0% | 3.3 |
| ruled | 38 | 1.99 | 1.15 | 1.99 | 1.34 | 0.0% | 3.8 |
| shadow | 38 | 1.11 | 1.60 | 1.11 | 1.96 | 0.0% | 3.0 |
| tilt | 38 | 1.02 | 1.17 | 1.02 | 1.48 | 0.0% | 2.3 |
| all | 304 | 6.76 | 38.58 | 6.66 | 29.64 | 1.3% | 3.3 |

### CAPTURE (2000x1500)
| Group | Scenes | score | p95 (all scenes) | detected-only mean | detected-only p95 | Miss rate | Mean ms |
|---|---|---|---|---|---|---|---|
| clutter | 20 | 16.28 | 67.47 | 16.28 | 109.37 | 0.0% | 18.4 |
| curl | 20 | 11.26 | 16.17 | 11.26 | 22.93 | 0.0% | 16.1 |
| edge | 20 | 67.64 | 186.26 | 67.64 | 403.99 | 0.0% | 15.6 |
| lowcontrast | 20 | 12.65 | 43.95 | 12.65 | 62.75 | 0.0% | 15.8 |
| plain | 20 | 3.26 | 3.53 | 3.26 | 1.85 | 0.0% | 13.8 |
| ruled | 20 | 5.26 | 30.47 | 5.26 | 12.20 | 0.0% | 12.9 |
| shadow | 20 | 2.05 | 4.45 | 2.05 | 5.22 | 0.0% | 11.9 |
| tilt | 20 | 1.05 | 1.31 | 1.05 | 1.66 | 0.0% | 11.6 |
| all | 160 | 14.93 | 65.76 | 14.93 | 84.58 | 0.0% | 14.5 |

Against "After Task 3": `edge` LIVE 27.62 to 25.33 (miss rate 10.5% to 7.9%), CAPTURE 81.49 to 67.64. Other groups: within noise (clutter CAPTURE +0.11 from one scene that was already wrong; CAPTURE shadow 2.47 to 2.05; LIVE clutter misses 5.3% to 2.6%).
Where the `edge` gain comes from (LIVE / CAPTURE score): padded mask + clamp + border-side skip together 27.41 / 67.64 (measured together; CAPTURE gains only here); three sides plus the frame border (LIVE only) 27.41 to 25.33 and 10.5% to 7.9% misses. A "paper goes on to the border" extension of a side was tried (LIVE 21.94, CAPTURE 39.75) and REMOVED: its evidence (outside is paper-grey) is the same as a white page on a white desk, and the safe form (mask within 8% of the border) cannot reach scenes 004 and 028, where the mask stops about 20% short. That is its cost: about 3.4 LIVE and 28 CAPTURE `edge` score.
Tried and dropped: a wider search (4% of the short side) for sides near the border (no gain).
Mean ms is noisy (+-30%).

## Known limits
- Stacked sheets: a second sheet of the same grey sticking out beyond the top sheet looks like paper outside a mask that errs inward, so its edge wins (bounded by what sticks out).
- The dark-margin rule (a candidate more than 2 px inside the mask line needs the same grey outside it as beyond the mask line) can also block a true inward correction when the mask lies outside the paper over a table with a band or shadow just outside the paper; that side then falls back to the mask line.
- A clamped quad for a cut-off page crops only the visible part of the page.
- The remaining `edge` error comes from the model's mask (stops short of the border, ragged or hourglass); the pipeline cannot recover what the mask does not show.
- The outline smoothing filter also applies to the ID-card outline (display only; captures use raw quads).

## Web port (Task 5)

`web/src/detect` (quad.ts, subpixel.ts, edges.ts, model.ts) is a line-for-line port of the pipeline above; `web/tests/goldens/quad.json`
holds what `WebGoldensTest` gets from the Kotlin code (soft maps and, for the refinement cases, grey frames in; quads in mask pixels out,
LIVE and CAPTURE), and `web/tests/quad.test.ts` holds the port to 1e-9 mask px (measured worst 6e-14). Regenerate with
`WEB_GOLDENS_OUT=web/tests/goldens/quad.json ./gradlew :imaging:test --tests '*WebGoldensTest*'`.
The live loop reads the frame once more at 640 px on the long side (luma for the refinement); a capture, and an import, detect again on the
still with the grey frame at most 2 MP. Only the drawn outline goes through the 1-euro filter (`OutlineFilter` in web/src/camera/outline.ts).

