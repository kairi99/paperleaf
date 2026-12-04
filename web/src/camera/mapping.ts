// SPDX-License-Identifier: GPL-3.0-or-later
// Port of PreviewMapping.kt: maps a relative point of the camera frame to view pixels, for a video shown with object-fit: cover.
import { type Point, type Quad, createQuad } from '../detect/quad'

export type Rotation = 0 | 90 | 180 | 270

export function mapToView(p: Point, srcW: number, srcH: number, rotation: number, viewW: number, viewH: number): Point {
  if (![0, 90, 180, 270].includes(rotation)) throw new Error(`rotation must be 0, 90, 180 or 270: ${rotation}`)
  if (!(srcW > 0 && srcH > 0 && viewW > 0 && viewH > 0)) throw new Error(`sizes must be positive: source ${srcW}x${srcH}, view ${viewW}x${viewH}`)
  const { x, y } = p
  const [rx, ry] = rotation === 90 ? [1 - y, x] : rotation === 180 ? [1 - x, 1 - y] : rotation === 270 ? [y, 1 - x] : [x, y]
  const swap = rotation === 90 || rotation === 270
  const w = swap ? srcH : srcW, h = swap ? srcW : srcH
  const scale = Math.max(viewW / w, viewH / h)
  return { x: rx * w * scale + (viewW - w * scale) / 2, y: ry * h * scale + (viewH - h * scale) / 2 }
}

/** Maps all four corners, then sorts them again because rotation changes which corner is the top left. */
export const mapQuadToView = (q: Quad, srcW: number, srcH: number, rotation: number, viewW: number, viewH: number): Quad =>
  createQuad(q.map((p) => mapToView(p, srcW, srcH, rotation, viewW, viewH)))
