import { expect, test } from '@playwright/test'
import { fakeCamera } from './fakeCamera'

// Screenshots for visual review (WebKit, iPhone viewport, light and dark). Scratch output, not committed.
const OUT = process.env.SCREENS_OUT ?? 'test-results/screens'

for (const scheme of ['light', 'dark'] as const) {
  test.describe(scheme, () => {
    test.use({ colorScheme: scheme })
    test.skip(({ browserName }) => browserName !== 'webkit', 'WebKit only')

    test('screens', async ({ page }) => {
      const shot = (name: string) => page.screenshot({ path: `${OUT}/${name}-${scheme}.png` })
      await fakeCamera(page)
      await page.goto('/paperleaf/')
      const shutter = page.getByRole('button', { name: 'Take photo' })
      await expect(shutter).toBeVisible()
      await page.waitForFunction(() => {
        const c = document.querySelector<HTMLCanvasElement>('canvas.ov')!
        return c.getContext('2d')!.getImageData(0, 0, c.width, c.height).data.some((v, i) => i % 4 === 3 && v > 0)
      }, null, { timeout: 5000 })
      await shot('19-camera')
      await page.getByRole('button', { name: 'ID card' }).click()
      await expect(page.getByText('Front of the card')).toBeVisible()
      await shot('19-camera-idcard-tip')
      await page.getByRole('button', { name: 'Got it' }).click()
      await shot('19-camera-idcard')
      await page.setViewportSize({ width: 393, height: 660 })
      await shot('19-camera-idcard-short')
      await page.setViewportSize({ width: 393, height: 852 })
      await page.getByRole('button', { name: 'Document' }).click()
      for (const n of ['1 page', '2 pages', '3 pages']) { await shutter.click(); await expect(page.getByRole('img', { name: n })).toBeVisible() }
      await page.getByRole('button', { name: 'Done' }).click()
      await expect(page.locator('.tile[data-i] .pg img[src]')).toHaveCount(3, { timeout: 15000 })
      await shot('20-pages')
      const t0 = Date.now()
      await page.getByRole('button', { name: 'Export' }).click()
      await expect(page.getByRole('button', { name: 'Download' })).toBeVisible({ timeout: 30000 })
      console.log(`3-page PDF ready after ${Date.now() - t0} ms`)
      await shot('23-make-pdf')
      await page.getByRole('button', { name: 'Cancel' }).count() // progress is gone once ready
      await page.keyboard.press('Escape')
      await page.mouse.click(5, 100)
      await expect(page.getByRole('dialog')).toHaveCount(0)
      await page.getByRole('button', { name: 'Page 2 options' }).click()
      await expect(page.getByRole('menuitem', { name: 'Delete' })).toBeVisible()
      await shot('20-pages-menu')
      await page.keyboard.press('Escape')
      if (await page.getByRole('menuitem', { name: 'Delete' }).isVisible()) await page.mouse.click(5, 400)
      await page.getByRole('button', { name: 'Page 1', exact: true }).click()
      await expect(page.getByRole('button', { name: 'Enhance' })).toBeVisible()
      await expect(page.locator('.flt.ld')).toHaveCount(0, { timeout: 15000 })
      await expect(page.locator('.view.ld')).toHaveCount(0)
      await shot('21-edit')
      await page.getByRole('button', { name: 'Corners' }).click()
      const h = page.getByRole('button', { name: 'Top left corner' })
      await expect(h).toBeVisible()
      const b = (await h.boundingBox())!
      await page.mouse.move(b.x + b.width / 2, b.y + b.height / 2)
      await page.mouse.down()
      await page.mouse.move(b.x + b.width / 2 + 25, b.y + b.height / 2 + 30, { steps: 5 })
      await expect(page.locator('canvas.mag')).toBeVisible()
      await shot('22-corners')
      await page.mouse.up()
      await page.getByRole('button', { name: 'Done' }).click()
      await page.getByRole('button', { name: 'Done' }).click()
      await page.getByRole('button', { name: 'Close' }).click()
      await expect(page.getByRole('alertdialog')).toBeVisible()
      await shot('24-discard')
    })

    test('camera unavailable', async ({ page }) => {
      await page.addInitScript(() => { navigator.mediaDevices.getUserMedia = () => Promise.reject(new DOMException('no', 'NotAllowedError')) })
      await page.goto('/paperleaf/')
      await expect(page.getByText('Camera not available')).toBeVisible()
      await page.screenshot({ path: `${OUT}/25-camera-unavailable-${scheme}.png` })
    })
  })
}
