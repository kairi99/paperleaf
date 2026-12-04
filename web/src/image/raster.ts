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
// Plain typed-array stand-ins for the OpenCV calls FairScan's imaging code makes (resize, boxFilter, bilateralFilter,
// cvtColor, dilate, connectedComponents). Pure functions, no browser APIs. The numbers follow OpenCV closely enough
// for the Kotlin goldens (mean difference under 3/255).

/** 8-bit RGB, interleaved. The Kotlin code works in BGR; the maths here is written for RGB. */
export interface Rgb { w: number; h: number; d: Uint8Array }

export const rgb = (w: number, h: number): Rgb => ({ w, h, d: new Uint8Array(w * h * 3) })
export const clone = (s: Rgb): Rgb => ({ w: s.w, h: s.h, d: s.d.slice() })
export const round8 = (v: number) => (v <= 0 ? 0 : v >= 255 ? 255 : (v + 0.5) | 0)

/** Index with OpenCV's BORDER_REFLECT_101 (gfedcb|abcdefgh|gfedcba). */
export function refl101(i: number, n: number): number {
  if (n === 1) return 0
  while (i < 0 || i >= n) { if (i < 0) i = -i; if (i >= n) i = 2 * n - 2 - i }
  return i
}

/** cv::cvtColor BGR2GRAY (fixed point, 14 bits) on RGB input. */
export function grayOf(s: Rgb): Uint8Array {
  const n = s.w * s.h, o = new Uint8Array(n), d = s.d
  for (let i = 0, j = 0; i < n; i++, j += 3) o[i] = (d[j] * 4899 + d[j + 1] * 9617 + d[j + 2] * 1868 + 8192) >> 14
  return o
}

// ---- resize ----

// Per destination index: the source cells it covers and their weights (INTER_AREA: exact overlap of the boxes).
function areaAxis(sn: number, dn: number) {
  const scale = sn / dn, start = new Int32Array(dn + 1), idx: number[] = [], wt: number[] = []
  for (let i = 0; i < dn; i++) {
    start[i] = idx.length
    const a = i * scale, b = Math.min(sn, (i + 1) * scale)
    for (let s = Math.floor(a); s < b && s < sn; s++) {
      const o = Math.min(b, s + 1) - Math.max(a, s)
      if (o > 1e-9) { idx.push(s); wt.push(o / (b - a)) }
    }
  }
  start[dn] = idx.length
  return { start, idx: Int32Array.from(idx), wt: Float32Array.from(wt) }
}

/** INTER_AREA on `c` interleaved channels; float result. */
export function resizeArea(src: ArrayLike<number>, sw: number, sh: number, c: number, dw: number, dh: number): Float32Array {
  const ax = areaAxis(sw, dw), ay = areaAxis(sh, dh)
  const tmp = new Float32Array(dw * sh * c)
  for (let y = 0; y < sh; y++) {
    const row = y * sw * c, orow = y * dw * c
    for (let x = 0; x < dw; x++) for (let k = 0; k < c; k++) {
      let s = 0
      for (let t = ax.start[x]; t < ax.start[x + 1]; t++) s += src[row + ax.idx[t] * c + k] * ax.wt[t]
      tmp[orow + x * c + k] = s
    }
  }
  const out = new Float32Array(dw * dh * c), rl = dw * c
  for (let y = 0; y < dh; y++) {
    const orow = y * rl
    for (let t = ay.start[y]; t < ay.start[y + 1]; t++) {
      const base = ay.idx[t] * rl, w = ay.wt[t]
      for (let i = 0; i < rl; i++) out[orow + i] += tmp[base + i] * w
    }
  }
  return out
}

export function resizeAreaRgb(s: Rgb, dw: number, dh: number): Rgb {
  if (dw === s.w && dh === s.h) return clone(s)
  const f = resizeArea(s.d, s.w, s.h, 3, dw, dh), o = rgb(dw, dh)
  for (let i = 0; i < f.length; i++) o.d[i] = round8(f[i])
  return o
}

/** resizeForMaxPixels (Utils.kt): INTER_AREA down to at most maxPixels, else a copy. Sizes truncate like the Java binding. */
export function resizeForMaxPixels(s: Rgb, maxPixels: number): Rgb {
  const px = s.w * s.h
  if (px <= maxPixels) return clone(s)
  const k = Math.sqrt(maxPixels / px)
  return resizeAreaRgb(s, Math.max(1, Math.trunc(s.w * k)), Math.max(1, Math.trunc(s.h * k)))
}

/** INTER_CUBIC (A = -0.75, replicate border) on one float plane. */
export function resizeCubic(src: Float32Array, sw: number, sh: number, dw: number, dh: number): Float32Array {
  const A = -0.75
  const axis = (sn: number, dn: number) => {
    const scale = sn / dn, ix = new Int32Array(dn * 4), cf = new Float32Array(dn * 4)
    for (let i = 0; i < dn; i++) {
      let f = (i + 0.5) * scale - 0.5; const s = Math.floor(f); f -= s
      const c0 = ((A * (f + 1) - 5 * A) * (f + 1) + 8 * A) * (f + 1) - 4 * A
      const c1 = ((A + 2) * f - (A + 3)) * f * f + 1
      const c2 = ((A + 2) * (1 - f) - (A + 3)) * (1 - f) * (1 - f) + 1
      const cs = [c0, c1, c2, 1 - c0 - c1 - c2]
      for (let k = 0; k < 4; k++) { ix[i * 4 + k] = Math.min(sn - 1, Math.max(0, s - 1 + k)); cf[i * 4 + k] = cs[k] }
    }
    return { ix, cf }
  }
  const X = axis(sw, dw), Y = axis(sh, dh)
  const tmp = new Float32Array(dw * sh)
  for (let y = 0; y < sh; y++) {
    const r = y * sw
    for (let x = 0; x < dw; x++) {
      const b = x * 4
      tmp[y * dw + x] = src[r + X.ix[b]] * X.cf[b] + src[r + X.ix[b + 1]] * X.cf[b + 1] + src[r + X.ix[b + 2]] * X.cf[b + 2] + src[r + X.ix[b + 3]] * X.cf[b + 3]
    }
  }
  const out = new Float32Array(dw * dh)
  for (let y = 0; y < dh; y++) {
    const b = y * 4, r0 = Y.ix[b] * dw, r1 = Y.ix[b + 1] * dw, r2 = Y.ix[b + 2] * dw, r3 = Y.ix[b + 3] * dw
    const c0 = Y.cf[b], c1 = Y.cf[b + 1], c2 = Y.cf[b + 2], c3 = Y.cf[b + 3]
    for (let x = 0; x < dw; x++) out[y * dw + x] = tmp[r0 + x] * c0 + tmp[r1 + x] * c1 + tmp[r2 + x] * c2 + tmp[r3 + x] * c3
  }
  return out
}

/** INTER_NEAREST on one float plane. */
export function resizeNearest(src: Float32Array, sw: number, sh: number, dw: number, dh: number): Float32Array {
  const out = new Float32Array(dw * dh), fx = sw / dw, fy = sh / dh
  for (let y = 0; y < dh; y++) {
    const sy = Math.min(sh - 1, Math.floor(y * fy)) * sw
    for (let x = 0; x < dw; x++) out[y * dw + x] = src[sy + Math.min(sw - 1, Math.floor(x * fx))]
  }
  return out
}

// ---- filters ----

/** boxFilter, normalised, square kernel k, anchor at the centre, BORDER_REFLECT_101. */
export function boxFilter(src: ArrayLike<number>, w: number, h: number, k: number): Float32Array {
  const a = k >> 1, hi = k - 1 - a, H = new Float64Array(w * h), out = new Float32Array(w * h)
  const pad = new Float64Array(w + k - 1)
  for (let y = 0; y < h; y++) {
    const r = y * w
    for (let j = -a; j < w + hi; j++) pad[j + a] = src[r + refl101(j, w)]
    let s = 0
    for (let j = 0; j < k; j++) s += pad[j]
    H[r] = s
    for (let x = 1; x < w; x++) { s += pad[x + k - 1] - pad[x - 1]; H[r + x] = s }
  }
  const col = new Float64Array(w), inv = 1 / (k * k)
  for (let r = -a; r <= hi; r++) { const o = refl101(r, h) * w; for (let x = 0; x < w; x++) col[x] += H[o + x] }
  for (let y = 0; y < h; y++) {
    const o = y * w
    for (let x = 0; x < w; x++) out[o + x] = col[x] * inv
    if (y + 1 < h) {
      const add = refl101(y + 1 + hi, h) * w, sub = refl101(y - a, h) * w
      for (let x = 0; x < w; x++) col[x] += H[add + x] - H[sub + x]
    }
  }
  return out
}

/** Standard deviation over a k x k window (Kotlin localDeviation). */
export function localDeviation(src: Float32Array, w: number, h: number, k: number): Float32Array {
  const mean = boxFilter(src, w, h, k), sq = new Float32Array(src.length)
  for (let i = 0; i < sq.length; i++) sq[i] = src[i] * src[i]
  const dev = boxFilter(sq, w, h, k)
  for (let i = 0; i < dev.length; i++) dev[i] = Math.sqrt(Math.max(0, dev[i] - mean[i] * mean[i]))
  return dev
}

/**
 * bilateralFilter(d = 9, sigmaColor, sigmaSpace) on 8-bit grey: circular window of radius d/2, reflect-101 border,
 * as OpenCV does it. Exact, only the inner loop is tight.
 */
export function bilateral(src: Uint8Array, w: number, h: number, sigmaColor: number, sigmaSpace: number): Uint8Array {
  const R = 4, p = R, W = w + 2 * p, H = h + 2 * p
  const cw = new Float32Array(256)
  for (let i = 0; i < 256; i++) cw[i] = Math.exp(-i * i / (2 * sigmaColor * sigmaColor))
  const offs: number[] = [], sw: number[] = []
  for (let dy = -R; dy <= R; dy++) for (let dx = -R; dx <= R; dx++) {
    if (Math.hypot(dx, dy) > R) continue
    offs.push(dy * W + dx); sw.push(Math.exp(-(dx * dx + dy * dy) / (2 * sigmaSpace * sigmaSpace)))
  }
  const n = offs.length, o = Int32Array.from(offs), s = Float32Array.from(sw)
  const pad = new Uint8Array(W * H)
  for (let y = 0; y < H; y++) {
    const sy = refl101(y - p, h) * w
    for (let x = 0; x < W; x++) pad[y * W + x] = src[sy + refl101(x - p, w)]
  }
  const out = new Uint8Array(w * h)
  for (let y = 0; y < h; y++) {
    let pi = (y + p) * W + p
    for (let x = 0; x < w; x++, pi++) {
      const c = pad[pi]
      let sum = 0, wt = 0
      for (let k = 0; k < n; k++) {
        const v = pad[pi + o[k]]
        let d = v - c; if (d < 0) d = -d
        const wk = s[k] * cw[d]
        sum += wk * v; wt += wk
      }
      out[y * w + x] = (sum / wt + 0.5) | 0
    }
  }
  return out
}

/** Binary dilate (0/255) with a rectangle kw x kh, anchor at the centre. Pixels outside the image count as 0. */
export function dilateRect(m: Uint8Array, w: number, h: number, kw: number, kh: number): Uint8Array {
  const ax = kw >> 1, ay = kh >> 1
  const rowOut = new Uint8Array(w * h), pre = new Int32Array(Math.max(w, h) + 1)
  for (let y = 0; y < h; y++) {
    const r = y * w
    for (let x = 0; x < w; x++) pre[x + 1] = pre[x] + (m[r + x] !== 0 ? 1 : 0)
    for (let x = 0; x < w; x++) {
      const lo = Math.max(0, x - ax), hi = Math.min(w - 1, x - ax + kw - 1)
      rowOut[r + x] = hi >= lo && pre[hi + 1] - pre[lo] > 0 ? 255 : 0
    }
  }
  const out = new Uint8Array(w * h)
  for (let x = 0; x < w; x++) {
    for (let y = 0; y < h; y++) pre[y + 1] = pre[y] + (rowOut[y * w + x] !== 0 ? 1 : 0)
    for (let y = 0; y < h; y++) {
      const lo = Math.max(0, y - ay), hi = Math.min(h - 1, y - ay + kh - 1)
      out[y * w + x] = hi >= lo && pre[hi + 1] - pre[lo] > 0 ? 255 : 0
    }
  }
  return out
}

/** Grey dilate (running maximum) with a square k x k rectangle; outside the image is ignored. */
export function maxFilter(src: Uint8Array, w: number, h: number, k: number): Uint8Array {
  const a = k >> 1, tmp = new Uint8Array(w * h), out = new Uint8Array(w * h)
  const dq = new Int32Array(Math.max(w, h))
  const pass = (n: number, get: (i: number) => number, put: (i: number, v: number) => void) => {
    let head = 0, tail = 0, next = 0
    for (let i = 0; i < n; i++) {
      const hi = Math.min(n - 1, i - a + k - 1), lo = i - a
      while (next <= hi) { const v = get(next); while (tail > head && get(dq[tail - 1]) <= v) tail--; dq[tail++] = next++ }
      while (dq[head] < lo) head++
      put(i, get(dq[head]))
    }
  }
  for (let y = 0; y < h; y++) { const r = y * w; pass(w, i => src[r + i], (i, v) => { tmp[r + i] = v }) }
  for (let x = 0; x < w; x++) pass(h, i => tmp[i * w + x], (i, v) => { out[i * w + x] = v })
  return out
}

/**
 * Connected components (8-connected) of the non-zero pixels, with area and centroid per label (label 0 = background).
 */
export function components(m: Uint8Array, w: number, h: number) {
  const labels = new Int32Array(w * h)
  const parent = new Int32Array(((w + 1) >> 1) * ((h + 1) >> 1) + 2)
  let next = 1
  const find = (a: number) => { while (parent[a] !== a) { parent[a] = parent[parent[a]]; a = parent[a] } return a }
  const union = (a: number, b: number) => { a = find(a); b = find(b); if (a !== b) { if (a < b) parent[b] = a; else parent[a] = b } }
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const i = y * w + x
    if (m[i] === 0) continue
    let l = 0
    const cand = [x > 0 ? labels[i - 1] : 0, y > 0 && x > 0 ? labels[i - w - 1] : 0, y > 0 ? labels[i - w] : 0, y > 0 && x + 1 < w ? labels[i - w + 1] : 0]
    for (const c of cand) if (c) { if (!l) l = c; else union(l, c) }
    if (!l) { l = next; parent[next] = next; next++ }
    labels[i] = l
  }
  const final = new Int32Array(next); let count = 1
  for (let l = 1; l < next; l++) final[l] = find(l) === l ? count++ : 0
  for (let l = 1; l < next; l++) if (find(l) !== l) final[l] = final[find(l)]
  const area = new Float64Array(count), sx = new Float64Array(count), sy = new Float64Array(count)
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const i = y * w + x
    if (labels[i]) { const l = (labels[i] = final[labels[i]]); area[l]++; sx[l] += x; sy[l] += y }
  }
  for (let l = 1; l < count; l++) { sx[l] /= area[l]; sy[l] /= area[l] }
  return { labels, count, area, cx: sx, cy: sy }
}

// ---- colour spaces (8-bit Lab as in OpenCV: L*255/100, a and b offset by 128) ----

const lin = new Float32Array(256)
for (let i = 0; i < 256; i++) { const v = i / 255; lin[i] = v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4) }
const CB = 8192
const cbrtTab = new Float32Array(CB + 1)
for (let i = 0; i <= CB; i++) { const t = i / CB; cbrtTab[i] = t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16 / 116 }
const GM = 32767
const gammaTab = new Uint8Array(GM + 1)
for (let i = 0; i <= GM; i++) { const v = i / GM; gammaTab[i] = round8(255 * (v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055)) }
const XN = 0.950456, ZN = 1.088754

export interface Lab { L: Uint8Array; a: Uint8Array; b: Uint8Array }

export function rgbToLab(s: Rgb): Lab {
  const n = s.w * s.h, L = new Uint8Array(n), a = new Uint8Array(n), b = new Uint8Array(n), d = s.d
  for (let i = 0, j = 0; i < n; i++, j += 3) {
    const r = lin[d[j]], g = lin[d[j + 1]], bl = lin[d[j + 2]]
    const x = (0.412453 * r + 0.35758 * g + 0.180423 * bl) / XN
    const y = 0.212671 * r + 0.71516 * g + 0.072169 * bl
    const z = (0.019334 * r + 0.119193 * g + 0.950227 * bl) / ZN
    const fx = cbrtTab[Math.min(CB, (x * CB + 0.5) | 0)], fy = cbrtTab[Math.min(CB, (y * CB + 0.5) | 0)], fz = cbrtTab[Math.min(CB, (z * CB + 0.5) | 0)]
    L[i] = round8((116 * fy - 16) * 2.55)
    a[i] = round8(500 * (fx - fy) + 128)
    b[i] = round8(200 * (fy - fz) + 128)
  }
  return { L, a, b }
}

export function labToRgb(lab: Lab, w: number, h: number): Rgb {
  const o = rgb(w, h), n = w * h, d = o.d
  const finv = (f: number) => (f > 0.206897 ? f * f * f : (f - 16 / 116) / 7.787)
  const g = (v: number) => gammaTab[v <= 0 ? 0 : v >= 1 ? GM : (v * GM + 0.5) | 0]
  for (let i = 0, j = 0; i < n; i++, j += 3) {
    const fy = (lab.L[i] / 2.55 + 16) / 116, fx = fy + (lab.a[i] - 128) / 500, fz = fy - (lab.b[i] - 128) / 200
    const x = finv(fx) * XN, y = finv(fy), z = finv(fz) * ZN
    d[j] = g(3.240479 * x - 1.53715 * y - 0.498535 * z)
    d[j + 1] = g(-0.969256 * x + 1.875991 * y + 0.041556 * z)
    d[j + 2] = g(0.055648 * x - 0.204043 * y + 1.057311 * z)
  }
  return o
}

/** Sauvola-style and white-balance helpers share these. Smallest 8-bit level with at least a share p of the pixels at or below it. */
export function percentileU8(v: Uint8Array, p: number, sel?: Uint8Array): number {
  const hist = new Float64Array(256); let total = 0
  for (let i = 0; i < v.length; i++) if (!sel || sel[i]) { hist[v[i]]++; total++ }
  let sum = 0
  for (let i = 0; i < 256; i++) { sum += hist[i]; if (sum / total >= p) return i }
  return 255
}

/** Same on a float plane the way calcHist does it: bin floor(v) in [0, 256); others are not counted but stay in the total. */
export function percentileF(v: Float32Array, p: number): number {
  const hist = new Float64Array(256)
  for (let i = 0; i < v.length; i++) { const x = v[i]; if (x >= 0 && x < 256) hist[x | 0]++ }
  let sum = 0
  for (let i = 0; i < 256; i++) { sum += hist[i]; if (sum / v.length >= p) return i }
  return 255
}
