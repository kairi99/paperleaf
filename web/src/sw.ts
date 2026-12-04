// SPDX-License-Identifier: GPL-3.0-or-later
// Precaches the app files (never page data) so Paperleaf works with no network. A new version waits and takes over on the next launch.
declare const __PRECACHE__: string[]
declare const __CACHE__: string
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const sw = self as any
const base = '/paperleaf/'

sw.addEventListener('install', (e: { waitUntil(p: Promise<unknown>): void }) => {
  e.waitUntil(caches.open(__CACHE__).then((c) => c.addAll(__PRECACHE__.map((u) => new Request(base + u, { cache: 'reload' })))))
})
sw.addEventListener('activate', (e: { waitUntil(p: Promise<unknown>): void }) => {
  // claim() only matters on the very first install (an update activates when no tab of the old version is left), so it never swaps versions mid-session
  e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => k.startsWith('paperleaf-') && k !== __CACHE__).map((k) => caches.delete(k)))).then(() => sw.clients.claim()))
})
sw.addEventListener('fetch', (e: { request: Request; respondWith(r: Promise<Response>): void }) => {
  const { request } = e
  const url = new URL(request.url)
  if (request.method !== 'GET' || url.origin !== location.origin || !url.pathname.startsWith(base)) return
  const hit = request.mode === 'navigate' ? caches.match(base + 'index.html') : caches.match(request, { ignoreSearch: true, ignoreVary: true })
  e.respondWith(hit.then((r) => r ?? fetch(request)))
})
