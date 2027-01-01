// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// The showcase's service worker. offline-pages.mjs fills in the site's files and their version.
const VERSION = __VERSION__;
const FILES = __FILES__;
// Other sites can share the origin, as on GitHub Pages, so this touches only its own caches.
const PREFIX = `bindery-showcase:${self.registration.scope}:`;
const CACHE = PREFIX + VERSION;
const PAGE = new URL("index.html", self.registration.scope).href;
const KNOWN = new Set(FILES.map((each) => new URL(each, self.registration.scope).href));

self.addEventListener("install", (event) => {
  event.waitUntil(caches.open(CACHE).then((cache) =>
    cache.addAll([...KNOWN].map((each) => new Request(each, { cache: "reload" })))));
});

self.addEventListener("activate", (event) => {
  event.waitUntil((async () => {
    for (const name of await caches.keys()) {
      if (name.startsWith(PREFIX) && name !== CACHE) await caches.delete(name);
    }
    await self.clients.claim();
  })());
});

const kept = async (url) => (await caches.open(CACHE)).match(url);

self.addEventListener("fetch", (event) => {
  const { request } = event;
  const url = request.url.split(/[?#]/)[0];
  if (request.method !== "GET") return;
  if (request.mode === "navigate" && (url === self.registration.scope || url === PAGE)) {
    // The newest page while there is a connection; its files have new names, so they never mix with the kept ones.
    event.respondWith(fetch(request).then(
      async (answer) => (answer.ok ? answer : (await kept(PAGE)) ?? answer),
      async (error) => {
        const page = await kept(PAGE);
        if (page === undefined) throw error;
        return page;
      }));
  } else if (KNOWN.has(url)) {
    event.respondWith(kept(url).then((found) => found ?? fetch(request)));
  }
});
