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

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;

/**
 * Looks after the documents an engine stores on a server, without opening them (ADM-01, ADM-02, ADM-04).
 * {@link EDocumentEngine#getAdministration} returns it.
 * <p>
 * Each call takes the URI of a document: another address of the engine's fails with EDOC-102, and a document the
 * server doesn't have with EDOC-101. The options are those of Open, such as
 * {@link EDocument#OPTION_CREDENTIAL_PROVIDER}. Every call needs the server and fails with EDOC-601 without it. The
 * server decides who may do what, and its refusal is EDOC-502.
 */
public interface EDocumentAdministration {

	/** Reads a document's details from the server (ADM-01). */
	EDocumentDetails getDetails(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * Deletes a document from the server for everyone (ADM-02). This can't be undone.
	 * <p>
	 * It asks the warning handler in {@code options} first (EDOC-110), and without one deletes nothing. The user's own
	 * local copy goes too, unless it has changes the server never got. Other users aren't asked: an open document of
	 * theirs, and what they can still do with it, depends on the engine.
	 *
	 * @throws EDocumentException EDOC-105 if the document is open; EDOC-110 if the handler cancels or there is none;
	 *                            EDOC-111 if the server didn't delete it; EDOC-101, EDOC-102, EDOC-501, EDOC-502,
	 *                            EDOC-601 or EDOC-603 as for every call
	 */
	void delete(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;
}
