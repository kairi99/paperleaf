import { expect, test } from 'vitest'
import { OUTLINE_MOVE_MS, OutlineAnimator, ShownOutline, alignCorners, lerpQuad, planOutline } from '../src/camera/outline'
import { type Point, type Quad, createQuad } from '../src/detect/quad'

// Ports of the Kotlin ShownOutlineTest and OutlineMotionTest, plus a jitter test.
const q = (dx: number): Quad => [{ x: 0.125 + dx, y: 0.125 }, { x: 0.5 + dx, y: 0.125 }, { x: 0.5 + dx, y: 0.5 }, { x: 0.125 + dx, y: 0.5 }]
const hits = (a: Quad | null, b: Quad | null) => expect(a).toEqual(b)

test('followsMovingPage', () => {
  const s = new ShownOutline(); hits(s.onResult(q(0)), null)
  let dx = 0
  for (let i = 0; i < 5; i++) { dx += 0.05; hits(s.onResult(q(dx)), q(dx)) }
})
test('exactlyOnAgreeMoveAgrees', () => { const s = new ShownOutline(3, 0.25); s.onResult(q(0)); hits(s.onResult(q(0.25)), q(0.25)) })
const two = () => { const s = new ShownOutline(); s.onResult(q(0)); s.onResult(q(0)); return s }
test('oneMissDoesNotHide', () => hits(two().onResult(null), q(0)))
test('secondMissStillShows', () => { const s = two(); s.onResult(null); hits(s.onResult(null), q(0)) })
test('hidesAfterThreeMisses', () => { const s = two(); s.onResult(null); s.onResult(null); hits(s.onResult(null), null) })
test('missesMustBeInARow', () => {
  const s = two(); s.onResult(null); s.onResult(null); s.onResult(q(0)); s.onResult(null); s.onResult(null)
  hits(s.onResult(q(0)), q(0))
})
test('jumpIsNotShownUntilConfirmed', () => {
  const s = new ShownOutline(3, 0.25); s.onResult(q(0)); s.onResult(q(0))
  hits(s.onResult(q(0.5)), q(0)); hits(s.onResult(q(0.5)), q(0.5))
})
test('jumpWithNothingShownShowsNothing', () => {
  const s = new ShownOutline(3, 0.25)
  hits(s.onResult(q(0)), null); hits(s.onResult(q(0.5)), null); hits(s.onResult(q(0.5)), q(0.5))
})
test('newPageAfterHideNeedsAgreeingPair', () => {
  const s = two(); for (let i = 0; i < 3; i++) s.onResult(null)
  hits(s.onResult(q(0)), null); hits(s.onResult(q(0)), q(0))
})
test('resetForgetsEverything', () => { const s = two(); s.reset(); hits(s.onResult(q(0)), null); hits(s.onResult(q(0)), q(0)) })
test('fastMovingPageHidesStaleOutline', () => {
  const s = two(); hits(s.onResult(q(0.125)), q(0)); hits(s.onResult(q(0.25)), q(0)); hits(s.onResult(q(0.375)), null)
})
test('twoDisagreementsThenAgreementShowsNewOutline', () => {
  const s = two(); s.onResult(q(0.25)); s.onResult(q(0.5)); hits(s.onResult(q(0.5)), q(0.5))
  s.onResult(q(0.75)); hits(s.onResult(q(0)), q(0.5))
})
test('disagreementThenMissCountsAsTwoInARow', () => {
  const s = two(); s.onResult(q(0.5)); hits(s.onResult(null), q(0)); hits(s.onResult(null), null)
})
test('missAndFarPageAlternatingHides', () => {
  const s = two(); hits(s.onResult(null), q(0)); hits(s.onResult(q(0.3)), q(0)); hits(s.onResult(null), null)
})
test('pageNearShownAfterMissKeepsOutline', () => {
  const s = two(); hits(s.onResult(null), q(0)); hits(s.onResult(q(0.05)), q(0)); hits(s.onResult(null), q(0)); hits(s.onResult(null), q(0))
})
test('nothingShownThenFarPageThenAgreeingPageShowsIt', () => {
  const s = new ShownOutline(); hits(s.onResult(null), null); hits(s.onResult(q(0.3)), null); hits(s.onResult(q(0.31)), q(0.31))
})

const P = (x: number, y: number): Point => ({ x, y })
const a: Quad = [P(0, 0), P(10, 1), P(11, 12), P(-1, 10)]
const b: Quad = [P(4, 2), P(20, 3), P(19, 30), P(3, 28)]
const space = { frameWidth: 640, frameHeight: 480, rotationDegrees: 90, viewWidth: 1080, viewHeight: 2000 }

test('lerpIsExactAtEnds', () => {
  hits(lerpQuad(a, b, 0), a); hits(lerpQuad(a, b, 1), b); hits(lerpQuad(a, b, -3), a); hits(lerpQuad(a, b, 7), b)
})
test('lerpHalfwayIsTheMiddle', () => hits(lerpQuad(a, b, 0.5), [P(2, 1), P(15, 2), P(15, 21), P(1, 19)]))
test('lerpRejectsNaN', () => expect(() => lerpQuad(a, b, NaN)).toThrow())
test('alignKeepsMatchingNames', () => hits(alignCorners(a, b), b))
test('alignUndoesEachShift', () => {
  const near: Quad = [P(5, 2), P(19, 3), P(19, 29), P(3, 27)]
  for (let s = 1; s <= 3; s++) hits(alignCorners(near, [b[s % 4], b[(1 + s) % 4], b[(2 + s) % 4], b[(3 + s) % 4]]), b)
})
test('alignNeverReverses', () => {
  const mirrored: Quad = [b[0], b[3], b[2], b[1]], out = alignCorners(a, mirrored)
  expect([0, 1, 2, 3].some((s) => [0, 1, 2, 3].every((i) => out[i] === mirrored[(i + s) % 4]))).toBe(true)
})
test('alignTieKeepsOriginalOrder', () => {
  const sq: Quad = [P(-1, -1), P(1, -1), P(1, 1), P(-1, 1)], dia: Quad = [P(-2, 0), P(0, -2), P(2, 0), P(0, 2)]
  hits(alignCorners(sq, dia), dia)
})
test('renamedCornersDoNotTwistTheOutline', () => {
  const sq = (deg: number) => createQuad([0, 1, 2, 3].map((k) => { const t = ((deg - 135 + 90 * k) * Math.PI) / 180; return P(200 + 100 * Math.cos(t), 200 + 100 * Math.sin(t)) }))
  const before = sq(44), after = sq(46)
  const move = (x: Quad, y: Quad) => Math.max(...x.map((p, i) => Math.hypot(p.x - y[i].x, p.y - y[i].y)))
  expect(move(before, after)).toBeGreaterThan(100)
  expect(move(before, alignCorners(before, after))).toBeLessThan(10)
})
test('firstOutlineShowsAtOnce', () => expect(planOutline(null, null, b, space).kind).toBe('show'))
test('steadyResultMovesFromWhereItIsNow', () => expect(planOutline(a, space, b, space)).toEqual({ kind: 'move', from: a, to: b }))
test('movesFromTheInterruptedPositionWithAlignedCorners', () => {
  const now = lerpQuad(a, b, 0.4)
  expect(planOutline(now, space, [b[3], b[0], b[1], b[2]], space)).toEqual({ kind: 'move', from: now, to: b })
})
test('lostPageHides', () => { expect(planOutline(a, space, null, space).kind).toBe('hide'); expect(planOutline(null, null, null, space).kind).toBe('hide') })
test('differentCoordinatesShowAtOnce', () => {
  for (const o of [{ rotationDegrees: 0 }, { frameWidth: 600 }, { frameHeight: 400 }, { viewWidth: 1000 }, { viewHeight: 1900 }])
    expect(planOutline(a, space, b, { ...space, ...o }).kind).toBe('show')
})

// ---- jitter: a fixed page seen with +-1% noise at 7.5 results a second, drawn at 60 frames a second ----
function rng(seed: number) { return () => ((seed = (seed * 1664525 + 1013904223) >>> 0) / 2 ** 32) }
const W = 390, H = 700, FW = 480, FH = 640, FPS = 60, RATE = 7.5

function simulate(missEvery = 0) {
  const r = rng(7), page = q(0.1), an = new OutlineAnimator()
  let raw: Quad | null = null // "before": the raw result drawn as it arrives, hidden on a miss
  let prevRaw: Point[] | null = null, prevNew: Point[] | null = null
  let rawPath = 0, newPath = 0, rawMaxJump = 0, newMaxJump = 0, rawBlank = 0, newBlank = 0, frames = 0, nResult = 0
  const view = (x: Quad) => x.map((p) => ({ x: p.x * W, y: p.y * H })) // same scale for both sides
  const seconds = 20
  let nextResult = 0
  for (let f = 0; f < seconds * FPS; f++) {
    const now = (f * 1000) / FPS
    while (nextResult <= now) {
      nResult++
      const miss = missEvery > 0 && nResult % missEvery === 0
      const noisy = miss ? null : (page.map((p) => ({ x: p.x + (r() - 0.5) * 0.02, y: p.y + (r() - 0.5) * 0.02 })) as Quad)
      raw = noisy
      an.result(noisy, FW, FH, W, H, nextResult)
      nextResult += 1000 / RATE
    }
    const rawDrawn = raw ? view(raw) : null, newDrawn = an.at(now, W, H)
    if (!rawDrawn) rawBlank++
    if (!newDrawn) newBlank++
    const step = (cur: Point[] | null, prev: Point[] | null) => cur && prev ? Math.max(...cur.map((p, i) => Math.hypot(p.x - prev[i].x, p.y - prev[i].y))) : 0
    const sr = step(rawDrawn, prevRaw), sn = step(newDrawn, prevNew)
    if (f > 2 * FPS) { rawPath += sr; newPath += sn; rawMaxJump = Math.max(rawMaxJump, sr); newMaxJump = Math.max(newMaxJump, sn); frames++ }
    prevRaw = rawDrawn; prevNew = newDrawn
  }
  const sec = frames / FPS
  return { rawPerSec: rawPath / sec, newPerSec: newPath / sec, rawMaxJump, newMaxJump, rawBlank, newBlank }
}

test('jitter: steady page with +-1% noise', () => {
  const m = simulate()
  console.log('jitter (largest corner, px)', JSON.stringify(m))
  expect(m.newMaxJump).toBeLessThan(m.rawMaxJump / 2) // no instant jumps, the move is spread over 110 ms
  expect(m.newMaxJump).toBeLessThan(3) // px per 60 Hz frame (raw jumps about 14)
  expect(m.newPerSec).toBeLessThan(m.rawPerSec * 1.3) // not more total wobble than the raw result
  expect(OUTLINE_MOVE_MS).toBe(110)
})
test('jitter: a miss every 5th result no longer blanks the outline', () => {
  const m = simulate(5)
  console.log('misses (blank frames of 1200)', JSON.stringify(m))
  expect(m.rawBlank).toBeGreaterThan(100)
  expect(m.newBlank).toBeLessThan(20) // only the first results before an agreeing pair
})
