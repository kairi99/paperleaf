// SPDX-License-Identifier: GPL-3.0-or-later
// Preview rendering through the worker. The result is cached on the page and dropped by state.ts on any change.
import { paperForRegion, regionOf } from '../pdf/build'
import type { Page, Side } from '../state'
import { cardInWorker, cropInWorker, filterInWorker, rotateInWorker } from './imageWorker'

export const PREVIEW = 1600

async function sideBase(s: Side, max: number): Promise<Blob> {
  const b = await cropInWorker(s.original, s.quad, max)
  const turns = s.rotation / 90
  return turns ? rotateInWorker(b, turns as 1 | 2 | 3) : b
}

/** Crop by the page's quad, then turn by its rotation; an ID card has both sides placed on one paper page. No filter yet. */
export async function baseOf(p: Page, max = PREVIEW): Promise<Blob> {
  const front = await sideBase(p, max)
  if (!p.card) return front
  return cardInWorker(front, p.back && (await sideBase(p.back, max)), paperForRegion(regionOf(navigator.language)), max)
}

const key = (p: Page) => JSON.stringify([p.quad, p.rotation, p.filter, p.back?.quad, p.back?.rotation])

export async function renderPage(p: Page, base?: Blob): Promise<Blob> {
  if (p.rendered) return p.rendered
  const k = key(p)
  const r = await filterInWorker(base ?? (await baseOf(p)), p.filter, PREVIEW)
  if (key(p) === k) p.rendered = r // not if the page changed while we worked
  return r
}
