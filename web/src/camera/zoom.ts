// SPDX-License-Identifier: GPL-3.0-or-later
// Ported to TypeScript for Paperleaf Web in 2026. From ZoomLogic.kt, CameraBinding.kt and CameraScreen.kt of this project.
import { lang } from '../i18n'

/** The most the camera screen zooms in, whatever the lens allows. */
export const MAX_ZOOM = 4
/** Sent to the camera at most this often while pinching. */
export const SEND_MS = 100

/** The pill is shown only when the camera can zoom in at all. */
export const canZoom = (maxRatio: number) => maxRatio > 1.01

/** A requested zoom ratio kept inside what the camera allows and MAX_ZOOM. */
export function clampZoom(ratio: number, minRatio: number, maxRatio: number): number {
  const hi = Math.max(Math.min(maxRatio, MAX_ZOOM), minRatio)
  return Math.min(Math.max(ratio, minRatio), hi)
}

/** The pill's tap: 1x goes to 2x (or the camera's maximum when lower), anything zoomed in goes back to 1x. */
export const toggleZoom = (current: number, maxRatio: number) => current >= 1.5 ? 1 : Math.max(Math.min(2, maxRatio), 1)

/** "1", "2" or "1.6" (one decimal, the phone's decimal separator). */
export function zoomNumber(ratio: number, locale: string = lang): string {
  const tenths = Math.round(ratio * 10)
  return tenths % 10 === 0 ? String(tenths / 10) : (tenths / 10).toLocaleString(locale, { minimumFractionDigits: 1, maximumFractionDigits: 1 })
}
export const formatZoom = (ratio: number, locale?: string) => zoomNumber(ratio, locale) + '×'

/** True when a and b differ enough to be worth sending to the camera. */
export const zoomChanged = (a: number, b: number) => Math.abs(a - b) > 0.005

/** Two-finger pinch: the zoom at the start of the gesture times how much the fingers moved apart or together. */
export const pinchZoom = (startZoom: number, startDist: number, dist: number, min: number, max: number) =>
  clampZoom(startZoom * (dist / startDist), min, max)

type Caps = { zoom?: { min: number; max: number }; torch?: boolean }
type Track = Pick<MediaStreamTrack, 'applyConstraints'> & { getCapabilities?(): object; getSettings(): { zoom?: number } }

/** Zoom and torch of one camera track. A new track starts at 1x with the torch off; the capabilities decide what is offered. */
export class TrackControls {
  readonly minZoom: number
  readonly maxZoom: number
  readonly hasTorch: boolean
  zoom = 1
  torchOn = false
  private sent = 0
  private timer: ReturnType<typeof setTimeout> | 0 = 0

  constructor(private track: Track, private onChange: () => void = () => {}, private now: () => number = () => performance.now()) {
    const c: Caps = track.getCapabilities?.() ?? {}
    this.minZoom = Math.max(1, c.zoom?.min ?? 1) // never the 0.5 ultra-wide: Android also starts at 1x
    this.maxZoom = c.zoom?.max ?? 1
    this.hasTorch = c.torch === true
    const at = track.getSettings().zoom
    if (canZoom(this.maxZoom) && at !== undefined && zoomChanged(at, 1)) void this.apply({ zoom: 1 }) // reset to 1x when the camera opens
  }

  private async apply(c: { zoom?: number; torch?: boolean }) {
    try { await this.track.applyConstraints({ advanced: [c] } as MediaTrackConstraints); return true } catch { return false }
  }

  /** Sets the zoom now, or at most SEND_MS after the last send; the latest value always wins. */
  setZoom(ratio: number) {
    if (!canZoom(this.maxZoom)) return
    const z = clampZoom(ratio, this.minZoom, this.maxZoom)
    if (!zoomChanged(z, this.zoom)) return
    this.zoom = z; this.onChange()
    if (this.timer) return
    const wait = Math.max(0, this.sent + SEND_MS - this.now())
    const send = () => { this.timer = 0; this.sent = this.now(); void this.apply({ zoom: this.zoom }) }
    if (wait === 0) send(); else this.timer = setTimeout(send, wait)
  }

  async setTorch(on: boolean) {
    if (!this.hasTorch) return
    if (await this.apply({ torch: on })) { this.torchOn = on; this.onChange() }
  }

  dispose() { clearTimeout(this.timer); this.timer = 0 }
}
