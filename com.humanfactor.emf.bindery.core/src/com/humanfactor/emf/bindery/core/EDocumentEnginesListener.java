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
 * Hears about every document made through one {@link EDocumentEngines} registry (SPI-11): by New, Open,
 * Open From... or Save On.... Every method does nothing by default and is called after the work is done,
 * on the thread that did it.
 *
 * @see EDocumentEngines#addListener(EDocumentEnginesListener)
 */
public interface EDocumentEnginesListener {

	/** After New, or after Save On... made {@code document}, its target. */
	default void created(EDocument document) {
	}

	/** After Open or Open From.... */
	default void opened(EDocument document) {
	}

	/** After a document this registry created or opened closed. */
	default void closed(EDocument document) {
	}
}
