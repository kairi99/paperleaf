// Renders tools/icon.svg to public/icons/*.png with Playwright Chromium. Run from web/: node tools/make_icons.mjs
import { chromium } from '@playwright/test'
import { readFileSync } from 'node:fs'
const svg = readFileSync('tools/icon.svg', 'utf8')
const b = await chromium.launch()
for (const [n, f] of [[180, 'apple-touch-icon'], [192, 'icon-192'], [512, 'icon-512'], [512, 'icon-512-maskable']]) {
  const p = await b.newPage({ viewport: { width: n, height: n } })
  let x = svg.replace('width="108" height="108"', `width="${n}" height="${n}"`)
  if (f.includes('maskable')) x = x.replace(/(<path fill="none")/, '<g transform="translate(54 54) scale(.85) translate(-54 -54)">$1').replace('</svg>', '</g></svg>') // keeps the bracket corners inside the 80% safe circle
  await p.setContent(`<body style="margin:0">${x}</body>`)
  await p.screenshot({ path: `public/icons/${f}.png` })
}
await b.close()
