import { expect, test } from '@playwright/test'
import { fakeCamera } from './fakeCamera'

test.beforeEach(async ({ page }, info) => {
  if (info.project.name === 'webkit') await fakeCamera(page)
  // wraps whichever getUserMedia is installed: the track claims zoom and torch and records every applyConstraints call
  await page.addInitScript(() => {
    const w = window as unknown as { __calls: unknown[] }
    w.__calls = []
    const gum = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices)
    navigator.mediaDevices.getUserMedia = async (c) => {
      const s = await gum(c), tr = s.getVideoTracks()[0]
      tr.getCapabilities = () => ({ zoom: { min: 0.5, max: 10 }, torch: true }) as MediaTrackCapabilities
      tr.applyConstraints = async (k) => { w.__calls.push(k) }
      return s
    }
  })
})

test('zoom pill and flash button send constraints', async ({ page }) => {
  await page.goto('/paperleaf/')
  const pill = page.getByRole('button', { name: 'Zoom, 1 times' })
  await expect(pill).toHaveText('1×')
  await pill.click()
  await expect(page.getByRole('button', { name: 'Zoom, 2 times' })).toHaveText('2×')
  await page.getByRole('button', { name: 'Zoom, 2 times' }).click()
  await expect(pill).toHaveText('1×')
  await expect.poll(() => page.evaluate(() => (window as unknown as { __calls: unknown[] }).__calls.length)).toBe(2) // the second send waits out the 100 ms throttle
  const flash = page.getByRole('button', { name: 'Flash off' })
  await flash.click()
  await expect(page.getByRole('button', { name: 'Flash on' })).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('button', { name: 'Flash on' }).click()
  await expect(flash).toHaveAttribute('aria-pressed', 'false')
  const calls = await page.evaluate(() => (window as unknown as { __calls: unknown[] }).__calls)
  expect(calls).toEqual([{ advanced: [{ zoom: 2 }] }, { advanced: [{ zoom: 1 }] }, { advanced: [{ torch: true }] }, { advanced: [{ torch: false }] }])
})
