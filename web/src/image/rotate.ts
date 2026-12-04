// SPDX-License-Identifier: GPL-3.0-or-later
import { type Codec, defaultCodec } from './codec'
import { type Rgb, rgb } from './raster'

/** Turns the page clockwise by 90 degrees `turns` times (Kotlin rotate()). */
export function rotateRgb(s: Rgb, turns: 1 | 2 | 3): Rgb {
  const { w, h } = s
  const o = turns === 2 ? rgb(w, h) : rgb(h, w)
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const [nx, ny] = turns === 1 ? [h - 1 - y, x] : turns === 2 ? [w - 1 - x, h - 1 - y] : [y, w - 1 - x]
    const to = (ny * o.w + nx) * 3, from = (y * w + x) * 3
    o.d[to] = s.d[from]; o.d[to + 1] = s.d[from + 1]; o.d[to + 2] = s.d[from + 2]
  }
  return o
}

export async function rotate90(page: Blob, turns: 1 | 2 | 3, codec: Codec = defaultCodec()): Promise<Blob> {
  return codec.encode(rotateRgb(await codec.decode(page), turns))
}
