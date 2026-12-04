import { test } from '@playwright/test'

test('spike prints medians', async ({ page }) => {
  test.setTimeout(300_000)
  await page.goto('/paperleaf/test/spike.html')
  await page.click('#run')
  await page.waitForFunction(() => document.getElementById('out')!.textContent!.includes('done'), null, { timeout: 280_000 })
  console.log(await page.textContent('#ua'), '\n' + await page.textContent('#out'))
})
