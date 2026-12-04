import { createHash } from 'node:crypto'
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'
import { build, type Plugin } from 'vite'
import { defineConfig } from 'vitest/config'

// ORT's bundles reference their wasm via new URL(), so Vite emits copies we never load (wasmPaths points at vendor/ort/).
const dropBundledOrtWasm = { name: 'drop-bundled-ort-wasm', generateBundle(_: unknown, b: Record<string, unknown>) { for (const k of Object.keys(b)) if (/assets\/ort-wasm.*\.wasm$/.test(k)) delete b[k] } }

// Builds src/sw.ts to dist/sw.js with the list of app files to precache (everything in dist except the spike page and its files) and a cache name from their contents.
function serviceWorker(): Plugin {
  let spike = new Set<string>()
  return {
    name: 'paperleaf-sw',
    apply: 'build',
    generateBundle(_, b) {
      const closure = (entry: string) => {
        const seen = new Set<string>(), todo = [entry]
        for (let f = todo.pop(); f; f = todo.pop()) {
          if (seen.has(f)) continue
          seen.add(f)
          const c = b[f] as { imports?: string[]; dynamicImports?: string[]; viteMetadata?: { importedCss: Set<string>; importedAssets: Set<string> } } | undefined
          if (!c) continue
          todo.push(...(c.imports ?? []), ...(c.dynamicImports ?? []), ...(c.viteMetadata?.importedCss ?? []), ...(c.viteMetadata?.importedAssets ?? []))
        }
        return seen
      }
      const entry = (n: string) => Object.keys(b).find((k) => (b[k] as { isEntry?: boolean; name?: string }).isEntry && (b[k] as { name?: string }).name === n)!
      const main = closure(entry('main'))
      spike = new Set([...closure(entry('spike'))].filter((f) => !main.has(f)))
    },
    async closeBundle() {
      const out = 'dist', files: string[] = []
      const walk = (d: string) => { for (const n of readdirSync(d)) { const p = join(d, n); statSync(p).isDirectory() ? walk(p) : files.push(relative(out, p)) } }
      walk(out)
      const list = files.filter((f) => f !== 'sw.js' && !spike.has(f) && !f.startsWith('test/')).sort()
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
  define: { __BUILD__: JSON.stringify(new Date().toISOString().slice(0, 16) + 'Z') },
  plugins: [dropBundledOrtWasm, serviceWorker()],
  build: { rollupOptions: { input: { main: 'index.html', spike: 'test/spike.html' } } },
  test: { include: ['tests/**/*.test.ts'] },
})
