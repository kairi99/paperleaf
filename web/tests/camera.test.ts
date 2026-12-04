import { expect, test } from 'vitest'
import { CameraStream, type DocLike, type VideoLike } from '../src/camera/stream'
import { FULL_FRAME, type Source, type Surface, capturePage, fitLongSide } from '../src/camera/capture'
import { mapQuadToView, mapToView } from '../src/camera/mapping'
import type { Quad } from '../src/detect/quad'

// Same cases as the Kotlin PreviewMappingTest.
test('rotatesPortraitFrame', () => expect(mapToView({ x: 0, y: 0 }, 640, 480, 90, 480, 640)).toEqual({ x: 480, y: 0 }))
test('fillCenterOffsetsCroppedFrame', () => expect(mapToView({ x: 0, y: 1 }, 640, 480, 90, 480, 800)).toEqual({ x: -60, y: 0 }))
test('handlesOtherRotations', () => {
  expect(mapToView({ x: 0, y: 0 }, 640, 480, 0, 640, 480)).toEqual({ x: 0, y: 0 })
  expect(mapToView({ x: 0, y: 0 }, 640, 480, 180, 640, 480)).toEqual({ x: 640, y: 480 })
  expect(mapToView({ x: 0, y: 0 }, 640, 480, 270, 480, 640)).toEqual({ x: 0, y: 640 })
})
test('rejectsInvalidInput', () => {
  const p = { x: 0.5, y: 0.5 }
  expect(() => mapToView(p, 640, 480, 45, 480, 640)).toThrow()
  expect(() => mapToView(p, 0, 480, 0, 480, 640)).toThrow()
  expect(() => mapToView(p, 640, 480, 0, 480, -1)).toThrow()
})
test('mapQuadSortsCornersAgain', () => {
  const q: Quad = [{ x: 0, y: 0 }, { x: 1, y: 0 }, { x: 1, y: 1 }, { x: 0, y: 1 }]
  expect(mapQuadToView(q, 640, 480, 90, 480, 640)[0]).toEqual({ x: 0, y: 0 }) // TL again after turning
})

function fakes() {
  const stopped: boolean[] = []
  let gets = 0, fail: unknown = null
  const media = { getUserMedia: async () => { gets++; if (fail) throw fail; const i = stopped.length; stopped.push(false); return { getTracks: () => [{ stop: () => { stopped[i] = true } }] } as unknown as MediaStream } }
  const video: VideoLike = { srcObject: null, play: async () => {} }
  let vis = 'visible'; let cb = () => {}
  const doc: DocLike = { get visibilityState() { return vis }, addEventListener: (_t, f) => { cb = f }, removeEventListener: () => {} }
  return { media, video, doc, setVis: (v: string) => { vis = v; cb() }, gets: () => gets, stopped, failWith: (e: unknown) => { fail = e } }
}
const tick = () => new Promise((r) => setTimeout(r, 0))

test('cameraDeniedShowsHelp', async () => {
  const f = fakes(); f.failWith(new DOMException('no', 'NotAllowedError'))
  const errs: unknown[] = []
  await new CameraStream(f.media, f.video, f.doc, (e) => errs.push(e)).start()
  expect((errs[0] as DOMException).name).toBe('NotAllowedError') // camera.ts turns any error into the help screen
  const none: unknown[] = []
  await new CameraStream(undefined, f.video, f.doc, (e) => none.push(e)).start() // no camera API at all
  expect(none).toHaveLength(1)
})

test('streamResumesAfterVisibilityChange', async () => {
  const f = fakes()
  const s = new CameraStream(f.media, f.video, f.doc, () => { throw new Error('unexpected') })
  await s.start()
  expect(f.video.srcObject).not.toBeNull()
  f.setVis('hidden'); await tick()
  expect(f.stopped).toEqual([true]); expect(f.video.srcObject).toBeNull()
  f.setVis('visible'); await tick()
  expect(f.gets()).toBe(2); expect(f.video.srcObject).not.toBeNull(); expect(f.stopped).toEqual([true, false])
})

const surfaces: { w: number; h: number }[] = []
const make = (w: number, h: number): Surface => { surfaces.push({ w, h }); return { draw: () => {}, jpeg: async () => new Blob(['x'], { type: 'image/jpeg' }) } }
const grab = (w: number, h: number) => async (): Promise<Source> => ({ width: w, height: h, img: {} })

test('captureWithoutQuadUsesFullFrame', async () => {
  const p = await capturePage(grab(640, 480), null, make)
  expect(p.quad).toEqual(FULL_FRAME); expect(p.filter).toBe('enhance'); expect(p.rotation).toBe(0)
  const q: Quad = [{ x: .1, y: .1 }, { x: .9, y: .1 }, { x: .9, y: .9 }, { x: .1, y: .9 }]
  expect((await capturePage(grab(640, 480), q, make)).quad).toEqual(q)
})

test('captureDownscalesTo3000 (surface)', async () => {
  surfaces.length = 0
  let closed = false
  await capturePage(async () => ({ width: 8000, height: 6000, img: {}, close: () => { closed = true } }), null, make) // 48 MP
  expect(surfaces).toEqual([{ w: 3000, h: 2250 }]); expect(closed).toBe(true)
  expect(fitLongSide(2000, 1500)).toEqual({ w: 2000, h: 1500 }) // never upscales
  expect(fitLongSide(3000, 4000)).toEqual({ w: 2250, h: 3000 })
})
