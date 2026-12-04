import { readFileSync } from 'node:fs'
import { expect, test } from 'vitest'
import { type Gray, canny, close5, contourArea, fillPoly, gaussianBlur, open5, outerContours, threshold } from '../src/detect/imgproc'
import { convexHull, createQuad, detectDocumentQuad, findQuadFromContourOrientation, minAreaRect, scoreQuadAgainstProbmap, type Mode } from '../src/detect/quad'

interface Golden { name: string; mode: 'LIVE_ANALYSIS' | 'CAPTURE'; origW: number; origH: number; size: number; runs: number[]; quad: number[] | null }
const goldens: Golden[] = JSON.parse(readFileSync('tests/goldens/quad.json', 'utf8'))

const maskOf = (g: Golden): Gray => {
  const d = new Uint8Array(g.size * g.size)
  let i = 0, on = false
  for (const n of g.runs) { if (on) d.fill(255, i, i + n); i += n; on = !on }
  return { w: g.size, h: g.size, d }
}
const rect = (w: number, h: number, x0: number, y0: number, x1: number, y1: number): Gray => {
  const d = new Uint8Array(w * h)
  for (let y = y0; y < y1; y++) for (let x = x0; x < x1; x++) d[y * w + x] = 255
  return { w, h, d }
}

// Kotlin (imaging module, WebGoldensTest) ran detectDocumentQuad on these masks; web/tests/goldens/quad.json holds its answers.
test('quadMatchesKotlinGolden', () => {
  expect(goldens.length).toBeGreaterThanOrEqual(40)
  let found = 0
  for (const g of goldens) {
    const q = detectDocumentQuad(maskOf(g), g.origW, g.origH, g.mode === 'CAPTURE' ? 'capture' : 'live')
    const label = `${g.name} ${g.mode}`
    if (g.quad === null) { expect(q, label).toBeNull(); continue }
    expect(q, label).not.toBeNull()
    found++
    const err = Math.max(...q!.map((p, i) => Math.hypot(p.x / g.size - g.quad![2 * i], p.y / g.size - g.quad![2 * i + 1])))
    expect(err, label).toBeLessThanOrEqual(0.01)
  }
  expect(found).toBeGreaterThanOrEqual(20)
}, 60_000)

test('noPageGivesNull', () => {
  const empty: Gray = { w: 256, h: 256, d: new Uint8Array(256 * 256) }
  for (const mode of ['live', 'capture'] as Mode[]) expect(detectDocumentQuad(empty, 640, 480, mode)).toBeNull()
})

test('findsARectangle', () => { // same case as the Kotlin DetectionSmokeTest
  const q = detectDocumentQuad(rect(256, 256, 48, 32, 209, 225), 640, 640, 'live')!
  expect(q[0].x).toBeCloseTo(48, -1); expect(q[0].y).toBeCloseTo(32, -1)
  expect(q[2].x).toBeCloseTo(208, -1); expect(q[2].y).toBeCloseTo(224, -1)
})

test('gaussianBlurUsesOpenCvKernels', () => {
  const g: Gray = { w: 5, h: 1, d: Uint8Array.of(0, 0, 255, 0, 0) }
  expect([...gaussianBlur(g, 3).d]).toEqual([0, 64, 128, 64, 0]) // 255/4 = 63.75 and 127.5 round half up
  expect([...gaussianBlur(g, 5).d]).toEqual([32, 64, 96, 64, 32]) // [1 4 6 4 1]/16; the edge pixels also see the reflected spike
})

test('thresholdFloorsLikeOpenCv', () => {
  expect([...threshold({ w: 3, h: 1, d: Uint8Array.of(127, 128, 229) }, 0.5 * 255).d]).toEqual([0, 255, 255]) // floor(127.5) = 127
})

test('closeFillsAHoleAndOpenRemovesANoisePixel', () => {
  const holed = rect(11, 11, 2, 2, 9, 9); holed.d[5 * 11 + 5] = 0
  expect(close5(holed).d[5 * 11 + 5]).toBe(255)
  const noisy = rect(11, 11, 0, 0, 0, 0); noisy.d[5 * 11 + 5] = 255
  expect(open5(noisy).d.some((v) => v)).toBe(false)
})

test('cannyFindsTheOutlineOfASquare', () => {
  const e = canny(rect(20, 20, 5, 5, 15, 15), 75, 200)
  const on = [...e.d].filter((v) => v).length
  expect(on).toBeGreaterThan(30); expect(on).toBeLessThan(80)
  expect(e.d[10 * 20 + 10]).toBe(0) // inside
  expect(e.d[0]).toBe(0) // far outside
})

test('outerContoursOfASquareGoesDownTheLeftSideFirst', () => {
  const [c, ...rest] = outerContours(rect(10, 10, 2, 2, 6, 6)) // pixels 2..5
  expect(rest).toHaveLength(0)
  expect(c[0]).toEqual({ x: 2, y: 2 })
  expect(c[1]).toEqual({ x: 2, y: 3 })
  expect(c).toHaveLength(12)
  expect(contourArea(c)).toBe(9)
})

test('outerContoursSkipsHolesAndFindsEveryBlob', () => {
  const g = rect(20, 10, 1, 1, 8, 8); g.d[4 * 20 + 4] = 0; g.d.set([255], 5 * 20 + 15)
  const cs = outerContours(g)
  expect(cs).toHaveLength(2)
  expect(cs[0]).toEqual([{ x: 15, y: 5 }]) // last found comes first
})

test('fillPolyFillsTheInside', () => {
  const m = fillPoly(10, 10, [{ x: 2, y: 2 }, { x: 7, y: 2 }, { x: 7, y: 7 }, { x: 2, y: 7 }])
  expect(m[4 * 10 + 4]).toBe(1); expect(m[2 * 10 + 2]).toBe(1); expect(m[0]).toBe(0); expect(m[8 * 10 + 8]).toBe(0)
})

test('scoreIsZeroForATinyQuad', () => {
  const prob = rect(100, 100, 0, 0, 100, 100)
  expect(scoreQuadAgainstProbmap([{ x: 1, y: 1 }, { x: 5, y: 1 }, { x: 5, y: 5 }, { x: 1, y: 5 }], prob, 0.02)).toBe(0)
  expect(scoreQuadAgainstProbmap([{ x: 10, y: 10 }, { x: 90, y: 10 }, { x: 90, y: 90 }, { x: 10, y: 90 }], prob, 0.02)).toBeGreaterThan(100)
})

test('convexHullDropsInteriorPoints', () => {
  const h = convexHull([{ x: 0, y: 0 }, { x: 4, y: 0 }, { x: 4, y: 4 }, { x: 0, y: 4 }, { x: 2, y: 2 }, { x: 2, y: 0 }])
  expect(h).toHaveLength(4)
})

test('minAreaRectFindsARotatedRectangleAndClips', () => {
  const a = Math.PI / 6, c = Math.cos(a), s = Math.sin(a)
  const pts = [[-20, -10], [20, -10], [20, 10], [-20, 10]].map(([x, y]) => ({ x: 50 + x * c - y * s, y: 50 + x * s + y * c }))
  const r = minAreaRect(pts)!
  const area = Math.hypot(r[1].x - r[0].x, r[1].y - r[0].y) * Math.hypot(r[2].x - r[1].x, r[2].y - r[1].y)
  expect(area).toBeCloseTo(800, 0)
  expect(minAreaRect(pts, 40, 40)!.every((p) => p.x >= 0 && p.x <= 39 && p.y >= 0 && p.y <= 39)).toBe(true)
  expect(minAreaRect([{ x: 0, y: 0 }, { x: 1, y: 1 }])).toBeNull()
})

test('createQuadOrdersCornersTLTRBRBL', () => {
  const q = createQuad([{ x: 9, y: 9 }, { x: 0, y: 9 }, { x: 9, y: 0 }, { x: 0, y: 0 }])
  expect(q).toEqual([{ x: 0, y: 0 }, { x: 9, y: 0 }, { x: 9, y: 9 }, { x: 0, y: 9 }])
})

test('contourOrientationNeedsAClosedShapeWithFourSides', () => {
  expect(findQuadFromContourOrientation([{ x: 0, y: 0 }, { x: 1, y: 1 }])).toBeNull()
  const sq: { x: number; y: number }[] = []
  for (let i = 0; i < 40; i++) sq.push({ x: i, y: 0 })
  for (let i = 0; i < 40; i++) sq.push({ x: 40, y: i })
  for (let i = 40; i > 0; i--) sq.push({ x: i, y: 40 })
  for (let i = 40; i > 0; i--) sq.push({ x: 0, y: i })
  const corners = findQuadFromContourOrientation(sq)!
  expect(corners).toHaveLength(4)
  for (const [x, y] of [[0, 0], [40, 0], [40, 40], [0, 40]]) expect(corners.some((p) => Math.hypot(p.x - x, p.y - y) < 3)).toBe(true)
})
