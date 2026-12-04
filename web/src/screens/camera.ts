// SPDX-License-Identifier: GPL-3.0-or-later
import { QuadStabilizer } from '../detect/stabilizer'
import type { Quad } from '../detect/quad'
import { type Detector, loadDetector } from '../detect/model'
import { canvasSurface, capturePage, grabFrom } from '../camera/capture'
import { OutlineAnimator } from '../camera/outline'
import { CameraStream } from '../camera/stream'
import { t } from '../i18n'
import { session } from '../state'
import { icon } from '../ui/icons'
import { installTip } from '../ui/tip'

type Opts = { done: () => void; close: () => void; detector?: Promise<Detector> }

function el<K extends keyof HTMLElementTagNameMap>(tag: K, cls = '', html = ''): HTMLElementTagNameMap[K] {
  const e = document.createElement(tag)
  if (cls) e.className = cls
  if (html) e.innerHTML = html
  return e
}

/** The help screen shown when the camera cannot be opened. Never a black screen. */
function help(root: HTMLElement, retry: () => void) {
  const h = el('div', 'help', `<div class="ibg">${icon('scan', 44)}</div><h1>${t('cameraUnavailable')}</h1><p>${t(navigator.mediaDevices && 'getUserMedia' in navigator.mediaDevices ? 'cameraHelp' : 'cameraUnsupported')}</p>`)
  const b = el('button', 'btn pri'); b.textContent = t('tryAgain'); b.onclick = retry
  h.append(b); root.replaceChildren(h); b.focus()
}

export function showCamera(root: HTMLElement, opts: Opts): () => void {
  let alive = true
  let steady: Quad | null = null
  let stream: CameraStream
  const stats = { n: 0, since: performance.now(), perSec: 0, ms: 0 }
  let total = 0
  let debug = false, taps = 0, tapTimer = 0

  const video = el('video'); video.playsInline = true; video.muted = true; video.autoplay = true; video.setAttribute('aria-hidden', 'true')
  const ov = el('canvas', 'ov'); ov.setAttribute('aria-hidden', 'true')
  const thumb = el('img'); thumb.alt = t('lastPage')
  const badge = el('em'), cth = el('div', 'cth'); cth.append(thumb, badge)
  const shut = el('button', 'shut', '<i></i>'); shut.setAttribute('aria-label', t('takePhoto'))
  const done = el('button', 'done'); done.textContent = t('done')
  const closeB = el('button', 'x', icon('close')); closeB.setAttribute('aria-label', t('close')); closeB.onclick = () => opts.close()
  const bar = el('div', 'bar'); bar.append(cth, shut, done)
  const build = el('button', 'build'); build.textContent = t('build', __BUILD__)
  const dbg = el('div', 'dbg'); dbg.hidden = true
  const cam = el('div', 'cam'); cam.append(video, ov, closeB, bar, build, dbg)
  const tip = installTip(); if (tip) cam.append(tip)
  // focus order: Done and the shutter come before the build label

  function refresh() {
    const n = session.pages.length
    cth.hidden = n === 0
    badge.textContent = String(n)
    cth.setAttribute('role', 'img'); cth.setAttribute('aria-label', t('pageCount', n))
    done.disabled = n === 0
  }

  function start() {
    root.replaceChildren(cam)
    void stream.start()
  }
  stream = new CameraStream(navigator.mediaDevices, video, document, () => { if (alive) help(root, start) })
  build.onclick = () => {
    clearTimeout(tapTimer); tapTimer = window.setTimeout(() => (taps = 0), 2000)
    if (++taps >= 5) { taps = 0; debug = !debug; dbg.hidden = !debug }
  }
  done.onclick = () => opts.done()
  shut.onclick = async () => {
    shut.disabled = true
    try {
      const page = await capturePage(grabFrom(video, stream.stream), steady, canvasSurface)
      session.pages.push(page)
      const old = thumb.src; thumb.src = URL.createObjectURL(page.original); if (old) URL.revokeObjectURL(old)
      refresh()
    } finally { shut.disabled = false }
  }

  const animator = new OutlineAnimator()
  /** Redrawn on every animation frame from the animator, so a move is smooth at any detection rate. */
  function draw(now: number) {
    const dpr = devicePixelRatio || 1, w = ov.clientWidth, h = ov.clientHeight
    if (ov.width !== Math.round(w * dpr) || ov.height !== Math.round(h * dpr)) { ov.width = Math.round(w * dpr); ov.height = Math.round(h * dpr) }
    const g = ov.getContext('2d')!
    g.setTransform(dpr, 0, 0, dpr, 0, 0); g.clearRect(0, 0, w, h)
    const m = video.videoWidth && w > 0 && h > 0 ? animator.at(now, w, h) : null
    if (!m) return
    g.beginPath(); m.forEach((p, i) => (i ? g.lineTo(p.x, p.y) : g.moveTo(p.x, p.y))); g.closePath()
    g.fillStyle = 'rgba(255,255,255,.12)'; g.fill()
    g.lineWidth = 2.5; g.lineJoin = 'round'; g.strokeStyle = steady ? '#4fd69c' : '#fff'; g.stroke()
    for (const c of m) { g.beginPath(); g.arc(c.x, c.y, 7, 0, 7); g.fillStyle = '#2f6fe0'; g.fill(); g.lineWidth = 2.5; g.strokeStyle = '#fff'; g.stroke() }
  }
  function frame(now: number) { if (!alive) return; draw(now); requestAnimationFrame(frame) }
  requestAnimationFrame(frame)

  async function loop() {
    let detector: Detector
    try { detector = await (opts.detector ?? loadDetector()) } catch (e) { console.error('detector failed', e); return }
    const stab = new QuadStabilizer()
    while (alive) {
      if (document.visibilityState !== 'visible' || video.readyState < 2 || !video.videoWidth || detector.busy) {
        await new Promise((r) => setTimeout(r, 50)); continue
      }
      const t0 = performance.now()
      try {
        const q = await detector.detect(video)
        steady = stab.update(q)
        stats.ms = performance.now() - t0; stats.n++
        animator.result(q, video.videoWidth, video.videoHeight, ov.clientWidth, ov.clientHeight, performance.now())
      } catch (e) { console.error(e); await new Promise((r) => setTimeout(r, 500)) }
      const now = performance.now()
      if (now - stats.since >= 1000) { stats.perSec = (stats.n * 1000) / (now - stats.since); stats.n = 0; stats.since = now }
      if (debug) dbg.textContent = `${stats.perSec.toFixed(1)} detections/s\nmodel ${stats.ms.toFixed(0)} ms`
      total++; (window as { __detections?: number }).__detections = total // read by the e2e test
      await new Promise((r) => requestAnimationFrame(r)) // yield to the page between runs
    }
  }

  refresh(); start(); void loop()
  return () => { alive = false; stream.dispose() }
}
