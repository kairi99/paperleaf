/*
 * Copyright 2025-2026 The FairScan authors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */
// Ported to TypeScript for Paperleaf Web in 2026.
// From QuadStabilizer.kt of this project (adapted from FairScan's QuadStabilizer).
import type { Quad } from './quad'

/** Returns a quad only after `framesNeeded` results in a row where no corner moved `maxMove` or more (relative units). */
export class QuadStabilizer {
  private stableCount = 0
  private previous: Quad | null = null

  constructor(private readonly maxMove = 0.03, private readonly framesNeeded = 3) {}

  update(quad: Quad | null): Quad | null {
    const last = this.previous
    this.previous = quad
    if (!quad) { this.stableCount = 0; return null }
    const moved = last ? Math.max(...quad.map((p, i) => Math.hypot(p.x - last[i].x, p.y - last[i].y))) : Infinity
    this.stableCount = moved < this.maxMove ? this.stableCount + 1 : 1
    return this.stableCount >= this.framesNeeded ? quad : null
  }
}
