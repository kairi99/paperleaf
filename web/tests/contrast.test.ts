import { readFileSync } from 'node:fs'
import { expect, test } from 'vitest'

// The Clear tokens are read from style.css so this checks what ships (idea ported from the Android ContrastTest).
const css = readFileSync('src/ui/style.css', 'utf8')
type RGBA = [number, number, number, number]
function parse(v: string): RGBA {
  const h = v.match(/^#([0-9a-f]{3}|[0-9a-f]{6})$/i)
  if (h) { const x = h[1].length === 3 ? h[1].replace(/./g, '$&$&') : h[1]; return [0, 2, 4].map((i) => parseInt(x.slice(i, i + 2), 16)).concat(1) as RGBA }
  const m = v.match(/^rgba\((\d+),(\d+),(\d+),([\d.]+)\)$/)!
  return [+m[1], +m[2], +m[3], +m[4]]
}
const over = (f: RGBA, b: RGBA): RGBA => [0, 1, 2].map((i) => f[i] * f[3] + b[i] * (1 - f[3])).concat(1) as RGBA
const lum = (c: RGBA) => { const [r, g, b] = c.slice(0, 3).map((x) => { const s = x / 255; return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4 }); return 0.2126 * r + 0.7152 * g + 0.0722 * b }
const ratio = (a: RGBA, b: RGBA) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05) }
function tokens(block: string) { return Object.fromEntries([...block.matchAll(/--([a-z0-9]+):([^;}]+)/g)].map((m) => [m[1], parse(m[2])])) }
const light = tokens(css.match(/^:root\{([^}]*)\}/m)![1])
const dark = { ...light, ...tokens(css.match(/prefers-color-scheme:dark\)\{:root\{([^}]*)\}/)![1]) }

test('ratio matches known values', () => {
  expect(ratio([0, 0, 0, 1], [255, 255, 255, 1])).toBeCloseTo(21, 1)
  expect(ratio([255, 255, 255, 1], [255, 255, 255, 1])).toBeCloseTo(1, 5)
})

test('contrastMeetsAA', () => {
  for (const [name, c] of Object.entries({ light, dark })) {
    const surfaces = { bg: c.bg, sheet: c.sheet, 'selected tint': over(c.sel, c.bg) }
    for (const [sn, s] of Object.entries(surfaces)) {
      for (const role of ['tx', 'tx2', 'acx']) expect(ratio(c[role], s), `${name} ${role} on ${sn}`).toBeGreaterThanOrEqual(4.5)
    }
    expect(ratio(c.onac, c.ac), `${name} onac on ac`).toBeGreaterThanOrEqual(4.5)
  }
})
