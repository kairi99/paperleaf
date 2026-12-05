import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync } from 'node:fs'
import { defineConfig } from '@playwright/test'

// Chromium's fake camera plays a Y4M made from a generated page (see tools/make_y4m.py).
const y4m = 'test-results/page.y4m'
if (!existsSync(y4m) || !existsSync(y4m.replace('.y4m', '.jpg'))) {
  mkdirSync('test-results', { recursive: true })
  execFileSync(existsSync('../.venv/bin/python') ? '../.venv/bin/python' : 'python3', ['tools/make_y4m.py', y4m], { cwd: process.cwd() })
}

execFileSync(existsSync('../.venv/bin/python') ? '../.venv/bin/python' : 'python3', ['tools/make_import_fixtures.py', 'test-results/import'], { cwd: process.cwd() })

export default defineConfig({
  testDir: 'e2e',
  workers: 1, // the outline test has a 2 s budget; parallel runs starve it of CPU
  use: { baseURL: 'http://localhost:4173', permissions: ['camera'] },
  projects: [
    {
      name: 'chromium',
      use: { browserName: 'chromium', launchOptions: { args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream', `--use-file-for-fake-video-capture=${y4m}`] } },
    },
    // WebKit: iPhone-like viewport; the camera is faked by an init script (e2e/fakeCamera.ts).
    { name: 'webkit', use: { browserName: 'webkit', viewport: { width: 393, height: 852 }, deviceScaleFactor: 3, isMobile: true, hasTouch: true } },
  ],
  webServer: { command: 'npm run build && npx vite preview --port 4173', url: 'http://localhost:4173/paperleaf/', reuseExistingServer: true, timeout: 180_000 },
})
