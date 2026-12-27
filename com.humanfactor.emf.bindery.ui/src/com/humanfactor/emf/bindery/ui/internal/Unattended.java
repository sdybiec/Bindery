/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.internal;

/**
 * Marks work the user didn't start, such as listing a document's history as its editor opens. It must not ask the user
 * to sign in: an engine asks while it holds its lock, on the thread doing the work, so if the UI thread were waiting for
 * that lock, neither would go on.
 */
public final class Unattended {

	private static final ThreadLocal<Boolean> ACTIVE = new ThreadLocal<>();

	private Unattended() {
	}

	/** Runs {@code work} on this thread, giving no credentials (SH-07): a server that needs them fails with EDOC-501. */
	public static void run(Runnable work) {
		Boolean before = ACTIVE.get();
		ACTIVE.set(Boolean.TRUE);
		try {
			work.run();
		} finally {
			if (before == null) {
				ACTIVE.remove();
			}
		}
	}

	/** @return whether this thread is doing such work */
	public static boolean isActive() {
		return ACTIVE.get() != null;
	}
}
