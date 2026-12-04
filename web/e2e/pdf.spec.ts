import { readFileSync } from 'node:fs'
import { expect, test } from '@playwright/test'
import { PDFDocument } from 'pdf-lib'
import { fakeCamera } from './fakeCamera'

test.beforeEach(async ({ page }, info) => { if (info.project.name === 'webkit') await fakeCamera(page) })

test('capture 2, make PDF, download a valid 2-page PDF', async ({ page }) => {
  // no Web Share in the test browsers, so the sheet offers Download only
  await page.addInitScript(() => { Object.defineProperty(navigator, 'share', { value: undefined }) })
  await page.goto('/paperleaf/')
  const shutter = page.getByRole('button', { name: 'Take photo' })
  await expect(shutter).toBeVisible()
  for (const n of ['1 page', '2 pages']) { await shutter.click(); await expect(page.getByRole('img', { name: n })).toBeVisible() }
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('.tile[data-i] .pg img[src]')).toHaveCount(2, { timeout: 15000 })
  await page.getByRole('button', { name: 'Make PDF' }).click()
  await expect(page.getByRole('dialog', { name: 'Make PDF' })).toBeVisible()
  const input = page.getByLabel('File name')
  await expect(input).toHaveValue(/^Scan /)
  await input.fill('Receipts 5')
  const dl = page.getByRole('button', { name: 'Download' })
  await expect(dl).toBeVisible({ timeout: 30000 })
  const [file] = await Promise.all([page.waitForEvent('download'), dl.click()])
  expect(file.suggestedFilename()).toMatch(/^Receipts[ _]5\.pdf$/) // WebKit may turn the space into _
  const doc = await PDFDocument.load(readFileSync((await file.path())!))
  console.log(`2-page PDF: ${readFileSync((await file.path())!).length} bytes`)
  expect(doc.getPageCount()).toBe(2)
  await expect(page.locator('#pages-title')).toHaveText('2 pages')
})
