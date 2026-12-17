# Page detection results

The detector changed in four steps with no model change. The fit now uses the model's soft probability map, with a sub-pixel refinement and a fix for the half-pixel offset of contour coordinates. Each side is snapped to the paper's real edge in the image when a clear edge exists. Pages that touch the frame edge are handled by padding the mask and clamping corners to the frame, and the drawn outline is steadier. The web app now detects again on the captured still, not only on the live frame.

## Live view (640×480)

| Group | score (baseline) | score (After Task 4) | Miss rate (baseline) | Miss rate (After Task 4) |
|---|---|---|---|---|
| clutter | 19.49 | 14.37 | 7.9% | 2.6% |
| curl | 3.40 | 3.38 | 0.0% | 0.0% |
| edge | 30.18 | 25.33 | 21.1% | 7.9% |
| lowcontrast | 8.55 | 5.88 | 0.0% | 0.0% |
| plain | 2.28 | 0.97 | 0.0% | 0.0% |
| ruled | 7.41 | 1.99 | 5.3% | 0.0% |
| shadow | 2.25 | 1.11 | 0.0% | 0.0% |
| tilt | 1.94 | 1.02 | 0.0% | 0.0% |
| all | 9.44 | 6.76 | 4.3% | 1.3% |

## Captured photo (2000×1500)

| Group | score (baseline) | score (After Task 4) | Miss rate (baseline) | Miss rate (After Task 4) |
|---|---|---|---|---|
| clutter | 26.43 | 16.28 | 0.0% | 0.0% |
| curl | 13.11 | 11.26 | 0.0% | 0.0% |
| edge | 87.50 | 67.64 | 0.0% | 0.0% |
| lowcontrast | 23.37 | 12.65 | 0.0% | 0.0% |
| plain | 11.24 | 3.26 | 0.0% | 0.0% |
| ruled | 13.42 | 5.26 | 0.0% | 0.0% |
| shadow | 8.81 | 2.05 | 0.0% | 0.0% |
| tilt | 7.85 | 1.05 | 0.0% | 0.0% |
| all | 23.97 | 14.93 | 0.0% | 0.0% |

## What the numbers mean

`score` is the mean corner error in pixels over all scenes in a group. Each scene counts the mean of its four corner errors, capped at 10% of the frame diagonal. A miss costs that same cap, so a detector that gives up is not rewarded. Lower is better. All scenes are generated, not real photos.

## Known limits

- Stacked sheets: a second sheet of the same grey sticking out beyond the top sheet looks like paper outside a mask that errs inward, so its edge wins (bounded by what sticks out).
- The dark-margin rule (a candidate more than 2 px inside the mask line needs the same grey outside it as beyond the mask line) can also block a true inward correction when the mask lies outside the paper over a table with a band or shadow just outside the paper; that side then falls back to the mask line.
- A clamped quad for a cut-off page crops only the visible part of the page.
- The remaining `edge` error comes from the model's mask (stops short of the border, ragged or hourglass); the pipeline cannot recover what the mask does not show.
- The outline smoothing filter also applies to the ID-card outline (display only; captures use raw quads).
- Remaining error on pages touching the frame edge and on busy backgrounds comes from the model's mask.
- Not yet verified on a real phone.

For the commands and the step-by-step tables, see `docs/detection-baseline.md`.
