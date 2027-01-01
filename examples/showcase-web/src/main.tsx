// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
import { createRoot } from "react-dom/client";
import { App } from "./App.tsx";
import "./styles.css";

// The service worker loads the page without a connection (offline-pages.mjs). `vite dev` has none, and may share its
// address with a site built before.
if ("serviceWorker" in navigator) {
  const site = new URL(import.meta.env.BASE_URL, location.href);
  if (import.meta.env.PROD) {
    navigator.serviceWorker.register(new URL("sw.js", site)).catch((error) => console.warn("Without a connection, this page won't load:", error));
  } else {
    void navigator.serviceWorker.getRegistration(site).then((found) => found?.unregister());
  }
}

createRoot(document.getElementById("root")!).render(
  <App />,
);
