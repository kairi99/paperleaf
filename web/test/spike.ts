import { loadLiteRt, loadAndCompile, Tensor, setWebGpuDevice } from '@litertjs/core'

const base = import.meta.env.BASE_URL
const WARM = 3
const N = 30
const $ = (id: string) => document.getElementById(id)!
const out = $('out')
const status = $('status')
const runBtn = $('run') as HTMLButtonElement
const copyBtn = $('copy') as HTMLButtonElement
$('ua').textContent = navigator.userAgent
$('ver').textContent = `Build ${__BUILD__} (page loaded ${new Date().toISOString()})`
const lines: string[] = []
const log = (s: string) => { lines.push(s); out.textContent = lines.join('\n') }
const msg = (e: unknown) => (e instanceof Error ? e.message : String(e))
// rAF alone never fires in a background tab, so race it with a timer.
const frame = () => new Promise((r) => { requestAnimationFrame(r); setTimeout(r, 50) })
const showErr = (e: unknown) => log(`ERROR: ${msg(e)}`)
window.addEventListener('error', (e) => showErr(e.error ?? e.message))
window.addEventListener('unhandledrejection', (e) => showErr(e.reason))

// Tiny modules holding one SIMD / one relaxed-SIMD instruction; validate() says whether this browser parses them.
const mod = (ops: number[]) => new Uint8Array([0, 97, 115, 109, 1, 0, 0, 0, 1, 4, 1, 96, 0, 0, 3, 2, 1, 0, 10, ops.length + 4, 1, ops.length + 2, 0, ...ops, 11])
const v128 = [0xfd, 12, ...new Array(16).fill(0)]
const simd = WebAssembly.validate(mod([...v128, 0x1a]))
const relaxed = WebAssembly.validate(mod([...v128, 0xfd, 0x81, 2, 0x1a]))
const yn = (b: boolean) => (b ? 'yes' : 'no')
$('features').textContent = `Browser features: WebAssembly SIMD ${yn(simd)}, relaxed SIMD ${yn(relaxed)}, WebGPU ${yn(!!(navigator as any).gpu)}`

let t0 = 0
const step = async (s: string) => { status.textContent = `${s} (${((performance.now() - t0) / 1000).toFixed(0)} s)`; await frame() }

// Same input handling as the Android DocumentDetector: bilinear resize to 256x256, (x - 127.5) / 127.5, NHWC float32.
async function input(): Promise<Float32Array> {
  const bmp = await createImageBitmap(await (await fetch(new URL('./page.jpg', import.meta.url))).blob())
  const c = new OffscreenCanvas(256, 256)
  const g = c.getContext('2d')!
  g.drawImage(bmp, 0, 0, 256, 256)
  const px = g.getImageData(0, 0, 256, 256).data
  const f = new Float32Array(256 * 256 * 3)
  for (let i = 0; i < 256 * 256; i++) for (let k = 0; k < 3; k++) f[i * 3 + k] = (px[i * 4 + k] - 127.5) / 127.5
  return f
}

const stats = (ms: number[]) => {
  const s = [...ms].sort((a, b) => a - b)
  return `median ${s[Math.floor(s.length / 2)].toFixed(1)} ms, p95 ${s[Math.floor(s.length * 0.95)].toFixed(1)} ms`
}

class Unavailable extends Error {}
async function gpuDevice() {
  const adapter = await (navigator as any).gpu?.requestAdapter()
  if (!adapter) throw new Unavailable('WebGPU not available')
  return adapter.requestDevice()
}

async function time(name: string, setup: () => Promise<() => Promise<void>>) {
  try {
    await step(`${name}: loading model…`)
    const run = await setup()
    for (let i = 0; i < WARM; i++) { await step(`${name}: warm-up ${i + 1}/${WARM}`); await run() }
    const ms: number[] = []
    for (let i = 0; i < N; i++) {
      await step(`${name}: run ${i + 1}/${N}`)
      const t = performance.now(); await run(); ms.push(performance.now() - t)
    }
    log(`${name}: ${stats(ms)}`)
  } catch (e) { log(`${name}: ${e instanceof Unavailable ? msg(e) : 'FAILED ' + msg(e)}`) }
}

// Loaded lazily and once; a failed load (even an Emscripten abort) stays inside this promise so other candidates still run.
let liteRt: Promise<void> | undefined
const loadRuntime = () => liteRt ??= (async () => {
  if (!simd) throw new Unavailable('not supported on this browser (needs SIMD)')
  await loadLiteRt(`${base}vendor/litert/litert_wasm_compat_internal.js`)
})()

async function litert(x: Float32Array, accelerator: 'wasm' | 'webgpu') {
  await time(`LiteRT ${accelerator}`, async () => {
    await loadRuntime()
    if (accelerator === 'webgpu') {
      setWebGpuDevice(await gpuDevice())
    }
    const model = await loadAndCompile(`${base}models/fairscan-segmentation-model.tflite`, { accelerator })
    return async () => {
      let t = new Tensor(x, [1, 256, 256, 3])
      if (accelerator === 'webgpu') t = await t.moveTo('webgpu')
      const res = await model.run(t)
      const o = await res[0].moveTo('wasm'); o.toTypedArray()
      for (const r of res as any) r.delete?.()
      o.delete(); t.delete?.()
    }
  })
}

async function onnx(x: Float32Array, ep: 'wasm' | 'webgpu') {
  await time(`ONNX Runtime Web ${ep}`, async () => {
    if (ep === 'webgpu') await gpuDevice()
    // wasm entry ships the plain build, webgpu entry the asyncify build; both load from wasmPaths. No threads: GitHub Pages cannot send COOP/COEP.
    const ort = ep === 'wasm' ? await import('onnxruntime-web/wasm') : await import('onnxruntime-web/webgpu')
    ort.env.wasm.numThreads = 1
    ort.env.wasm.wasmPaths = `${location.origin}${base}vendor/ort/`
    const s = await ort.InferenceSession.create(`${base}models/fairscan-segmentation-model.onnx`, { executionProviders: [ep] })
    const name = s.inputNames[0]
    return async () => { const r = await s.run({ [name]: new ort.Tensor('float32', x, [1, 256, 256, 3]) }); await r[s.outputNames[0]].getData() }
  })
}

runBtn.addEventListener('click', async () => {
  runBtn.disabled = true; copyBtn.disabled = true
  lines.length = 0; out.textContent = ''
  t0 = performance.now()
  try {
    await step('Running…')
    const x = await input()
    await litert(x, 'wasm')
    await litert(x, 'webgpu')
    await onnx(x, 'wasm')
    await onnx(x, 'webgpu')
    log('done')
  } catch (e) { showErr(e) }
  status.textContent = `Finished in ${((performance.now() - t0) / 1000).toFixed(0)} s`
  runBtn.disabled = false; copyBtn.disabled = false
})
copyBtn.addEventListener('click', () => navigator.clipboard.writeText(`${navigator.userAgent}\n${lines.join('\n')}`))
;(window as any).spikeReady = true
