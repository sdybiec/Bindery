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

import java.time.Instant;
import java.util.Map;

/**
 * Decides what happens to edits of a document that were never saved, because the program ended without closing it
 * (EDOC-409). The caller passes one with {@link #OPTION_RECOVERY_HANDLER} to Open, along with
 * {@link EDocument#OPTION_RECOVERY_FOLDER}. Without one, the {@link EDocumentWarningHandler} gets EDOC-409, where
 * Continue means {@link Decision#RESTORE}; without either, Open fails with EDOC-409 and the edits stay where they are.
 * <p>
 * The engine calls the handler on the thread running Open. A handler that shows a dialog must switch to the UI thread
 * itself.
 */
@FunctionalInterface
public interface EDocumentRecoveryHandler {

	/** Option key: the handler to ask. */
	String OPTION_RECOVERY_HANDLER = "com.humanfactor.emf.bindery.core.recoveryHandler";

	/** The answer to EDOC-409. */
	enum Decision {
		/** Open the document with the edits as unsaved changes. */
		RESTORE,
		/** Delete the edits, and open the document as it was last saved. */
		DISCARD,
		/** Open nothing and keep the edits; Open fails with EDOC-409. */
		CANCEL
	}

	/**
	 * @param question EDOC-409, ready to show the user
	 * @param time     when the edits were last kept
	 * @return the decision
	 */
	Decision handle(EDocumentDiagnostic question, Instant time);

	/**
	 * For engines: asks the handler in {@code options}, or else its warning handler.
	 *
	 * @throws EDocumentException carrying {@code question} if there is only a warning handler, which cancels, or none
	 */
	static Decision ask(Map<String, ?> options, EDocumentDiagnostic question, Instant time) throws EDocumentException {
		if (options != null && options.get(OPTION_RECOVERY_HANDLER) instanceof EDocumentRecoveryHandler handler) {
			return handler.handle(question, time);
		}
		EDocumentWarningHandler.confirm(options, question);
		return Decision.RESTORE;
	}
}
