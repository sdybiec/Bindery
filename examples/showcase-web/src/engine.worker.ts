// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// Vellum's offline engine (the J2CL merge core) in a classic Web Worker, as @emf-vellum/client runs it.
import { defaultWorkerEnv, runMergeCoreWorker, type WorkerScope } from "@emf-vellum/client";

const scope = self as unknown as WorkerScope;
runMergeCoreWorker(scope, defaultWorkerEnv(scope));
