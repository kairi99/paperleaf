// SPDX-License-Identifier: GPL-3.0-or-later
// Make PDF sheet (figure 23): the PDF is built as soon as the sheet opens, so Share runs right on the tap.
import { t } from '../i18n'
import { baseOf } from '../image/render'
import { filterInWorker } from '../image/imageWorker'
import { buildPdf, paperForRegion, regionOf } from '../pdf/build'
import { safeFileName } from '../pdf/fileName'
import { type Page, session } from '../state'
import { btn, el } from '../ui/dom'
import { icon } from '../ui/icons'

const FULL = 3000, QUALITY = 0.85
const renderFull = async (p: Page) => filterInWorker(await baseOf(p, FULL), p.filter, FULL, QUALITY)

type Nav = Pick<Navigator, 'canShare' | 'share'>
export type ShareResult = 'shared' | 'cancelled' | 'unsupported' | 'failed'

/** Never throws and never touches the pages: a cancelled or failed share leaves everything as it was. */
export async function sharePdf(pdf: Blob, fileName: string, nav: Partial<Nav> = navigator): Promise<ShareResult> {
  const data = { files: [new File([pdf], fileName, { type: 'application/pdf' })] }
  if (!nav.share || !nav.canShare?.(data)) return 'unsupported'
  try { await nav.share(data); return 'shared' } catch (e) { return (e as Error).name === 'AbortError' ? 'cancelled' : 'failed' }
}

export function downloadPdf(pdf: Blob, fileName: string) {
  const a = el('a'); a.href = URL.createObjectURL(pdf); a.download = fileName
  document.body.append(a); a.click(); a.remove()
  setTimeout(() => URL.revokeObjectURL(a.href), 10_000)
}

export function showMakePdf(root: HTMLElement): () => void {
  const abort = new AbortController()
  const scrim = el('div', 'scrim bt'), sheet = el('div', 'sheet')
  sheet.setAttribute('role', 'dialog'); sheet.setAttribute('aria-modal', 'true'); sheet.setAttribute('aria-labelledby', 'mk-t')
  const h = el('h2'); h.id = 'mk-t'; h.textContent = t('makePdf')
  const lab = el('label'); lab.textContent = t('fileName'); lab.htmlFor = 'mk-name'
  const input = el('input'); input.id = 'mk-name'; input.autocomplete = 'off'; input.enterKeyHint = 'done'
  input.value = t('scanName', new Intl.DateTimeFormat(navigator.language, { dateStyle: 'medium' }).format(new Date()))
  const ext = el('span'); ext.textContent = '.pdf'; ext.setAttribute('aria-hidden', 'true')
  const nm = el('div', 'nm'); nm.append(input, ext)
  const status = el('div', 'col'), msg = el('p', 'msg'); msg.setAttribute('role', 'alert')
  const note = el('p', 'note', `${icon('lock', 16)}<span>${t('madeOnPhone')}</span>`)
  sheet.append(h, lab, nm, status, msg, note); scrim.append(sheet); root.append(scrim)

  const close = () => { abort.abort(); scrim.remove() }
  scrim.onclick = (e) => { if (e.target === scrim) close() }
  scrim.onkeydown = (e) => { if (e.key === 'Escape') close() }
  const name = () => safeFileName(input.value, 'pdf', t('scanName', ''))

  const progress = (i: number, n: number) => {
    const p = el('div', 'prog'), s = el('span'); s.textContent = t('makingPdf', Math.min(i + 1, n), n); s.setAttribute('role', 'status')
    p.append(s, btn('', t('cancel'), '', close)); status.replaceChildren(p)
  }
  const ready = (pdf: Blob) => {
    const canShare = !!navigator.share && !!navigator.canShare
    const dl = btn(`btn ${canShare ? 'sec' : 'pri'}`, t('download'), `${icon('download', 20)}&nbsp;${t('download')}`, () => downloadPdf(pdf, name()))
    const rows: HTMLElement[] = [dl]
    if (canShare) {
      const sh = btn('btn pri', t('share'), `${icon('share', 20)}&nbsp;${t('share')}`, async () => {
        msg.textContent = ''
        const r = await sharePdf(pdf, name())
        if (r === 'failed' || r === 'unsupported') msg.textContent = t('shareFailed')
      })
      rows.unshift(sh)
    }
    status.replaceChildren(...rows)
  }

  progress(0, session.pages.length)
  buildPdf([...session.pages], paperForRegion(regionOf(navigator.language)), progress, renderFull, abort.signal)
    .then(ready, (e) => { if (!abort.signal.aborted) { console.error(e); status.replaceChildren(); msg.textContent = t('pdfFailed') } })
  return close
}
