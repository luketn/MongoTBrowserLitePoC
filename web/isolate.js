// Only intercept requests within this project's scope. No persistent data cache.
self.addEventListener('install', event => event.waitUntil(self.skipWaiting()))
self.addEventListener('activate', event => event.waitUntil(self.clients.claim()))
self.addEventListener('fetch', event => {
  const req = event.request
  if (!req.url.startsWith(self.registration.scope) || req.method !== 'GET') return
  const wasm = new URL(req.url).pathname.endsWith('.wasm')
  if (req.mode !== 'navigate' && req.destination !== 'worker' && !wasm) return
  event.respondWith((async () => {
    const response = await fetch(req)
    if (!response.ok) return response
    const headers = new Headers(response.headers)
    headers.set('Cross-Origin-Opener-Policy', 'same-origin')
    headers.set('Cross-Origin-Embedder-Policy', 'require-corp')
    if (wasm) headers.set('Content-Type', 'application/wasm')
    return new Response(response.body, {status: response.status, headers})
  })())
})
