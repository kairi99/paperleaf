import { readFileSync } from 'node:fs'
import { PDFDocument } from 'pdf-lib'
import { expect, test } from 'vitest'
import { FULL_FRAME } from '../src/camera/capture'
import { type ExportFormat, freeNames, makesNames, numberedImageNames, toggleFormat } from '../src/export/model'
import { buildFiles, namedFiles, shareFiles } from '../src/export/run'
import {
  limitWatermarkText, newDraft, specOf, watermarkLayout, watermarkPasses, withOn, withText, type WatermarkPosition,
} from '../src/export/watermark'
import { baseName } from '../src/pdf/fileName'
import { type Page } from '../src/state'

const jpg = new Blob([readFileSync('test/page.jpg')], { type: 'image/jpeg' })
const pages = (n: number) => Array.from({ length: n }, () => ({ original: new Blob(['orig']), quad: FULL_FRAME, rotation: 90, filter: 'enhance', idCard: true }) as unknown as Page)
const both = new Set<ExportFormat>(['pdf', 'image'])
const sig = new AbortController().signal

test('shareSeveralFormats', async () => {
  const built = await buildFiles(pages(2), both, null, () => {}, sig, async () => jpg, async (b) => b)
  const files = namedFiles(built, 'Receipts')
  expect(files.map((f) => f.name)).toEqual(['Receipts.pdf', 'Receipts 1.jpg', 'Receipts 2.jpg'])
  expect(files.map((f) => f.type)).toEqual(['application/pdf', 'image/jpeg', 'image/jpeg'])
  expect(new Set(files.map((f) => f.type)).size).toBe(2)
  const shares: ShareData[] = []
  expect(await shareFiles(files, { canShare: () => true, share: async (d) => { shares.push(d!) } })).toBe('shared')
  expect(shares).toHaveLength(1); expect(shares[0].files).toHaveLength(3) // one share sheet with every file
  expect(await shareFiles(files, { canShare: (d) => d!.files!.length === 1, share: async () => { throw new Error('no') } })).toBe('unsupported') // caller downloads each
  const doc = await PDFDocument.load(new Uint8Array(await files[0].arrayBuffer()))
  expect(doc.getPageCount()).toBe(2)
})

test('imageNamesMatchAndroid', () => {
  expect(numberedImageNames('Recibo', 1)).toEqual(['Recibo.jpg'])
  expect(numberedImageNames('Recibo', 2)).toEqual(['Recibo 1.jpg', 'Recibo 2.jpg'])
  const taken = new Set(['Recibo 1.jpg', 'Recibo 1 (2).jpg'])
  expect(numberedImageNames('Recibo', 2, (n) => taken.has(n))).toEqual(['Recibo 1 (3).jpg', 'Recibo 2.jpg'])
  expect(freeNames(['a.pdf', 'a.pdf'], () => false)).toEqual(['a.pdf', 'a (2).pdf'])
  expect(makesNames(both, 'Receipt', 3)).toBe('Receipt.pdf · Receipt 1.jpg…')
  expect(makesNames(both, 'Receipt', 1)).toBe('Receipt.pdf · Receipt.jpg')
  expect(baseName('a/b:c', 'Scan')).toBe('a-b-c'); expect(baseName('   ', 'Scan')).toBe('Scan')
})

test('lastFormatStaysOn', () => {
  let f = new Set<ExportFormat>(['pdf'])
  f = toggleFormat(f, 'pdf'); expect([...f]).toEqual(['pdf'])
  f = toggleFormat(f, 'image'); expect([...f].sort()).toEqual(['image', 'pdf'])
  f = toggleFormat(f, 'pdf'); expect([...f]).toEqual(['image'])
  f = toggleFormat(f, 'image'); expect([...f]).toEqual(['image'])
})

test('watermarkOnFinalPageOnly', async () => {
  const ps = pages(2), spec = { text: 'COPY', position: 'diagonal' as const, strength: 'medium' as const }
  const before = ps.map((p) => p.original)
  const finals: Blob[] = [], stamped: Blob[] = [], seen: Array<[Blob, number]> = []
  const render = async (_p: Page, _m: number, q: number) => { const b = new Blob([jpg, String(finals.length)]); finals.push(b); void q; return b }
  // an image export: each stamp input is the finished (rotated, filtered) render, never the stored original
  await buildFiles(ps, new Set<ExportFormat>(['image']), spec, () => {}, sig, render, async (b, s, q) => { seen.push([b, q]); stamped.push(b); expect(s).toBe(spec); return new Blob(['stamped']) })
  expect(stamped).toEqual(finals); expect(seen.map(([, q]) => q)).toEqual([0.92, 0.92])
  expect(ps.map((p) => p.original)).toEqual(before); expect(ps.every((p, i) => p.original === before[i] && p.rendered === undefined)).toBe(true)
  // no watermark: the stamp is never called
  await buildFiles(ps, both, null, () => {}, sig, async () => jpg, async () => { throw new Error('stamped') })
})

test('watermarkOffForEachExport', () => {
  let d = withText(newDraft(), 'Secreto'); d = withOn(d, true)
  expect(specOf(d)).toEqual({ text: 'Secreto', position: 'diagonal', strength: 'light' })
  expect(newDraft().on).toBe(false); expect(specOf(newDraft())).toBeNull()
  expect(withOn(newDraft(), true).on).toBe(false) // empty text cannot turn on
  expect(withOn(withText(newDraft(), '   '), true).on).toBe(false)
  expect(withText(d, '  ').on).toBe(false) // clearing the text turns it off
  expect(limitWatermarkText('x'.repeat(100))).toHaveLength(60); expect(limitWatermarkText('x'.repeat(59) + '😀')).toHaveLength(59)
})

const measure = (t: string, size: number) => 0.55 * size * t.length
const mm = 72 / 25.4
test('watermarkMatchesKotlinLayout', () => {
  for (const [w, h] of [[210 * mm, 297 * mm], [297 * mm, 210 * mm], [80 * mm, 300 * mm], [500, 500]])
    for (const text of ['X', 'Y'.repeat(60), 'Confidencial']) {
      const l = watermarkLayout(w, h, text, measure, 'diagonal')
      expect(l.fontSize).toBeGreaterThan(0); expect(l.angleDeg).toBeLessThan(0); expect(l.fontSize).toBeLessThanOrEqual(0.12 * Math.min(w, h) + 0.001)
      const a = (l.angleDeg * Math.PI) / 180, tw = measure(text, l.fontSize), th = l.fontSize, xs: number[] = [], ys: number[] = []
      for (const dx of [-tw / 2, tw / 2]) for (const dy of [-th / 2, th / 2]) { xs.push(l.x + dx * Math.cos(a) - dy * Math.sin(a)); ys.push(l.y + dx * Math.sin(a) + dy * Math.cos(a)) }
      expect(Math.min(...xs)).toBeGreaterThanOrEqual(-0.01); expect(Math.max(...xs)).toBeLessThanOrEqual(w + 0.01)
      expect(Math.min(...ys)).toBeGreaterThanOrEqual(-0.01); expect(Math.max(...ys)).toBeLessThanOrEqual(h + 0.01)
      expect([l.x, l.y]).toEqual([w / 2, h / 2])
    }
  const a4 = watermarkLayout(595, 842, 'Confidencial', measure, 'diagonal')
  expect(a4.angleDeg).toBeCloseTo(-(Math.atan(842 / 595) * 180) / Math.PI, 3)
  expect(measure('Confidencial', a4.fontSize)).toBeLessThanOrEqual(0.7 * Math.hypot(595, 842) + 0.01)
  const br: WatermarkPosition = 'bottomRight', l = watermarkLayout(1000, 1400, 'Hola', measure, br)
  expect(l.fontSize).toBeCloseTo(42, 2); expect(l.angleDeg).toBe(0); expect(l.x).toBeCloseTo(960, 2); expect(l.y).toBeCloseTo(1344, 2)
  const long = watermarkLayout(1000, 1400, 'Z'.repeat(60), measure, br)
  expect(measure('Z'.repeat(60), long.fontSize)).toBeLessThanOrEqual(900.01); expect(long.x - measure('Z'.repeat(60), long.fontSize)).toBeGreaterThanOrEqual(0)
  for (const [st, alpha] of [['light', 64], ['medium', 115]] as const) { // 0.25 and 0.45 of 255, rounded
    const [outline, fill] = watermarkPasses(st)
    expect(outline.stroke).toBe(true); expect(fill.stroke).toBe(false)
    expect(outline.rgba).toEqual([255, 255, 255, alpha]); expect(fill.rgba).toEqual([0x4d, 0x4d, 0x4d, alpha]); expect(outline.widthRatio).toBe(0.12)
  }
})
