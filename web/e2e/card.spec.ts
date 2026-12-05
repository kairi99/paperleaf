import { readFileSync } from 'node:fs'
import { expect, test } from '@playwright/test'
import { PDFDocument } from 'pdf-lib'
import { fakeCamera } from './fakeCamera'

test.use({ locale: 'en-GB' }) // A4 paper
test.beforeEach(async ({ page }, info) => { if (info.project.name === 'webkit') await fakeCamera(page) })

test('ID card: front, back, one card page, a 1-page PDF at the A4 card page size', async ({ page }) => {
  test.setTimeout(120000)
  await page.addInitScript(() => { Object.defineProperty(navigator, 'share', { value: undefined }) })
  await page.goto('/paperleaf/')
  const shutter = page.getByRole('button', { name: 'Take photo' })
  await expect(shutter).toBeVisible()
  await page.getByRole('button', { name: 'ID card' }).click()
  await expect(page.getByText('Front of the card')).toBeVisible()
  await expect(page.getByText('1 / 2')).toBeVisible()
  await expect(page.locator('.guide')).toBeVisible()
  await shutter.click()
  await expect(page.getByText('Now scan the back')).toBeVisible()
  await expect(page.getByText('2 / 2')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Skip back' })).toBeVisible()
  await shutter.click()
  await expect(page.getByText('Card saved').first()).toBeVisible()
  await expect(page.getByRole('img', { name: '1 page' })).toBeVisible()
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('#pages-title')).toHaveText('1 page')
  await expect(page.locator('.tile[data-i] .pg img[src]')).toHaveCount(1, { timeout: 15000 })
  // the tile is the composed paper page (portrait A4), not a landscape photo
  await expect.poll(() => page.evaluate(() => { const i = document.querySelector<HTMLImageElement>('.tile[data-i] .pg img'); return i ? +(i.naturalWidth / i.naturalHeight).toFixed(2) : 0 })).toBe(0.71)
  await page.getByRole('button', { name: 'Export' }).click()
  const dl = page.getByRole('button', { name: 'Download' })
  await expect(dl).toBeVisible({ timeout: 30000 })
  const [file] = await Promise.all([page.waitForEvent('download'), dl.click()])
  const doc = await PDFDocument.load(readFileSync((await file.path())!))
  expect(doc.getPageCount()).toBe(1)
  const { width, height } = doc.getPage(0).getSize()
  expect(width).toBeCloseTo(595.28, 0); expect(height).toBeCloseTo(841.89, 0)
})

test('ID card: Skip back keeps one side, and Edit offers Front and Back for a two-sided card', async ({ page }) => {
  await page.goto('/paperleaf/')
  const shutter = page.getByRole('button', { name: 'Take photo' })
  await expect(shutter).toBeVisible()
  await page.getByRole('button', { name: 'ID card' }).click()
  await shutter.click()
  await page.getByRole('button', { name: 'Skip back' }).click()
  await expect(page.getByText('Card saved').first()).toBeVisible()
  await expect(page.getByText('Front of the card')).toBeVisible() // back to step 1 once the toast passes
  await shutter.click(); await shutter.click()
  await expect(page.getByRole('img', { name: '2 pages' })).toBeVisible()
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('.tile[data-i] .pg img[src]')).toHaveCount(2, { timeout: 15000 })
  await page.getByRole('button', { name: 'Page 1', exact: true }).click()
  await expect(page.getByRole('group', { name: 'Side' })).toHaveCount(0) // one-sided
  await page.getByRole('button', { name: 'Done' }).click()
  await page.getByRole('button', { name: 'Page 2', exact: true }).click()
  await page.getByRole('group', { name: 'Side' }).getByRole('button', { name: 'Back' }).click()
  await page.getByRole('button', { name: 'Corners' }).click()
  await expect(page.getByRole('button', { name: 'Top left' }).or(page.locator('.hd').first())).toBeVisible()
})
