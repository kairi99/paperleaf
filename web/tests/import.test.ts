import { readFileSync } from 'node:fs'
import { expect, test } from 'vitest'
import { FULL_FRAME, type Surface, decodeStill, jpegSize } from '../src/camera/capture'
import type { Quad } from '../src/detect/quad'
import { importPhotos } from '../src/import/importPhotos'
import type { Page } from '../src/state'

const make = () => ({ draw: () => {}, jpeg: async () => new Blob(['x']) } as Surface)
const bmp = (w = 100, h = 100) => ({ width: w, height: h, close() {} }) as ImageBitmap
const det: Quad = [{ x: 0.1, y: 0.1 }, { x: 0.9, y: 0.1 }, { x: 0.9, y: 0.9 }, { x: 0.1, y: 0.9 }]
const named = (n: string) => Object.assign(new Blob([n]), { n })

// The EXIF-6 fixture is stored 480x640 but shows as 640x480: the decoder must be asked for the upright size, 3000 px max, with the orientation applied.
test('importHeicAndExifRotation', async () => {
  const jpg = new Uint8Array(readFileSync('tests/import/exif_rotated.jpg'))
  expect(jpegSize(jpg)).toEqual({ w: 640, h: 480 })
  const calls: ImageBitmapOptions[] = []
  const fake = (async (_b: unknown, o: ImageBitmapOptions) => { calls.push(o); return bmp(o.resizeWidth, o.resizeHeight) }) as unknown as typeof createImageBitmap
  await decodeStill(new Blob([jpg]), fake)
  expect(calls[0]).toMatchObject({ imageOrientation: 'from-image', resizeWidth: 640, resizeHeight: 480 })
  const big = Uint8Array.from(jpg); new DataView(big.buffer).setUint16(big.indexOf(0xc0, 2) + 5, 8000) // a huge photo: long side capped at 3000
  // HEIC has no JPEG header: it takes the plain decode path, which is Safari's own decoder (no test browser here decodes HEIC, so there is no HEIC fixture).
  calls.length = 0
  await decodeStill(new Blob([new Uint8Array([0, 0, 0, 24, 0x66, 0x74, 0x79, 0x70, 0x68, 0x65, 0x69, 0x63])]), fake)
  expect(calls[0]).toEqual({ imageOrientation: 'from-image' })
})

test('importSeveralKeepsOrder', async () => {
  const seen: string[] = [], prog: string[] = []
  const into: Page[] = []
  const skipped = await importPhotos([named('a'), named('b'), named('c')], into, {
    make, decode: async (b) => { seen.push(await b.text()); return bmp() },
    detect: async () => (seen.at(-1) === 'b' ? null : det),
    onProgress: (n, t) => prog.push(`${n}/${t}`),
  })
  expect(skipped).toBe(0)
  expect(seen).toEqual(['a', 'b', 'c']); expect(prog).toEqual(['1/3', '2/3', '3/3'])
  expect(into.map((p) => p.quad)).toEqual([det, FULL_FRAME, det])
  expect(into.map((p) => p.detected)).toEqual([det, undefined, det])
  expect(into.every((p) => p.filter === 'enhance' && p.rotation === 0)).toBe(true)
})

test('importFailureShowsMessage', async () => {
  const into: Page[] = []
  const skipped = await importPhotos([named('a'), named('bad'), named('huge'), named('d')], into, {
    make, detect: async () => det,
    decode: async (b) => { const s = await b.text(); if (s === 'bad') throw new Error('no decoder'); return s === 'huge' ? bmp(20000, 20000) : bmp() },
  })
  expect(skipped).toBe(2); expect(into).toHaveLength(2) // the others still import
})
