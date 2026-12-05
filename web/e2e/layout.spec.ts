import { expect, test } from '@playwright/test'
import { fakeCamera } from './fakeCamera'

test.beforeEach(async ({ page }, info) => { if (info.project.name === 'webkit') await fakeCamera(page) })

for (const [w, h] of [[393, 852], [430, 932], [393, 660]]) {
  test(`camera layout is centred and does not overlap at ${w}x${h}`, async ({ page }) => {
    await page.setViewportSize({ width: w, height: h })
    await page.goto('/paperleaf/')
    const shutter = page.getByRole('button', { name: 'Take photo' })
    await expect(shutter).toBeVisible()
    await page.getByRole('button', { name: 'ID card' }).click()
    await shutter.click() // a page exists, so the thumbnail shows beside Import
    await expect(page.getByRole('img', { name: '1 page' })).toBeVisible()
    const box = async (loc: ReturnType<typeof page.locator>) => (await loc.boundingBox())!
    const cx = (b: { x: number; width: number }) => b.x + b.width / 2
    expect(Math.abs(cx(await box(shutter)) - w / 2)).toBeLessThanOrEqual(2)
    for (const sel of ['.mode', '.kind']) expect(Math.abs(cx(await box(page.locator(sel))) - w / 2)).toBeLessThanOrEqual(2)
    const sels = ['.cam .imp', '.cam .cth', '.cam .shut', '.cam .done', '.cam .zoom:not([hidden])', '.cam .prompt', '.cam .mode', '.cam .kind', '.cam .x', '.cam .torch:not([hidden])', '.cam .build']
    const boxes: [string, { x: number; y: number; width: number; height: number }][] = []
    for (const s of sels) if (await page.locator(s).count()) boxes.push([s, await box(page.locator(s))])
    for (let i = 0; i < boxes.length; i++) for (let j = i + 1; j < boxes.length; j++) {
      const [a, b] = [boxes[i][1], boxes[j][1]]
      const hit = a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height
      expect(hit, `${boxes[i][0]} overlaps ${boxes[j][0]}`).toBe(false)
    }
  })
}
