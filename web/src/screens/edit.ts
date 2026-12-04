// SPDX-License-Identifier: GPL-3.0-or-later
import { t } from '../i18n'
import type { FilterName } from '../image/filters'
import { filterInWorker } from '../image/imageWorker'
import { baseOf, renderPage } from '../image/render'
import { type Page, rotatePage, setFilter } from '../state'
import { btn, el } from '../ui/dom'
import { icon } from '../ui/icons'

type Opts = { done: () => void; corners: () => void; index: number; count: number }
const FILTERS: { f: FilterName; label: () => string }[] = [
  { f: 'enhance', label: () => t('enhance') }, { f: 'bw', label: () => t('bw') }, { f: 'original', label: () => t('original') },
]

export function showEdit(root: HTMLElement, page: Page, o: Opts): () => void {
  let alive = true, base: Blob | undefined, token = 0
  const urls: string[] = []
  const url = (b: Blob) => { const u = URL.createObjectURL(b); urls.push(u); return u }

  const done = btn('txt', t('done'), '', o.done)
  const back = btn('icon', t('back'), icon('left'), o.done)
  const bar = el('header', 'bar2'); const h = el('h1'); h.textContent = t('pageOf', o.index + 1, o.count); bar.append(back, h, done)
  const view = el('div', 'view ld'); const img = el('img'); img.alt = t('editPage'); img.hidden = true
  const err = el('p', 'err'); err.hidden = true; err.textContent = t('renderFailed'); view.append(img, err)
  const show = (b: Blob) => { img.src = url(b); img.hidden = false; err.hidden = true; view.classList.remove('ld') }
  const tools = el('div', 'tools')
  tools.append(
    btn('act', t('corners'), `${icon('crop', 22)}<span>${t('corners')}</span>`, o.corners),
    btn('act', t('rotate'), `${icon('rotate', 22)}<span>${t('rotate')}</span>`, () => { rotatePage(page); void refresh() }),
  )
  const row = el('div', 'filters'); row.setAttribute('role', 'group')
  const thumbs = FILTERS.map(({ f, label }) => {
    const b = el('button', 'flt'); const i = el('img'); i.alt = ''; const s = el('span'); s.textContent = label(); b.append(i, s); b.classList.add('ld')
    b.onclick = async () => {
      setFilter(page, f); mark(); const my = ++token
      const r = await renderPage(page, base)
      if (alive && my === token) show(r)
    }
    row.append(b); return { f, b, i }
  })
  function mark() { thumbs.forEach(({ f, b }) => b.setAttribute('aria-pressed', String(f === page.filter))) }
  const screen = el('div', 'screen'); screen.append(bar, view, tools, row); root.replaceChildren(screen)

  async function refresh() {
    const my = ++token; mark(); view.classList.add('ld'); img.hidden = true; err.hidden = true
    try {
      base = await baseOf(page)
      if (!alive || my !== token) return
      const r = await renderPage(page, base); if (alive && my === token) show(r)
      for (const th of thumbs) { const b = await filterInWorker(base, th.f, 192); if (!alive) return; th.i.src = url(b); th.b.classList.remove('ld') }
    } catch (e) {
      console.error(e)
      if (alive && my === token) { view.classList.remove('ld'); err.hidden = false }
    }
  }
  void refresh()
  return () => { alive = false; urls.forEach((u) => URL.revokeObjectURL(u)) }
}
