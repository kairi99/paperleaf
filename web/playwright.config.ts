import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: 'e2e',
  use: { browserName: 'webkit', baseURL: 'http://localhost:4173' },
  webServer: { command: 'npm run build && npx vite preview --port 4173', url: 'http://localhost:4173/paperleaf/test/spike.html', reuseExistingServer: true },
})
