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

import java.util.List;

import org.eclipse.emf.common.util.URI;

/**
 * Decides what happens to the documents that a document being stored on a shared engine links to, when they are
 * outside its project (DIR-05, EDOC-804). The caller passes one with {@link #OPTION_LINK_HANDLER} to New, Save,
 * Save As..., Save On... or Share. Without one, the {@link EDocumentWarningHandler} gets EDOC-804, where Continue
 * means {@link Decision#LEAVE_OUT}; without either, the action fails with EDOC-804 and stores nothing.
 * <p>
 * The engine calls the handler on the thread running the action. A handler that shows a dialog must switch to the UI
 * thread itself.
 */
@FunctionalInterface
public interface EDocumentLinkHandler {

	/** Option key: the handler to ask. */
	String OPTION_LINK_HANDLER = "com.humanfactor.emf.bindery.core.linkHandler";

	/** The answer to EDOC-804. */
	enum Decision {
		/** Store copies of the documents that can be added too, and point the links at the copies. */
		ADD,
		/** Store the document without its links to them. */
		LEAVE_OUT,
		/** Store nothing; the action fails with EDOC-804. */
		CANCEL
	}

	/**
	 * @param question  EDOC-804, ready to show the user
	 * @param documents the linked documents, including those they link to in turn
	 * @return the decision; {@link Decision#ADD} when no document {@linkplain LinkedDocument#canBeAdded() can be
	 *         added} counts as {@link Decision#CANCEL}
	 */
	Decision handle(EDocumentDiagnostic question, List<LinkedDocument> documents);

	/**
	 * A linked document outside the project.
	 *
	 * @param source  where it is now
	 * @param target  the address its copy would get, or {@code null} if it can't be added
	 * @param problem why this document can't be added, as a sentence for the user; {@code null} if it can, or if the
	 *                engine can't add any
	 */
	record LinkedDocument(URI source, URI target, String problem) {

		/** @return whether {@link Decision#ADD} adds this document */
		public boolean canBeAdded() {
			return target != null;
		}
	}
}
