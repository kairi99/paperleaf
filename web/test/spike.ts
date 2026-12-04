import { loadLiteRt, loadAndCompile, Tensor } from '@litertjs/core'
import * as ort from 'onnxruntime-web/webgpu'

const base = import.meta.env.BASE_URL
const N = 50
const out = document.getElementById('out')!
const copyBtn = document.getElementById('copy') as HTMLButtonElement
document.getElementById('ua')!.textContent = navigator.userAgent
const lines: string[] = []
const log = (s: string) => { lines.push(s); out.textContent = lines.join('\n') }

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
    const run = await setup()
    await run() // warm-up
    const ms: number[] = []
    for (let i = 0; i < N; i++) { const t = performance.now(); await run(); ms.push(performance.now() - t) }
    log(`${name}: ${stats(ms)}`)
  } catch (e) { log(`${name}: FAILED ${e instanceof Error ? e.message : e}`) }
}

async function litert(x: Float32Array, accelerator: 'wasm' | 'webgpu') {
  await time(`LiteRT.js ${accelerator}`, async () => {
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
    ort.env.wasm.numThreads = 1
    ort.env.wasm.wasmPaths = `${base}vendor/ort/`
    const s = await ort.InferenceSession.create(`${base}models/fairscan-segmentation-model.onnx`, { executionProviders: [ep] })
    const name = s.inputNames[0]
    return async () => { const r = await s.run({ [name]: new ort.Tensor('float32', x, [1, 256, 256, 3]) }); await r[s.outputNames[0]].getData() }
  })
}

document.getElementById('run')!.addEventListener('click', async () => {
  lines.length = 0
  const x = await input()
  await loadLiteRt(`${base}vendor/litert/`)
  const gpu = 'gpu' in navigator
  log(`WebGPU in this browser: ${gpu}`)
  await litert(x, 'wasm')
  if (gpu) await litert(x, 'webgpu')
  await onnx(x, 'wasm')
  if (gpu) await onnx(x, 'webgpu')
  log('done')
  copyBtn.disabled = false
})
copyBtn.addEventListener('click', () => navigator.clipboard.writeText(`${navigator.userAgent}\n${lines.join('\n')}`))
