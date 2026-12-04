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
// From FairScan's DocumentDetection.kt, Geometry.kt and quad/ (MinAreaRect, ContourOrientation, QuadScore).
import { type Gray, type Pt, canny, close5, contourArea, fillPoly, gaussianBlur, open5, outerContours, threshold } from './imgproc'

export type Point = Pt
/** Corners relative to the image (0-1): top-left, top-right, bottom-right, bottom-left. */
export type Quad = [Point, Point, Point, Point]
export type Mode = 'live' | 'capture'

/** Corners sorted by angle around their centre, so they come out TL, TR, BR, BL (createQuad). */
export function createQuad(v: Point[]): Quad {
  if (v.length !== 4) throw new Error('a quad needs 4 vertices')
  const cx = v.reduce((a, p) => a + p.x, 0) / 4, cy = v.reduce((a, p) => a + p.y, 0) / 4
  const s = [...v].sort((a, b) => Math.atan2(a.y - cy, a.x - cx) - Math.atan2(b.y - cy, b.x - cx))
  return [s[0], s[1], s[2], s[3]]
}

const rad = (deg: number) => (deg * Math.PI) / 180

// ---- minAreaRect / convexHull (quad/MinAreaRect.kt) ----
export function convexHull(points: Point[]): Point[] {
  const seen = new Set<string>()
  const unique = points.filter((p) => { const k = `${p.x},${p.y}`; if (seen.has(k)) return false; seen.add(k); return true })
  if (unique.length <= 3) return unique
  const sorted = [...unique].sort((a, b) => a.x - b.x || a.y - b.y)
  const cross = (o: Point, a: Point, b: Point) => (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
  const half = (pts: Point[]) => {
    const h: Point[] = []
    for (const p of pts) {
      while (h.length >= 2 && cross(h[h.length - 2], h[h.length - 1], p) <= 0) h.pop()
      h.push(p)
    }
    return h.slice(0, -1)
  }
  return [...half(sorted), ...half([...sorted].reverse())]
}

/** Smallest rectangle (tested every degree) that covers the polygon, clipped to the image when its size is given. */
export function minAreaRect(polygon: Point[], imgW?: number, imgH?: number): Point[] | null {
  if (polygon.length < 3) return null
  const hull = convexHull(polygon)
  if (hull.length < 3) return hull
  let bestArea = Infinity
  let best: Point[] | null = null
  for (let deg = 0; deg < 90; deg++) {
    const c = Math.cos(rad(deg)), s = Math.sin(rad(deg))
    const rot = hull.map((p) => ({ x: p.x * c - p.y * s, y: p.x * s + p.y * c }))
    const minX = Math.min(...rot.map((p) => p.x)), maxX = Math.max(...rot.map((p) => p.x))
    const minY = Math.min(...rot.map((p) => p.y)), maxY = Math.max(...rot.map((p) => p.y))
    const area = (maxX - minX) * (maxY - minY)
    if (area < bestArea) {
      bestArea = area
      best = [{ x: minX, y: minY }, { x: maxX, y: minY }, { x: maxX, y: maxY }, { x: minX, y: maxY }]
        .map((p) => ({ x: p.x * c + p.y * s, y: -p.x * s + p.y * c }))
    }
  }
  if (!best) return null
  if (imgW === undefined || imgH === undefined) return best
  const clamp = (v: number, hi: number) => Math.min(Math.max(v, 0), hi)
  return best.map((p) => ({ x: clamp(p.x, imgW - 1), y: clamp(p.y, imgH - 1) }))
}

// ---- contour orientation (quad/ContourOrientation.kt) ----
const normalizeAngle = (a: number) => { while (a <= -Math.PI) a += 2 * Math.PI; while (a > Math.PI) a -= 2 * Math.PI; return a }
const angleDiff = (a: number, b: number) => Math.abs(normalizeAngle(a - b))
const angleMean = (a: number, b: number) => Math.atan2(Math.sin(a) + Math.sin(b), Math.cos(a) + Math.cos(b))
interface Line { p: Point; d: Point }
interface Segment { start: number; end: number; angle: number; length: number }

function fitLine(pts: Point[]): Line {
  const cx = pts.reduce((a, p) => a + p.x, 0) / pts.length, cy = pts.reduce((a, p) => a + p.y, 0) / pts.length
  let xx = 0, xy = 0, yy = 0
  for (const p of pts) { const dx = p.x - cx, dy = p.y - cy; xx += dx * dx; xy += dx * dy; yy += dy * dy }
  const theta = 0.5 * Math.atan2(2 * xy, xx - yy)
  return { p: { x: cx, y: cy }, d: { x: Math.cos(theta), y: Math.sin(theta) } }
}

function intersectLines(l1: Line, l2: Line): Point | null {
  const x1 = l1.p.x, y1 = l1.p.y, x2 = x1 + l1.d.x, y2 = y1 + l1.d.y
  const x3 = l2.p.x, y3 = l2.p.y, x4 = x3 + l2.d.x, y4 = y3 + l2.d.y
  const denom = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4)
  if (Math.abs(denom) < 1e-6) return null
  return {
    x: ((x1 * y2 - y1 * x2) * (x3 - x4) - (x1 - x2) * (x3 * y4 - y3 * x4)) / denom,
    y: ((x1 * y2 - y1 * x2) * (y3 - y4) - (y1 - y2) * (x3 * y4 - y3 * x4)) / denom,
  }
}

function smoothedAngles(c: Point[], window: number): number[] {
  const n = c.length
  const cosA = new Array<number>(n), sinA = new Array<number>(n)
  for (let i = 0; i < n; i++) {
    const p0 = c[(i - 1 + n) % n], p1 = c[(i + 1) % n]
    const a = Math.atan2(p1.y - p0.y, p1.x - p0.x)
    cosA[i] = Math.cos(a); sinA[i] = Math.sin(a)
  }
  const out = new Array<number>(n)
  let sx = 0, sy = 0
  for (let k = -window; k <= window; k++) { const i = (k + n) % n; sx += cosA[i]; sy += sinA[i] }
  out[0] = Math.atan2(sy, sx)
  for (let i = 1; i < n; i++) {
    const o = (i - window - 1 + n) % n, inn = (i + window) % n
    sx = sx - cosA[o] + cosA[inn]; sy = sy - sinA[o] + sinA[inn]
    out[i] = Math.atan2(sy, sx)
  }
  return out
}

function bestStartIndex(angles: number[]): number {
  const n = angles.length
  let best = 0, bestDelta = 0
  for (let i = 0; i < n; i++) { const j = (i + 1) % n, d = angleDiff(angles[i], angles[j]); if (d > bestDelta) { bestDelta = d; best = j } }
  return best
}

function extractSegments(c: Point[], angles: number[], maxVar: number, minLength: number): Segment[] {
  const n = c.length, result: Segment[] = []
  const startIndex = bestStartIndex(angles)
  let start = startIndex, ref = angles[startIndex]
  const segLen = (s: number, e: number) => {
    let len = 0, i = s
    while (i !== e) { const j = (i + 1) % n; len += Math.hypot(c[j].x - c[i].x, c[j].y - c[i].y); i = j }
    return len
  }
  for (let steps = 1; steps <= n; steps++) {
    const idx = (startIndex + steps) % n
    if (steps < n && angleDiff(angles[idx], ref) < maxVar) ref = angleMean(ref, angles[idx])
    else {
      const len = segLen(start, idx)
      if (len >= minLength) result.push({ start, end: idx, angle: ref, length: len })
      start = idx; ref = angles[idx]
    }
  }
  return result
}

function mergeSegments(segs: Segment[], threshold: number): Segment[] {
  if (segs.length <= 4) return segs
  const merged: Segment[] = []
  let cur = segs[0]
  for (let i = 1; i < segs.length; i++) {
    const p = segs[i]
    if (angleDiff(p.angle, cur.angle) < threshold) cur = { start: cur.start, end: p.end, angle: angleMean(cur.angle, p.angle), length: cur.length + p.length }
    else { merged.push(cur); cur = p }
  }
  merged.push(cur)
  return merged
}

function selectDominant(segs: Segment[], maxCount: number, minSep: number): Segment[] {
  const sorted = [...segs].sort((a, b) => b.length - a.length)
  const sel: Segment[] = []
  for (const p of sorted) {
    if (sel.some((s) => angleDiff(p.angle, s.angle) < minSep)) continue
    sel.push(p)
    if (sel.length === maxCount) break
  }
  return sel.sort((a, b) => a.start - b.start)
}

/** Finds the 4 dominant sides of a contour by edge orientation, fits lines and intersects them. */
export function findQuadFromContourOrientation(
  contour: Point[], smoothWindow = 5, maxAngleVar = rad(5), mergeAngle = rad(7), minSideLengthRatio = 0.03,
): Point[] | null {
  if (contour.length < 20) return null
  const angles = smoothedAngles(contour, smoothWindow)
  let perimeter = 0
  for (let i = 0; i + 1 < contour.length; i++) perimeter += Math.hypot(contour[i + 1].x - contour[i].x, contour[i + 1].y - contour[i].y)
  const segments = extractSegments(contour, angles, maxAngleVar, perimeter * minSideLengthRatio)
  const dominant = selectDominant(mergeSegments(segments, mergeAngle), 4, rad(25))
  if (dominant.length !== 4) return null
  const lines = dominant.map((s) => fitLine(s.start < s.end ? contour.slice(s.start, s.end) : [...contour.slice(s.start), ...contour.slice(0, s.end)]))
  const corners: Point[] = []
  for (let i = 0; i < 4; i++) {
    const p = intersectLines(lines[i], lines[(i + 1) % 4])
    if (!p) return null
    corners.push(p)
  }
  return corners
}

// ---- mask to quad (DocumentDetection.kt) ----
/** Closing then opening, on a mask thresholded at 128. */
export function refineMask(m: Gray): Gray { return open5(close5(threshold(m, 128))) }

/** The longest-area outer contour of the Canny edges of the refined mask, or null. */
export function biggestContour(m: Gray): Point[] | null {
  const edges = canny(gaussianBlur(refineMask(m), 5), 75, 200)
  let biggest: Point[] | null = null, max = 0
  for (const c of outerContours(edges)) { const a = contourArea(c); if (a > max) { max = a; biggest = c } }
  return biggest
}

/** Mean mask value inside the quad, weighted slightly by its area (QuadScore.kt); 0 when the quad is under minQuadAreaRatio of the image. */
export function scoreQuadAgainstProbmap(quad: Point[], prob: Gray, minQuadAreaRatio: number): number {
  const inside = fillPoly(prob.w, prob.h, quad)
  let sum = 0, count = 0
  for (let i = 0; i < inside.length; i++) if (inside[i]) { sum += prob.d[i]; count++ }
  const areaRatio = count / (prob.w * prob.h)
  return areaRatio < minQuadAreaRatio ? 0 : (sum / count) * (0.7 + 0.3 * areaRatio)
}

export function findQuadFromOrientation(m: Gray, origW: number, origH: number): Point[] | null {
  const contour = biggestContour(m)
  if (!contour) return null
  // The mask may have another aspect ratio than the image, and angles need the image's.
  const sx = origW / m.w, sy = origH / m.h
  return findQuadFromContourOrientation(contour.map((p) => ({ x: p.x * sx, y: p.y * sy })))?.map((p) => ({ x: p.x / sx, y: p.y / sy })) ?? null
}

export function findQuadWithAdaptiveThreshold(m: Gray, origW: number, origH: number, thresholds: number[]): Point[] | null {
  const smooth = gaussianBlur(m, 3)
  let best: Point[] | null = null, bestScore = 0
  for (const thr of thresholds) {
    const bin = close5(threshold(smooth, thr * 255))
    const quad = findQuadFromOrientation(bin, origW, origH)
    if (quad) {
      const score = scoreQuadAgainstProbmap(quad, m, 0.02)
      if (score > bestScore) { bestScore = score; best = quad }
    }
  }
  return best
}

/**
 * [mask] is the thresholded model output (0 or 255). The quad comes back in mask pixels, or null.
 * Live frames use one threshold; a capture tries several and falls back to the bounding rectangle.
 */
export function detectDocumentQuad(mask: Gray, origW: number, origH: number, mode: Mode): Quad | null {
  const thresholds = mode !== 'capture' ? [0.9] : [0.5, 0.7, 0.75, 0.8, 0.85, 0.9, 0.95]
  let v = findQuadWithAdaptiveThreshold(mask, origW, origH, thresholds)
  if (!v && mode === 'capture') {
    const biggest = biggestContour(mask)
    if (biggest) v = minAreaRect(biggest, mask.w, mask.h)
  }
  const inside = (p: Point) => p.x >= 0 && p.x <= mask.w && p.y >= 0 && p.y <= mask.h
  return v && v.length === 4 && v.every(inside) ? createQuad(v) : null
}
