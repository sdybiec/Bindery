// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";
import { offlinePages } from "./offline-pages.mjs";
import { vellumEngine } from "./vellum-engine.mjs";

export default defineConfig({
  // GitHub Pages serves the site under /<repository>/; SHOWCASE_BASE sets it for that build.
  base: process.env.SHOWCASE_BASE ?? "./",
  // vellumEngine serves Vellum's offline engine and its classic Web Worker under engine/ (vellum-engine.mjs).
  // offlinePages writes the service worker that loads the page without a connection (offline-pages.mjs).
  plugins: [react(), vellumEngine(), offlinePages()],
  // web/, web-vellum/, web-emfstore/ and Vellum's packages each have their own node_modules: one copy of Sapwood and React for all,
  // since Sapwood tells model objects by class.
  resolve: {
    dedupe: ["@emf-sapwood/core", "@emf-sapwood/edit", "@emf-sapwood/storage", "@emf-sapwood/xmi", "@emf-sapwood/signals",
      "@emf-sapwood/react", "@humanfactor/bindery-web", "emfstore-web-client", "@emf-vellum/client", "@emf-vellum/sapwood", "react", "react-dom"],
  },
  // The Library model and the sample covers are read from the desktop showcase's bundles.
  server: { port: 5199, strictPort: true, fs: { allow: ["../.."] } },
  preview: { port: 5199, strictPort: true },
});
