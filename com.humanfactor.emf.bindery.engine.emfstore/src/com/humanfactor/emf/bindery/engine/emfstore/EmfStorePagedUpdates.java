/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import org.eclipse.emf.emfstore.client.ESPagedUpdateConfig;

/**
 * Update and Checkout fetch the server's changes in pages of at most {@value #CHANGES_PER_PAGE} operations, so a
 * large change set doesn't arrive in one message (OFF-07; 02-engines.md, EMFStore engine, Large models).
 */
public final class EmfStorePagedUpdates implements ESPagedUpdateConfig {

	/** The most operations one page brings. */
	public static final int CHANGES_PER_PAGE = 10_000;

	@Override
	public boolean isEnabled() {
		return true;
	}

	@Override
	public int getNumberOfAllowedChanges() {
		return CHANGES_PER_PAGE;
	}
}
