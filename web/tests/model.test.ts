import { createHash } from 'node:crypto'
import { readFileSync, existsSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { expect, test } from 'vitest'

const tflite = '../app/src/main/assets/fairscan-segmentation-model.tflite'
const onnx = 'public/models/fairscan-segmentation-model.onnx'
const sha = (f: string) => createHash('sha256').update(readFileSync(f)).digest('hex')

// The expected value is the one in tools/models.sha256 (the model is the app's own file); vendor.sha256 pins the other vendored files.
test('modelChecksumMatches', () => {
  expect(sha(tflite)).toBe('96e14d7e610dd0c27b768b228fbc553b4ec119ebe68f3a3594029a25400691d2')
  const pinned = readFileSync('vendor.sha256', 'utf8')
  expect(pinned).toContain(`${sha(onnx)}  ${onnx}`)
})

// Needs the PC-only Python env of the private repo; skipped elsewhere (CI).
const py = process.env.PAPERLEAF_PY ?? '../.venv/tf2onnx/bin/python'
test.skipIf(!existsSync(py))('onnxMatchesTflite', () => {
  const pages = 'test-results/pages'
  execFileSync(py, ['-I', 'tools/make_pages.py', pages, '20'])
  const out = execFileSync(py, ['-I', 'tools/compare_onnx.py', pages, tflite, onnx]).toString()
  expect(Number(/min_iou=([\d.]+)/.exec(out)![1])).toBeGreaterThanOrEqual(0.99)
}, 120_000)
