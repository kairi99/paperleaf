import { writeFileSync } from 'node:fs'
import { expect, test } from '@playwright/test'
import { fakeCamera } from './fakeCamera'

const dir = 'test-results/import/'
test.beforeEach(async ({ page }, info) => { if (info.project.name === 'webkit') await fakeCamera(page) })

// A generated sheet is portrait on a landscape desk photo: a rendered page that is portrait means the outline was found (the full frame would be 4:3 landscape).
const portraitTiles = (page: import('@playwright/test').Page, n: number) => expect.poll(() => page.evaluate(() =>
  [...document.querySelectorAll<HTMLImageElement>('.tile[data-i] .pg img[src]')].map((i) => i.naturalHeight > i.naturalWidth)), { timeout: 20000 }).toEqual(Array(n).fill(true))

test('import 2 photos from the camera screen, in order, each with a detected outline', async ({ page }) => {
  await page.goto('/paperleaf/')
  await expect(page.getByRole('button', { name: 'Take photo' })).toBeVisible()
  await page.locator('input[type=file]').setInputFiles([dir + 'page_1.jpg', dir + 'page_2.jpg'])
  await expect(page.getByRole('img', { name: '2 pages' })).toBeVisible({ timeout: 30000 })
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('#pages-title')).toHaveText('2 pages')
  await portraitTiles(page, 2)
})

test('import an EXIF-rotated photo from the Pages Add menu: upright and detected', async ({ page }) => {
  await page.goto('/paperleaf/')
  await page.getByRole('button', { name: 'Take photo' }).click()
  await expect(page.getByRole('img', { name: '1 page' })).toBeVisible()
  await page.getByRole('button', { name: 'Done' }).click()
  await page.getByRole('button', { name: 'Add page' }).click()
  await expect(page.getByRole('menuitem', { name: 'Take photo' })).toBeVisible()
  await page.locator('input[type=file]').setInputFiles(dir + 'exif_rotated.jpg')
  await expect(page.locator('#pages-title')).toHaveText('2 pages', { timeout: 30000 })
  await expect.poll(() => page.evaluate(() => { const i = document.querySelectorAll<HTMLImageElement>('.tile[data-i] .pg img[src]')[1]; return i && i.naturalHeight > i.naturalWidth }), { timeout: 20000 }).toBe(true)
})

test('a file that is not an image shows the message and the others still import', async ({ page }) => {
  writeFileSync(dir + 'bad.jpg', 'not a jpeg')
  await page.goto('/paperleaf/')
  await expect(page.getByRole('button', { name: 'Take photo' })).toBeVisible()
  await page.locator('input[type=file]').setInputFiles([dir + 'bad.jpg', dir + 'page_1.jpg'])
  await expect(page.getByText('1 photo couldn’t be opened')).toBeVisible({ timeout: 30000 })
  await expect(page.getByRole('img', { name: '1 page' })).toBeVisible()
})

test.skip('HEIC photo', () => {}) // no test browser here decodes HEIC (Safari does on the phone); see tests/import.test.ts
