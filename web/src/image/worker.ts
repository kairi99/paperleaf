// SPDX-License-Identifier: GPL-3.0-or-later
// Runs crop / filter / rotate off the main thread. The pixel code (warp.ts, filters.ts, rotate.ts) stays pure.
import type { Quad } from '../detect/quad'
import { applyFilter, type FilterName } from './filters'
import { rotate90 } from './rotate'
import { crop } from './warp'
import { composeCard } from './card'
import type { Paper } from '../pdf/build'

export type Job =
  | { op: 'crop'; src: Blob | ImageBitmap; quad: Quad; maxLongSide?: number }
  | { op: 'filter'; page: Blob; filter: FilterName; maxLongSide?: number; quality?: number }
  | { op: 'card'; front: Blob; back?: Blob; paper: Paper; maxLongSide: number }
  | { op: 'rotate'; page: Blob; turns: 1 | 2 | 3 }
export type Reply = { id: number; blob: Blob } | { id: number; error: string }

self.onmessage = async (e: MessageEvent<{ id: number; job: Job }>) => {
  const { id, job } = e.data
  try {
    const blob = job.op === 'crop' ? await crop(job.src, job.quad, job.maxLongSide)
      : job.op === 'filter' ? await applyFilter(job.page, job.filter, job.maxLongSide, undefined, job.quality)
      : job.op === 'card' ? await composeCard(job.front, job.back, job.paper, job.maxLongSide)
      : await rotate90(job.page, job.turns)
    ;(self as unknown as Worker).postMessage({ id, blob } satisfies Reply)
  } catch (err) {
    ;(self as unknown as Worker).postMessage({ id, error: String(err) } satisfies Reply)
  }
}
