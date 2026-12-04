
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
  } catch (e) { log(`${name}: FAILED ${msg(e)}`) }
}

async function onnx(x: Float32Array) {
  await time('ONNX Runtime Web wasm', async () => {
    // Single-thread SIMD build loaded from wasmPaths. No threads: GitHub Pages cannot send COOP/COEP.
    const ort = await import('onnxruntime-web/wasm')
    ort.env.wasm.numThreads = 1
    ort.env.wasm.wasmPaths = `${location.origin}${base}vendor/ort/`
    const s = await ort.InferenceSession.create(`${base}models/fairscan-segmentation-model.onnx`, { executionProviders: ['wasm'] })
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
    await onnx(x)
    log('done')
  } catch (e) { showErr(e) }
  status.textContent = `Finished in ${((performance.now() - t0) / 1000).toFixed(0)} s`
  runBtn.disabled = false; copyBtn.disabled = false
})
copyBtn.addEventListener('click', () => navigator.clipboard.writeText(`${navigator.userAgent}\n${lines.join('\n')}`))
;(window as any).spikeReady = true
