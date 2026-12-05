// SPDX-License-Identifier: GPL-3.0-or-later
import type { Detector } from '../detect/model'
import { t } from '../i18n'
import { session } from '../state'
import { hideToast, toast } from '../ui/dom'
import { importPhotos } from './importPhotos'

/** A hidden multi-file picker (the iOS photo picker). Imported pages go to the session; `changed` runs after each one and at the end. */
export function photoPicker(root: HTMLElement, detector: () => Promise<Detector> | undefined, changed: () => void) {
  const input = document.createElement('input')
  input.type = 'file'; input.accept = 'image/*'; input.multiple = true; input.hidden = true
  let busy = false
  input.onchange = async () => {
    const files = [...(input.files ?? [])]; input.value = ''
    if (!files.length || busy) return
    busy = true
    let det: Detector | undefined
    try { det = await detector() } catch { /* detector unavailable: full frame */ }
    const wait = () => new Promise((r) => setTimeout(r, 20))
    const skipped = await importPhotos(files, session.pages, {
      onProgress: (n, total) => toast(root, t('importing', n, total), undefined, 600_000),
      // the live detector may be mid-run on a video frame: its result is not ours, so wait for it to finish
      detect: async (b) => { while (det?.busy) await wait(); return det ? det.detect(b, 'capture') : null },
    })
    hideToast(); changed(); busy = false
    if (skipped) toast(root, t('importSkipped', skipped))
  }
  root.append(input)
  return { open: () => input.click() }
}
