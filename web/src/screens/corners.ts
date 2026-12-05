// SPDX-License-Identifier: GPL-3.0-or-later
import type { Quad } from '../detect/quad'
import { moveCorner, nudge, resetCorners, startCorners, cornersValid } from '../edit/cornerRules'
import { type Key, t } from '../i18n'
import { type Page, setQuad } from '../state'
import { btn, el } from '../ui/dom'
import { icon } from '../ui/icons'

const STEP = 0.01, ZOOM = 3, MAG = 110

/** Corner handles in photo coordinates over the ORIGINAL photo, with a magnifier while dragging. */
export function showCorners(root: HTMLElement, page: Page, which: 'front' | 'back', done: () => void): () => void {
  const side = which === 'back' && page.back ? page.back : page
  let q: Quad = startCorners(side.quad), sel = 0
  const photo = URL.createObjectURL(side.original)
  const reset = btn('txt', t('reset'), '', () => { q = resetCorners(side.detected, side.quad); draw() })
  const ok = btn('txt', t('done'), '', () => { if (cornersValid(q)) setQuad(page, q, side); done() })
  const bar = el('header', 'bar2'); const h = el('h1'); h.textContent = t('adjustCorners'); bar.append(reset, h, ok)
  const stage = el('div', 'stage'), img = el('img'); img.src = photo; img.alt = ''; img.draggable = false
  const box = el('div', 'cbox'); box.append(img)
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); svg.setAttribute('class', 'outline'); svg.setAttribute('viewBox', '0 0 1 1'); svg.setAttribute('preserveAspectRatio', 'none'); svg.setAttribute('aria-hidden', 'true')
  const poly = document.createElementNS('http://www.w3.org/2000/svg', 'polygon'); svg.append(poly); box.append(svg)
  const mag = el('canvas', 'mag'); mag.width = mag.height = MAG * 2; mag.hidden = true; mag.setAttribute('aria-hidden', 'true'); box.append(mag)
  const handles = [0, 1, 2, 3].map((i) => {
    const b = el('button', 'hd'); b.setAttribute('aria-label', t(`cornerName${i}` as Key))
    b.onfocus = () => (sel = i)
    b.onkeydown = (e) => {
      const d = { ArrowLeft: [-STEP, 0], ArrowRight: [STEP, 0], ArrowUp: [0, -STEP], ArrowDown: [0, STEP] }[e.key]
      if (d) { e.preventDefault(); move(i, d[0], d[1]) }
    }
    b.onpointerdown = (e) => {
      e.preventDefault(); sel = i; b.setPointerCapture(e.pointerId); showMag(i)
      b.onpointermove = (ev) => {
        const r = img.getBoundingClientRect()
        q = moveCorner(q, i, { x: (ev.clientX - r.left) / r.width, y: (ev.clientY - r.top) / r.height }); draw(); showMag(i)
      }
      const end = () => { b.onpointermove = b.onpointerup = b.onpointercancel = null; mag.hidden = true }
      b.onpointerup = b.onpointercancel = end
    }
    box.append(b); return b
  })
  stage.append(box)
  const pad = el('div', 'pad'); pad.setAttribute('role', 'group'); pad.setAttribute('aria-label', t('moveCorner'))
  const lab = el('span'); lab.textContent = t('moveCorner'); pad.append(lab)
  for (const [d, dx, dy] of [['left', -STEP, 0], ['up', 0, -STEP], ['down', 0, STEP], ['right', STEP, 0]] as const)
    pad.append(btn('nud', `${t('moveCorner')}, ${t(d)}`, icon(d, 22), () => move(sel, dx, dy)))
  const screen = el('div', 'screen'); screen.append(bar, stage, pad); root.replaceChildren(screen)

  function move(i: number, dx: number, dy: number) { const n = nudge(q, i, dx, dy); if (cornersValid(n)) { q = n; draw() } }
  function draw() {
    poly.setAttribute('points', q.map((p) => `${p.x},${p.y}`).join(' '))
    handles.forEach((b, i) => { b.style.left = `${q[i].x * 100}%`; b.style.top = `${q[i].y * 100}%` })
  }
  function showMag(i: number) {
    if (!img.naturalWidth) return
    const g = mag.getContext('2d')!, p = q[i], W = img.naturalWidth, H = img.naturalHeight
    const r = img.getBoundingClientRect(), side = MAG / ZOOM * (W / r.width) // source pixels under the bubble
    g.clearRect(0, 0, mag.width, mag.height)
    g.drawImage(img, p.x * W - side / 2, p.y * H - side / 2, side, side, 0, 0, mag.width, mag.height)
    g.strokeStyle = '#0b5fd9'; g.lineWidth = 2; g.beginPath(); g.moveTo(MAG - 12, MAG); g.lineTo(MAG + 12, MAG); g.moveTo(MAG, MAG - 12); g.lineTo(MAG, MAG + 12); g.stroke()
    // bubble sits above the handle, or below it near the top edge
    mag.style.left = `${Math.min(Math.max(p.x * r.width, MAG / 2), r.width - MAG / 2)}px`
    mag.style.top = `${p.y * r.height + (p.y * r.height < MAG + 40 ? MAG / 2 + 50 : -MAG / 2 - 50)}px`
    mag.hidden = false
  }
  draw(); handles[0].focus({ preventScroll: true })
  return () => URL.revokeObjectURL(photo)
}
