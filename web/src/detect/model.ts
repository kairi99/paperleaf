/*
 * Copyright 2025-2026 The FairScan authors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
// Ported to TypeScript for Paperleaf Web in 2026.
// From DocumentDetector.kt of this project (adapted from FairScan's ImageSegmentationService): bilinear resize,
// (x - 127.5) / 127.5, model run, output clamped to 0-1 and thresholded at 0.5, then detectDocumentQuad.
import type { Gray } from './imgproc'
import { type Mode, type Quad, detectDocumentQuad } from './quad'

const SIZE = 256 // the model's input and output side

export interface DetectorOptions {
  /** Model URL or bytes. Default: the app's own models/ folder. */
  model?: string | Uint8Array
  /** Where ORT's wasm loader and binary are served from (must end with a slash). Default: the app's own vendor/ort/ folder. */
  wasmPaths?: string
}

export interface Detector {
  /** True while a detection runs. detect() then returns that run's promise instead of starting another, so skip frames while busy. */
  readonly busy: boolean
  /** The page's corners relative to the frame (TL, TR, BR, BL, each 0-1), or null when there is none. */
  detect(frame: ImageData | HTMLVideoElement | ImageBitmap, mode?: Mode): Promise<Quad | null>
}

/** Plain bilinear resize (pixel centres aligned, no antialiasing) to the model's input, normalised to [-1, 1]. */
export function toModelInput(rgba: ArrayLike<number>, w: number, h: number): Float32Array {
  const out = new Float32Array(SIZE * SIZE * 3)
  for (let y = 0; y < SIZE; y++) {
    const fy = Math.min(Math.max(((y + 0.5) * h) / SIZE - 0.5, 0), h - 1), y0 = Math.floor(fy), y1 = Math.min(y0 + 1, h - 1), wy = fy - y0
    for (let x = 0; x < SIZE; x++) {
      const fx = Math.min(Math.max(((x + 0.5) * w) / SIZE - 0.5, 0), w - 1), x0 = Math.floor(fx), x1 = Math.min(x0 + 1, w - 1), wx = fx - x0
      for (let c = 0; c < 3; c++) {
        const top = rgba[(y0 * w + x0) * 4 + c] * (1 - wx) + rgba[(y0 * w + x1) * 4 + c] * wx
        const bot = rgba[(y1 * w + x0) * 4 + c] * (1 - wx) + rgba[(y1 * w + x1) * 4 + c] * wx
        out[(y * SIZE + x) * 3 + c] = (top * (1 - wy) + bot * wy - 127.5) / 127.5
      }
    }
  }
  return out
}

/** Model output (clamped to 0-1) as a 0/255 mask, threshold 0.5. */
export function toMask(probabilities: ArrayLike<number>): Gray {
  const d = new Uint8Array(SIZE * SIZE)
  for (let i = 0; i < d.length; i++) d[i] = Math.min(Math.max(probabilities[i], 0), 1) >= 0.5 ? 255 : 0
  return { w: SIZE, h: SIZE, d }
}

function frameToImageData(frame: ImageData | HTMLVideoElement | ImageBitmap): { data: ArrayLike<number>; w: number; h: number } {
  if ('data' in frame) return { data: frame.data, w: frame.width, h: frame.height }
  const c = new OffscreenCanvas(SIZE, SIZE) // the browser scales the video once, so we never copy a full-size frame
  const g = c.getContext('2d', { willReadFrequently: true })!
  g.drawImage(frame, 0, 0, SIZE, SIZE)
  return { data: g.getImageData(0, 0, SIZE, SIZE).data, w: SIZE, h: SIZE }
}

export async function loadDetector(options: DetectorOptions = {}): Promise<Detector> {
  const base = import.meta.env.BASE_URL
  const ort = await import('onnxruntime-web/wasm')
  ort.env.wasm.numThreads = 1 // GitHub Pages cannot send the COOP/COEP headers threads need
  ort.env.wasm.wasmPaths = options.wasmPaths ?? `${location.origin}${base}vendor/ort/`
  const model = options.model ?? `${base}models/fairscan-segmentation-model.onnx`
  const session = await ort.InferenceSession.create(model as string, { executionProviders: ['wasm'] })
  const inputName = session.inputNames[0], outputName = session.outputNames[0]
  let running: Promise<Quad | null> | null = null

  async function run(frame: ImageData | HTMLVideoElement | ImageBitmap, mode: Mode): Promise<Quad | null> {
    const { data, w, h } = frameToImageData(frame)
    const src = 'videoWidth' in frame ? { w: frame.videoWidth, h: frame.videoHeight } : { w: frame.width, h: frame.height }
    const input = new ort.Tensor('float32', toModelInput(data, w, h), [1, SIZE, SIZE, 3])
    const result = await session.run({ [inputName]: input })
    const out = await result[outputName].getData() as Float32Array
    if (out.length !== SIZE * SIZE) throw new Error(`unexpected model output size ${out.length}`)
    const q = detectDocumentQuad(toMask(out), src.w, src.h, mode)
    return q && (q.map((p) => ({ x: p.x / SIZE, y: p.y / SIZE })) as Quad)
  }

  return {
    get busy() { return running !== null },
    detect(frame, mode = 'live') {
      return running ??= run(frame, mode).finally(() => { running = null })
    },
  }
}

