// SPDX-License-Identifier: GPL-3.0-or-later
// Preview rendering through the worker. The result is cached on the page and dropped by state.ts on any change.
import type { Page } from '../state'
import { cropInWorker, filterInWorker, rotateInWorker } from './imageWorker'

export const PREVIEW = 1600

/** Crop by the page's quad, then turn by its rotation. No filter yet. */
export async function baseOf(p: Page, max = PREVIEW): Promise<Blob> {
  const b = await cropInWorker(p.original, p.quad, max)
  const turns = p.rotation / 90
  return turns ? rotateInWorker(b, turns as 1 | 2 | 3) : b
}

const key = (p: Page) => JSON.stringify([p.quad, p.rotation, p.filter])

export async function renderPage(p: Page, base?: Blob): Promise<Blob> {
  if (p.rendered) return p.rendered
  const k = key(p)
  const r = await filterInWorker(base ?? (await baseOf(p)), p.filter, PREVIEW)
  if (key(p) === k) p.rendered = r // not if the page changed while we worked
  return r
}
