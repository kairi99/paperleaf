import { expect, test } from '@playwright/test'
import { fakeCamera } from './fakeCamera'

test.beforeEach(async ({ page }, info) => { if (info.project.name === 'webkit') await fakeCamera(page) })

test('every filter renders a non-blank preview and the row scrolls', async ({ page }) => {
  await page.goto('/paperleaf/')
  await page.getByRole('button', { name: 'Take photo' }).click()
  await expect(page.getByRole('img', { name: '1 page' })).toBeVisible()
  await page.getByRole('button', { name: 'Done' }).click()
  await page.getByRole('button', { name: 'Page 1', exact: true }).click()
  await expect(page.locator('.flt.ld')).toHaveCount(0, { timeout: 30000 })
  const names = await page.locator('.flt span').allTextContents()
  expect(names).toEqual(['Original', 'Enhance', 'Lighten', 'Eco', 'B&W', 'Greyscale'])
  for (const n of names) {
    await page.locator('.flt', { hasText: n }).click()
    await expect(page.locator('.flt[aria-pressed=true]')).toHaveText(n)
    await expect(page.locator('.view.ld')).toHaveCount(0, { timeout: 30000 })
    const sd = await page.locator('.view img').evaluate(async (el) => {
      const i = el as HTMLImageElement; await i.decode()
      const c = document.createElement('canvas'); c.width = 64; c.height = 64
      const x = c.getContext('2d')!; x.drawImage(i, 0, 0, 64, 64)
      const d = x.getImageData(0, 0, 64, 64).data
      let m = 0, s = 0; for (let k = 0; k < d.length; k += 4) m += d[k]
      m /= 4096; for (let k = 0; k < d.length; k += 4) s += (d[k] - m) ** 2
      return Math.sqrt(s / 4096)
    })
    expect(sd, `${n} preview is not blank`).toBeGreaterThan(1)
  }
  const row = page.locator('.filters')
  await page.setViewportSize({ width: 320, height: 640 })
  expect(await row.evaluate((e) => e.scrollWidth > e.clientWidth)).toBe(true)
})
