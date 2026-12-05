// SPDX-License-Identifier: GPL-3.0-or-later
// Port of the Android app's export/Watermark.kt and WatermarkDraw.kt: same layout maths, strengths and passes.
export type WatermarkPosition = 'diagonal' | 'bottomRight'
export type WatermarkStrength = 'light' | 'medium'
export const ALPHA: Record<WatermarkStrength, number> = { light: 0.25, medium: 0.45 }
export interface WatermarkSpec { text: string; position: WatermarkPosition; strength: WatermarkStrength }
export const MAX_WATERMARK_TEXT = 60

/** At most 60 characters, never cutting an emoji in half. */
export function limitWatermarkText(text: string): string {
  if (text.length <= MAX_WATERMARK_TEXT) return text
  const hi = text.charCodeAt(MAX_WATERMARK_TEXT - 1)
  return text.slice(0, hi >= 0xd800 && hi <= 0xdbff ? MAX_WATERMARK_TEXT - 1 : MAX_WATERMARK_TEXT)
}

/** The sheet's state. `on` can only be true while the text is not blank. */
export interface WatermarkDraft { text: string; position: WatermarkPosition; strength: WatermarkStrength; on: boolean }
export const newDraft = (): WatermarkDraft => ({ text: '', position: 'diagonal', strength: 'light', on: false })
export const withText = (d: WatermarkDraft, text: string): WatermarkDraft => {
  const s = limitWatermarkText(text)
  return { ...d, text: s, on: d.on && s.trim() !== '' }
}
export const withOn = (d: WatermarkDraft, on: boolean): WatermarkDraft => ({ ...d, on: on && d.text.trim() !== '' })
export const specOf = (d: WatermarkDraft): WatermarkSpec | null =>
  d.on && d.text.trim() !== '' ? { text: d.text.trim(), position: d.position, strength: d.strength } : null

export interface WatermarkLayout { fontSize: number; angleDeg: number; x: number; y: number }

/** `measure` gives the width of a text at a font size. Units are the page's own pixels. */
export function watermarkLayout(w: number, h: number, text: string, measure: (t: string, size: number) => number, position: WatermarkPosition): WatermarkLayout {
  const perUnit = Math.max(measure(text, 100) / 100, 1e-6)
  if (position === 'bottomRight') return { fontSize: Math.min(0.03 * h, (0.9 * w) / perUnit), angleDeg: 0, x: w * 0.96, y: h * 0.96 }
  const theta = Math.atan(h / w), c = Math.cos(theta), s = Math.sin(theta)
  const fontSize = Math.min(0.7 * Math.hypot(w, h) / perUnit, 0.12 * Math.min(w, h), w / (perUnit * c + s), h / (perUnit * s + c))
  return { fontSize, angleDeg: -(theta * 180) / Math.PI, x: w / 2, y: h / 2 }
}

const OUTLINE_WIDTH = 0.12 // of the font size
/** The outline first (white), then the fill (#4D4D4D), so the text shows on white, grey and coloured areas. */
export function watermarkPasses(strength: WatermarkStrength) {
  const a = Math.round(ALPHA[strength] * 255)
  return [{ stroke: true, rgba: [255, 255, 255, a], widthRatio: OUTLINE_WIDTH }, { stroke: false, rgba: [0x4d, 0x4d, 0x4d, a], widthRatio: 0 }]
}

type Ctx = CanvasRenderingContext2D | OffscreenCanvasRenderingContext2D
export const FONT = (size: number) => `600 ${size}px Inter`

/** Draws the watermark on a w x h canvas: Inter semibold, white outline then grey fill, at the strength's opacity. */
export function drawWatermark(ctx: Ctx, w: number, h: number, spec: WatermarkSpec) {
  const measure = (t: string, size: number) => { ctx.font = FONT(size); return ctx.measureText(t).width }
  const l = watermarkLayout(w, h, spec.text, measure, spec.position)
  ctx.save()
  ctx.font = FONT(l.fontSize); ctx.lineJoin = 'round'; ctx.textBaseline = 'alphabetic'
  const diagonal = spec.position === 'diagonal'
  if (diagonal) { ctx.translate(l.x, l.y); ctx.rotate((l.angleDeg * Math.PI) / 180); ctx.textAlign = 'center' } else ctx.textAlign = 'right'
  const [x, y] = diagonal ? [0, l.fontSize * 0.35] : [l.x, l.y] // 0.35: centres the capitals on the pivot
  for (const p of watermarkPasses(spec.strength)) {
    const [r, g, b, a] = p.rgba, col = `rgba(${r},${g},${b},${a / 255})`
    ctx.lineWidth = p.widthRatio * l.fontSize
    if (p.stroke) { ctx.strokeStyle = col; ctx.strokeText(spec.text, x, y) } else { ctx.fillStyle = col; ctx.fillText(spec.text, x, y) }
  }
  ctx.restore()
}
