import { defineConfig } from 'vitest/config'

export default defineConfig({
  base: '/paperleaf/',
  build: { rollupOptions: { input: { spike: 'test/spike.html' } } },
  test: { include: ['tests/**/*.test.ts'] },
})
