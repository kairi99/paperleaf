// SPDX-License-Identifier: GPL-3.0-or-later
// Ported to TypeScript for Paperleaf Web in 2026.
// From AutoCapture.kt and AutoCaptureSetting (CameraSessionState.kt) of this project.
import type { Point, Quad } from '../detect/quad'

export type AutoCaptureState = { kind: 'searching' } | { kind: 'steadying'; progress: number } | { kind: 'fire' }
const SEARCHING: AutoCaptureState = { kind: 'searching' }

/** Cross products of consecutive edges smaller than this (relative units squared) count as zero. */
const CROSS_TOLERANCE = 1e-9
const REARM_GAP_MS = 600

const cross = (a: Point, b: Point, c: Point) => (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
const isSimpleConvex = (p: Point[]) => {
  const c = p.map((_, i) => cross(p[i], p[(i + 1) % 4], p[(i + 2) % 4]))
  return c.every((v) => v > CROSS_TOLERANCE) || c.every((v) => v < -CROSS_TOLERANCE)
}
/** Signed shoelace area. */
export const area = (p: Point[]) => p.reduce((s, a, i) => { const b = p[(i + 1) % p.length]; return s + a.x * b.y - b.x * a.y }, 0) / 2
const maxCornerDistance = (a: Quad, b: Quad) => Math.max(...a.map((p, i) => Math.hypot(p.x - b[i].x, p.y - b[i].y)))

/** Exact IoU of two convex quads, by clipping one polygon with the other's edges. */
export function quadIou(a: Quad, b: Quad): number {
  const pa = area(a) < 0 ? [...a].reverse() : [...a], pb = area(b) < 0 ? [...b].reverse() : [...b]
  let inter: Point[] = pa
  for (let i = 0; i < pb.length; i++) {
    const e1 = pb[i], e2 = pb[(i + 1) % pb.length], input = inter
    inter = []
    for (let j = 0; j < input.length; j++) {
      const cur = input[j], nxt = input[(j + 1) % input.length]
      const dc = cross(e1, e2, cur), dn = cross(e1, e2, nxt)
      if ((dc >= 0) !== (dn >= 0)) { const k = dc / (dc - dn); inter.push({ x: cur.x + k * (nxt.x - cur.x), y: cur.y + k * (nxt.y - cur.y) }) }
      if (dn >= 0) inter.push(nxt)
    }
    if (!inter.length) return 0
  }
  const i = inter.length < 3 ? 0 : Math.abs(area(inter))
  const union = Math.abs(area(pa)) + Math.abs(area(pb)) - i
  return union <= 0 ? 0 : i / union
}

/**
 * Decides when to take the photo. Time comes from `clock` in milliseconds; no frame counts are used.
 * Corners are relative positions (0 to 1). A page qualifies when it is convex and not self-crossing, covers at least
 * `minAreaFraction`, every corner is at least `edgeMargin` inside the frame, and no corner moved `maxMove` or more since
 * the last result. Steady for `steadyMs` gives one 'fire'; then 'searching' until `onCaptured` or `reset`. After a
 * capture it stays quiet until no page was seen for 600 ms, or a qualifying page has IoU below `rearmChangeIou`.
 */
export class AutoCapture {
  private armed = true
  private awaitingCapture = false
  private captured: Quad | null = null
  private previous: Quad | null = null
  private steadySince: number | null = null
  private missingSince: number | null = null
  private lastNow = -Infinity

  constructor(
    private readonly clock: () => number,
    private readonly steadyMs = 1000, private readonly maxMove = 0.02, private readonly minAreaFraction = 0.10,
    private readonly edgeMargin = 0.02, private readonly rearmChangeIou = 0.80,
  ) {}

  onResult(quad: Quad | null): AutoCaptureState {
    const now = this.clock()
    if (now < this.lastNow) { this.previous = null; this.steadySince = null; this.missingSince = null } // clock went backwards: never fire on a stale timer
    this.lastNow = now
    if (this.awaitingCapture) return SEARCHING
    if (this.missingSince !== null && now - this.missingSince >= REARM_GAP_MS) this.armed = true
    if (!quad) {
      this.previous = null; this.steadySince = null
      this.missingSince ??= now
      return SEARCHING
    }
    this.missingSince = null
    const ok = this.qualifies(quad, this.previous)
    this.previous = quad
    if (ok && !this.armed && this.captured && quadIou(this.captured, quad) < this.rearmChangeIou) this.armed = true
    if (!ok || !this.armed) { this.steadySince = null; return SEARCHING }
    this.steadySince ??= now
    const held = now - this.steadySince
    if (held >= this.steadyMs) { this.awaitingCapture = true; return { kind: 'fire' } }
    return { kind: 'steadying', progress: Math.min(1, held / this.steadyMs) }
  }

  /** Call after every capture, automatic or manual, with the outline used (null if none was found). */
  onCaptured(quad: Quad | null) {
    this.awaitingCapture = false; this.armed = false; this.captured = quad
    this.previous = null; this.steadySince = null; this.missingSince = null
  }

  /** Clears everything and arms; call when switching to Auto. */
  reset() {
    this.awaitingCapture = false; this.armed = true; this.captured = null
    this.previous = null; this.steadySince = null; this.missingSince = null; this.lastNow = -Infinity
  }

  private qualifies(q: Quad, last: Quad | null) {
    const m = this.edgeMargin
    return isSimpleConvex(q) && Math.abs(area(q)) >= this.minAreaFraction &&
      q.every((p) => p.x >= m && p.x <= 1 - m && p.y >= m && p.y <= 1 - m) &&
      (!last || maxCornerDistance(last, q) < this.maxMove)
  }
}

/** The Auto/Manual choice. The default is Manual; the only stored value is "true" or "false" under `autoCapture`. */
export const AUTO_KEY = 'autoCapture'
export function readAuto(store: Pick<Storage, 'getItem'> | undefined = globalThis.localStorage): boolean {
  try { return store?.getItem(AUTO_KEY) === 'true' } catch { return false }
}
export function writeAuto(auto: boolean, store: Pick<Storage, 'setItem'> | undefined = globalThis.localStorage) {
  try { store?.setItem(AUTO_KEY, auto ? 'true' : 'false') } catch { /* private mode: the choice lasts until reload */ }
}
