// SPDX-License-Identifier: GPL-3.0-or-later
import { t } from '../i18n'

export function el<K extends keyof HTMLElementTagNameMap>(tag: K, cls = '', html = ''): HTMLElementTagNameMap[K] {
  const e = document.createElement(tag)
  if (cls) e.className = cls
  if (html) e.innerHTML = html
  return e
}
export function btn(cls: string, label: string, html = '', onclick?: () => void): HTMLButtonElement {
  const b = el('button', cls, html); b.setAttribute('aria-label', label); if (!html) b.textContent = label
  if (onclick) b.onclick = onclick
  return b
}

let toastEl: HTMLElement | undefined, toastTimer = 0
/** One toast at a time, bottom of the screen; an optional action (Undo) for `ms`. */
export function toast(root: HTMLElement, text: string, action?: { label: string; run: () => void }, ms = 5000) {
  hideToast()
  const e = el('div', 'toast'); e.setAttribute('role', 'status')
  const s = el('span'); s.textContent = text; e.append(s)
  if (action) { const b = el('button'); b.textContent = action.label; b.onclick = () => { hideToast(); action.run() }; e.append(b) }
  root.append(e); toastEl = e
  toastTimer = window.setTimeout(hideToast, ms)
}
export function hideToast() { clearTimeout(toastTimer); toastEl?.remove(); toastEl = undefined }

/** Discard dialog (figure 24). Resolves true on Discard. */
export function confirmDiscard(root: HTMLElement): Promise<boolean> {
  return new Promise((done) => {
    const wrap = el('div', 'scrim'), d = el('div', 'dlg'); d.setAttribute('role', 'alertdialog'); d.setAttribute('aria-modal', 'true'); d.setAttribute('aria-labelledby', 'dlg-t')
    const h = el('h2'); h.id = 'dlg-t'; h.textContent = t('discardTitle')
    const p = el('p'); p.textContent = t('discardBody')
    const end = (v: boolean) => { wrap.remove(); done(v) }
    const keep = btn('btn sec', t('keep'), '', () => end(false)), drop = btn('btn pri danger', t('discard'), '', () => end(true))
    const row = el('div', 'two'); row.append(keep, drop)
    d.append(h, p, row); wrap.append(d); root.append(wrap); keep.focus()
    wrap.onkeydown = (e) => { if (e.key === 'Escape') end(false) }
  })
}
