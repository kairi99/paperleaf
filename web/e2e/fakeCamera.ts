import { readFileSync } from 'node:fs'
import type { Page } from '@playwright/test'

/** WebKit has no fake-device flags: getUserMedia returns a canvas stream drawing the generated test page; ImageCapture is absent. */
export async function fakeCamera(page: Page) {
  const jpg = readFileSync('test-results/page.jpg').toString('base64')
  await page.addInitScript((b64) => {
    const c = document.createElement('canvas'); c.width = 640; c.height = 480
    const g = c.getContext('2d')!, img = new Image()
    img.src = 'data:image/jpeg;base64,' + b64
    // redraw continuously so the stream keeps producing frames
    const draw = () => { if (img.complete) g.drawImage(img, 0, 0); requestAnimationFrame(draw) }
    draw()
    navigator.mediaDevices.getUserMedia = async () => c.captureStream(15)
    ;(window as { ImageCapture?: unknown }).ImageCapture = undefined
  }, jpg)
}
