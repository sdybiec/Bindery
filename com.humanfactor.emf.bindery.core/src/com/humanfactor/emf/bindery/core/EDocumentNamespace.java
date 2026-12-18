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
 * The hierarchical, directory-like structure an engine uses to name and find documents (SPI-01).
 * The XMI engine's namespace is the file system's directory tree; shared engines also hold blobs and
 * document metadata in it (SH-04).
 */
public interface EDocumentNamespace {

	/** @return the top-level containers, such as workspace projects or repository roots */
	List<URI> getRoots() throws EDocumentException;

	/** @return the containers and documents directly inside {@code container} */
	List<URI> getChildren(URI container) throws EDocumentException;

	/** @return whether {@code uri} names a container rather than a document */
	boolean isContainer(URI uri) throws EDocumentException;

	/** @return whether anything exists at {@code uri} */
	boolean exists(URI uri) throws EDocumentException;
}
