/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core;

/**
 * Hears what happens to one open document (SPI-11). Every method does nothing by default. Methods are
 * called after the work is done, except {@link #updating}, which comes before it, on the thread that did it, which for {@link #updating}, {@link #updated},
 * {@link #locksChanged} and {@link #serverChanged} may not be the UI thread.
 *
 * @see EDocument#addListener(EDocumentListener)
 * @see EDocumentEnginesListener
 */
public interface EDocumentListener {

	/** After Save or Save As...; after Save As... the document already has its new URI. */
	default void saved(EDocument document) {
	}

	/** After Close. */
	default void closed(EDocument document) {
	}

	/**
	 * Before a shared engine brings other users' changes into the open document (SH-06): the notifications of the
	 * changed elements follow, then {@link #updated}.
	 */
	default void updating(EDocument document) {
	}

	/**
	 * After a shared engine brought other users' changes into the open document (SH-06), once the model's adapters
	 * have been notified of them.
	 */
	default void updated(EDocument document) {
	}

	/** After a shared engine committed the document's changes to its server. */
	default void committed(EDocument document) {
	}

	/**
	 * After a shared engine that reports locks learned that a lock on one of the document's elements was taken
	 * or released, by this user or another, such as CDO's (ON-02). An editor redraws its Locked by you and
	 * Locked by someone else overlays (04-icons.md) when it hears this.
	 */
	default void locksChanged(EDocument document) {
	}

	/**
	 * After a shared engine learned that its server holds changes the open document hasn't brought in, such as another
	 * user's commit, without asking for them: the document doesn't change until the user runs Update or Sync. An
	 * editor redraws its Out of date overlay (04-icons.md) when it hears this. Vellum's documents report it while
	 * connected (02-engines.md, Vellum engine, Change notification).
	 */
	default void serverChanged(EDocument document) {
	}
}
