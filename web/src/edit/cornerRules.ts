// SPDX-License-Identifier: GPL-3.0-or-later
// Ported to TypeScript from Paperleaf's CornerRules.kt. Corners are relative (0 to 1) points of the upright photo, in TL, TR, BR, BL order.
import type { Point, Quad } from '../detect/quad'

export const WHOLE_PHOTO: Quad = [{ x: 0, y: 0 }, { x: 1, y: 0 }, { x: 1, y: 1 }, { x: 0, y: 1 }]
const MIN_AREA = 0.02

/** Shoelace area as a fraction of the photo (always positive). */
export function cornersArea(c: Quad): number {
  let sum = 0
  for (let i = 0; i < 4; i++) { const a = c[i], b = c[(i + 1) % 4]; sum += a.x * b.y - b.x * a.y }
  return Math.abs(sum) / 2
}

/** Convex, not crossed, not mirrored, inside the photo, at least 2% of it. */
export function cornersValid(c: Quad): boolean {
  if (c.length !== 4 || c.some((p) => !Number.isFinite(p.x) || !Number.isFinite(p.y) || p.x < 0 || p.x > 1 || p.y < 0 || p.y > 1)) return false
  // y down, TL TR BR BL turns clockwise: every turn >= 0. A bow tie turns both ways; a mirrored shape turns the other way.
  for (let i = 0; i < 4; i++) {
    const a = c[i], b = c[(i + 1) % 4], d = c[(i + 2) % 4]
    if ((b.x - a.x) * (d.y - b.y) - (b.y - a.y) * (d.x - b.x) < 0) return false
  }
  return cornersArea(c) >= MIN_AREA
}

const clamp01 = (v: number) => Math.min(1, Math.max(0, v))

/** Moves corner `i` by (dx, dy), stopping at the photo's edge. */
export function nudge(c: Quad, i: number, dx: number, dy: number): Quad {
  const o = c.map((p) => ({ ...p })) as Quad
  o[i] = { x: clamp01(c[i].x + dx), y: clamp01(c[i].y + dy) }
  return o
}

/** Moves corner `i` to `p` (clamped to the photo); keeps the old corners if the result is not a valid shape. */
export function moveCorner(c: Quad, i: number, p: Point): Quad {
  const n = nudge(c, i, p.x - c[i].x, p.y - c[i].y)
  return cornersValid(n) ? n : c
}

export const startCorners = (saved?: Quad | null): Quad => (saved && cornersValid(saved) ? saved : WHOLE_PHOTO)
/** Where Reset goes: the detected corners, else the saved ones, else the whole photo. Invalid shapes are skipped. */
export const resetCorners = (detected?: Quad | null, saved?: Quad | null): Quad =>
  [detected, saved].find((q): q is Quad => !!q && cornersValid(q)) ?? WHOLE_PHOTO
