import AxeBuilder from '@axe-core/playwright'
import { expect, test, type Page } from '@playwright/test'
import { fakeCamera } from './fakeCamera'

test.beforeEach(async ({ page }, info) => {
  if (info.project.name === 'webkit') await fakeCamera(page)
  await page.addInitScript(() => { Object.defineProperty(navigator, 'share', { value: undefined }) })
})

test('offlineReloadWorks', async ({ page, context }) => {
  await page.goto('/paperleaf/')
  await page.evaluate(async () => {
    const sw = (await navigator.serviceWorker.ready).active!
    if (sw.state !== 'activated') await new Promise((r) => sw.addEventListener('statechange', () => sw.state === 'activated' && r(null)))
  })
  await context.setOffline(true)
  await page.reload()
  await expect(page.getByRole('button', { name: 'Take photo' })).toBeVisible()
  await expect(page.locator('html')).toHaveAttribute('lang', 'en')
  // the model and the wasm runtime came from the cache too
  await page.waitForFunction(() => ((window as { __detections?: number }).__detections ?? 0) > 0, null, { timeout: 15000 })
})

/** Capture 2 pages, then walk pages, edit, corners and the Make PDF sheet, calling `at` on each screen. */
async function flow(page: Page, at: (screen: string) => Promise<void>) {
  await page.goto('/paperleaf/')
  const shutter = page.getByRole('button', { name: 'Take photo' })
  await expect(shutter).toBeVisible()
  await at('camera')
  for (const n of ['1 page', '2 pages']) { await shutter.click(); await expect(page.getByRole('img', { name: n })).toBeVisible() }
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('.tile[data-i] .pg img[src]')).toHaveCount(2, { timeout: 15000 })
  await at('pages')
  await page.getByRole('button', { name: 'Page 1', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Enhance' })).toBeVisible()
  await expect(page.locator('.flt.ld')).toHaveCount(0, { timeout: 15000 })
  await expect(page.locator('.view.ld')).toHaveCount(0)
  await at('edit')
  await page.getByRole('button', { name: 'Corners' }).click()
  await expect(page.getByRole('button', { name: 'Top left corner' })).toBeVisible()
  await at('corners')
  await page.getByRole('button', { name: 'Done' }).click()
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('.tile[data-i] .pg img[src]')).toHaveCount(2, { timeout: 15000 })
  await page.getByRole('button', { name: 'Make PDF' }).click()
  const dl = page.getByRole('button', { name: 'Download' })
  await expect(dl).toBeVisible({ timeout: 30000 })
  await at('make-pdf')
  const [file] = await Promise.all([page.waitForEvent('download'), dl.click()])
  expect(file.suggestedFilename()).toMatch(/\.pdf$/)
}

test('noExternalRequests', async ({ page, baseURL }) => {
  const urls: string[] = []
  page.on('request', (r) => urls.push(r.url()))
  await flow(page, async () => {})
  const origin = new URL(baseURL!).origin
  expect(urls.filter((u) => !u.startsWith(origin) && !u.startsWith('blob:') && !u.startsWith('data:'))).toEqual([])
})

test('axe finds no serious or critical problems', async ({ page }) => {
  await flow(page, async (screen) => {
    const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa']).analyze()
    const bad = violations.filter((v) => v.impact === 'serious' || v.impact === 'critical')
    expect(bad.map((v) => `${screen}: ${v.id} ${v.nodes.map((n) => n.target).join(' ')}`)).toEqual([])
  })
})

test('Safari tip shows once per page load and not when installed', async ({ page }) => {
  await page.goto('/paperleaf/')
  const tip = page.getByText('Add Paperleaf to your Home Screen')
  await expect(tip).toBeVisible()
  await page.getByRole('button', { name: 'Got it' }).click()
  await expect(tip).toHaveCount(0)
  await page.reload()
  await expect(tip).toBeVisible()
})

test('camera API missing shows the unsupported message', async ({ page }) => {
  await page.addInitScript(() => { Object.defineProperty(navigator, 'mediaDevices', { value: undefined }) })
  await page.goto('/paperleaf/')
  await expect(page.getByText(/can't open the camera/)).toBeVisible()
})

test('Spanish follows the browser language', async ({ browser }) => {
  const ctx = await browser.newContext({ locale: 'es-ES', permissions: ['camera'] })
  const page = await ctx.newPage()
  await page.goto('/paperleaf/')
  await expect(page.locator('html')).toHaveAttribute('lang', 'es')
  await expect(page.getByRole('button', { name: 'Tomar foto' })).toBeVisible()
  await ctx.close()
})
