import { expect, test } from '@playwright/test'
import { fakeCamera } from './fakeCamera'

test.beforeEach(async ({ page }, info) => { if (info.project.name === 'webkit') await fakeCamera(page) })

test('outline appears and capture adds a page', async ({ page }) => {
  const t0 = Date.now()
  await page.goto('/paperleaf/')
  const shutter = page.getByRole('button', { name: 'Take photo' })
  await expect(shutter).toBeVisible()
  // two agreeing results are needed before the outline shows (as on Android)
  // the outline is drawn on the overlay canvas: wait for any non-transparent pixel
  await page.waitForFunction(() => {
    const c = document.querySelector<HTMLCanvasElement>('canvas.ov')!
    return c.width > 0 && c.getContext('2d')!.getImageData(0, 0, c.width, c.height).data.some((v, i) => i % 4 === 3 && v > 0)
  }, null, { timeout: 5000 })
  console.log(`outline after ${Date.now() - t0} ms`)
  // detections/s over 3 s, read from the counter the screen keeps
  const n0 = await page.evaluate(() => (window as { __detections?: number }).__detections ?? 0)
  await page.waitForTimeout(3000)
  const n1 = await page.evaluate(() => (window as { __detections?: number }).__detections ?? 0)
  console.log(`detections/s: ${((n1 - n0) / 3).toFixed(1)}`)
  await shutter.click()
  await expect(page.getByRole('img', { name: '1 page' })).toBeVisible()
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('#pages-title')).toHaveText('1 page')
})

test('denied camera shows help with Try again', async ({ page }) => {
  await page.addInitScript(() => { navigator.mediaDevices.getUserMedia = () => Promise.reject(new DOMException('no', 'NotAllowedError')) })
  await page.goto('/paperleaf/')
  await expect(page.getByText('Camera not available')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Try again' })).toBeVisible()
})

test('pages flow: capture 2, edit page 1 to B&W, delete page 2, undo', async ({ page }) => {
  await page.goto('/paperleaf/')
  const shutter = page.getByRole('button', { name: 'Take photo' })
  await expect(shutter).toBeVisible()
  await shutter.click(); await expect(page.getByRole('img', { name: '1 page' })).toBeVisible()
  await shutter.click(); await expect(page.getByRole('img', { name: '2 pages' })).toBeVisible()
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('#pages-title')).toHaveText('2 pages')
  await expect(page.locator('.tile[data-i] .pg img[src]')).toHaveCount(2, { timeout: 15000 })
  await page.getByRole('button', { name: 'Page 1', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Enhance' })).toHaveAttribute('aria-pressed', 'true')
  await expect(page.locator('h1')).toHaveText('Page 1 of 2')
  // the preview and every filter thumbnail actually rendered
  await expect(page.getByRole('img', { name: 'Edit page' })).toBeVisible({ timeout: 15000 })
  await expect.poll(() => page.evaluate(() => {
    const ok = (i: HTMLImageElement) => i.naturalWidth > 0
    const nonBlank = (i: HTMLImageElement) => {
      const c = document.createElement('canvas'); c.width = c.height = 16
      const g = c.getContext('2d')!; g.drawImage(i, 0, 0, 16, 16)
      return g.getImageData(0, 0, 16, 16).data.some((v, k) => k % 4 < 3 && v < 245)
    }
    const prev = document.querySelector<HTMLImageElement>('.view img')!
    const th = [...document.querySelectorAll<HTMLImageElement>('.flt img')]
    return ok(prev) && th.length === 6 && th.every((i) => ok(i) && nonBlank(i))
  }), { timeout: 15000 }).toBe(true)
  await page.getByRole('button', { name: 'B&W' }).click()
  await expect(page.getByRole('button', { name: 'B&W' })).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('button', { name: 'Corners' }).click()
  await expect(page.getByRole('button', { name: 'Top left corner' })).toBeVisible()
  await page.getByRole('button', { name: 'Done' }).click()
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(page.locator('#pages-title')).toHaveText('2 pages')
  await page.getByRole('button', { name: 'Page 2 options' }).click()
  await page.getByRole('menuitem', { name: 'Delete' }).click()
  await expect(page.locator('#pages-title')).toHaveText('1 page')
  await page.getByRole('button', { name: 'Undo' }).click()
  await expect(page.locator('#pages-title')).toHaveText('2 pages')
  // Close with pages asks before discarding
  await page.getByRole('button', { name: 'Close' }).click()
  await expect(page.getByRole('alertdialog')).toBeVisible()
  await page.getByRole('button', { name: 'Keep' }).click()
  await expect(page.locator('#pages-title')).toHaveText('2 pages')
})
