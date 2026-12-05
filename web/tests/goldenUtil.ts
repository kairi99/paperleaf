// SPDX-License-Identifier: GPL-3.0-or-later
// Shared by the golden tests: a PNG reader and the two measures (mean abs diff, SSIM).
import { readFileSync } from 'node:fs'
import { inflateSync } from 'node:zlib'
import { type Rgb, grayOf, rgb } from '../src/image/raster'

/** Minimal PNG reader: 8-bit gray / RGB / RGBA, not interlaced (what OpenCV writes). */
export const pngIn = (dir: URL) => (name: string): Rgb => {
  const b = readFileSync(new URL(name, dir))
  const idat: Buffer[] = []
  let w = 0, h = 0, type = 0
  for (let p = 8; p < b.length;) {
    const len = b.readUInt32BE(p), tag = b.toString('latin1', p + 4, p + 8)
    if (tag === 'IHDR') { w = b.readUInt32BE(p + 8); h = b.readUInt32BE(p + 12); type = b[p + 17] }
    if (tag === 'IDAT') idat.push(b.subarray(p + 8, p + 8 + len))
    p += 12 + len
  }
  const bpp = type === 0 ? 1 : type === 2 ? 3 : 4, raw = inflateSync(Buffer.concat(idat)), stride = w * bpp
  const px = new Uint8Array(w * h * bpp)
  for (let y = 0; y < h; y++) {
    const f = raw[y * (stride + 1)], line = raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1))
    for (let x = 0; x < stride; x++) {
      const a = x >= bpp ? px[y * stride + x - bpp] : 0, up = y ? px[(y - 1) * stride + x] : 0, c = x >= bpp && y ? px[(y - 1) * stride + x - bpp] : 0
      const pa = Math.abs(up - c), pb = Math.abs(a - c), pc = Math.abs(a + up - 2 * c)
      const paeth = pa <= pb && pa <= pc ? a : pb <= pc ? up : c
      px[y * stride + x] = (line[x] + (f === 0 ? 0 : f === 1 ? a : f === 2 ? up : f === 3 ? (a + up) >> 1 : paeth)) & 255
    }
  }
  const o = rgb(w, h)
  for (let i = 0; i < w * h; i++) for (let k = 0; k < 3; k++) o.d[i * 3 + k] = px[i * bpp + (bpp === 1 ? 0 : k)]
  return o
}

export const meanAbs = (a: Rgb, b: Rgb) => { let s = 0; for (let i = 0; i < a.d.length; i++) s += Math.abs(a.d[i] - b.d[i]); return s / a.d.length }

/** Mean SSIM of the grey images over 8x8 windows. */
export function ssim(a: Rgb, b: Rgb): number {
  const ga = grayOf(a), gb = grayOf(b), c1 = (0.01 * 255) ** 2, c2 = (0.03 * 255) ** 2
  let total = 0, n = 0
  for (let y = 0; y + 8 <= a.h; y += 4) for (let x = 0; x + 8 <= a.w; x += 4) {
    let ma = 0, mb = 0
    for (let j = 0; j < 8; j++) for (let i = 0; i < 8; i++) { ma += ga[(y + j) * a.w + x + i]; mb += gb[(y + j) * a.w + x + i] }
    ma /= 64; mb /= 64
    let va = 0, vb = 0, cv = 0
    for (let j = 0; j < 8; j++) for (let i = 0; i < 8; i++) {
      const da = ga[(y + j) * a.w + x + i] - ma, db = gb[(y + j) * a.w + x + i] - mb
      va += da * da; vb += db * db; cv += da * db
    }
    va /= 63; vb /= 63; cv /= 63
    total += ((2 * ma * mb + c1) * (2 * cv + c2)) / ((ma * ma + mb * mb + c1) * (va + vb + c2)); n++
  }
  return total / n
}

