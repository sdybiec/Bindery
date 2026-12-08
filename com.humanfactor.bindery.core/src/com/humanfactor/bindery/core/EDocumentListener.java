/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.bindery.core;

/**
 * Hears what happens to one open document (SPI-11). Every method does nothing by default. Methods are
 * called after the work is done, on the thread that did it, which for {@link #updated} may not be the
 * UI thread.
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

	/** After a shared engine brought other users' changes into the open document (SH-06). */
	default void updated(EDocument document) {
	}

	/** After a shared engine committed the document's changes to its server. */
	default void committed(EDocument document) {
	}
}
