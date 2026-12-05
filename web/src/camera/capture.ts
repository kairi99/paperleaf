// SPDX-License-Identifier: GPL-3.0-or-later
import type { Quad } from '../detect/quad'
import type { Page } from '../state'

export const MAX_LONG_SIDE = 3000
export const FULL_FRAME: Quad = [{ x: 0, y: 0 }, { x: 1, y: 0 }, { x: 1, y: 1 }, { x: 0, y: 1 }]

/** Something with pixel size that can be drawn (a video element or an ImageBitmap). close() frees it. */
export interface Source { width: number; height: number; img: unknown; close?(): void }
/** A canvas we can draw one source on and read as a JPEG. */
export interface Surface { draw(img: unknown): void; jpeg(): Promise<Blob> }
export type MakeSurface = (w: number, h: number) => Surface

export function fitLongSide(w: number, h: number, max = MAX_LONG_SIDE): { w: number; h: number } {
  const k = Math.min(1, max / Math.max(w, h))
  return { w: Math.round(w * k), h: Math.round(h * k) }
}

/** Grabs a frame, downscales it to a long side of 3000 at once, stores it as a JPEG with the last steady quad (or the full frame). */
export async function capturePage(grab: () => Promise<Source>, steady: Quad | null, make: MakeSurface): Promise<Page> {
  const src = await grab()
  try {
    const { w, h } = fitLongSide(src.width, src.height)
    const s = make(w, h)
    s.draw(src.img)
    return { original: await s.jpeg(), quad: steady ?? FULL_FRAME, rotation: 0, filter: 'enhance', ...(steady && { detected: steady }) }
  } finally { src.close?.() }
}

export const canvasSurface: MakeSurface = (w, h) => {
  const c = new OffscreenCanvas(w, h), g = c.getContext('2d')!
  return {
    // white first, so a transparent PNG saves as white (like Android's import)
    draw: (img) => { g.fillStyle = '#fff'; g.fillRect(0, 0, w, h); g.drawImage(img as CanvasImageSource, 0, 0, w, h) },
    jpeg: () => c.convertToBlob({ type: 'image/jpeg', quality: 0.9 }),
  }
}

/** Reads the upright size of a JPEG from its header (SOF marker, plus the EXIF orientation) without decoding it. */
export function jpegSize(b: Uint8Array): { w: number; h: number } | null {
  if (b[0] !== 0xff || b[1] !== 0xd8) return null
  const v = new DataView(b.buffer, b.byteOffset, b.byteLength)
  let orient = 1, i = 2
  while (i + 4 <= b.length) {
    if (b[i] !== 0xff) return null
    const m = b[i + 1], len = v.getUint16(i + 2)
    if (m === 0xff) { i++; continue }
    if (m === 0xe1 && i + 18 < b.length && v.getUint32(i + 4) === 0x45786966) { // "Exif"
      const t = i + 10, le = v.getUint16(t) === 0x4949, n = v.getUint16(t + 8, le)
      for (let k = 0; k < n && t + 10 + k * 12 + 12 <= b.length; k++) if (v.getUint16(t + 10 + k * 12, le) === 0x0112) orient = v.getUint16(t + 18 + k * 12, le)
    }
    if (m >= 0xc0 && m <= 0xcf && m !== 0xc4 && m !== 0xc8 && m !== 0xcc && i + 9 <= b.length) {
      const h = v.getUint16(i + 5), w = v.getUint16(i + 7)
      return orient >= 5 && orient <= 8 ? { w: h, h: w } : { w, h }
    }
    i += 2 + len
  }
  return null
}

/** Decodes a still straight to <= 3000 px (the browser resizes while decoding), so a full-size bitmap is never held. Falls back to a plain decode. */
export async function decodeStill(blob: Blob, decode: typeof createImageBitmap = createImageBitmap): Promise<ImageBitmap> {
  try {
    const size = jpegSize(new Uint8Array(await blob.slice(0, 1 << 18).arrayBuffer()))
    if (size) {
      const { w, h } = fitLongSide(size.w, size.h)
      return await decode(blob, { imageOrientation: 'from-image', resizeWidth: w, resizeHeight: h, resizeQuality: 'high' })
    }
  } catch { /* resize options unsupported: decode the plain way */ }
  return decode(blob, { imageOrientation: 'from-image' })
}

/** ImageCapture.takePhoto() when the browser has it (full sensor stills), else the current video frame. */
export function grabFrom(video: HTMLVideoElement, stream: MediaStream | null): () => Promise<Source> {
  return async () => {
    const IC = (globalThis as { ImageCapture?: new (t: MediaStreamTrack) => { takePhoto(): Promise<Blob> } }).ImageCapture
    const track = stream?.getVideoTracks()[0]
    if (IC && track) {
      try {
        const bmp = await decodeStill(await new IC(track).takePhoto())
        return { width: bmp.width, height: bmp.height, img: bmp, close: () => bmp.close() }
      } catch { /* fall through to the video frame */ }
    }
    return { width: video.videoWidth, height: video.videoHeight, img: video }
  }
}
