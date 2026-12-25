const CACHE_NAME = "petrosantander-rutas-arrivesafe-v1";
const ASSETS = [
  "./",
  "./index.html",
  "./manifest.json?v=arrivesafe-1",
  "./assets/arrivesafe-petrosantander.png?v=arrivesafe-1",
  "./assets/arrivesafe-petrosantander-shield.png?v=arrivesafe-1",
  "./favicon.ico?v=arrivesafe-1",
  "./favicon-32x32.png?v=arrivesafe-1",
  "./taxi-lado.png",
  "./camioneta-lado.png",
  "./taxi.png",
  "./camioneta.png",
  "./apple-touch-icon.png?v=arrivesafe-1",
  "./pwa-192x192.png?v=arrivesafe-1",
  "./pwa-512x512.png?v=arrivesafe-1",
  "./pwa-maskable-512x512.png?v=arrivesafe-1",
];

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) =>
        Promise.allSettled(ASSETS.map((url) => cache.add(url)))
      )
      .then(() => self.skipWaiting())
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(
          keys
            .filter((key) => key !== CACHE_NAME)
            .map((key) => caches.delete(key))
        )
      )
      .then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", (event) => {
  if (event.request.method !== "GET") return;
  const reqUrl = new URL(event.request.url);
  if (reqUrl.origin !== self.location.origin) return;

  event.respondWith(
    fetch(event.request)
      .then((response) => {
        if (response && response.status === 200) {
          const copy = response.clone();
          caches
            .open(CACHE_NAME)
            .then((cache) => cache.put(event.request, copy));
        }
        return response;
      })
      .catch(() => caches.match(event.request))
  );
});
