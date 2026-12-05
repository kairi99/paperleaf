// SPDX-License-Identifier: GPL-3.0-or-later
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import type { Quad } from '../src/detect/quad'
import { filterRgb } from '../src/image/filters'
import { type Rgb, rgb } from '../src/image/raster'
import { meanAbs, pngIn, ssim } from './goldenUtil'
import { rotateRgb } from '../src/image/rotate'
import { warpRgb } from '../src/image/warp'

const dir = new URL('./goldens/filters/', import.meta.url)

const png = pngIn(dir)

const cases: { i: number; quad: number[]; warpW: number; warpH: number }[] = JSON.parse(readFileSync(new URL('quads.json', dir), 'utf8'))
const toQuad = (q: number[]): Quad => [{ x: q[0], y: q[1] }, { x: q[2], y: q[3] }, { x: q[4], y: q[5] }, { x: q[6], y: q[7] }]
const report: string[] = []

function compare(name: 'enhance' | 'bw' | 'lighten' | 'eco' | 'greyscale') {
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
  it('lightenMatchesKotlin', () => compare('lighten'))
  it('ecoMatchesKotlin', () => compare('eco'))
  it('greyscaleMatchesKotlin', () => compare('greyscale'))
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
    for (const f of ['original', 'enhance', 'lighten', 'eco', 'bw', 'greyscale'] as const) {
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
  // Greyscale and Eco end in FairScan's 9x9 bilateral filter, which alone takes about 1.2 s here (B&W has the same limit),
  // so their guard is 3 s; Lighten has no such step and keeps 1.5 s.
  for (const [f, limit] of [['lighten', 1500], ['eco', 3000], ['greyscale', 3000]] as const) {
    it(`${f} on 3000x2250 takes under ${limit / 1000} s`, () => {
      const t = performance.now(); filterRgb(big, f); const ms = performance.now() - t
      console.log(`${f} ms`, Math.round(ms)); expect(ms).toBeLessThan(limit)
    }, 20000)
  }
  it('bw on 3000x2250 takes under 5 s', () => {
    const t = performance.now(); filterRgb(big, 'bw'); const ms = performance.now() - t
    console.log('bw ms', Math.round(ms)); expect(ms).toBeLessThan(5000)
  }, 30000)
})
