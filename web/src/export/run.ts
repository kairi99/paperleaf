// SPDX-License-Identifier: GPL-3.0-or-later
// Builds the exported files from the pages. The watermark is drawn on each finished page here and nowhere else:
// stored pages, their cached previews and the in-app views never see it.
import { baseOf } from '../image/render'
import { filterInWorker } from '../image/imageWorker'
import { buildPdf, paperForRegion, regionOf } from '../pdf/build'
import type { Page } from '../state'
import { el } from '../ui/dom'
import { EXT, FORMATS, MIME, type ExportFormat, numberedImageNames } from './model'
import { drawWatermark, FONT, type WatermarkSpec } from './watermark'

export const PDF_LONG = 3000, PDF_QUALITY = 0.85
export const IMAGE_LONG = 4000, IMAGE_QUALITY = 0.92 // as Android's IMAGE_MAX_LONG_SIDE / IMAGE_QUALITY

export type Render = (p: Page, maxLongSide: number, quality: number) => Promise<Blob>
export type Stamp = (page: Blob, spec: WatermarkSpec, quality: number) => Promise<Blob>

export const renderPage: Render = async (p, max, q) => filterInWorker(await baseOf(p, max), p.filter, max, q)

/** Draws the watermark on a copy of the finished page and encodes it again; the input blob is untouched. */
export const stampPage: Stamp = async (blob, spec, quality) => {
  await document.fonts.load(FONT(20)) // canvas text does not wait for the font
  const bmp = await createImageBitmap(blob)
  const cv = el('canvas'); cv.width = bmp.width; cv.height = bmp.height
  const ctx = cv.getContext('2d')!
  ctx.drawImage(bmp, 0, 0); bmp.close()
  drawWatermark(ctx, cv.width, cv.height, spec)
  return new Promise((ok, fail) => cv.toBlob((b) => (b ? ok(b) : fail(new Error('JPEG encode failed'))), 'image/jpeg', quality))
}

export interface Built { format: ExportFormat; blob: Blob }

export async function buildFiles(
  pages: Page[], formats: ReadonlySet<ExportFormat>, watermark: WatermarkSpec | null,
  onProgress: (file: number, files: number, done: number, total: number) => void, signal: AbortSignal,
  render: Render = renderPage, stamp: Stamp = stampPage, region = navigator.language,
): Promise<Built[]> {
  const list = FORMATS.filter((f) => formats.has(f)), out: Built[] = []
  const finished = async (p: Page, max: number, q: number) => {
    const b = await render(p, max, q)
    return watermark ? stamp(b, watermark, q) : b
  }
  for (const [fi, format] of list.entries()) {
    const progress = (d: number, n: number) => onProgress(fi, list.length, d, n)
    if (format === 'pdf') {
      out.push({ format, blob: await buildPdf(pages, paperForRegion(regionOf(region)), progress, (p) => finished(p, PDF_LONG, PDF_QUALITY), signal) })
    } else {
      progress(0, pages.length)
      for (let i = 0; i < pages.length; i++) {
        signal.throwIfAborted()
        out.push({ format, blob: await finished(pages[i], IMAGE_LONG, IMAGE_QUALITY) })
        progress(i + 1, pages.length)
      }
    }
  }
  return out
}

/** The files to hand over: "Name.pdf", then "Name.jpg" or "Name 1.jpg"…; `base` is the name without extension. */
export function namedFiles(built: Built[], base: string): File[] {
  const pdf = built.filter((b) => b.format === 'pdf'), imgs = built.filter((b) => b.format === 'image')
  const names = [...pdf.map(() => `${base}.${EXT.pdf}`), ...numberedImageNames(base, imgs.length)]
  return [...pdf, ...imgs].map((b, i) => new File([b.blob], names[i], { type: MIME[b.format] }))
}

type Nav = Pick<Navigator, 'canShare' | 'share'>
export type ShareResult = 'shared' | 'cancelled' | 'unsupported' | 'failed'

/** All files in one share sheet. Never throws and never touches the pages. 'unsupported': the caller downloads each file. */
export async function shareFiles(files: File[], nav: Partial<Nav> = navigator): Promise<ShareResult> {
  const data = { files }
  if (!nav.share || !nav.canShare?.(data)) return 'unsupported'
  try { await nav.share(data); return 'shared' } catch (e) { return (e as Error).name === 'AbortError' ? 'cancelled' : 'failed' }
}

export function downloadFile(file: Blob, fileName: string) {
  const a = el('a'); a.href = URL.createObjectURL(file); a.download = fileName
  document.body.append(a); a.click(); a.remove()
  setTimeout(() => URL.revokeObjectURL(a.href), 10_000)
}

export async function downloadAll(files: File[]) {
  for (const f of files) { downloadFile(f, f.name); await new Promise((r) => setTimeout(r, 250)) } // browsers drop downloads fired in the same tick
}
