// SPDX-License-Identifier: GPL-3.0-or-later
import { type MakeSurface, canvasSurface, capturePage, decodeStill } from '../camera/capture'
import type { Quad } from '../detect/quad'
import type { Page } from '../state'

export const IMPORT_MAX_PIXELS = 100_000_000 // same cap as Android

/**
 * Imports `files` in the order picked, one at a time, appending each Page to `into`. A photo that can't be opened
 * (no decoder, too large) is skipped and the rest go on; a failed detection just means the full frame. Returns how many were skipped.
 * Like Android's importPhotos: progress is (current 1-based, total) before each photo.
 */
export async function importPhotos(
  files: Blob[], into: Page[],
  o: { detect: (b: ImageBitmap) => Promise<Quad | null>; onProgress?: (n: number, total: number) => void; make?: MakeSurface; decode?: typeof decodeStill },
): Promise<number> {
  let skipped = 0
  for (let i = 0; i < files.length; i++) {
    o.onProgress?.(i + 1, files.length)
    try {
      const found: { q: Quad | null } = { q: null }
      const page = await capturePage(async () => {
        const bmp = await (o.decode ?? decodeStill)(files[i])
        if (bmp.width <= 0 || bmp.height <= 0 || bmp.width * bmp.height > IMPORT_MAX_PIXELS) { bmp.close?.(); throw new Error('bad size') }
        found.q = await o.detect(bmp).catch(() => null) // no outline found: full frame
        return { width: bmp.width, height: bmp.height, img: bmp, close: () => bmp.close?.() }
      }, null, o.make ?? canvasSurface)
      if (found.q) { page.quad = found.q; page.detected = found.q }
      into.push(page)
    } catch { skipped++ }
  }
  return skipped
}
