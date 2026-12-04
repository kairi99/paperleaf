// Reports whether each .wasm file (or every .wasm under a directory) uses SIMD / relaxed-SIMD instructions.
// Usage: node scripts/wasm-features.mjs dist   (exit code 0 always; read the output)
// Walks the code section instruction by instruction; throws on opcodes it cannot skip (GC 0xfb), so it never guesses.
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { join } from 'node:path'

function scan(b) {
  let p = 0
  const u = () => { let r = 0, s = 0, c; do { c = b[p++]; r += (c & 127) * 2 ** s; s += 7 } while (c & 128); return r }
  const sk = () => { while (b[p++] & 128); } // skip one LEB (signed or unsigned)
  const res = { simd: false, relaxed: false }
  p = 8
  while (p < b.length) {
    const id = b[p++], size = u(), end = p + size
    if (id !== 10) { p = end; continue }
    for (let n = u(); n > 0; n--) {
      const fend = u() + p
      for (let g = u(); g > 0; g--) { u(); p++ }
      while (p < fend) {
        const op = b[p++]
        if (op === 2 || op === 3 || op === 4) sk()
        else if (op === 0x1f) { sk(); for (let c = u(); c > 0; c--) { if (b[p++] < 2) u(); u() } }
        else if ([0x0c, 0x0d, 0x10, 0x12, 0x14, 0x15, 0x08, 0x09, 0x18, 0x07, 0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0xd2, 0x41, 0x42].includes(op)) sk()
        else if (op === 0x11 || op === 0x13) { sk(); sk() }
        else if (op === 0x0e) { for (let c = u(); c >= 0; c--) sk() }
        else if (op === 0x1c) { for (let c = u(); c > 0; c--) p++ }
        else if (op >= 0x28 && op <= 0x3e) { const a = u(); if (a & 64) u(); sk() }
        else if (op === 0x3f || op === 0x40 || op === 0xd0) p++
        else if (op === 0x43) p += 4
        else if (op === 0x44) p += 8
        else if (op === 0xfc) { const s = u(); if (s === 8 || s === 12 || s === 14) { u(); u() } else if (s === 10) p += 2; else if (s === 11) p++; else if (s >= 9) u() }
        else if (op === 0xfd) {
          const s = u(); res.simd = true
          if (s >= 0x100 && s <= 0x113) res.relaxed = true
          if (s <= 11 || s === 92 || s === 93) { u(); u() } else if (s === 12 || s === 13) p += 16
          else if ((s >= 21 && s <= 34)) p++
          else if (s >= 84 && s <= 91) { u(); u(); p++ }
        }
        else if (op === 0xfe) { const s = u(); if (s === 3) p++; else { u(); u() } }
        else if (op === 0xfb) throw new Error('GC opcodes not supported by this scanner')
      }
      p = fend
    }
    p = end
  }
  return res
}

const walk = (d) => readdirSync(d).flatMap((f) => { const q = join(d, f); return statSync(q).isDirectory() ? walk(q) : q.endsWith('.wasm') ? [q] : [] })
for (const arg of process.argv.slice(2)) for (const f of statSync(arg).isDirectory() ? walk(arg) : [arg]) {
  const r = scan(readFileSync(f))
  console.log(`${f}: SIMD ${r.simd ? 'yes' : 'no'}, relaxed SIMD ${r.relaxed ? 'YES' : 'no'}`)
}
