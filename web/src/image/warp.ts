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
// From FairScan's DocumentDetection.kt (extractDocument, toPixelDimensions) and Perspective.kt (estimateRealDimensions,
// without camera optics: a browser photo has none, so the result is always a ratio and never snapped to a paper format).
import type { Quad } from '../detect/quad'
import { type Codec, defaultCodec } from './codec'
import { type Rgb, resizeAreaRgb, rgb, round8 } from './raster'

type P = { x: number; y: number }
type V3 = [number, number, number]
const cross = (a: V3, b: V3): V3 => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
const norm3 = (a: V3) => Math.hypot(a[0], a[1], a[2])
const dist = (a: P, b: P) => Math.hypot(a.x - b.x, a.y - b.y)

/** Aspect ratio (height / width) of the sheet the quad shows, corrected for perspective (estimateRealDimensions). */
export function estimateRatio(q: P[], imgW: number, imgH: number): { width: number; height: number } {
  const [tl, tr, br, bl] = q
  const average = () => ({ width: (dist(tl, tr) + dist(bl, br)) / 2, height: (dist(tl, bl) + dist(tr, br)) / 2 })
  const H = (p: P): V3 => [p.x, p.y, 1]
  const line = (a: P, b: P) => cross(H(a), H(b))
  const v1h = cross(line(tl, tr), line(bl, br)), v2h = cross(line(tl, bl), line(tr, br))
  if (Math.abs(v1h[2]) < 1e-6 || Math.abs(v2h[2]) < 1e-6) return average()
  const cx = imgW / 2, cy = imgH / 2
  const v1 = { x: v1h[0] / v1h[2] - cx, y: v1h[1] / v1h[2] - cy }, v2 = { x: v2h[0] / v2h[2] - cx, y: v2h[1] / v2h[2] - cy }
  const f2 = -(v1.x * v2.x + v1.y * v2.y)
  if (f2 <= 0) return average()
  const f = Math.sqrt(f2)
  if (f > Math.max(imgW, imgH) * 1.2) return average()
  const n = cross([v1.x, v1.y, f], [v2.x, v2.y, f])
  const corner = (p: P): V3 => {
    const r: V3 = [(p.x - cx) / f, (p.y - cy) / f, 1]
    const t = 1 / (n[0] * r[0] + n[1] * r[1] + n[2] * r[2])
    return [r[0] * t, r[1] * t, r[2] * t]
  }
  const [a, b, c, d] = [tl, tr, br, bl].map(corner)
  const len = (p: V3, q2: V3) => norm3([q2[0] - p[0], q2[1] - p[1], q2[2] - p[2]])
  return { width: (len(a, b) + len(d, c)) / 2, height: (len(a, d) + len(b, c)) / 2 }
}

/** cv::getPerspectiveTransform: 3x3 matrix (row-major) taking src points to dst points. */
function perspective(src: P[], dst: P[]): number[] {
  const A: number[][] = []
  for (let i = 0; i < 4; i++) {
    const { x, y } = src[i], { x: u, y: v } = dst[i]
    A.push([x, y, 1, 0, 0, 0, -x * u, -y * u, u], [0, 0, 0, x, y, 1, -x * v, -y * v, v])
  }
  for (let c = 0; c < 8; c++) { // Gaussian elimination with partial pivoting
    let p = c
    for (let r = c + 1; r < 8; r++) if (Math.abs(A[r][c]) > Math.abs(A[p][c])) p = r
    ;[A[c], A[p]] = [A[p], A[c]]
    for (let r = 0; r < 8; r++) {
      if (r === c) continue
      const k = A[r][c] / A[c][c]
      for (let j = c; j < 9; j++) A[r][j] -= k * A[c][j]
    }
  }
  return [...A.map((row, i) => row[8] / row[i]), 1]
}

function invert3(m: number[]): number[] {
  const [a, b, c, d, e, f, g, h, i] = m
  const det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
  return [(e * i - f * h), (c * h - b * i), (b * f - c * e), (f * g - d * i), (a * i - c * g), (c * d - a * f), (d * h - e * g), (b * g - a * h), (a * e - b * d)].map(v => v / det)
}

/** warpPerspective, bilinear, black outside the source. `inv` maps destination pixels to source pixels. */
function warp(src: Rgb, inv: number[], dw: number, dh: number): Rgb {
  const o = rgb(dw, dh), { w, h, d } = src
  for (let y = 0; y < dh; y++) {
    for (let x = 0; x < dw; x++) {
      const z = inv[6] * x + inv[7] * y + inv[8], iz = z ? 1 / z : 0
      const sx = (inv[0] * x + inv[1] * y + inv[2]) * iz, sy = (inv[3] * x + inv[4] * y + inv[5]) * iz
      const x0 = Math.floor(sx), y0 = Math.floor(sy), fx = sx - x0, fy = sy - y0
      if (x0 < -1 || y0 < -1 || x0 >= w || y0 >= h) continue
      const w00 = (1 - fx) * (1 - fy), w10 = fx * (1 - fy), w01 = (1 - fx) * fy, w11 = fx * fy
      const in0x = x0 >= 0, in1x = x0 + 1 < w, in0y = y0 >= 0, in1y = y0 + 1 < h
      const i00 = (y0 * w + x0) * 3, i10 = i00 + 3, i01 = i00 + w * 3, i11 = i01 + 3
      const A = in0x && in0y, B = in1x && in0y, C = in0x && in1y, D = in1x && in1y
      for (let k = 0; k < 3; k++) {
        o.d[(y * dw + x) * 3 + k] = round8((A ? d[i00 + k] * w00 : 0) + (B ? d[i10 + k] * w10 : 0) + (C ? d[i01 + k] * w01 : 0) + (D ? d[i11 + k] * w11 : 0))
      }
    }
  }
  return o
}

/**
 * extractDocument with no enhancement and no rotation: straightens the quad (relative corners TL, TR, BR, BL) with
 * the page's real proportions, then shrinks it (INTER_AREA) so the long side is at most maxLongSide.
 */
export function warpRgb(src: Rgb, quad: Quad, maxLongSide = 3000): Rgb {
  const q = quad.map(p => ({ x: p.x * src.w, y: p.y * src.h }))
  const real = estimateRatio(q, src.w, src.h)
  const w = (dist(q[0], q[1]) + dist(q[3], q[2])) / 2, h = (dist(q[0], q[3]) + dist(q[1], q[2])) / 2
  const ratio = real.height / real.width
  const tw = Math.sqrt((w * h) / ratio), th = tw * ratio
  const tw_ = Math.max(1, Math.trunc(tw)), th_ = Math.max(1, Math.trunc(th)) // Size(double) truncates in the Java binding
  const m = perspective(q, [{ x: 0, y: 0 }, { x: tw, y: 0 }, { x: tw, y: th }, { x: 0, y: th }])
  let out = warp(src, invert3(m), tw_, th_)
  const long = Math.max(tw_, th_)
  if (long > maxLongSide) { const k = maxLongSide / long; out = resizeAreaRgb(out, Math.max(1, Math.round(tw_ * k)), Math.max(1, Math.round(th_ * k))) }
  return out
}

/** Straightens the page and returns it as JPEG 90, long side at most maxLongSide (3000 by default). */
export async function crop(src: ImageBitmap | Blob, quad: Quad, maxLongSide = 3000, codec: Codec = defaultCodec()): Promise<Blob> {
  return codec.encode(warpRgb(await codec.decode(src), quad, maxLongSide))
}
