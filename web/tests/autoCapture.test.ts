import { beforeEach, expect, test } from 'vitest'
import { AUTO_KEY, AutoCapture, type AutoCaptureState, quadIou, readAuto, writeAuto } from '../src/camera/autoCapture'
import type { Quad } from '../src/detect/quad'

// Same cases as the Kotlin AutoCaptureTest.
const rect = (l: number, t: number, r: number, b: number): Quad => [{ x: l, y: t }, { x: r, y: t }, { x: r, y: b }, { x: l, y: b }]
const page = rect(0.125, 0.125, 0.875, 0.875)
const S = (progress: number): AutoCaptureState => ({ kind: 'steadying', progress })
const SEARCH: AutoCaptureState = { kind: 'searching' }
const FIRE: AutoCaptureState = { kind: 'fire' }
let now = 0, ac: AutoCapture
beforeEach(() => { now = 0; ac = new AutoCapture(() => now) })
const at = (t: number, q: Quad | null) => { now = t; return ac.onResult(q) }
const holdUntilFire = (q = page, from = now) => {
  let t = from
  while (at(t, q).kind !== 'fire') { t += 100; if (t >= from + 5000) throw new Error('never fired') }
  return t
}
const near = (a: number, b: number) => expect(Math.abs(a - b)).toBeLessThan(1e-12)

test('firesAfterOneSteadySecond', () => {
  expect(at(0, page)).toEqual(S(0)); expect(at(500, page)).toEqual(S(0.5))
  expect(at(999, page).kind).toBe('steadying'); expect(at(1000, page)).toEqual(FIRE)
})
test('movementResetsTimer', () => {
  at(0, page); at(900, rect(0.155, 0.125, 0.905, 0.875))
  expect(at(1000, page)).toEqual(SEARCH); expect(at(1100, page)).toEqual(S(0))
})
test('smallMovementKeepsTimer', () => { at(0, page); expect(at(1000, rect(0.135, 0.125, 0.885, 0.875))).toEqual(FIRE) })
test('missResetsTimer', () => { at(0, page); expect(at(500, null)).toEqual(SEARCH); expect(at(1000, page)).toEqual(S(0)) })
test('noSecondFireBeforeCaptured', () => {
  holdUntilFire()
  expect(at(now + 100, page)).toEqual(SEARCH); expect(at(now + 5000, page)).toEqual(SEARCH)
  expect(at(now + 5000, null)).toEqual(SEARCH); expect(at(now + 5000, page)).toEqual(SEARCH)
})
test('samePageIsNotCapturedTwice', () => {
  holdUntilFire(); ac.onCaptured(page)
  for (let t = 2000; t <= 6000; t += 250) expect(at(t, page)).toEqual(SEARCH)
})
test('manualCaptureStopsFiring', () => {
  at(0, page); at(500, page); ac.onCaptured(page)
  expect(at(1000, page)).toEqual(SEARCH); expect(at(2500, page)).toEqual(SEARCH)
})
test('rearmsAfterPageLeaves', () => {
  holdUntilFire(); ac.onCaptured(page); at(2000, null); at(2600, null)
  expect(at(2700, page)).toEqual(S(0)); expect(at(3700, page)).toEqual(FIRE)
})
test('gapOf599DoesNotRearmButGapOf600Does', () => {
  holdUntilFire(); ac.onCaptured(page); at(2000, null)
  expect(at(2599, page)).toEqual(SEARCH); at(3000, null); expect(at(3600, page)).toEqual(S(0))
})
test('gapCountsAcrossSeveralMisses', () => {
  ac.onCaptured(page); at(0, null); at(300, null)
  expect(at(600, null)).toEqual(SEARCH); expect(at(700, page)).toEqual(S(0))
})
test('rearmsWhenPageClearlyChanges', () => {
  holdUntilFire(); ac.onCaptured(page)
  const other = rect(0.125, 0.125, 0.5, 0.5)
  expect(at(2000, other)).toEqual(S(0)); expect(at(3000, other)).toEqual(FIRE)
})
test('iouExactlyOnLimitDoesNotRearm', () => {
  const captured = rect(0.125, 0.125, 0.625, 0.625), other = rect(0.125, 0.125, 0.525, 0.625)
  near(quadIou(captured, other), 0.8)
  const exact = new AutoCapture(() => now, 1000, 0.02, 0.1, 0.02, quadIou(captured, other))
  exact.onCaptured(captured)
  now = 0; expect(exact.onResult(other)).toEqual(SEARCH); now = 1500; expect(exact.onResult(other)).toEqual(SEARCH)
})
test('iouJustBelowLimitRearms', () => {
  ac.onCaptured(rect(0.125, 0.125, 0.625, 0.625)); expect(at(0, rect(0.125, 0.125, 0.5, 0.625))).toEqual(S(0))
})
test('capturedWithoutOutlineNeedsTheGap', () => {
  ac.onCaptured(null)
  expect(at(0, page)).toEqual(SEARCH); expect(at(1500, rect(0.1, 0.1, 0.3, 0.3))).toEqual(SEARCH)
  at(2000, null); expect(at(2600, page)).toEqual(S(0))
})
test('cutOffPageIsNotAutoCaptured', () => {
  expect(at(0, rect(0, 0.125, 0.875, 0.875))).toEqual(SEARCH); expect(at(1000, rect(0.125, 0.125, 0.875, 1))).toEqual(SEARCH)
  expect(at(2000, rect(0.125, 0.125, 0.99, 0.875))).toEqual(SEARCH); expect(at(3000, rect(0.125, 0.015, 0.875, 0.875))).toEqual(SEARCH)
})
test('exactlyOnEdgeMarginQualifies', () => {
  expect(new AutoCapture(() => 0, 1000, 0.02, 0.1, 0.125).onResult(page)).toEqual(S(0))
})
test('tinyQuadIsNotAutoCaptured', () => expect(at(0, rect(0.25, 0.25, 0.5, 0.5))).toEqual(SEARCH))
test('exactlyOnMinAreaQualifies', () => {
  expect(new AutoCapture(() => 0, 1000, 0.02, 0.0625).onResult(rect(0.25, 0.25, 0.5, 0.5))).toEqual(S(0))
})
test('concaveQuadIsNotAutoCaptured', () => {
  expect(at(0, [{ x: 0.125, y: 0.125 }, { x: 0.875, y: 0.125 }, { x: 0.25, y: 0.25 }, { x: 0.125, y: 0.875 }])).toEqual(SEARCH)
})
test('crossedQuadIsNotAutoCaptured', () => {
  expect(at(0, [{ x: 0.125, y: 0.125 }, { x: 0.875, y: 0.875 }, { x: 0.875, y: 0.125 }, { x: 0.125, y: 0.875 }])).toEqual(SEARCH)
})
test('resetArmsAndClears', () => {
  holdUntilFire(); ac.onCaptured(page); ac.reset()
  expect(at(5000, page)).toEqual(S(0)); expect(at(6000, page)).toEqual(FIRE)
})
test('resetAfterFireWithoutCaptureArms', () => { holdUntilFire(); ac.reset(); expect(at(5000, page)).toEqual(S(0)) })
test('clockGoingBackwardsStartsOver', () => {
  at(5000, page); expect(at(1000, page)).toEqual(S(0)); expect(at(2000, page)).toEqual(FIRE)
})
test('iouPartialOverlap', () => near(quadIou(rect(0, 0, 0.5, 0.5), rect(0.25, 0, 0.75, 0.5)), 1 / 3))
test('iouContained', () => {
  near(quadIou(rect(0, 0, 0.5, 0.5), rect(0, 0, 0.25, 0.25)), 0.25); near(quadIou(rect(0.25, 0.25, 0.5, 0.5), rect(0, 0, 1, 1)), 0.0625)
})
test('iouDisjoint', () => expect(quadIou(rect(0, 0, 0.25, 0.25), rect(0.5, 0.5, 0.75, 0.75))).toBe(0))
test('iouIdentical', () => near(quadIou(page, page), 1))

// A page held steady and captured once is not captured again while it stays; a new page is
test('autoCaptureOncePerPage', () => {
  let fires = 0
  for (let t = 0; t <= 6000; t += 100) {
    now = t
    if (ac.onResult(page).kind === 'fire') { fires++; ac.onCaptured(page) }
  }
  expect(fires).toBe(1)
  // the page leaves for 600 ms, then a page comes back: one more
  for (let t = 6100; t <= 6700; t += 100) at(t, null)
  for (let t = 6800; t <= 12000; t += 100) { now = t; if (ac.onResult(page).kind === 'fire') { fires++; ac.onCaptured(page) } }
  expect(fires).toBe(2)
})

const memory = () => { const m = new Map<string, string>(); return { getItem: (k: string) => m.get(k) ?? null, setItem: (k: string, v: string) => void m.set(k, v), m } }
test('autoCaptureDefaultsToManual', () => expect(readAuto(memory())).toBe(false))
test('autoCaptureSettingRemembered', () => {
  const s = memory()
  writeAuto(true, s); expect(s.m.get(AUTO_KEY)).toBe('true'); expect(readAuto(s)).toBe(true)
  writeAuto(false, s); expect(s.m.get(AUTO_KEY)).toBe('false'); expect(readAuto(s)).toBe(false)
  s.m.set(AUTO_KEY, 'junk'); expect(readAuto(s)).toBe(false)
})
test('autoCaptureSettingSurvivesBlockedStorage', () => {
  const bad = { getItem: () => { throw new Error('blocked') }, setItem: () => { throw new Error('blocked') } }
  expect(readAuto(bad)).toBe(false); expect(() => writeAuto(true, bad)).not.toThrow()
})
