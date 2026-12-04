import { expect, test } from 'vitest'
import { QuadStabilizer } from '../src/detect/stabilizer'
import type { Quad } from '../src/detect/quad'

// Same cases as the Kotlin QuadStabilizerTest; q(d) is a quad shifted by d.
const q = (d: number): Quad => [{ x: 0.1 + d, y: 0.1 }, { x: 0.9 + d, y: 0.1 }, { x: 0.9 + d, y: 0.9 }, { x: 0.1 + d, y: 0.9 }]

test('stabilizerHoldsSteadyQuad', () => {
  const s = new QuadStabilizer()
  expect(s.update(q(0))).toBeNull()
  expect(s.update(q(0.01))).toBeNull()
  expect(s.update(q(0.02))).toEqual(q(0.02))
  expect(s.update(q(0.02))).toEqual(q(0.02))
})

test('largeMoveResetsStability', () => {
  const s = new QuadStabilizer(); s.update(q(0)); s.update(q(0))
  expect(s.update(q(0.05))).toBeNull()
  expect(s.update(q(0.05))).toBeNull()
  expect(s.update(q(0.05))).toEqual(q(0.05))
})

test('stabilizerDropsAfterMisses', () => {
  const s = new QuadStabilizer(); s.update(q(0)); s.update(q(0)); expect(s.update(q(0))).toEqual(q(0))
  expect(s.update(null)).toBeNull()
  expect(s.update(q(0))).toBeNull()
  expect(s.update(q(0))).toBeNull()
  expect(s.update(q(0))).toEqual(q(0))
})
