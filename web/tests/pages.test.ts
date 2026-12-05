import { writeAuto } from '../src/camera/autoCapture'
import { readFileSync } from 'node:fs'
import { buildFiles } from '../src/export/run'
import type { ExportFormat } from '../src/export/model'
import { expect, test } from 'vitest'
import { cornersArea, cornersValid, moveCorner, nudge, resetCorners, startCorners, WHOLE_PHOTO } from '../src/edit/cornerRules'
import type { Quad } from '../src/detect/quad'
import { FULL_FRAME, capturePage, decodeStill, jpegSize } from '../src/camera/capture'
import { type Page, type Session, deletePage, movePage, rotatePage, setFilter, setQuad } from '../src/state'

const mk = (n: number): Session => ({ pages: Array.from({ length: n }, (_, i) => ({ original: new Blob([String(i)]), quad: FULL_FRAME, rotation: 0, filter: 'enhance' }) as Page) })
const q = (...v: number[]): Quad => [{ x: v[0], y: v[1] }, { x: v[2], y: v[3] }, { x: v[4], y: v[5] }, { x: v[6], y: v[7] }]
const band = (h: number) => q(0, 0, 1, 0, 1, h, 0, h)

test('deleteThenUndoRestoresPage', () => {
  const s = mk(3), [a, b, c] = s.pages
  const undo = deletePage(s, 1)
  expect(s.pages).toEqual([a, c])
  undo(); expect(s.pages[1]).toBe(b); expect(s.pages).toHaveLength(3)
  const undoLast = deletePage(s, 2); undoLast(); expect(s.pages[2]).toBe(c)
})
test('reorderKeepsPages', () => {
  const s = mk(4), before = [...s.pages]
  movePage(s, 0, 2); expect(s.pages).toEqual([before[1], before[2], before[0], before[3]])
  movePage(s, 3, 9); movePage(s, 1, -1); expect(s.pages).toHaveLength(4)
  expect(new Set(s.pages)).toEqual(new Set(before))
})
test('filterChangeDropsCachedRender', () => {
  const p = mk(1).pages[0]
  for (const change of [() => setFilter(p, 'bw'), () => rotatePage(p), () => setQuad(p, band(0.5))]) {
    p.rendered = new Blob(['x']); change(); expect(p.rendered).toBeUndefined()
  }
  expect(p.filter).toBe('bw'); expect(p.rotation).toBe(90)
})

// Cases ported from CornerRulesTest.kt
test('cornerRulesRejectNonConvex', () => {
  expect(cornersValid(WHOLE_PHOTO)).toBe(true)
  expect(cornersValid(q(0.1, 0.1, 0.9, 0.15, 0.85, 0.9, 0.12, 0.8))).toBe(true)
  expect(cornersValid(q(0, 0, 1, 1, 1, 0, 0, 1))).toBe(false) // bow tie
  expect(cornersValid(q(0, 0, 1, 0, 0.2, 0.2, 0, 1))).toBe(false) // dented in
})
test('mirroredCornersRejected', () => {
  expect(cornersValid(q(1, 0, 0, 0, 0, 1, 1, 1))).toBe(false)
  expect(cornersValid(q(0, 1, 1, 1, 1, 0, 0, 0))).toBe(false)
  const saved = q(1, 0, 0, 0, 0, 1, 1, 1)
  expect(startCorners(saved)).toEqual(WHOLE_PHOTO); expect(resetCorners(saved, saved)).toEqual(WHOLE_PHOTO)
})
test('outOfBoundsRejected', () => {
  expect(cornersValid(q(-0.1, 0, 1, 0, 1, 1, 0, 1))).toBe(false)
  expect(cornersValid(q(0, 0, 1.1, 0, 1, 1, 0, 1))).toBe(false)
  expect(cornersValid(q(NaN, NaN, NaN, NaN, NaN, NaN, NaN, NaN))).toBe(false)
})
test('tinyQuadRejected', () => {
  expect(cornersArea(band(0.019))).toBeCloseTo(0.019, 12)
  expect(cornersValid(band(0.019))).toBe(false); expect(cornersValid(band(0.021))).toBe(true)
})
test('areaIsShoelace', () => {
  expect(cornersArea(WHOLE_PHOTO)).toBe(1)
  expect(cornersArea(q(0, 0, 0.5, 0, 0.5, 0.5, 0, 0.5))).toBe(0.25)
  expect(cornersArea(q(0, 0, 0, 0.5, 0.5, 0.5, 0.5, 0))).toBe(0.25) // other winding
})
test('nudgeClampsAtEdge', () => {
  const n = nudge(WHOLE_PHOTO, 2, 0.01, 0.01); expect(n[2]).toEqual({ x: 1, y: 1 })
  expect(nudge(WHOLE_PHOTO, 0, -0.5, -0.5)[0]).toEqual({ x: 0, y: 0 })
  expect(nudge(WHOLE_PHOTO, 0, 0.01, 0)[0].x).toBe(0.01)
})
test('resetRules', () => {
  const det = q(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9), saved = q(0.2, 0.2, 0.8, 0.2, 0.8, 0.8, 0.2, 0.8)
  expect(resetCorners(null, null)).toEqual(WHOLE_PHOTO); expect(startCorners(null)).toEqual(WHOLE_PHOTO)
  expect(resetCorners(det, saved)).toEqual(det); expect(startCorners(saved)).toEqual(saved)
  expect(resetCorners(null, saved)).toEqual(saved)
  expect(resetCorners(null, q(0, 0, 1, 1, 1, 0, 0, 1))).toEqual(WHOLE_PHOTO)
})
test('dragThatBreaksShapeIsIgnored', () => {
  const c = q(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
  expect(moveCorner(c, 0, { x: 0.95, y: 0.95 })).toBe(c) // TL past BR: mirrored
  expect(moveCorner(c, 0, { x: 0.2, y: 0.2 })[0]).toEqual({ x: 0.2, y: 0.2 })
  expect(moveCorner(c, 0, { x: -3, y: 0.1 })[0]).toEqual({ x: 0, y: 0.1 }) // clamped to the photo
})

// 48 MP still: decoded straight to 3000, never at full size
function jpegHeader(w: number, h: number, orient?: number) {
  const exif = orient ? [0xff, 0xe1, 0, 0x22, 0x45, 0x78, 0x69, 0x66, 0, 0, 0x4d, 0x4d, 0, 0x2a, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orient, 0, 0, 0, 0, 0, 0] : []
  return new Uint8Array([0xff, 0xd8, ...exif, 0xff, 0xc0, 0, 17, 8, h >> 8, h & 255, w >> 8, w & 255, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1])
}
test('captureDownscalesTo3000 (resize while decoding)', async () => {
  const seen: unknown[] = []
  const fake = (async (_b: unknown, o: Record<string, unknown>) => { seen.push(o); return { width: 3000, height: 2250 } }) as unknown as typeof createImageBitmap
  await decodeStill(new Blob([jpegHeader(8000, 6000) as BlobPart]), fake)
  expect(seen).toEqual([{ imageOrientation: 'from-image', resizeWidth: 3000, resizeHeight: 2250, resizeQuality: 'high' }])
  expect(jpegSize(jpegHeader(8000, 6000, 6))).toEqual({ w: 6000, h: 8000 }) // EXIF turns it upright
})
test('decodeStill falls back when resize is unsupported', async () => {
  const seen: unknown[] = []
  const fake = (async (_b: unknown, o: Record<string, unknown>) => { seen.push(o); if ('resizeWidth' in o) throw new TypeError('x'); return {} }) as unknown as typeof createImageBitmap
  await decodeStill(new Blob([jpegHeader(8000, 6000) as BlobPart]), fake)
  expect(seen).toHaveLength(2); expect(seen[1]).toEqual({ imageOrientation: 'from-image' })
})
test('capturePage records the detected quad', async () => {
  const d = q(0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9)
  const make = () => ({ draw: () => {}, jpeg: async () => new Blob(['x']) })
  expect((await capturePage(async () => ({ width: 10, height: 10, img: {} }), d, make)).detected).toEqual(d)
})

// Nothing may touch storage during a scripted session
test('noStorageWrites', async () => {
  const calls: string[] = []
  const trap = (n: string) => () => { calls.push(n); throw new Error(n) }
  const g = globalThis as Record<string, unknown>
  const saved = { localStorage: g.localStorage, sessionStorage: g.sessionStorage, indexedDB: g.indexedDB, caches: g.caches }
  const fake = { setItem: trap('setItem'), getItem: trap('getItem'), open: trap('open'), put: trap('put') }
  for (const k of Object.keys(saved)) Object.defineProperty(g, k, { value: fake, configurable: true, writable: true })
  // the one allowed preference: key autoCapture, value only "true" or "false"
  const prefs: Record<string, string> = {}
  const local = { getItem: (k: string) => { if (k !== 'autoCapture') throw new Error('getItem ' + k); return prefs[k] ?? null },
    setItem: (k: string, v: string) => { if (k !== 'autoCapture' || (v !== 'true' && v !== 'false')) { calls.push(`setItem ${k}=${v}`); throw new Error(k) } prefs[k] = v } }
  Object.defineProperty(g, 'localStorage', { value: local, configurable: true, writable: true })
  try {
    const make = () => ({ draw: () => {}, jpeg: async () => new Blob(['x']) })
    const s: Session = { pages: [] }
    for (let i = 0; i < 2; i++) s.pages.push(await capturePage(async () => ({ width: 100, height: 100, img: {} }), null, make))
    setFilter(s.pages[0], 'bw'); rotatePage(s.pages[0]); setQuad(s.pages[0], band(0.5))
    const undo = deletePage(s, 1); undo(); movePage(s, 0, 1)
    expect(s.pages).toHaveLength(2)
    writeAuto(true); writeAuto(false); expect(Object.keys(prefs)).toEqual(['autoCapture']); expect(prefs.autoCapture).toBe('false')
    // an export with a watermark writes nothing either
    const jpg = new Blob([readFileSync('test/page.jpg')], { type: 'image/jpeg' })
    const built = await buildFiles(s.pages, new Set<ExportFormat>(['pdf', 'image']), { text: 'X', position: 'diagonal', strength: 'light' }, () => {}, new AbortController().signal, async () => jpg, async (b) => b)
    expect(built).toHaveLength(3)
  } finally { for (const [k, v] of Object.entries(saved)) Object.defineProperty(g, k, { value: v, configurable: true, writable: true }) }
  expect(calls).toEqual([])
})
