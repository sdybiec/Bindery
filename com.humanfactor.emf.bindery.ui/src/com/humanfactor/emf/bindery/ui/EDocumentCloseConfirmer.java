/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui;

import com.humanfactor.emf.bindery.core.EDocument;

/**
 * Asks what to do with a document's unsaved changes when it closes, for {@link EDocumentActions}
 * (01-base-spi.md, Prompts; 02-engines.md, Closing with unsaved changes). The Eclipse version asks in a
 * dialog; tests and headless code give a fixed answer.
 */
@FunctionalInterface
public interface EDocumentCloseConfirmer {

	/** The user's answer. */
	enum Answer {
		/** Save the changes, then close. */
		SAVE,
		/** Discard the changes, then close. */
		DISCARD,
		/** Keep the document open with its changes. */
		CANCEL
	}

	/** @return what to do with {@code document}'s unsaved changes */
	Answer confirm(EDocument document);
}
