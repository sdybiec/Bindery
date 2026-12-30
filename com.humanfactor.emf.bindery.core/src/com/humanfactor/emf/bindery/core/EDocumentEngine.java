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
import org.eclipse.emf.ecore.EObject;

/**
 * A persistence engine: an implementation of the base SPI on one storage technology (00-overview.md).
 * Implementations are named {@code <Engine>DocumentEngine}, such as {@code XmiDocumentEngine}, and
 * register their URI schemes with the {@code com.humanfactor.emf.bindery.core.engines} extension point or
 * {@link EDocumentEngines#register}.
 */
public interface EDocumentEngine {

	/** @return the engine's short ID: {@code xmi}, {@code vellum}, {@code emfstore} or {@code cdo} */
	String getId();

	/** @return the engine's name in messages, such as "CDO"; fills {@code {engine}} in EDOC-102 */
	String getName();

	/**
	 * @return whether {@code uri} is a valid document address for this engine (SPI-02); for example
	 *         the XMI engine takes {@code platform:/resource} but not {@code platform:/plugin}
	 */
	boolean canHandle(URI uri);

	/** @return the hierarchical namespace of the documents this engine stores (SPI-01) */
	EDocumentNamespace getNamespace();

	/** @return administration of the documents this engine stores on a server (ADM-01, ADM-02), or null if it offers none */
	default EDocumentAdministration getAdministration() {
		return null;
	}

	/** @return read-only copies in memory of the documents this engine stores, which follow the server (REP-01), or null if it offers none */
	default EDocumentReplicas getReplicas() {
		return null;
	}

	/**
	 * @return the attachment content stored with the document at {@code uri} (FS-04), without opening it, for copying
	 *         the document (DIR-05); or null if this engine doesn't offer it
	 */
	default EDocumentAttachments getStoredAttachments(URI uri) {
		return null;
	}

	/**
	 * @param uri the address of a resource
	 * @return the address of the document it belongs to: another one if the engine stores a document in several
	 *         resources and {@code uri} is a part, otherwise {@code uri}
	 */
	default URI getDocumentUri(URI uri) {
		return uri;
	}

	/**
	 * Where an element is stored.
	 *
	 * @param document the document's address
	 * @param root     the document's root element, which contains the element
	 */
	record Location(URI document, EObject root) {
	}

	/**
	 * Finds the document an element is in, for an engine whose documents share a resource, so that the resource's
	 * address doesn't tell (DIR-03).
	 *
	 * @return where {@code element} is; or null if it isn't in this engine's documents, or its resource is its document
	 */
	default Location locate(EObject element) {
		return null;
	}

	/** @return the name of the document at {@code uri} for messages and titles */
	default String getDisplayName(URI uri) {
		return EDocumentNames.displayName(uri);
	}

	/** New (SPI-03): creates a document at {@code uri} holding {@code root}, and opens it. */
	EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/** Open (SPI-03): opens the document at {@code uri}. */
	EDocument open(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;
}
