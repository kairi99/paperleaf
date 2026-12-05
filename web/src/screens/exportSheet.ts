// SPDX-License-Identifier: GPL-3.0-or-later
// Export sheet (Android ExportSheet): format toggles, the "Makes:" line, the Watermark row, Share and Download.
// The files are built as soon as the sheet opens or the formats or watermark change, so Share runs right on the tap.
import { type ExportFormat, FORMATS, makesNames, toggleFormat } from '../export/model'
import { buildFiles, downloadAll, namedFiles, shareFiles } from '../export/run'
import { newDraft, specOf, type WatermarkDraft } from '../export/watermark'
import { t } from '../i18n'
import { baseName } from '../pdf/fileName'
import { session } from '../state'
import { btn, el } from '../ui/dom'
import { icon } from '../ui/icons'
import { showWatermark } from './watermarkSheet'

/** The text, position and strength are remembered for this visit only; whether the watermark is on never is. */
let remembered: WatermarkDraft = newDraft()

export function showExport(root: HTMLElement): () => void {
  let abort = new AbortController(), formats = new Set<ExportFormat>(['pdf']), draft: WatermarkDraft = { ...remembered, on: false }
  const scrim = el('div', 'scrim bt'), sheet = el('div', 'sheet')
  sheet.setAttribute('role', 'dialog'); sheet.setAttribute('aria-modal', 'true'); sheet.setAttribute('aria-labelledby', 'mk-t')
  const h = el('h2'); h.id = 'mk-t'; h.textContent = t('export')
  const lab = el('label'); lab.textContent = t('fileName'); lab.htmlFor = 'mk-name'
  const input = el('input'); input.id = 'mk-name'; input.autocomplete = 'off'; input.enterKeyHint = 'done'
  input.value = t('scanName', new Intl.DateTimeFormat(navigator.language, { dateStyle: 'medium' }).format(new Date()))
  const ext = el('span'); ext.setAttribute('aria-hidden', 'true')
  const nm = el('div', 'nm'); nm.append(input, ext)
  const makes = el('p', 'note')
  const tiles = el('div', 'fmts'); tiles.setAttribute('role', 'group'); tiles.setAttribute('aria-label', t('formats'))
  const wmRow = el('button', 'row'), status = el('div', 'col'), msg = el('p', 'msg'); msg.setAttribute('role', 'alert')
  const note = el('p', 'note', `${icon('lock', 16)}<span>${t('madeOnPhone')}</span>`)
  sheet.append(h, lab, nm, makes, tiles, wmRow, status, msg, note); scrim.append(sheet); root.append(scrim)

  const close = () => { abort.abort(); scrim.remove() }
  scrim.onclick = (e) => { if (e.target === scrim) close() }
  scrim.onkeydown = (e) => { if (e.key === 'Escape') close() }
  const base = () => baseName(input.value, t('scanName', ''))

  const drawForm = () => {
    ext.textContent = formats.size === 1 ? (formats.has('pdf') ? '.pdf' : '.jpg') : ''
    makes.textContent = formats.size > 1 ? t('makes', makesNames(formats, base(), session.pages.length)) : ''
    makes.hidden = formats.size === 1
    const spec = specOf(draft)
    wmRow.innerHTML = ''
    const a = el('span'), b = el('span'); a.textContent = t('watermark'); b.textContent = spec?.text ?? t('wmOff'); b.className = 'sub'
    wmRow.append(a, b)
    tiles.replaceChildren(...FORMATS.map((f) => {
      const on = formats.has(f), label = t(f === 'pdf' ? 'formatPdf' : 'formatImage')
      const b = el('button', 'fmt', `${icon(f === 'pdf' ? 'file' : 'photos', 24)}<span>${label}</span><i aria-hidden="true">${on ? icon('check', 14) : ''}</i>`)
      b.setAttribute('aria-pressed', String(on)); b.onclick = () => { formats = toggleFormat(formats, f); drawForm(); start() }
      return b
    }))
  }
  input.oninput = drawForm
  wmRow.onclick = () => showWatermark(root, draft, (d) => { draft = d; remembered = { ...d, on: false }; drawForm(); start() })

  const progress = (file: number, nFiles: number, i: number, n: number) => {
    const p = el('div', 'prog'), s = el('span')
    s.textContent = t('exporting', Math.min(i + 1, n), n) + (nFiles > 1 ? t('exportFileOf', file + 1, nFiles) : ''); s.setAttribute('role', 'status')
    p.append(s, btn('', t('cancel'), '', close)); status.replaceChildren(p)
  }
  const ready = () => {
    const canShare = !!navigator.share && !!navigator.canShare
    const dl = btn(`btn ${canShare ? 'sec' : 'pri'}`, t('download'), `${icon('download', 20)}&nbsp;${t('download')}`, () => { msg.textContent = ''; void downloadAll(named()) })
    const rows: HTMLElement[] = [dl]
    if (canShare) {
      rows.unshift(btn('btn pri', t('share'), `${icon('share', 20)}&nbsp;${t('share')}`, async () => {
        msg.textContent = ''
        const r = await shareFiles(named())
        if (r === 'unsupported') void downloadAll(named()) // the browser can't share this set: one download per file
        else if (r === 'failed') msg.textContent = t('shareFailed')
      }))
    }
    status.replaceChildren(...rows)
  }
  // The built blobs are kept; only the names follow the name field, so renaming never rebuilds.
  const named = () => namedFiles(built, base())
  let built: Awaited<ReturnType<typeof buildFiles>> = []
  const start = () => {
    abort.abort(); abort = new AbortController(); const mine = abort; msg.textContent = ''
    progress(0, formats.size, 0, session.pages.length)
    buildFiles([...session.pages], formats, specOf(draft), progress, mine.signal)
      .then((b) => { if (!mine.signal.aborted) { built = b; ready() } },
        (e) => { if (!mine.signal.aborted) { console.error(e); status.replaceChildren(); msg.textContent = t('exportFailed') } })
  }
  drawForm(); start()
  return close
}
