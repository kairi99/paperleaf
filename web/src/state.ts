// SPDX-License-Identifier: GPL-3.0-or-later
// In memory only: nothing here is ever written to storage.
import type { Quad } from './detect/quad'
import type { FilterName } from './image/filters'

export interface Page {
  original: Blob
  quad: Quad
  rotation: 0 | 90 | 180 | 270
  filter: FilterName
  /** Where Reset goes in Corners: the quad found at capture time. */
  detected?: Quad
  /** Cached preview for the current quad, rotation and filter; dropped on any change. */
  rendered?: Blob
}
export interface Session { pages: Page[] }

export const session: Session = { pages: [] }

export function setFilter(p: Page, f: FilterName) { p.filter = f; delete p.rendered }
export function setQuad(p: Page, q: Quad) { p.quad = q; delete p.rendered }
export function rotatePage(p: Page) { p.rotation = ((p.rotation + 90) % 360) as Page['rotation']; delete p.rendered }

/** Removes page `i` at once and returns the function that puts it back where it was. */
export function deletePage(s: Session, i: number): () => void {
  const [p] = s.pages.splice(i, 1)
  return () => { s.pages.splice(Math.min(i, s.pages.length), 0, p) }
}
export function movePage(s: Session, from: number, to: number) {
  if (from === to || to < 0 || to >= s.pages.length) return
  s.pages.splice(to, 0, ...s.pages.splice(from, 1))
}
