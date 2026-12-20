const root = new URL("./", self.location.href);
const home = new URL("index.html", root).href;
const cacheName = "7cd6f883f41fe767fdfca553";

self.addEventListener("install", event => {
  event.waitUntil((async () => {
    const cache = await caches.open(cacheName);
    await cache.add(new Request(home, { cache: "reload" }));
    await self.skipWaiting();
  })());
});

// Leave nested applications and their assets entirely to the browser.
self.addEventListener("fetch", event => {
  const request = event.request;
  if (request.method !== "GET" || request.mode !== "navigate") return;
  const url = new URL(request.url);
  url.search = "";
  url.hash = "";
  if (url.href !== root.href && url.href !== home) return;

  const response = fetch(request, { cache: "no-cache" });
  event.waitUntil(response.then(async result => {
    if (result.ok && !result.redirected && !new URL(request.url).search) {
      const copy = result.clone();
      const cache = await caches.open(cacheName);
      await cache.put(home, copy);
    }
  }).catch(() => {}));
  event.respondWith(response.catch(async () => {
    const cache = await caches.open(cacheName);
    return (await cache.match(home)) || Response.error();
  }));
});
