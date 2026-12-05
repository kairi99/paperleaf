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

test.describe('shutter', () => {
  test.use({ deviceScaleFactor: 3 })
  test('disc is centred in its ring: normal, pressed, steadying', async ({ page }) => {
    await page.setViewportSize({ width: 393, height: 852 })
    await page.goto('/paperleaf/')
    const shutter = page.getByRole('button', { name: 'Take photo' })
    await expect(shutter).toBeVisible()
    // Pixels, not boxes: the disc is the button's background. Centre of the white disc vs centre of the ring, in a 3x screenshot.
    const off = async () => {
      const b = (await shutter.boundingBox())!, b64 = (await page.screenshot()).toString('base64')
      return page.evaluate(async ([src, bx, by, bw, bh]) => {
        const bmp = await createImageBitmap(await (await fetch('data:image/png;base64,' + src)).blob())
        const c = new OffscreenCanvas(bmp.width, bmp.height), g = c.getContext('2d')!
        g.drawImage(bmp, 0, 0)
        const d = g.getImageData(0, 0, bmp.width, bmp.height).data, mx = (bx + bw / 2) * 3, my = (by + bh / 2) * 3
        const centre = (r0: number, r1: number, min: number) => {
          let x0 = 1e9, x1 = -1, y0 = 1e9, y1 = -1
          for (let y = 0; y < bmp.height; y++) for (let x = 0; x < bmp.width; x++) {
            const r = Math.hypot(x + .5 - mx, y + .5 - my) / 3
            if (r < r0 || r > r1) continue
            const i = (y * bmp.width + x) * 4
            if (d[i] > min && d[i + 1] > min && d[i + 2] > min) { x0 = Math.min(x0, x); x1 = Math.max(x1, x + 1); y0 = Math.min(y0, y); y1 = Math.max(y1, y + 1) }
          }
          return [(x0 + x1) / 2, (y0 + y1) / 2, x1 - x0]
        }
        // outermost bright pixels of the ring (>90) and of the disc (>200) along the centre row and column
        const ext = (horiz: boolean, r0: number, r1: number, min: number) => {
          let lo = 1e9, hi = -1
          for (let k = -r1 * 3; k <= r1 * 3; k++) {
            if (Math.abs(k) < r0 * 3) continue
            const x = Math.round(horiz ? mx + k : mx), y = Math.round(horiz ? my : my + k), i = (y * bmp.width + x) * 4
            if (d[i] > min && d[i + 1] > min && d[i + 2] > min) { lo = Math.min(lo, k); hi = Math.max(hi, k + 1) }
          }
          return [(lo + hi) / 2, hi - lo]
        }
        const dx = ext(true, 0, 29, 200), dy = ext(false, 0, 29, 200), rx = ext(true, 31, 37, 90), ry = ext(false, 31, 37, 90)
        return { w: dx[1], rw: rx[1], cx: (dx[0] - rx[0]) / 3, cy: (dy[0] - ry[0]) / 3 }
      }, [b64, b.x, b.y, b.width, b.height] as [string, number, number, number, number])
    }
    const ok = async (label: string) => { const o = await off(); expect(o.w, label).toBeGreaterThan(100); expect(o.rw, label).toBeGreaterThan(100); expect(Math.abs(o.cx), label).toBeLessThanOrEqual(0.5); expect(Math.abs(o.cy), label).toBeLessThanOrEqual(0.5) }
    await ok('normal')
    await page.evaluate(() => { const s = document.querySelector('.cam .shut') as HTMLElement; s.classList.add('steady'); s.style.setProperty('--p', '0') })
    await ok('steadying')
    await page.evaluate(() => document.querySelector('.cam .shut')!.classList.remove('steady'))
    const b = (await shutter.boundingBox())!
    await page.mouse.move(b.x + b.width / 2, b.y + b.height / 2)
    await page.mouse.down()
    expect(await page.evaluate(() => document.querySelector('.cam .shut')!.matches(':active'))).toBe(true)
    await ok('pressed')
    await page.mouse.move(5, 5); await page.mouse.up()
  })
})

const lum = (c: string) => {
  const [r, g, b] = c.match(/[\d.]+/g)!.slice(0, 3).map((v) => { const x = +v / 255; return x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4 })
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}
const contrast = (a: string, b: string) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05) }

for (const scheme of ['light', 'dark'] as const) for (const [w, h] of [[393, 852], [430, 932], [393, 660]]) {
  test(`Edit: a tall page never sits under the tools, ${scheme} ${w}x${h}`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: scheme })
    await page.setViewportSize({ width: w, height: h })
    await page.goto('/paperleaf/')
    await expect(page.getByRole('button', { name: 'Take photo' })).toBeVisible()
    const buffer = Buffer.from(await page.evaluate(async () => { // a 1:3 receipt, light paper
      const c = document.createElement('canvas'); c.width = 600; c.height = 1800
      const g = c.getContext('2d')!; g.fillStyle = '#fff'; g.fillRect(0, 0, 600, 1800); g.fillStyle = '#999'
      for (let y = 40; y < 1800; y += 60) g.fillRect(60, y, 480, 20)
      const b = await new Promise<Blob>((r) => c.toBlob((x) => r(x!), 'image/jpeg'))
      return [...new Uint8Array(await b.arrayBuffer())]
    }))
    await page.locator('input[type=file]').setInputFiles({ name: 'receipt.jpg', mimeType: 'image/jpeg', buffer })
    await expect(page.getByRole('img', { name: '1 page' })).toBeVisible({ timeout: 30000 })
    await page.getByRole('button', { name: 'Done' }).click()
    await page.getByRole('button', { name: 'Page 1', exact: true }).click()
    await expect(page.locator('.flt.ld')).toHaveCount(0, { timeout: 15000 })
    await expect(page.locator('.view.ld')).toHaveCount(0)
    const img = (await page.locator('.view img').boundingBox())!
    for (const sel of ['.tools', '.filters']) {
      const p = (await page.locator(sel).boundingBox())!
      expect(img.y + img.height, `preview overlaps ${sel}`).toBeLessThanOrEqual(p.y + 0.5)
    }
    const { fg, bg } = await page.locator('.tools .act').first().evaluate((e) => ({ fg: getComputedStyle(e).color, bg: getComputedStyle(e.parentElement!).backgroundColor }))
    expect(contrast(fg, bg), `${fg} on ${bg}`).toBeGreaterThanOrEqual(4.5)
    if (scheme === 'light' && w === 393 && h === 852) await page.screenshot({ path: 'test-results/screens/21-edit-tall-light.png' })
    if (scheme === 'dark' && w === 393 && h === 660) await page.screenshot({ path: 'test-results/screens/21-edit-tall-dark-short.png' })
  })
}
