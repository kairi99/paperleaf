import { defineConfig } from 'vitest/config'

// ORT's bundles reference their wasm via new URL(), so Vite emits copies we never load (wasmPaths points at vendor/ort/).
const dropBundledOrtWasm = { name: 'drop-bundled-ort-wasm', generateBundle(_: unknown, b: Record<string, unknown>) { for (const k of Object.keys(b)) if (/assets\/ort-wasm.*\.wasm$/.test(k)) delete b[k] } }

export default defineConfig({
  base: '/paperleaf/',
  define: { __BUILD__: JSON.stringify(new Date().toISOString().slice(0, 16) + 'Z') },
  plugins: [dropBundledOrtWasm],
  build: { rollupOptions: { input: { spike: 'test/spike.html' } } },
  test: { include: ['tests/**/*.test.ts'] },
})
