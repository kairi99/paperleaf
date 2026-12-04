// Copies the runtime files (wasm + loaders) from node_modules into public/vendor/ so they are served from our own origin.
// LiteRT: the compat build (the default build needs relaxed SIMD, which Safari lacks).
// ORT: plain build for the wasm entry, asyncify build for the webgpu entry (1.31.1 file names).
// Also copies the Android app's TFLite model into public/models/ (one copy in the repo), after checking tools/models.sha256.
import { cpSync, mkdirSync, readFileSync } from 'node:fs'
import { createHash } from 'node:crypto'
const n = 'node_modules/'
mkdirSync('public/vendor/litert', { recursive: true })
mkdirSync('public/vendor/ort', { recursive: true })
for (const f of ['litert_wasm_compat_internal.js', 'litert_wasm_compat_internal.wasm'])
  cpSync(`${n}@litertjs/core/wasm/${f}`, `public/vendor/litert/${f}`)
for (const f of ['ort-wasm-simd-threaded.mjs', 'ort-wasm-simd-threaded.wasm', 'ort-wasm-simd-threaded.asyncify.mjs', 'ort-wasm-simd-threaded.asyncify.wasm'])
  cpSync(`${n}onnxruntime-web/dist/${f}`, `public/vendor/ort/${f}`)

const model = '../app/src/main/assets/fairscan-segmentation-model.tflite'
const want = readFileSync('../tools/models.sha256', 'utf8').split('\n').find((l) => l.endsWith(' ' + model.slice(3)))?.split(' ')[0]
const got = createHash('sha256').update(readFileSync(model)).digest('hex')
if (!want || got !== want) throw new Error(`model SHA-256 mismatch: got ${got}, tools/models.sha256 says ${want}`)
mkdirSync('public/models', { recursive: true })
cpSync(model, 'public/models/fairscan-segmentation-model.tflite')
