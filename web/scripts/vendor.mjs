// Copies the ONNX Runtime Web wasm runtime (plain single-thread SIMD build + loader) from node_modules into public/vendor/ so it is served from our own origin.
// The model is public/models/fairscan-segmentation-model.onnx (committed, pinned in vendor.sha256).
import { cpSync, mkdirSync, rmSync } from 'node:fs'
rmSync('public/vendor', { recursive: true, force: true })
mkdirSync('public/vendor/ort', { recursive: true })
for (const f of ['ort-wasm-simd-threaded.mjs', 'ort-wasm-simd-threaded.wasm'])
  cpSync(`node_modules/onnxruntime-web/dist/${f}`, `public/vendor/ort/${f}`)
