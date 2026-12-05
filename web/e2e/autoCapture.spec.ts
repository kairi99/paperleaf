import { expect, test } from '@playwright/test'
import { fakeCamera } from './fakeCamera'

test.beforeEach(async ({ page }, info) => { if (info.project.name === 'webkit') await fakeCamera(page) })

test('auto capture takes one page, is remembered, and Manual returns', async ({ page }) => {
  await page.goto('/paperleaf/')
  const auto = page.getByRole('button', { name: 'Auto', exact: true }), manual = page.getByRole('button', { name: 'Manual', exact: true })
  await expect(page.getByRole('button', { name: 'Take photo' })).toBeVisible()
  await expect(manual).toHaveAttribute('aria-pressed', 'true') // Manual is the default
  expect(await page.evaluate(() => localStorage.getItem('autoCapture'))).toBeNull()
  await auto.click()
  await expect(auto).toHaveAttribute('aria-pressed', 'true')
  await expect(page.getByRole('img', { name: '1 page' })).toBeVisible({ timeout: 8000 })
  await expect(page.getByRole('status')).toHaveText('Page 1 saved')
  await page.waitForTimeout(3000) // the same page stays in view: no second capture
  await expect(page.getByRole('img', { name: '1 page' })).toBeVisible()
  expect(await page.evaluate(() => localStorage.getItem('autoCapture'))).toBe('true')
  await page.reload()
  await expect(page.getByRole('button', { name: 'Auto', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('button', { name: 'Manual', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Manual', exact: true })).toHaveAttribute('aria-pressed', 'true')
  expect(await page.evaluate(() => localStorage.getItem('autoCapture'))).toBe('false')
  await page.reload()
  await expect(page.getByRole('button', { name: 'Manual', exact: true })).toHaveAttribute('aria-pressed', 'true')
})
