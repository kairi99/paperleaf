// SPDX-License-Identifier: GPL-3.0-or-later
// Watermark sheet (Android WatermarkSheet): switch, text, position, strength and a preview from the first page.
// The preview is a canvas of its own; the page and its cached render never get the watermark.
import { drawWatermark, FONT, MAX_WATERMARK_TEXT, specOf, withOn, withText, type WatermarkDraft } from '../export/watermark'
import { t } from '../i18n'
import { renderPage } from '../image/render'
import { session } from '../state'
import { btn, el } from '../ui/dom'

function segmented<T extends string>(label: string, opts: [T, string][], value: T, set: (v: T) => void) {
  const g = el('div', 'seg'); g.setAttribute('role', 'radiogroup'); g.setAttribute('aria-label', label)
  for (const [v, text] of opts) {
    const b = btn('', text, '', () => set(v)); b.setAttribute('role', 'radio'); b.setAttribute('aria-checked', String(v === value)); g.append(b)
  }
  return g
}

export function showWatermark(root: HTMLElement, initial: WatermarkDraft, done: (d: WatermarkDraft) => void) {
  let d = initial, base: ImageBitmap | undefined
  const scrim = el('div', 'scrim bt'), sheet = el('div', 'sheet')
  sheet.setAttribute('role', 'dialog'); sheet.setAttribute('aria-modal', 'true'); sheet.setAttribute('aria-labelledby', 'wm-t')
  const h = el('h2'); h.id = 'wm-t'; h.textContent = t('watermark')
  const cv = el('canvas', 'wmprev'); cv.setAttribute('role', 'img'); cv.setAttribute('aria-label', t('wmPreview'))
  const sw = el('label', 'sw'), cb = el('input'), swText = el('span'), hint = el('small')
  cb.type = 'checkbox'; cb.setAttribute('role', 'switch'); swText.textContent = t('wmAdd'); sw.append(swText, cb, hint)
  const lt = el('label'); lt.htmlFor = 'wm-text'; lt.textContent = t('wmTextLabel')
  const input = el('input'); input.id = 'wm-text'; input.autocomplete = 'off'; input.enterKeyHint = 'done'
  const count = el('span'), field = el('div', 'nm'); field.append(input, count)
  const pos = el('div'), str = el('div')
  const finish = () => { base?.close(); scrim.remove(); done(d) }
  const ok = btn('btn pri', t('done'), '', finish)

  const paint = () => {
    const ctx = cv.getContext('2d')!
    if (base) { cv.width = base.width; cv.height = base.height; ctx.drawImage(base, 0, 0) }
    const spec = specOf(d)
    if (base && spec) drawWatermark(ctx, cv.width, cv.height, spec)
  }
  const draw = () => {
    cb.checked = d.on; cb.disabled = d.text.trim() === ''; hint.textContent = cb.disabled ? t('wmTypeFirst') : ''
    count.textContent = `${d.text.length}/${MAX_WATERMARK_TEXT}`
    pos.replaceChildren(segmented(t('wmPosition'), [['diagonal', t('wmDiagonal')], ['bottomRight', t('wmBottomRight')]], d.position, (v) => { d = { ...d, position: v }; draw() }))
    str.replaceChildren(segmented(t('wmStrength'), [['light', t('wmLight')], ['medium', t('wmMedium')]], d.strength, (v) => { d = { ...d, strength: v }; draw() }))
    paint()
  }
  input.value = d.text
  input.oninput = () => { d = withText(d, input.value); if (input.value !== d.text) input.value = d.text; draw() }
  cb.onchange = () => { d = withOn(d, cb.checked); draw() }
  scrim.onkeydown = (e) => { if (e.key === 'Escape') finish() }
  scrim.onclick = (e) => { if (e.target === scrim) finish() }
  const pl = el('label'), sl = el('label'); pl.textContent = t('wmPosition'); sl.textContent = t('wmStrength')
  sheet.append(h, cv, sw, lt, field, pl, pos, sl, str, ok); scrim.append(sheet); root.append(scrim)
  draw(); input.focus()

  const first = session.pages[0]
  if (first) void (async () => {
    try {
      await document.fonts.load(FONT(20))
      base = await createImageBitmap(await renderPage(first)); draw()
    } catch (e) { console.error(e) }
  })()
}
