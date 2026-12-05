// SPDX-License-Identifier: GPL-3.0-or-later
// Promise wrapper around worker.ts: same three calls as crop / applyFilter / rotate90, run in a Web Worker.
import type { Quad } from '../detect/quad'
import type { Paper } from '../pdf/build'
import type { FilterName } from './filters'
import type { Job, Reply } from './worker'

let worker: Worker | undefined
let nextId = 0
const pending = new Map<number, { ok: (b: Blob) => void; fail: (e: Error) => void }>()

function run(job: Job): Promise<Blob> {
  if (!worker) {
    worker = new Worker(new URL('./worker.ts', import.meta.url), { type: 'module' })
    worker.onmessage = (e: MessageEvent<Reply>) => {
      const p = pending.get(e.data.id); pending.delete(e.data.id)
      if ('error' in e.data) p?.fail(new Error(e.data.error)); else p?.ok(e.data.blob)
    }
  }
  const id = nextId++
  return new Promise((ok, fail) => { pending.set(id, { ok, fail }); worker!.postMessage({ id, job }) })
}

/** maxLongSide: 1600 for previews, 3000 for the PDF. */
export const cropInWorker = (src: Blob | ImageBitmap, quad: Quad, maxLongSide = 3000) => run({ op: 'crop', src, quad, maxLongSide })
export const filterInWorker = (page: Blob, filter: FilterName, maxLongSide = 3000, quality?: number) => run({ op: 'filter', page, filter, maxLongSide, quality })
export const rotateInWorker = (page: Blob, turns: 1 | 2 | 3) => run({ op: 'rotate', page, turns })
export const cardInWorker = (front: Blob, back: Blob | undefined, paper: Paper, maxLongSide: number) => run({ op: 'card', front, back, paper, maxLongSide })
