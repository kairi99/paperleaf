// SPDX-License-Identifier: GPL-3.0-or-later
// Decode and encode live behind this small interface so the pixel code stays pure and runs in Node tests.
import type { Rgb } from './raster'

export interface Codec {
  decode(src: Blob | ImageBitmap): Promise<Rgb>
  encode(img: Rgb, quality?: number): Promise<Blob>
}

export const JPEG_QUALITY = 0.9

export const browserCodec: Codec = {
  async decode(src) {
    const bmp = src instanceof Blob ? await createImageBitmap(src, { imageOrientation: 'from-image' }) : src
    const { width, height } = bmp // close() zeroes the size
    const cv = new OffscreenCanvas(width, height)
    const ctx = cv.getContext('2d', { willReadFrequently: true })!
    ctx.drawImage(bmp, 0, 0)
    const px = ctx.getImageData(0, 0, width, height).data
    if (src instanceof Blob) bmp.close()
    const out = new Uint8Array(width * height * 3)
    for (let i = 0, j = 0; i < px.length; i += 4, j += 3) { out[j] = px[i]; out[j + 1] = px[i + 1]; out[j + 2] = px[i + 2] }
    return { w: width, h: height, d: out }
  },
  async encode(img, quality = JPEG_QUALITY) {
    const rgba = new Uint8ClampedArray(img.w * img.h * 4)
    for (let i = 0, j = 0; j < img.d.length; i += 4, j += 3) { rgba[i] = img.d[j]; rgba[i + 1] = img.d[j + 1]; rgba[i + 2] = img.d[j + 2]; rgba[i + 3] = 255 }
    const cv = new OffscreenCanvas(img.w, img.h)
    cv.getContext('2d')!.putImageData(new ImageData(rgba, img.w, img.h), 0, 0)
    return cv.convertToBlob({ type: 'image/jpeg', quality })
  },
}

export const defaultCodec = (): Codec => browserCodec
