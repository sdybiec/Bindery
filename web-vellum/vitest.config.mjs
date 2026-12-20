// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
import { defineConfig } from "vitest/config";

// @humanfactor/bindery-web and @emf-vellum/sapwood are linked by path, and each has its own copy of Sapwood. Sapwood keeps
// one global package registry and checks classes by identity, so every import of it must reach this package's copy.
export default defineConfig({
  resolve: { dedupe: ["@emf-sapwood/core", "@emf-sapwood/edit", "@emf-sapwood/xmi", "@emf-sapwood/storage"] },
  test: { include: ["test/**/*.test.ts"], testTimeout: 120_000 },
});
