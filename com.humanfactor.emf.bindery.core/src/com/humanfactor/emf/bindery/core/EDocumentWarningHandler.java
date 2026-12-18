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

import java.util.Map;

/**
 * Answers warnings partway through an action (03-errors.md, Answering warnings). The caller passes one
 * with the {@link EDocument#OPTION_WARNING_HANDLER} option. When an engine meets a warning, such as
 * EDOC-103 or EDOC-403, it calls the handler before changing anything; Continue carries on with the
 * action, and Cancel stops it with nothing changed. Without a handler, every warning cancels.
 * <p>
 * The engine calls the handler on the thread running the action. A handler that shows a dialog must
 * switch to the UI thread itself.
 */
@FunctionalInterface
public interface EDocumentWarningHandler {

	/** The answer to a warning. */
	enum Decision {
		/** Carry on with the action. */
		CONTINUE,
		/** Stop the action and change nothing; the action fails with the warning's code. */
		CANCEL
	}

	/** A handler that cancels every warning: the behavior when the caller passes none. */
	EDocumentWarningHandler CANCEL_ALL = warning -> Decision.CANCEL;

	/** A handler that continues past every warning, for batch jobs that have already decided. */
	EDocumentWarningHandler CONTINUE_ALL = warning -> Decision.CONTINUE;

	/**
	 * @param warning a diagnostic with {@link EDocumentError.Severity#WARNING} severity; its message and
	 *                recovery are ready to show the user
	 * @return whether the action continues
	 */
	Decision handle(EDocumentDiagnostic warning);

	/**
	 * For engines: asks the handler in {@code options} about {@code warning}, and returns if the answer is
	 * Continue.
	 *
	 * @throws EDocumentException carrying {@code warning} if the answer is Cancel or there is no handler
	 * @throws IllegalArgumentException if {@code warning} is not a warning
	 */
	static void confirm(Map<String, ?> options, EDocumentDiagnostic warning) throws EDocumentException {
		if (warning.getError().getSeverity() != EDocumentError.Severity.WARNING) {
			throw new IllegalArgumentException(warning.getError().getCode() + " is not a warning");
		}
		Object value = options == null ? null : options.get(EDocument.OPTION_WARNING_HANDLER);
		EDocumentWarningHandler handler = value instanceof EDocumentWarningHandler h ? h : CANCEL_ALL;
		if (handler.handle(warning) != Decision.CONTINUE) {
			throw new EDocumentException(warning);
		}
	}
}
