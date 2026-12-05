// SPDX-License-Identifier: GPL-3.0-or-later
import { QuadStabilizer } from '../detect/stabilizer'
import type { Quad } from '../detect/quad'
import { type Detector, loadDetector } from '../detect/model'
import { photoPicker } from '../import/picker'
import { canvasSurface, capturePage, grabFrom } from '../camera/capture'
import { CardFlow } from '../camera/cardFlow'
import { AutoCapture, readAuto, writeAuto } from '../camera/autoCapture'
import { OutlineAnimator } from '../camera/outline'
import { TrackControls, formatZoom, pinchZoom, toggleZoom, zoomNumber } from '../camera/zoom'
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
  const imp = el('button', 'imp'); imp.textContent = t('importShort'); imp.setAttribute('aria-label', t('importPhotos'))
  const lft = el('div', 'lft'); lft.append(cth, imp)
  const bar = el('div', 'bar'); bar.append(lft, shut, done)
  const build = el('button', 'build'); build.textContent = t('build', __BUILD__)
  const dbg = el('div', 'dbg'); dbg.hidden = true
  const mode = el('div', 'mode'); mode.setAttribute('role', 'group'); mode.setAttribute('aria-label', t('captureMode'))
  const autoB = el('button'), manualB = el('button')
  autoB.textContent = t('auto'); manualB.textContent = t('manual')
  mode.append(autoB, manualB)
  const kind = el('div', 'kind'); kind.setAttribute('role', 'group'); kind.setAttribute('aria-label', t('captureKind'))
  const docB = el('button'), cardB = el('button')
  docB.textContent = t('modeDocument'); cardB.textContent = t('modeIdCard'); kind.append(docB, cardB)
  const zoomB = el('button', 'zoom'), torchB = el('button', 'torch', icon('bolt'))
  zoomB.hidden = torchB.hidden = true
  const guide = el('div', 'guide'); guide.setAttribute('aria-hidden', 'true'); guide.hidden = true
  const prompt = el('div', 'prompt'); prompt.hidden = true
  const promptText = el('span'), stepB = el('span', 'step'), skipB = el('button'); skipB.textContent = t('skipBack'); prompt.append(promptText, stepB, skipB)
  const hint = el('div', 'hint'); hint.textContent = t('holdSteady'); hint.hidden = true; hint.setAttribute('aria-hidden', 'true')
  const live = el('div', 'sr'); live.setAttribute('role', 'status'); live.setAttribute('aria-live', 'polite')
  const cam = el('div', 'cam'); cam.append(video, ov, guide, closeB, torchB, zoomB, mode, kind, prompt, bar, hint, live, build, dbg)
  const picker = photoPicker(cam, () => opts.detector, () => { refresh(); const last = session.pages.at(-1); if (last) { const old = thumb.src; thumb.src = URL.createObjectURL(last.original); if (old) URL.revokeObjectURL(old) } })
  imp.onclick = picker.open
  let auto = readAuto(), capturing = false
  const autoCap = new AutoCapture(() => performance.now())
  function showMode() {
    autoB.setAttribute('aria-pressed', String(auto)); manualB.setAttribute('aria-pressed', String(!auto))
    if (!auto) setProgress(null)
  }
  function setProgress(p: number | null) {
    shut.classList.toggle('steady', p !== null); hint.hidden = p === null
    if (p !== null) shut.style.setProperty('--p', String(p))
  }
  function setAuto(on: boolean) { auto = on; writeAuto(on); if (on) autoCap.reset(); showMode() }
  autoB.onclick = () => setAuto(true); manualB.onclick = () => setAuto(false)
  showMode()
  const flow = new CardFlow()
  let saved = false, savedTimer = 0
  function showKind() {
    docB.setAttribute('aria-pressed', String(!flow.cardMode)); cardB.setAttribute('aria-pressed', String(flow.cardMode))
    guide.hidden = !flow.cardMode
    prompt.hidden = !flow.cardMode
    promptText.textContent = saved ? t('cardSaved') : t(flow.waiting ? 'cardBack' : 'cardFront')
    stepB.textContent = flow.waiting ? '2 / 2' : '1 / 2'; stepB.hidden = saved
    skipB.hidden = !flow.waiting || saved
  }
  function setKind(card: boolean) { flow.setCardMode(card); saved = false; showKind() }
  docB.onclick = () => setKind(false); cardB.onclick = () => setKind(true)
  skipB.onclick = () => { flow.skipBack(); saved = true; clearTimeout(savedTimer); savedTimer = window.setTimeout(() => { saved = false; showKind() }, 2500); showKind() }
  showKind()
  const tip = installTip(); if (tip) cam.append(tip)
  // focus order: Done and the shutter come before the build label

  function refresh() {
    const n = session.pages.length
    cth.hidden = n === 0
    badge.textContent = String(n)
    cth.setAttribute('role', 'img'); cth.setAttribute('aria-label', t('pageCount', n))
    done.disabled = n === 0
  }

  let ctl: TrackControls | null = null
  function showCtl() {
    const c = ctl, z = !!c && c.maxZoom > 1.01
    zoomB.hidden = !z; torchB.hidden = !c?.hasTorch
    if (c && z) {
      zoomB.textContent = formatZoom(c.zoom)
      zoomB.setAttribute('aria-label', `${t('zoom')}, ${t('zoomState', zoomNumber(c.zoom))}`); zoomB.title = t('zoomSwitch')
    }
    if (c) { torchB.setAttribute('aria-pressed', String(c.torchOn)); torchB.setAttribute('aria-label', t(c.torchOn ? 'flashOn' : 'flashOff')) }
  }
  zoomB.onclick = () => ctl?.setZoom(toggleZoom(ctl.zoom, ctl.maxZoom))
  torchB.onclick = () => void ctl?.setTorch(!ctl.torchOn)
  // pinch: two fingers on the preview; one finger does nothing
  const fingers = new Map<number, { x: number; y: number }>()
  let pinch: { d: number; z: number } | null = null
  const spread = () => { const [a, b] = [...fingers.values()]; return Math.hypot(a.x - b.x, a.y - b.y) }
  video.onpointerdown = (e) => {
    fingers.set(e.pointerId, { x: e.clientX, y: e.clientY }); video.setPointerCapture?.(e.pointerId)
    pinch = fingers.size === 2 && ctl && spread() > 0 ? { d: spread(), z: ctl.zoom } : null
  }
  video.onpointermove = (e) => {
    if (!fingers.has(e.pointerId)) return
    fingers.set(e.pointerId, { x: e.clientX, y: e.clientY })
    if (pinch && ctl && fingers.size === 2) ctl.setZoom(pinchZoom(pinch.z, pinch.d, spread(), ctl.minZoom, ctl.maxZoom))
  }
  video.onpointerup = video.onpointercancel = (e) => { fingers.delete(e.pointerId); pinch = null }
  const onStream = (s: MediaStream) => { ctl?.dispose(); ctl = new TrackControls(s.getVideoTracks()[0], showCtl); showCtl() }

  function start() {
    root.replaceChildren(cam)
    void stream.start()
  }
  stream = new CameraStream(navigator.mediaDevices, video, document, () => { if (alive) help(root, start) }, onStream)
  build.onclick = () => {
    clearTimeout(tapTimer); tapTimer = window.setTimeout(() => (taps = 0), 2000)
    if (++taps >= 5) { taps = 0; debug = !debug; dbg.hidden = !debug }
  }
  done.onclick = () => opts.done()
  /** One capture, manual or automatic; `quad` is the outline used. */
  async function take(quad: Quad | null, announce: boolean) {
    if (capturing) return
    capturing = true; shut.disabled = true; setProgress(null)
    try {
      const page = await capturePage(grabFrom(video, stream.stream), quad, canvasSurface)
      const added = flow.add(session.pages, page)
      saved = added === 'back'; clearTimeout(savedTimer); if (saved) savedTimer = window.setTimeout(() => { saved = false; showKind() }, 2500)
      showKind()
      const old = thumb.src; thumb.src = URL.createObjectURL(page.original); if (old) URL.revokeObjectURL(old)
      refresh()
      if (announce || added === 'back') live.textContent = added === 'back' ? t('cardSaved') : t('pageSaved', session.pages.length)
    } finally { capturing = false; shut.disabled = false; autoCap.onCaptured(quad) }
  }
  shut.onclick = () => take(steady, false)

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
        if (auto && !capturing) {
          const a = autoCap.onResult(q)
          if (a.kind === 'fire' && q) void take(q, true)
          else setProgress(a.kind === 'steadying' ? a.progress : null)
        }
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
  return () => { alive = false; ctl?.dispose(); clearTimeout(savedTimer); stream.dispose() }
}
