// SPDX-License-Identifier: GPL-3.0-or-later
import { readFileSync } from 'node:fs'
import { inflateSync } from 'node:zlib'
import { describe, expect, it } from 'vitest'
import type { Quad } from '../src/detect/quad'
import { filterRgb } from '../src/image/filters'
import { type Rgb, grayOf, rgb } from '../src/image/raster'
import { rotateRgb } from '../src/image/rotate'
import { warpRgb } from '../src/image/warp'

const dir = new URL('./goldens/filters/', import.meta.url)

/** Minimal PNG reader: 8-bit gray / RGB / RGBA, not interlaced (what OpenCV writes). */
function png(name: string): Rgb {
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

const meanAbs = (a: Rgb, b: Rgb) => { let s = 0; for (let i = 0; i < a.d.length; i++) s += Math.abs(a.d[i] - b.d[i]); return s / a.d.length }

/** Mean SSIM of the grey images over 8x8 windows. */
function ssim(a: Rgb, b: Rgb): number {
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

const cases: { i: number; quad: number[]; warpW: number; warpH: number }[] = JSON.parse(readFileSync(new URL('quads.json', dir), 'utf8'))
const toQuad = (q: number[]): Quad => [{ x: q[0], y: q[1] }, { x: q[2], y: q[3] }, { x: q[4], y: q[5] }, { x: q[6], y: q[7] }]
const report: string[] = []

function compare(name: 'enhance' | 'bw') {
  for (const c of cases) {
    const out = filterRgb(png(`warp${c.i}.png`), name), gold = png(`${name}${c.i}.png`)
    expect([out.w, out.h]).toEqual([gold.w, gold.h])
    const m = meanAbs(out, gold), s = ssim(out, gold)
    report.push(`${name} ${c.i}: mean ${m.toFixed(2)} ssim ${s.toFixed(4)}`)
    expect(m, `${name} ${c.i} mean abs diff`).toBeLessThanOrEqual(3)
    expect(s, `${name} ${c.i} ssim`).toBeGreaterThanOrEqual(0.97)
  }
}

describe('filters match Kotlin', () => {
  it('enhanceMatchesKotlin', () => compare('enhance'))
  it('bwMatchesKotlin', () => compare('bw'))
  it('cropMatchesKotlinWarp', () => {
    for (const c of cases) {
      const out = warpRgb(png(`in${c.i}.png`), toQuad(c.quad), 1e9), gold = png(`warp${c.i}.png`)
      expect([out.w, out.h], `warp ${c.i} size`).toEqual([c.warpW, c.warpH])
      const m = meanAbs(out, gold)
      report.push(`warp ${c.i}: mean ${m.toFixed(2)}`)
      expect(m, `warp ${c.i}`).toBeLessThanOrEqual(3)
    }
  })
  it('filtersNeverModifyInput', () => {
    const src = png('warp0.png'), copy = src.d.slice()
    for (const f of ['enhance', 'bw', 'original'] as const) {
      const out = filterRgb(src, f)
      expect(out.d).not.toBe(src.d)
      expect(src.d).toEqual(copy)
    }
    const q: Quad = [{ x: 0.1, y: 0.1 }, { x: 0.9, y: 0.1 }, { x: 0.9, y: 0.9 }, { x: 0.1, y: 0.9 }]
    warpRgb(src, q); expect(src.d).toEqual(copy)
    rotateRgb(src, 1); expect(src.d).toEqual(copy)
  })
  it('limits the long side', () => {
    const w = warpRgb(png('in0.png'), toQuad(cases[0].quad), 200)
    expect(Math.max(w.w, w.h)).toBe(200)
  })
  it('rotates clockwise', () => {
    const s = rgb(2, 1); s.d.set([1, 1, 1, 2, 2, 2])
    expect([...rotateRgb(s, 1).d]).toEqual([1, 1, 1, 2, 2, 2]) // 1x2: left pixel on top
    expect(rotateRgb(s, 2).d[0]).toBe(2)
    expect(rotateRgb(rotateRgb(s, 1), 3).d).toEqual(s.d)
  })
  it('prints the diffs', () => { console.log(report.join('\n')) })
})

describe('timing', () => {
  // A 3000x2250 page: paper with text-like dark strokes.
  const w = 3000, h = 2250, big = rgb(w, h)
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const ink = (y % 60 < 8 && x % 400 < 300 && x > 200) ? 40 : 0, v = 235 - (x / w) * 40 - ink
    const i = (y * w + x) * 3; big.d[i] = v; big.d[i + 1] = v - 3; big.d[i + 2] = v - 8
  }
  it('enhance on 3000x2250 takes under 1.5 s', () => {
    const t = performance.now(); filterRgb(big, 'enhance'); const ms = performance.now() - t
    console.log('enhance ms', Math.round(ms)); expect(ms).toBeLessThan(1500)
  }, 20000)
  it('bw on 3000x2250 takes under 5 s', () => {
    const t = performance.now(); filterRgb(big, 'bw'); const ms = performance.now() - t
    console.log('bw ms', Math.round(ms)); expect(ms).toBeLessThan(5000)
  }, 30000)
})
