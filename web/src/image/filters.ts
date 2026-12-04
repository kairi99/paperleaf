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
// From FairScan's PostProcessing.kt (enhanceColorImage, flattenedGrayscale, binarizeDocument), WhiteBalance.kt and
// ColorDetection.kt, as Paperleaf's Enhance (PageFilter.ENHANCE) and B&W (PageFilter.BW) call them.
import { type Codec, defaultCodec } from './codec'
import {
  type Rgb, bilateral, boxFilter, clone, components, dilateRect, grayOf, labToRgb, localDeviation, maxFilter, percentileF,
  percentileU8, resizeArea, resizeAreaRgb, resizeCubic, resizeForMaxPixels, resizeNearest, rgb, rgbToLab, round8,
} from './raster'

export type FilterName = 'enhance' | 'bw' | 'original'

/** Applies the filter to a straightened page. Returns a NEW image; the input is never changed. */
export function filterRgb(src: Rgb, f: FilterName): Rgb {
  return f === 'enhance' ? enhanceColor(src) : f === 'bw' ? blackAndWhite(src) : clone(src)
}

// ---- white balance (WhiteBalance.kt, no document mask: the page is already straight) ----

interface Gains { r: number; g: number; b: number }
const IDENTITY: Gains = { r: 1, g: 1, b: 1 }

function gainsFor(r: number, g: number, b: number, strength: number): Gains {
  const target = (r + g + b) / 3
  if (target < 40) return IDENTITY
  const gain = (c: number) => 1 + (Math.min(1.33, Math.max(0.75, target / Math.max(c, 1))) - 1) * strength
  return { r: gain(r), g: gain(g), b: gain(b) }
}

function applyGains(s: Rgb, g: Gains): Rgb {
  if (Math.abs(g.b - 1) < 0.005 && Math.abs(g.g - 1) < 0.005 && Math.abs(g.r - 1) < 0.005) return clone(s)
  const lr = new Uint8Array(256), lg = new Uint8Array(256), lb = new Uint8Array(256)
  for (let i = 0; i < 256; i++) { lr[i] = round8(i * g.r); lg[i] = round8(i * g.g); lb[i] = round8(i * g.b) }
  const o = rgb(s.w, s.h)
  for (let i = 0; i < s.d.length; i += 3) { o.d[i] = lr[s.d[i]]; o.d[i + 1] = lg[s.d[i + 1]]; o.d[i + 2] = lb[s.d[i + 2]] }
  return o
}

const hist256 = (v: Uint8Array, sel: Uint8Array) => { const h = new Float64Array(256); for (let i = 0; i < v.length; i++) if (sel[i]) h[v[i]]++; return h }
function histMedian(v: Uint8Array, sel: Uint8Array): number {
  const h = hist256(v, sel); let total = 0
  for (const c of h) total += c
  let sum = 0
  for (let i = 0; i < 256; i++) { sum += h[i]; if (sum >= total / 2) return i }
  return 255
}

function analyzeWhiteBalance(img: Rgb): Gains {
  const small = resizeForMaxPixels(img, 250_000), n = small.w * small.h
  const gray = grayOf(small), thr = percentileU8(gray, 1 - 0.15)
  const bright = new Uint8Array(n)
  for (let i = 0; i < n; i++) bright[i] = gray[i] >= thr ? 1 : 0
  const ch = (k: number) => { const c = new Uint8Array(n); for (let i = 0; i < n; i++) c[i] = small.d[i * 3 + k]; return histMedian(c, bright) }
  const r = ch(0), g = ch(1), b = ch(2)
  const corrected = applyGains(small, gainsFor(r, g, b, 1))
  const lab = rgbToLab(corrected), lthr = percentileU8(lab.L, 1 - 0.08)
  let sum = 0, cnt = 0
  for (let i = 0; i < n; i++) if (lab.L[i] >= lthr) { sum += Math.hypot(lab.a[i] - 128, lab.b[i] - 128); cnt++ }
  const t = Math.min(1, Math.max(0, (6 - sum / cnt) / (6 - 4)))
  return gainsFor(r, g, b, t * t * (3 - 2 * t))
}

// ---- Enhance (enhanceColorImage) ----

function enhanceColor(src: Rgb): Rgb {
  const { w, h } = src, n = w * h
  const lab = rgbToLab(applyGains(src, analyzeWhiteBalance(src)))
  const l = lab.L

  // Multi-scale retinex on log L at half size
  const sw = Math.trunc(w / 2), sh = Math.trunc(h / 2)
  const lf = new Float32Array(n)
  for (let i = 0; i < n; i++) lf[i] = l[i] + 1
  const small = resizeArea(lf, w, h, 1, sw, sh)
  for (let i = 0; i < small.length; i++) small[i] = Math.log(small[i])
  const maxDimSmall = Math.max(w / 2, h / 2)
  const retinex = new Float32Array(small.length)
  for (const ks of [maxDimSmall / 80, maxDimSmall / 10, maxDimSmall / 2]) {
    const blur = boxFilter(small, sw, sh, Math.max(3, Math.trunc(ks)) | 1)
    for (let i = 0; i < retinex.length; i++) retinex[i] += (small[i] - blur[i]) * (1 / 3)
  }
  let mn = Infinity, mx = -Infinity
  for (const v of retinex) { if (v < mn) mn = v; if (v > mx) mx = v }
  const range = mx - mn
  for (let i = 0; i < retinex.length; i++) { retinex[i] -= mn; if (range > 1e-6) retinex[i] *= 1 / range }
  const norm = resizeCubic(retinex, sw, sh, w, h)

  // Re-centre on the original luminance and blend
  let meanL = 0
  for (let i = 0; i < n; i++) meanL += l[i]
  meanL /= n
  const corrected = norm
  for (let i = 0; i < n; i++) corrected[i] = (1 - 0.6) * l[i] + 0.6 * (norm[i] * 60 + (meanL - 30))
  const lOrig = Float32Array.from(l)
  const pLowOrig = percentileF(lOrig, 0.001), pLow = percentileF(corrected, 0.001), pHigh = percentileF(corrected, 0.995)
  const targetLow = Math.min(pLow, pLowOrig)
  const scale = (245 - targetLow) / (pHigh - pLow + 1e-6)
  const outL = new Uint8Array(n)
  for (let i = 0; i < n; i++) outL[i] = round8((corrected[i] - pLow) * scale + targetLow)
  return labToRgb({ L: outL, a: lab.a, b: lab.b }, w, h)
}

// ---- B&W (flattenedGrayscale + binarizeDocument) ----

// Estimate two percentiles from a subsample of at most 500k pixels (INTER_NEAREST), as the Kotlin code does.
function percentiles(v: Float32Array, w: number, h: number, low: number, high: number): [number, number] {
  let s = v
  if (w * h > 500_000) {
    const k = Math.sqrt(500_000 / (w * h))
    s = resizeNearest(v, w, h, Math.trunc(w * k), Math.trunc(h * k))
  }
  const sorted = Float32Array.from(s).sort(), n = sorted.length
  const at = (p: number) => sorted[Math.min(n - 1, Math.max(0, Math.trunc(n * p)))]
  return [at(low), at(high)]
}

function flattenedGrayscale(src: Rgb): Uint8Array {
  const { w, h } = src, n = w * h, gray = grayOf(src), maxDim = Math.max(w, h)
  const imgF = new Float32Array(n), logImg = new Float32Array(n)
  for (let i = 0; i < n; i++) { imgF[i] = gray[i] + 1; logImg[i] = Math.log(imgF[i]) }
  const retinex = new Float32Array(n)
  for (const ks of [maxDim / 6, maxDim / 50]) {
    const blur = boxFilter(imgF, w, h, Math.trunc(ks))
    for (let i = 0; i < n; i++) retinex[i] += (logImg[i] - Math.log(blur[i] + 1)) * 0.5
  }
  for (let i = 0; i < n; i++) retinex[i] = Math.exp(retinex[i])
  const [pLow, pHigh] = percentiles(retinex, w, h, 0.004, 0.99)
  const scale = pHigh > pLow ? 255 / (pHigh - pLow) : 1
  const r8 = new Uint8Array(n)
  for (let i = 0; i < n; i++) r8[i] = round8((retinex[i] - pLow) * scale)

  const hist = new Float64Array(256)
  for (let i = 0; i < n; i++) hist[r8[i]]++
  let modeVal = 220, modeCount = 0
  for (let i = 180; i < 256; i++) if (hist[i] > modeCount) { modeCount = hist[i]; modeVal = i }

  const stretched = new Uint8Array(n)
  if (modeVal >= 254) {
    const gf = Float32Array.from(gray), [gLow, gHigh] = percentiles(gf, w, h, 0.01, 0.99)
    for (let i = 0; i < n; i++) stretched[i] = round8((gf[i] - gLow) * (255 / (gHigh - gLow + 1e-6)))
  } else {
    for (let i = 0; i < n; i++) stretched[i] = round8(Math.min(255, r8[i] * (255 / modeVal)))
  }
  return bilateral(stretched, w, h, 20, 10)
}

// ---- colour detection (ColorDetection.kt) on the whole page ----

function isColourPage(src: Rgb): boolean {
  const px = 1024 * 768
  const img = resizeForMaxPixels(src, px)
  const lab = rgbToLab(applyGains(img, analyzeWhiteBalance(img)))
  const n = img.w * img.h
  let coloured = 0
  for (let i = 0; i < n; i++) {
    const c = Math.hypot(lab.a[i] - 128, lab.b[i] - 128)
    if (c > 19 && lab.L[i] >= 40 && lab.L[i] <= 180) coloured++
  }
  return coloured / n > 0.0003
}

const sauvolaWindow = (maxDim: number) => Math.min(1001, Math.max(15, Math.trunc(maxDim / 10))) | 1
const despeckleMinArea = (maxDim: number) => Math.max(2, Math.round(12 * (maxDim / 3508) ** 2))

// The smooth part of `dark` seeds the fill, the seed grows over one local window, clipped back to `dark`.
function growFill(src: Float32Array, w: number, h: number, dark: Uint8Array, window: number): Uint8Array {
  const dev = localDeviation(src, w, h, 9), seeds = new Uint8Array(w * h)
  for (let i = 0; i < seeds.length; i++) seeds[i] = dev[i] < 12 && dark[i] ? 255 : 0
  const reach = Math.max(3, window >> 1)
  const fill = dilateRect(seeds, w, h, reach, reach)
  for (let i = 0; i < fill.length; i++) fill[i] &= dark[i]
  return fill
}

// Fills from the capture itself: well below the local paper level, in a colour other than the paper's.
function capturedFill(img: Rgb, w: number, h: number): Uint8Array {
  const small = resizeForMaxPixels(img, 2_000_000), sw = small.w, sh = small.h, n = sw * sh
  const maxDim = Math.max(sw, sh), gray = grayOf(small)
  const pw = (maxDim >> 2) | 1
  const paper = maxFilter(gray, sw, sh, pw)
  const level = boxFilter(paper, sw, sh, pw)
  for (let i = 0; i < n; i++) level[i] = round8(level[i]) // blur of an 8-bit image is 8-bit
  const lab = rgbToLab(small)
  let sa = 0, sb = 0, cnt = 0
  for (let i = 0; i < n; i++) if (gray[i] > level[i] * 0.8) { sa += lab.a[i]; sb += lab.b[i]; cnt++ }
  const pa = cnt ? sa / cnt : 0, pb = cnt ? sb / cnt : 0
  const src = Float32Array.from(gray), dark = new Uint8Array(n)
  for (let i = 0; i < n; i++) {
    const da = lab.a[i] - pa, db = lab.b[i] - pb
    dark[i] = da * da + db * db > 144 && src[i] < level[i] * 0.6 ? 255 : 0
  }
  const fill = growFill(src, sw, sh, dark, sauvolaWindow(maxDim))
  const f = Float32Array.from(fill)
  return Uint8Array.from(resizeNearest(f, sw, sh, w, h))
}

// Drops white areas below minArea (optionally only those whose centre is set in `within`).
function removeSpecks(bin: Uint8Array, w: number, h: number, minArea: number, within?: Uint8Array) {
  const cc = components(bin, w, h), small = new Uint8Array(cc.count)
  let any = false
  for (let l = 1; l < cc.count; l++) {
    if (cc.area[l] >= minArea) continue
    if (within) {
      const x = Math.min(w - 1, Math.max(0, Math.trunc(cc.cx[l]))), y = Math.min(h - 1, Math.max(0, Math.trunc(cc.cy[l])))
      if (!within[y * w + x]) continue
    }
    small[l] = 1; any = true
  }
  if (!any) return
  for (let i = 0; i < bin.length; i++) if (cc.labels[i] && small[cc.labels[i]]) bin[i] = 0
}

function fillHoles(bin: Uint8Array, fill: Uint8Array, w: number, h: number, window: number) {
  const minArea = despeckleMinArea(Math.max(w, h))
  const letters = bin.slice()
  removeSpecks(letters, w, h, minArea * 4)
  const dotGap = Math.trunc(Math.max(8 * Math.sqrt(minArea), 3))
  const near = dilateRect(letters, w, h, dotGap, dotGap)
  const reach = Math.max(3, window >> 2)
  const inside = dilateRect(fill, w, h, reach, reach)
  for (let i = 0; i < inside.length; i++) inside[i] &= ~near[i]
  removeSpecks(bin, w, h, minArea * 5, inside)
}

function blackAndWhite(src: Rgb): Rgb {
  const { w, h } = src, n = w * h
  const colour = isColourPage(src)
  const gray = flattenedGrayscale(src), window = sauvolaWindow(Math.max(w, h))
  const g = Float32Array.from(gray)

  // Sauvola: t = mean * (1 + k * (stdDev / r - 1))
  const dev = localDeviation(g, w, h, window), mean = boxFilter(g, w, h, window)
  const bin = new Uint8Array(n), dark = new Uint8Array(n)
  for (let i = 0; i < n; i++) {
    bin[i] = g[i] > mean[i] * (dev[i] * (0.25 / 128) + 0.75) ? 255 : 0
    dark[i] = g[i] < 155 ? 255 : 0
  }
  const fill = growFill(g, w, h, dark, window)
  if (colour) { const c = capturedFill(src, w, h); for (let i = 0; i < n; i++) fill[i] |= c[i] }
  for (let i = 0; i < n; i++) bin[i] &= ~fill[i]
  fillHoles(bin, fill, w, h, window)

  const o = rgb(w, h)
  for (let i = 0; i < n; i++) o.d[i * 3] = o.d[i * 3 + 1] = o.d[i * 3 + 2] = bin[i]
  return o
}

// ---- Blob API ----

/** Filters a page JPEG/PNG. Previews pass maxLongSide 1600, the PDF 3000. */
export async function applyFilter(page: Blob, f: FilterName, maxLongSide = 3000, codec: Codec = defaultCodec(), quality?: number): Promise<Blob> {
  let img = await codec.decode(page)
  const long = Math.max(img.w, img.h)
  if (long > maxLongSide) { const k = maxLongSide / long; img = resizeAreaRgb(img, Math.max(1, Math.round(img.w * k)), Math.max(1, Math.round(img.h * k))) }
  return codec.encode(filterRgb(img, f), quality)
}
