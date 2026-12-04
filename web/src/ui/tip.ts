// SPDX-License-Identifier: GPL-3.0-or-later
import { t } from '../i18n'
import { icon } from './icons'

let dismissed = false // in memory only: it comes back on the next page load

/** The "Add to Home Screen" tip for a Safari tab; null once dismissed or when already installed. */
export function installTip(): HTMLElement | null {
  const standalone = (navigator as { standalone?: boolean }).standalone || matchMedia('(display-mode: standalone)').matches
  if (dismissed || standalone) return null
  const box = document.createElement('div'); box.className = 'tipc'; box.setAttribute('role', 'region'); box.setAttribute('aria-label', t('installTip'))
  const row = document.createElement('div'); row.className = 'tr'
  const msg = document.createElement('span'); msg.textContent = t('installTip')
  row.innerHTML = icon('share', 24); row.append(msg)
  const ok = document.createElement('button'); ok.className = 'btn pri'; ok.textContent = t('gotIt')
  ok.onclick = () => { dismissed = true; box.remove() }
  box.append(row, ok)
  return box
}
