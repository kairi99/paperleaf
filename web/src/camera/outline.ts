/*
 * Copyright 2025-2026 The FairScan authors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
// Ported to TypeScript for Paperleaf Web in 2026.
// From ShownOutline.kt, OutlineMotion.kt, CameraBinding.kt (nextOutline) and CameraScreen.kt (OutlineLayer) of this
// project (adapted from FairScan). Time-based like Android: a move lasts OUTLINE_MOVE_MS whatever the detection rate.
import type { Point, Quad } from '../detect/quad'
import { mapQuadToView } from './mapping'

export const OUTLINE_MOVE_MS = 110 // one detection result interval at about 9 results a second

const dist = (a: Point, b: Point) => Math.hypot(a.x - b.x, a.y - b.y)
const maxCornerDistance = (a: Quad, b: Quad) => Math.max(...a.map((p, i) => dist(p, b[i])))

/**
 * Decides which outline the screen draws; looser than auto-capture so the outline follows a moving page.
 * A result is shown when the previous result had a page and every corner moved at most `agreeMove` from it.
 * A miss, or a page that moved more than `agreeMove`, counts towards hiding: `missesToHide` in a row hide the outline.
 */
export class ShownOutline {
  private shown: Quad | null = null
  private previous: Quad | null = null
  private misses = 0

  constructor(private readonly missesToHide = 3, private readonly agreeMove = 0.08) {}

  onResult(quad: Quad | null): Quad | null {
    const last = this.previous
    this.previous = quad
    if (!quad) {
      if (++this.misses >= this.missesToHide) this.shown = null
    } else {
      const agrees = last ? maxCornerDistance(last, quad) <= this.agreeMove
        : this.shown !== null && maxCornerDistance(this.shown, quad) <= this.agreeMove
      if (!agrees) {
        if (++this.misses >= this.missesToHide) this.shown = null
      } else {
        this.misses = 0
        if (last) this.shown = quad
      }
    }
    return this.shown
  }

  reset() { this.shown = null; this.previous = null; this.misses = 0 }
}

/** Blends two quads corner by corner; fraction is limited to 0-1 and is exact at 0 and 1. */
export function lerpQuad(from: Quad, to: Quad, fraction: number): Quad {
  if (Number.isNaN(fraction)) throw new Error('fraction must not be NaN')
  const f = Math.min(1, Math.max(0, fraction))
  const mix = (a: Point, b: Point): Point => ({ x: a.x * (1 - f) + b.x * f, y: a.y * (1 - f) + b.y * f })
  return from.map((p, i) => mix(p, to[i])) as Quad
}

/** Returns `to` with its corner names turned (never reversed) so each is as close as possible to the same corner of `from`. Only for drawing. */
export function alignCorners(from: Quad, to: Quad): Quad {
  const cost = (s: number) => from.reduce((sum, a, i) => { const b = to[(i + s) % 4]; return sum + (a.x - b.x) ** 2 + (a.y - b.y) ** 2 }, 0)
  const costs = [0, 1, 2, 3].map(cost), best = Math.min(...costs)
  const s = costs[0] === best ? 0 : costs.indexOf(best) // a tie keeps the original names
  return [to[s], to[(1 + s) % 4], to[(2 + s) % 4], to[(3 + s) % 4]]
}

/** Everything that decides whether two outlines share coordinates: frame size, rotation and view size. */
export type OutlineSpace = { frameWidth: number; frameHeight: number; rotationDegrees: number; viewWidth: number; viewHeight: number }
export type OutlineStep = { kind: 'hide' } | { kind: 'show' } | { kind: 'move'; from: Quad; to: Quad }

const sameSpace = (a: OutlineSpace, b: OutlineSpace) =>
  a.frameWidth === b.frameWidth && a.frameHeight === b.frameHeight && a.rotationDegrees === b.rotationDegrees &&
  a.viewWidth === b.viewWidth && a.viewHeight === b.viewHeight

export function planOutline(onScreen: Quad | null, onScreenSpace: OutlineSpace | null, target: Quad | null, targetSpace: OutlineSpace): OutlineStep {
  if (!target) return { kind: 'hide' }
  if (!onScreen || !onScreenSpace || !sameSpace(onScreenSpace, targetSpace)) return { kind: 'show' }
  return { kind: 'move', from: onScreen, to: alignCorners(onScreen, target) }
}

type Outline = { source: Quad; space: OutlineSpace; from: Quad; to: Quad; start: number | null }

/** What is drawn: ShownOutline on every result, then a linear move from the outline as drawn right now to the new one. */
export class OutlineAnimator {
  private shownOutline = new ShownOutline()
  private outline: Outline | null = null

  /** Call with each raw detection result; `now` in ms. */
  result(quad: Quad | null, frameW: number, frameH: number, viewW: number, viewH: number, now: number) {
    const shown = this.shownOutline.onResult(quad)
    if (!shown || viewW <= 0 || viewH <= 0) { this.outline = null; return }
    const space = { frameWidth: frameW, frameHeight: frameH, rotationDegrees: 0, viewWidth: viewW, viewHeight: viewH }
    const target = mapQuadToView(shown, frameW, frameH, 0, viewW, viewH)
    const old = this.outline
    const step = planOutline(old && this.at(now, viewW, viewH), old?.space ?? null, target, space)
    this.outline = step.kind === 'hide' ? null
      : step.kind === 'show' ? { source: shown, space, from: target, to: target, start: null }
      : { source: shown, space, from: step.from, to: step.to, start: now }
  }

  /** The quad to draw at `now` in view pixels, or null for none. */
  at(now: number, viewW: number, viewH: number): Quad | null {
    const o = this.outline
    if (!o) return null
    const p = o.start === null ? 1 : Math.min(1, (now - o.start) / OUTLINE_MOVE_MS)
    if (p < 1 && viewW === o.space.viewWidth && viewH === o.space.viewHeight) return lerpQuad(o.from, o.to, p)
    return mapQuadToView(o.source, o.space.frameWidth, o.space.frameHeight, 0, viewW, viewH) // finished, or the view changed size
  }

  reset() { this.shownOutline.reset(); this.outline = null }
}
