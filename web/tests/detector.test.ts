import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { gunzipSync } from 'node:zlib'
import { expect, test } from 'vitest'
import { loadDetector } from '../src/detect/model'

const corners: number[][][] = JSON.parse(readFileSync('tests/pages/corners.json', 'utf8'))

// Runs the real ONNX model with onnxruntime-web (wasm) in Node on 3 generated pages (tools/make_detect_fixtures.py).
test('detectorFindsGeneratedPages', async () => {
  const det = await loadDetector({
    model: new Uint8Array(readFileSync('public/models/fairscan-segmentation-model.onnx')),
    wasmPaths: resolve('public/vendor/ort') + '/',
  })
  for (let i = 0; i < 3; i++) {
    const data = new Uint8ClampedArray(gunzipSync(readFileSync(`tests/pages/page_${i}.rgba.gz`)))
    const q = await det.detect({ data, width: 640, height: 480 } as ImageData, 'capture')
    expect(q, `page ${i}`).not.toBeNull()
    const err = Math.max(...q!.map((p, k) => Math.hypot(p.x - corners[i][k][0], p.y - corners[i][k][1])))
    expect(err, `page ${i}`).toBeLessThanOrEqual(0.03)
  }
}, 120_000)

test('busyDetectorSharesTheRunningDetection', async () => {
  const det = await loadDetector({
    model: new Uint8Array(readFileSync('public/models/fairscan-segmentation-model.onnx')),
    wasmPaths: resolve('public/vendor/ort') + '/',
  })
  const frame = { data: new Uint8ClampedArray(64 * 64 * 4), width: 64, height: 64 } as ImageData
  const a = det.detect(frame)
  expect(det.busy).toBe(true)
  expect(det.detect(frame)).toBe(a)
  await a
  expect(det.busy).toBe(false)
}, 120_000)
