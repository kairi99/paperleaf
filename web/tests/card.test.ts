// SPDX-License-Identifier: GPL-3.0-or-later
import { readFileSync } from 'node:fs'
import { expect, test } from 'vitest'
import { FULL_FRAME, capturePage } from '../src/camera/capture'
import { CardFlow } from '../src/camera/cardFlow'
import type { Quad } from '../src/detect/quad'
import { cardPageLayout, composeCardRgb } from '../src/image/card'
import { type Page, setQuad } from '../src/state'
import { meanAbs, pngIn, ssim } from './goldenUtil'

const dir = new URL('./goldens/cards/', import.meta.url)
const png = pngIn(dir)

test('cardComposeMatchesKotlin', () => {
  const cases: { i: number; paper: 'a4' | 'letter'; max: number; back: boolean; w: number; h: number }[] = JSON.parse(readFileSync(new URL('cards.json', dir), 'utf8'))
  expect(cases).toHaveLength(3)
  const report: string[] = []
  for (const c of cases) {
    const out = composeCardRgb(png(`front${c.i}.png`), c.back ? png(`back${c.i}.png`) : null, c.paper, c.max), gold = png(`out${c.i}.png`)
    expect([out.w, out.h], `card ${c.i} size`).toEqual([c.w, c.h])
    const m = meanAbs(out, gold), s = ssim(out, gold)
    report.push(`card ${c.i}: mean ${m.toFixed(2)} ssim ${s.toFixed(4)}`)
    expect(m, `card ${c.i} mean abs diff`).toBeLessThanOrEqual(3)
    expect(s, `card ${c.i} ssim`).toBeGreaterThanOrEqual(0.97)
  }
  console.log(report.join('\n'))
})

test('cardLayoutIsAndroids', () => { // CardLayoutTest.kt: A4 at 150 dpi, a 20 mm gap, centred
  const l = cardPageLayout('a4')
  expect([l.w, l.h]).toEqual([1240, 1754])
  expect(l.back.y - (l.front.y + l.front.h)).toBe(118)
  expect(l.front.x * 2 + l.front.w).toBeGreaterThanOrEqual(1239)
})

const grab = (quad: Quad | null) => capturePage(async () => ({ width: 10, height: 10, img: {} }), quad, () => ({ draw: () => {}, jpeg: async () => new Blob(['x']) }))

test('cardBackManualFallback', async () => {
  const pages: Page[] = [], flow = new CardFlow()
  flow.setCardMode(true)
  const found: Quad = [{ x: 0.1, y: 0.1 }, { x: 0.9, y: 0.1 }, { x: 0.9, y: 0.9 }, { x: 0.1, y: 0.9 }]
  expect(flow.add(pages, await grab(found))).toBe('front')
  expect(flow.add(pages, await grab(null))).toBe('back') // no outline found on the back
  expect(pages).toHaveLength(1)
  const card = pages[0]
  expect(card.back!.quad).toEqual(FULL_FRAME); expect(card.back!.detected).toBeUndefined()
  card.rendered = new Blob(['old'])
  setQuad(card, found, card.back) // the back's corners can be adjusted
  expect(card.back!.quad).toEqual(found); expect(card.quad).toEqual(found); expect(card.rendered).toBeUndefined()
  setQuad(card, FULL_FRAME, card.back); expect(card.quad).toEqual(found) // the front is untouched
})

test('cardSkipBackMakesOneSide', async () => {
  const pages: Page[] = [], flow = new CardFlow()
  flow.setCardMode(true)
  flow.add(pages, await grab(null)); expect(flow.waiting).toBe(pages[0])
  flow.skipBack()
  expect(flow.add(pages, await grab(null))).toBe('front') // the next capture is a new card
  expect(pages).toHaveLength(2); expect(pages[0].back).toBeUndefined(); expect(pages.every((p) => p.card)).toBe(true)
  flow.setCardMode(false) // Document mode leaves a waiting card one-sided
  expect(flow.waiting).toBeNull(); expect(flow.add(pages, await grab(null))).toBe('page')
  expect(pages[2].card).toBeUndefined()
})
