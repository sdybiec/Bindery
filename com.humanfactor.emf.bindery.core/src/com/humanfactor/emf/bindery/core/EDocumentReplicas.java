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
 * Opens read-only copies of stored documents that follow the server (REP-01 to REP-05), for applications that only
 * read, such as a web site or a search indexer. {@link EDocumentEngine#getReplicas} returns it.
 */
public interface EDocumentReplicas {

	/**
	 * Option: a {@link java.io.File}, the folder this replica alone keeps its model in (REP-05). It is created if
	 * needed. A replica opened again with the same folder starts with the model it saved there, without the server if
	 * need be. The model isn't encrypted.
	 */
	String OPTION_FOLDER = "com.humanfactor.emf.bindery.core.replicaFolder";

	/**
	 * Option: a {@link java.time.Duration}, how long to wait for more commits after hearing of one, so that several in
	 * quick succession cause one update. 1 second by default.
	 */
	String OPTION_UPDATE_DELAY = "com.humanfactor.emf.bindery.core.replicaUpdateDelay";

	/**
	 * Opens a replica. Without a saved model, this loads the whole document from the server first.
	 * <p>
	 * It always asks the credential provider in {@code options}, {@link EDocument#OPTION_CREDENTIAL_PROVIDER}, and keeps
	 * the credentials in memory until the replica closes, to sign in again with. Use an account of its own that can only
	 * read the document.
	 *
	 * @param uri      the address of a document on the server
	 * @param options  {@link EDocument#OPTION_CREDENTIAL_PROVIDER}, {@link #OPTION_FOLDER} and
	 *                 {@link #OPTION_UPDATE_DELAY}
	 * @param listener hears of every update from the first on, or null
	 * @throws EDocumentException       EDOC-101 if the server has no such document; EDOC-102 if {@code uri} doesn't name
	 *                                  one; EDOC-201, EDOC-202 or EDOC-204 if it is stored under a metamodel version
	 *                                  other than the application's; EDOC-302 if it has no root element; EDOC-308 if the
	 *                                  folder can't be used; EDOC-501, EDOC-502, EDOC-601 or EDOC-603 if the server
	 *                                  can't be used and the folder has no model; EDOC-301 otherwise
	 * @throws IllegalArgumentException if an option has a value of the wrong type
	 */
	EDocumentReplica open(URI uri, Map<String, ?> options, EDocumentReplicaListener listener, Monitor monitor)
			throws EDocumentException;
}
