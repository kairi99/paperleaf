import { readFileSync } from 'node:fs'
import { expect, test } from '@playwright/test'
import { PDFDocument } from 'pdf-lib'
import type { Page } from '@playwright/test'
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
  await page.getByRole('button', { name: 'Export' }).click()
  await expect(page.getByRole('dialog', { name: 'Export' })).toBeVisible()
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

// Counts the pixels (on a 256 x 256 grid) that differ between two JPEG/blob sources.
const diffCount = (page: Page, a: string, b: string) => page.evaluate(async ([x, y]) => {
  const px = async (src: string) => {
    const bmp = await createImageBitmap(await (await fetch(src)).blob())
    const c = document.createElement('canvas'); c.width = c.height = 256
    const g = c.getContext('2d')!; g.drawImage(bmp, 0, 0, 256, 256); return g.getImageData(0, 0, 256, 256).data
  }
  const [p, q] = [await px(x), await px(y)]; let n = 0
  for (let i = 0; i < p.length; i += 4) if (Math.abs(p[i] - q[i]) > 15) n++
  return n
}, [a, b])
const dataUrl = (buf: Buffer) => 'data:image/jpeg;base64,' + buf.toString('base64')

test('export PDF and images with a watermark: 2-page PDF, 2 JPEGs, text only in the exports', async ({ page }) => {
  test.setTimeout(120000)
  await page.addInitScript(() => { Object.defineProperty(navigator, 'share', { value: undefined }) })
  await page.goto('/paperleaf/')
  const shutter = page.getByRole('button', { name: 'Take photo' })
  await expect(shutter).toBeVisible()
  for (const n of ['1 page', '2 pages']) { await shutter.click(); await expect(page.getByRole('img', { name: n })).toBeVisible() }
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('.tile[data-i] .pg img[src]')).toHaveCount(2, { timeout: 15000 })
  await page.getByRole('button', { name: 'Export' }).click()
  const dialog = page.getByRole('dialog', { name: 'Export' })
  await expect(dialog).toBeVisible()
  await dialog.getByLabel('File name').fill('Receipts')
  const downloads: Array<import('@playwright/test').Download> = []
  page.on('download', (d) => downloads.push(d))
  const get = async (n: number) => {
    await dialog.getByRole('button', { name: 'Download' }).click()
    await expect.poll(() => downloads.length, { timeout: 30000 }).toBe(n)
    return Promise.all(downloads.map(async (d) => ({ name: d.suggestedFilename().replace(/_/g, ' '), buf: readFileSync((await d.path())!) })))
  }
  // 1. Image only, no watermark: the reference
  await dialog.getByRole('button', { name: 'PDF', pressed: true }).click() // the last format can't be turned off: still on
  await dialog.getByRole('button', { name: 'Image' }).click()
  await dialog.getByRole('button', { name: 'PDF' }).click()
  await expect(dialog.getByRole('button', { name: 'PDF', pressed: false })).toBeVisible()
  await expect(dialog.getByRole('button', { name: 'Download' })).toBeVisible({ timeout: 30000 })
  const plain = await get(2)
  expect(plain.map((f) => f.name)).toEqual(['Receipts 1.jpg', 'Receipts 2.jpg'])
  // 2. PDF + Image with a watermark
  await dialog.getByRole('button', { name: 'PDF' }).click()
  await expect(dialog.getByText('Makes: Receipts.pdf · Receipts 1.jpg…')).toBeVisible()
  await dialog.getByRole('button', { name: /^Watermark/ }).click()
  const wm = page.getByRole('dialog', { name: 'Watermark' })
  await wm.getByLabel('Watermark text').fill('WATERMARK')
  await wm.getByRole('switch').check()
  await wm.getByRole('radio', { name: 'Medium' }).click()
  await expect(wm.getByRole('img', { name: 'Watermark preview' })).toBeVisible()
  await wm.getByRole('button', { name: 'Done' }).click()
  await expect(dialog.getByRole('button', { name: /^Watermark/ })).toContainText('WATERMARK')
  await expect(dialog.getByRole('button', { name: 'Download' })).toBeVisible({ timeout: 60000 })
  downloads.length = 0
  const marked = await get(3)
  expect(marked.map((f) => f.name)).toEqual(['Receipts.pdf', 'Receipts 1.jpg', 'Receipts 2.jpg'])
  expect((await PDFDocument.load(marked[0].buf)).getPageCount()).toBe(2)
  const preview = await page.locator('.tile[data-i] .pg img').first().getAttribute('src')
  const withText = await diffCount(page, dataUrl(plain[0].buf), dataUrl(marked[1].buf)), inApp = await diffCount(page, dataUrl(plain[0].buf), preview!)
  console.log(`pixels changed by the watermark: export ${withText}, in-app preview ${inApp}`)
  expect(withText).toBeGreaterThan(1000) // measured ~2000 on both engines
  expect(inApp).toBeLessThan(50) // measured 0
})
