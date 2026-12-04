import { createHash } from 'node:crypto'
import pkg from './package.json' with { type: 'json' }
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'
import { build, type Plugin } from 'vite'
import { defineConfig } from 'vitest/config'

// ORT's bundles reference their wasm via new URL(), so Vite emits copies we never load (wasmPaths points at vendor/ort/).
const dropBundledOrtWasm = { name: 'drop-bundled-ort-wasm', generateBundle(_: unknown, b: Record<string, unknown>) { for (const k of Object.keys(b)) if (/assets\/ort-wasm.*\.wasm$/.test(k)) delete b[k] } }

// Builds src/sw.ts to dist/sw.js with the list of app files to precache (everything in dist) and a cache name from their contents.
function serviceWorker(): Plugin {
  return {
    name: 'paperleaf-sw',
    apply: 'build',
    async closeBundle() {
      const out = 'dist', files: string[] = []
      const walk = (d: string) => { for (const n of readdirSync(d)) { const p = join(d, n); statSync(p).isDirectory() ? walk(p) : files.push(relative(out, p)) } }
      walk(out)
      const list = files.filter((f) => f !== 'sw.js').sort()
      const h = createHash('sha256')
      for (const f of list) h.update(f).update(readFileSync(join(out, f)))
      await build({
        configFile: false, logLevel: 'warn',
        define: { __PRECACHE__: JSON.stringify(list), __CACHE__: JSON.stringify('paperleaf-' + h.digest('hex').slice(0, 12)) },
        build: { outDir: out, emptyOutDir: false, copyPublicDir: false, rollupOptions: { input: 'src/sw.ts', output: { format: 'iife', entryFileNames: 'sw.js' } } },
      })
    },
  }
}

export default defineConfig({
  base: '/paperleaf/',
  define: { __BUILD__: JSON.stringify(pkg.version + ' · ' + new Date().toISOString().slice(0, 16) + 'Z') },
  plugins: [dropBundledOrtWasm, serviceWorker()],
  build: { rollupOptions: { input: { main: 'index.html' } } },
  test: { include: ['tests/**/*.test.ts'] },
})
