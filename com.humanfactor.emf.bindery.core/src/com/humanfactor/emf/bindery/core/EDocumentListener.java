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

import java.util.Collection;

import org.eclipse.emf.ecore.EObject;

/**
 * Hears what happens to one open document (SPI-11). Every method does nothing by default. Methods are
 * called after the work is done, except {@link #updating}, which comes before it, on the thread that did it, which for {@link #updating}, {@link #updated},
 * {@link #locksChanged}, {@link #serverChanged} and {@link #deleted} may not be the UI thread.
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

	/**
	 * After a shared engine learned that another user deleted the open document from its server and the deletion
	 * emptied it, as on CDO: it has no root element any more, and changes that weren't committed are lost. The
	 * document stays open until it is closed; Save fails with EDOC-101. Comes after the {@link #updated} of the same
	 * change (02-engines.md, CDO engine, Deleted by another user).
	 */
	default void deleted(EDocument document) {
	}

	/**
	 * After a shared engine whose documents need their server, such as CDO's, lost the connection to it, or connected
	 * again and brought in what other users changed meanwhile: {@link EDocument#isConnected()} says which. An editor
	 * redraws its Disconnected overlay (04-icons.md) when it hears this.
	 */
	default void connectionChanged(EDocument document) {
	}

	/**
	 * After the connection was lost and is back, the user doesn't have the locks on {@code elements} any more, because
	 * another user changed, deleted or locked them meanwhile, as on CDO. {@link EDocument#getLocks()} says who has a
	 * lock now. The engine took the user's other locks again (02-engines.md, CDO engine, Watching the connection).
	 */
	default void locksLost(EDocument document, Collection<? extends EObject> elements) {
	}
}
