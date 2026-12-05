// SPDX-License-Identifier: GPL-3.0-or-later
import type { Detector } from '../detect/model'
import { photoPicker } from '../import/picker'
import { t } from '../i18n'
import { renderPage } from '../image/render'
import { deletePage, movePage, session } from '../state'
import { btn, confirmDiscard, el, hideToast, toast } from '../ui/dom'
import { icon } from '../ui/icons'

type Opts = { add: () => void; detector: () => Promise<Detector> | undefined; edit: (i: number) => void; leave: () => void; exportPages: () => void }

export function showPages(root: HTMLElement, o: Opts): () => void {
  let menu = -1, alive = true, addOpen = false
  const urls = new Map<Blob, string>()
  const url = (b: Blob) => { let u = urls.get(b); if (!u) urls.set(b, (u = URL.createObjectURL(b))); return u }

  const close = btn('icon', t('close'), icon('close'), async () => {
    if (!session.pages.length || (await confirmDiscard(root))) { session.pages.length = 0; o.leave() }
  })
  const title = el('h1')
  const bar = el('header', 'bar2'); bar.append(close, title, el('span'))
  const grid = el('div', 'grid')
  const make = btn('btn pri mk', t('export'), '', () => o.exportPages())
  const screen = el('div', 'screen'); screen.append(bar, grid, make); root.replaceChildren(screen)
  const picker = photoPicker(screen, o.detector, draw)

  function draw() {
    const n = session.pages.length
    title.textContent = t('pageCount', n); title.id = 'pages-title'
    make.disabled = n === 0
    grid.replaceChildren(...session.pages.map(tile), addTile())
  }
  function addTile() {
    const a = btn('tile add', t('addPage'), `${icon('plus', 28)}<span>${t('addPage')}</span>`, () => { addOpen = !addOpen; draw() })
    a.setAttribute('aria-haspopup', 'menu'); a.setAttribute('aria-expanded', String(addOpen))
    const w = el('div', 'addw'); w.append(a)
    if (addOpen) {
      const m = el('div', 'menu'); m.setAttribute('role', 'menu')
      for (const [label, run] of [[t('takePhoto'), o.add], [t('importPhotos'), picker.open]] as const) {
        const b = btn('', label, '', () => { addOpen = false; draw(); run() }); b.setAttribute('role', 'menuitem'); m.append(b)
      }
      w.append(m)
    }
    return w
  }
  function tile(p: (typeof session.pages)[number], i: number) {
    const w = el('div', 'tile'); w.dataset.i = String(i)
    const open = el('button', 'pg ld'); open.setAttribute('aria-label', t('pageN', i + 1)); open.onclick = () => o.edit(i)
    const img = el('img'); img.alt = ''; open.append(img)
    void renderPage(p).then((b) => { if (alive) { img.src = url(b); open.classList.remove('ld') } })
      .catch((e) => { console.error(e); open.classList.remove('ld'); open.classList.add('bad'); open.title = t('renderFailed') })
    const num = el('em'); num.textContent = String(i + 1); num.setAttribute('aria-hidden', 'true')
    const grip = el('span', 'grip', icon('grip', 20)); grip.title = t('dragPage'); grip.setAttribute('aria-hidden', 'true')
    grip.onpointerdown = (e) => drag(e, i, w, grip)
    const more = btn('more', t('pageMenu', i + 1), icon('more'), () => { menu = menu === i ? -1 : i; draw() })
    more.setAttribute('aria-haspopup', 'menu'); more.setAttribute('aria-expanded', String(menu === i))
    w.append(open, num, grip, more)
    if (menu === i) {
      const m = el('div', 'menu'); m.setAttribute('role', 'menu')
      const item = (label: string, run: () => void, off = false) => { const b = btn('', label, '', () => { menu = -1; run(); draw() }); b.setAttribute('role', 'menuitem'); b.disabled = off; m.append(b); return b }
      item(t('moveEarlier'), () => movePage(session, i, i - 1), i === 0)
      item(t('moveLater'), () => movePage(session, i, i + 1), i === session.pages.length - 1)
      item(t('delete'), () => {
        const undo = deletePage(session, i)
        toast(root, t('pageDeleted'), { label: t('undo'), run: () => { undo(); draw() } })
      }).classList.add('danger')
      w.append(m)
    }
    return w
  }

  // Drag by the grip (pointer events). The rest of the tile still scrolls the page.
  function drag(e: PointerEvent, from: number, w: HTMLElement, grip: HTMLElement) {
    e.preventDefault(); grip.setPointerCapture(e.pointerId); w.classList.add('drag')
    let to = from
    const at = (ev: PointerEvent) => {
      const t = (document.elementFromPoint(ev.clientX, ev.clientY) as HTMLElement | null)?.closest<HTMLElement>('.tile[data-i]')
      return t ? Number(t.dataset.i) : to
    }
    grip.onpointermove = (ev) => {
      to = at(ev)
      grid.querySelectorAll('.over').forEach((x) => x.classList.remove('over'))
      if (to !== from) grid.querySelector(`.tile[data-i="${to}"]`)?.classList.add('over')
    }
    const end = (commit: boolean) => { grip.onpointermove = grip.onpointerup = grip.onpointercancel = null; if (commit) movePage(session, from, to); draw() }
    grip.onpointerup = () => end(true)
    grip.onpointercancel = () => end(false)
  }

  draw()
  return () => { alive = false; hideToast(); urls.forEach((u) => URL.revokeObjectURL(u)) }
}
