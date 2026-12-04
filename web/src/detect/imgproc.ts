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
// Small-image versions of the OpenCV operations that FairScan's mask-to-quad code uses (GaussianBlur, threshold,
// morphologyEx, Canny, findContours, fillPoly). They follow OpenCV's integer arithmetic and traversal order so the
// results match the Kotlin app. Images are single-channel Uint8Array, row-major, 0/255 for binary ones.

export interface Gray { w: number; h: number; d: Uint8Array }
export interface Pt { x: number; y: number }

const reflect101 = (i: number, n: number) => (n === 1 ? 0 : i < 0 ? -i : i >= n ? 2 * n - 2 - i : i)

/** GaussianBlur with ksize 3 or 5 and sigma 0 (OpenCV's fixed kernels, border reflect-101, rounded once at the end). */
export function gaussianBlur(src: Gray, k: 3 | 5): Gray {
  const ker = k === 3 ? [1, 2, 1] : [1, 4, 6, 4, 1]
  const r = (k - 1) / 2, norm = k === 3 ? 16 : 256
  const { w, h } = src
  const tmp = new Int32Array(w * h)
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let s = 0
    for (let i = -r; i <= r; i++) s += ker[i + r] * src.d[y * w + reflect101(x + i, w)]
    tmp[y * w + x] = s
  }
  const d = new Uint8Array(w * h)
  for (let y = 0; y < h; y++) {
    const rows = ker.map((_, i) => reflect101(y + i - r, h) * w)
    for (let x = 0; x < w; x++) {
      let s = 0
      for (let i = 0; i < k; i++) s += ker[i] * tmp[rows[i] + x]
      d[y * w + x] = (s + norm / 2) >> (k === 3 ? 4 : 8)
    }
  }
  return { w, h, d }
}

/** THRESH_BINARY on 8-bit: src > floor(thresh) gives 255. */
export function threshold(src: Gray, thresh: number): Gray {
  const t = Math.floor(thresh)
  return { w: src.w, h: src.h, d: src.d.map((v) => (v > t ? 255 : 0)) }
}

// getStructuringElement(MORPH_ELLIPSE, 5x5): rows -1..1 are 5 wide, rows -2 and 2 only the centre pixel.
// Pixels outside the image are ignored (OpenCV's default morphology border). max for dilate, min for erode.
function morph(src: Gray, dilate: boolean): Gray {
  const { w, h } = src, a = src.d
  const row = new Uint8Array(w * h) // 5-wide horizontal window
  const d = new Uint8Array(w * h)
  // Dilate runs on the inverted image as an erode, so one loop serves both.
  const s = dilate ? a.map((v) => 255 - v) : a
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let v = 255
    const x1 = x + 2 < w ? x + 2 : w - 1
    for (let xx = x > 2 ? x - 2 : 0; xx <= x1; xx++) { const t = s[y * w + xx]; if (t < v) v = t }
    row[y * w + x] = v
  }
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let v = 255
    const y1 = y + 1 < h ? y + 1 : h - 1
    for (let yy = y > 1 ? y - 1 : 0; yy <= y1; yy++) { const t = row[yy * w + x]; if (t < v) v = t }
    if (y >= 2) { const t = s[(y - 2) * w + x]; if (t < v) v = t }
    if (y + 2 < h) { const t = s[(y + 2) * w + x]; if (t < v) v = t }
    d[y * w + x] = dilate ? 255 - v : v
  }
  return { w, h, d }
}
export const close5 = (g: Gray) => morph(morph(g, true), false)
export const open5 = (g: Gray) => morph(morph(g, false), true)

/** Canny with apertureSize 3 and the L1 gradient, as OpenCV does it. Returns 0/255. */
export function canny(src: Gray, low: number, high: number): Gray {
  const { w, h } = src
  const dx = new Int32Array(w * h), dy = new Int32Array(w * h), mag = new Int32Array(w * h)
  const xl = Int32Array.from({ length: w }, (_, x) => reflect101(x - 1, w)), xr = Int32Array.from({ length: w }, (_, x) => reflect101(x + 1, w))
  for (let y = 0; y < h; y++) {
    const u = reflect101(y - 1, h) * w, c = y * w, l = reflect101(y + 1, h) * w
    for (let x = 0; x < w; x++) {
      const a = src.d, p = xl[x], q = xr[x]
      const gx = a[u + q] + 2 * a[c + q] + a[l + q] - a[u + p] - 2 * a[c + p] - a[l + p]
      const gy = a[l + p] + 2 * a[l + x] + a[l + q] - a[u + p] - 2 * a[u + x] - a[u + q]
      dx[c + x] = gx; dy[c + x] = gy; mag[c + x] = Math.abs(gx) + Math.abs(gy)
    }
  }
  const m = (x: number, y: number) => (x < 0 || y < 0 || x >= w || y >= h ? 0 : mag[y * w + x])
  const TG22 = 13573 // tan(22.5 deg) in 15-bit fixed point
  const cand = new Uint8Array(w * h) // 1 = passed non-maximum suppression and > low
  const out = new Uint8Array(w * h) // 255 = edge
  const stack: number[] = []
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const i = y * w + x, v = mag[i]
    if (v <= low) continue
    const sx = dx[i], sy = dy[i], ax = Math.abs(sx), ay = Math.abs(sy) * 32768
    const tg22x = ax * TG22
    let keep: boolean
    if (ay < tg22x) keep = v > m(x - 1, y) && v >= m(x + 1, y)
    else if (ay > tg22x + ax * 65536) keep = v > m(x, y - 1) && v >= m(x, y + 1)
    else { const s = (sx ^ sy) < 0 ? -1 : 1; keep = v > m(x - s, y - 1) && v > m(x + s, y + 1) }
    if (!keep) continue
    cand[i] = 1
    if (v > high) { out[i] = 255; stack.push(i) }
  }
  while (stack.length) {
    const i = stack.pop()!, x = i % w, y = (i - x) / w
    for (let oy = -1; oy <= 1; oy++) for (let ox = -1; ox <= 1; ox++) {
      const xx = x + ox, yy = y + oy
      if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue
      const j = yy * w + xx
      if (cand[j] && !out[j]) { out[j] = 255; stack.push(j) }
    }
  }
  return { w, h, d: out }
}

// Freeman directions as in OpenCV, with y pointing down: 0 E, 1 NE, 2 N, 3 NW, 4 W, 5 SW, 6 S, 7 SE.
const DX = [1, 1, 0, -1, -1, -1, 0, 1]
const DY = [0, -1, -1, -1, 0, 1, 1, 1]

/**
 * Outer border of every 8-connected blob of nonzero pixels, one point per step (CHAIN_APPROX_NONE), in the order
 * and direction OpenCV's findContours gives (each starts at its first pixel in raster order and goes counter-clockwise on screen; the last blob found comes first).
 * Hole borders are not returned: a hole border is always inside its blob's outer border, so it is never the biggest.
 */
export function outerContours(img: Gray): Pt[][] {
  const { w, h, d } = img
  const on = (x: number, y: number) => x >= 0 && y >= 0 && x < w && y < h && d[y * w + x] !== 0
  const seen = new Uint8Array(w * h)
  const result: Pt[][] = []
  for (let y0 = 0; y0 < h; y0++) for (let x0 = 0; x0 < w; x0++) {
    if (!on(x0, y0) || seen[y0 * w + x0]) continue
    // Mark the whole blob so only its first pixel starts a border.
    const q = [y0 * w + x0]; seen[q[0]] = 1
    while (q.length) {
      const i = q.pop()!, x = i % w, y = (i - x) / w
      for (let k = 0; k < 8; k++) {
        const xx = x + DX[k], yy = y + DY[k]
        if (on(xx, yy) && !seen[yy * w + xx]) { seen[yy * w + xx] = 1; q.push(yy * w + xx) }
      }
    }
    const pts: Pt[] = []
    // i1 is the first neighbour found sweeping clockwise from NW; the walk then sweeps the other way, so i1 is the last pixel visited.
    let x1 = -1, y1 = -1, s = 4
    for (let n = 0; n < 8; n++) { s = (s - 1) & 7; if (on(x0 + DX[s], y0 + DY[s])) { x1 = x0 + DX[s]; y1 = y0 + DY[s]; break } }
    if (x1 < 0) { result.push([{ x: x0, y: y0 }]); continue }
    let x = x0, y = y0
    for (;;) {
      let t = s
      for (let n = 0; n < 8; n++) { t = (t + 1) & 7; if (on(x + DX[t], y + DY[t])) break }
      pts.push({ x, y })
      const nx = x + DX[t], ny = y + DY[t]
      if (nx === x0 && ny === y0 && x === x1 && y === y1) break
      x = nx; y = ny; s = (t + 4) & 7
    }
    result.push(pts)
  }
  return result.reverse() // OpenCV lists the last-found contour first; it matters when two blobs tie on area
}

/** Shoelace area, absolute (cv::contourArea). */
export function contourArea(c: Pt[]): number {
  let a = 0
  for (let i = 0; i < c.length; i++) { const p = c[i], q = c[(i + 1) % c.length]; a += p.x * q.y - q.x * p.y }
  return Math.abs(a) / 2
}

/** Polygon fill (even-odd scanlines plus the outline) on a w x h grid; the vertices are truncated to integers like MatOfPoint does. Returns 0/1. */
export function fillPoly(w: number, h: number, poly: Pt[]): Uint8Array {
  const out = new Uint8Array(w * h)
  const p = poly.map((q) => ({ x: Math.trunc(q.x), y: Math.trunc(q.y) }))
  const set = (x: number, y: number) => { if (x >= 0 && y >= 0 && x < w && y < h) out[y * w + x] = 1 }
  for (let y = 0; y < h; y++) {
    const xs: number[] = []
    for (let i = 0; i < p.length; i++) {
      const a = p[i], b = p[(i + 1) % p.length]
      if ((a.y <= y && b.y > y) || (b.y <= y && a.y > y)) xs.push(a.x + ((y - a.y) * (b.x - a.x)) / (b.y - a.y))
    }
    xs.sort((m, n) => m - n)
    for (let i = 0; i + 1 < xs.length; i += 2) for (let x = Math.round(xs[i]); x <= Math.round(xs[i + 1]); x++) set(x, y)
  }
  for (let i = 0; i < p.length; i++) { // Bresenham outline
    let { x, y } = p[i]
    const b = p[(i + 1) % p.length]
    const ddx = Math.abs(b.x - x), ddy = -Math.abs(b.y - y), sx = x < b.x ? 1 : -1, sy = y < b.y ? 1 : -1
    let err = ddx + ddy
    for (;;) {
      set(x, y)
      if (x === b.x && y === b.y) break
      const e2 = 2 * err
      if (e2 >= ddy) { err += ddy; x += sx }
      if (e2 <= ddx) { err += ddx; y += sy }
    }
  }
  return out
}
