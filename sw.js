const CACHE_NAME = "petrosantander-rutas-arrivesafe-v7";
const ASSETS = [
  "./",
  "./index.html",
  "./manifest.json?v=arrivesafe-3",
  "./assets/arrivesafe-petrosantander.png?v=arrivesafe-3",
  "./assets/arrivesafe-petrosantander-shield.png?v=arrivesafe-3",
  "./favicon.ico?v=arrivesafe-3",
  "./favicon-32x32.png?v=arrivesafe-3",
  "./taxi-lado.png",
  "./camioneta-lado.png",
  "./taxi.png",
  "./camioneta.png",
  "./apple-touch-icon.png?v=arrivesafe-3",
  "./pwa-192x192.png?v=arrivesafe-3",
  "./pwa-512x512.png?v=arrivesafe-3",
  "./pwa-maskable-512x512.png?v=arrivesafe-3",
];

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) =>
        Promise.allSettled(
          ASSETS.map((url) =>
            fetch(url, { cache: "no-store" })
              .then((res) => (res && res.ok ? cache.put(url, res) : null))
              .catch(() => null)
          )
        )
      )
      .catch(() => {})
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
      .catch(() => {})
      .then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", (event) => {
  if (event.request.method !== "GET") return;
  const reqUrl = new URL(event.request.url);
  if (reqUrl.origin !== self.location.origin) return;
  // Nunca cachear el propio Service Worker para evitar bundles viejos en GitHub Pages
  if (/\/sw\.js$/i.test(reqUrl.pathname)) return;

  const isFreshDoc =
    event.request.mode === "navigate" ||
    /\/$|\.(?:html|json)$/i.test(reqUrl.pathname);
  const fetchReq = isFreshDoc
    ? fetch(event.request, { cache: "no-store" })
    : fetch(event.request);

  event.respondWith(
    fetchReq
      .then((response) => {
        if (response && response.ok && response.type === "basic") {
          const copy = response.clone();
          caches
            .open(CACHE_NAME)
            .then((cache) => cache.put(event.request, copy))
            .catch(() => {});
        }
        return response;
      })
      .catch(() =>
        caches.match(event.request).then((cached) => {
          if (cached) return cached;
          if (event.request.mode === "navigate") {
            return caches.match("./index.html").then((idx) => idx || caches.match("./"));
          }
          return undefined;
        })
      )
  );
});

