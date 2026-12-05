// SPDX-License-Identifier: GPL-3.0-or-later
// Port of the Android app's ID-card page: imaging/render/CardLayout.kt (cardPageLayout, composeCard) and the paper sizes.
import type { Paper } from '../pdf/build'
import { type Codec, defaultCodec } from './codec'
import { type Rgb, resizeAreaRgb, rgb, round8 } from './raster'

export const PAPER_MM: Record<Paper, [number, number]> = { a4: [210, 297], letter: [215.9, 279.4] }
const DPI = 150, CARD_W = 85.6, CARD_H = 54, GAP = 20
type Box = { x: number; y: number; w: number; h: number }

/** Front above back, both centred with a 20 mm gap, the pair centred top to bottom; pixels at 150 dpi. */
export function cardPageLayout(paper: Paper): { w: number; h: number; front: Box; back: Box } {
  const px = (mm: number) => Math.round((mm / 25.4) * DPI)
  const [w, h] = PAPER_MM[paper].map(px), cw = px(CARD_W), ch = px(CARD_H), gap = px(GAP)
  const top = Math.trunc((h - (2 * ch + gap)) / 2), x = Math.trunc((w - cw) / 2)
  return { w, h, front: { x, y: top, w: cw, h: ch }, back: { x, y: top + ch + gap, w: cw, h: ch } }
}

/** OpenCV INTER_LINEAR (half-pixel centres, edges clamped). */
function resizeLinear(s: Rgb, dw: number, dh: number): Rgb {
  const o = rgb(dw, dh), kx = s.w / dw, ky = s.h / dh
  for (let y = 0; y < dh; y++) {
    const sy = Math.max(0, (y + 0.5) * ky - 0.5), y0 = Math.min(Math.floor(sy), s.h - 1), y1 = Math.min(y0 + 1, s.h - 1), fy = sy - y0
    for (let x = 0; x < dw; x++) {
      const sx = Math.max(0, (x + 0.5) * kx - 0.5), x0 = Math.min(Math.floor(sx), s.w - 1), x1 = Math.min(x0 + 1, s.w - 1), fx = sx - x0
      for (let k = 0; k < 3; k++) {
        const a = s.d[(y0 * s.w + x0) * 3 + k], b = s.d[(y0 * s.w + x1) * 3 + k], c = s.d[(y1 * s.w + x0) * 3 + k], d = s.d[(y1 * s.w + x1) * 3 + k]
        o.d[(y * dw + x) * 3 + k] = round8((a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy)
      }
    }
  }
  return o
}

/** Scaled to fit the box, keeping its proportions, and centred in it. */
function place(canvas: Rgb, side: Rgb, box: Box, f: number) {
  const bw = box.w * f, bh = box.h * f, s = Math.min(bw / side.w, bh / side.h)
  const w = Math.min(canvas.w, Math.max(1, Math.round(side.w * s))), h = Math.min(canvas.h, Math.max(1, Math.round(side.h * s)))
  const x = Math.min(Math.max(Math.round(box.x * f + (bw - w) / 2), 0), canvas.w - w), y = Math.min(Math.max(Math.round(box.y * f + (bh - h) / 2), 0), canvas.h - h)
  const r = s < 1 ? resizeAreaRgb(side, w, h) : resizeLinear(side, w, h)
  for (let j = 0; j < h; j++) canvas.d.set(r.d.subarray(j * w * 3, (j + 1) * w * 3), ((y + j) * canvas.w + x) * 3)
}

/** Both sides on a white paper page, scaled so the longest page side is at most maxLongSide (Kotlin composeCard). */
export function composeCardRgb(front: Rgb, back: Rgb | null, paper: Paper, maxLongSide: number): Rgb {
  const l = cardPageLayout(paper), f = Math.min(1, maxLongSide / Math.max(l.w, l.h))
  const canvas = rgb(Math.max(1, Math.round(l.w * f)), Math.max(1, Math.round(l.h * f)))
  canvas.d.fill(255)
  place(canvas, front, l.front, f)
  if (back) place(canvas, back, l.back, f)
  return canvas
}

export async function composeCard(front: Blob, back: Blob | undefined, paper: Paper, maxLongSide: number, codec: Codec = defaultCodec()): Promise<Blob> {
  const f = await codec.decode(front), b = back ? await codec.decode(back) : null
  return codec.encode(composeCardRgb(f, b, paper, maxLongSide))
}
