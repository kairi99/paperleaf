// SPDX-License-Identifier: GPL-3.0-or-later
// Builds the PDF one page at a time: render, embed, drop. Paper sizes and region rule follow the Android app
// (imaging/render/CardLayout.kt, export/PdfWriter.kt); the metadata carries no author and no dates.
import { PDFDocument } from 'pdf-lib'

export type Paper = 'a4' | 'letter'
const MM: Record<Paper, [number, number]> = { a4: [210, 297], letter: [215.9, 279.4] }
const PT_PER_MM = 72 / 25.4
export const PDF_DPI = 200

/** Letter for the United States, Canada and Mexico (any case); A4 for everything else, including "". */
export const paperForRegion = (region: string): Paper => (['US', 'CA', 'MX'].includes(region.toUpperCase()) ? 'letter' : 'a4')

/** The region of a BCP-47 tag ("en-US" -> "US", "es-419" and "es" -> ""). */
export function regionOf(tag: string): string {
  try { return new Intl.Locale(tag).region ?? '' } catch { return '' }
}

/** Page size in points, turned to landscape for a wide image, and the image's box on it: fit inside, centred. */
export function layout(wPx: number, hPx: number, paper: Paper) {
  let [pw, ph] = MM[paper].map((m) => m * PT_PER_MM)
  if (wPx > hPx) [pw, ph] = [ph, pw]
  const s = Math.min(pw / wPx, ph / hPx)
  const w = wPx * s, h = hPx * s
  return { pw, ph, x: (pw - w) / 2, y: (ph - h) / 2, w, h }
}

/** `render` gives the full-resolution JPEG (long side <= 3000, quality 85) of one input; it is called once per page, in order. */
export async function buildPdf<T>(
  pages: T[], paper: Paper, onProgress: (done: number, total: number) => void,
  render: (page: T) => Promise<Blob>, signal?: AbortSignal,
): Promise<Blob> {
  const doc = await PDFDocument.create({ updateMetadata: false })
  doc.setProducer('Paperleaf Web'); doc.setCreator('Paperleaf Web')
  onProgress(0, pages.length)
  for (let i = 0; i < pages.length; i++) {
    signal?.throwIfAborted()
    const img = await doc.embedJpg(new Uint8Array(await (await render(pages[i])).arrayBuffer()))
    const l = layout(img.width, img.height, paper)
    doc.addPage([l.pw, l.ph]).drawImage(img, { x: l.x, y: l.y, width: l.w, height: l.h })
    onProgress(i + 1, pages.length)
  }
  signal?.throwIfAborted()
  return new Blob([(await doc.save({ useObjectStreams: false })) as BlobPart], { type: 'application/pdf' })
}
