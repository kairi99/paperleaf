// SPDX-License-Identifier: GPL-3.0-or-later
// Port of the format and file-name rules in the Android app's export/ExportModel.kt (Word and Searchable do not exist on the web).
export type ExportFormat = 'pdf' | 'image'
export const FORMATS: ExportFormat[] = ['pdf', 'image'] // the order of Android's enum, which makesNames sorts by
export const EXT: Record<ExportFormat, string> = { pdf: 'pdf', image: 'jpg' }
export const MIME: Record<ExportFormat, string> = { pdf: 'application/pdf', image: 'image/jpeg' }

/** Turns a format on or off; the last one on stays on. */
export function toggleFormat(formats: ReadonlySet<ExportFormat>, f: ExportFormat): Set<ExportFormat> {
  const s = new Set(formats)
  if (!s.has(f)) s.add(f); else if (s.size > 1) s.delete(f)
  return s
}

/** Adds " (2)", " (3)" before the extension of each name that is repeated or already taken. */
export function freeNames(names: string[], exists: (n: string) => boolean): string[] {
  const used = new Set<string>()
  return names.map((name) => {
    const dot = name.lastIndexOf('.'), stem = name.slice(0, dot), ext = name.slice(dot)
    let n = 1, c = name
    while (used.has(c) || exists(c)) c = `${stem} (${++n})${ext}`
    used.add(c)
    return c
  })
}

/** "<base>.jpg" for one page, else "<base> 1.jpg"…, never a name that `exists`. */
export const numberedImageNames = (base: string, count: number, exists: (n: string) => boolean = () => false) =>
  freeNames(Array.from({ length: count }, (_, i) => (count === 1 ? `${base}.jpg` : `${base} ${i + 1}.jpg`)), exists)

/** The names the sheet says it will make, e.g. "Receipt.pdf · Receipt 1.jpg…". */
export const makesNames = (formats: ReadonlySet<ExportFormat>, base: string, pages: number) =>
  FORMATS.filter((f) => formats.has(f)).map((f) => (f === 'image' && pages > 1 ? `${base} 1.jpg…` : `${base}.${EXT[f]}`)).join(' · ')
