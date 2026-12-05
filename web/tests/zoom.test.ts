import { expect, test } from 'vitest'
import { MAX_ZOOM, TrackControls, canZoom, clampZoom, formatZoom, pinchZoom, toggleZoom, zoomNumber } from '../src/camera/zoom'

// Same cases as the Kotlin ZoomLogicTest.
test('clampsToCameraAndCap', () => {
  expect(clampZoom(0.5, 1, 8)).toBe(1)
  expect(clampZoom(6, 1, 8)).toBe(4)
  expect(clampZoom(6, 1, 3)).toBe(3)
  expect(clampZoom(2.5, 1, 8)).toBe(2.5)
  expect(clampZoom(2, 1, 1)).toBe(1)
  expect(MAX_ZOOM).toBe(4)
})
test('toggleSwitchesBetweenOneAndTwo', () => {
  expect(toggleZoom(1, 8)).toBe(2)
  expect(toggleZoom(1.2, 8)).toBe(2)
  expect(toggleZoom(2, 8)).toBe(1)
  expect(toggleZoom(3.7, 8)).toBe(1)
  expect(toggleZoom(1, 1.6)).toBe(1.6)
})
test('formats', () => {
  expect(formatZoom(1, 'en')).toBe('1×')
  expect(formatZoom(2.001, 'en')).toBe('2×')
  expect(formatZoom(1.6, 'en')).toBe('1.6×')
  expect(formatZoom(1.64, 'es')).toBe('1,6×')
  expect(zoomNumber(4, 'en')).toBe('4')
})
test('zoomOnlyWhenCameraCan', () => { expect(canZoom(1)).toBe(false); expect(canZoom(4)).toBe(true) })

function fakeTrack(caps: object | undefined, zoom?: number) {
  const calls: unknown[] = []
  return { calls, track: { getCapabilities: caps && (() => caps), getSettings: () => ({ zoom }), applyConstraints: async (c: unknown) => { calls.push(c) } } as never }
}

test('pinchMapsToZoom', () => {
  expect(pinchZoom(1, 100, 200, 1, 10)).toBe(2) // fingers twice as far apart
  expect(pinchZoom(2, 100, 150, 1, 10)).toBe(3)
  expect(pinchZoom(2, 100, 50, 1, 10)).toBe(1) // 1x floor
  expect(pinchZoom(1, 100, 900, 1, 10)).toBe(4) // 4x cap
  expect(pinchZoom(1, 100, 900, 1, 3)).toBe(3) // the lens's own maximum
})

test('torchHiddenWithoutCapability', async () => {
  const a = fakeTrack({ zoom: { min: 0.5, max: 10 } }), b = fakeTrack({ torch: true }), c = fakeTrack(undefined)
  expect(new TrackControls(a.track).hasTorch).toBe(false)
  expect(new TrackControls(b.track).hasTorch).toBe(true)
  const none = new TrackControls(c.track)
  expect(none.hasTorch).toBe(false)
  await none.setTorch(true); none.setZoom(2)
  expect(c.calls).toEqual([]) // nothing is sent to a camera that cannot do it
  expect(none.torchOn).toBe(false); expect(none.zoom).toBe(1)
})

test('zoomResetsOnOpen', () => {
  const t = fakeTrack({ zoom: { min: 0.5, max: 10 } }, 3)
  const c = new TrackControls(t.track)
  expect(c.zoom).toBe(1); expect(c.minZoom).toBe(1); expect(c.torchOn).toBe(false)
  expect(t.calls).toEqual([{ advanced: [{ zoom: 1 }] }])
  const fresh = fakeTrack({ zoom: { min: 1, max: 5 } }, 1)
  new TrackControls(fresh.track); expect(fresh.calls).toEqual([])
})

test('zoomIsThrottledAndLatestWins', async () => {
  const t = fakeTrack({ zoom: { min: 1, max: 5 } }, 1)
  let now = 1000
  const c = new TrackControls(t.track, () => {}, () => now)
  c.setZoom(1.5); c.setZoom(1.8); c.setZoom(2.2)
  expect(t.calls).toEqual([{ advanced: [{ zoom: 1.5 }] }]) // first goes at once, the rest wait
  now += 100; await new Promise((r) => setTimeout(r, 120))
  expect(t.calls.at(-1)).toEqual({ advanced: [{ zoom: 2.2 }] })
  expect(t.calls.length).toBe(2)
})
