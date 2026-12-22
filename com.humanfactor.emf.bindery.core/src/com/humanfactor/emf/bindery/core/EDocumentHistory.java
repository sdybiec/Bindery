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
import java.util.Map;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.ecore.EObject;

/**
 * A document's past commits (ON-06), from {@link EDocument#getHistory}: listing them, and opening the document as
 * any of them left it.
 */
public interface EDocumentHistory {

	/**
	 * @return each commit that added, changed or deleted an element of the document, newest first: on the
	 *         document's branch and, before that branch was created, on the branches it came from
	 * @throws EDocumentException EDOC-602 (CDO) or EDOC-601 (EMFStore, Vellum) if the server can't
	 *                            be reached
	 */
	List<EDocumentCommit> getCommits(Monitor monitor) throws EDocumentException;

	/**
	 * @return each commit that added or changed {@code element} itself, not its contents, newest first; empty for an
	 *         element not in the document
	 * @throws EDocumentException EDOC-602 (CDO) or EDOC-601 (EMFStore, Vellum) if the server can't
	 *                            be reached
	 */
	List<EDocumentCommit> getCommits(EObject element, Monitor monitor) throws EDocumentException;

	/**
	 * @return the document's elements that {@code commit} added or changed, as they are now; elements deleted since
	 *         are left out
	 * @throws EDocumentException EDOC-602 (CDO) or EDOC-601 (EMFStore, Vellum) if the server can't
	 *                            be reached
	 */
	List<EObject> getChanged(EDocumentCommit commit, Monitor monitor) throws EDocumentException;

	/**
	 * Opens a second document, read-only (SPI-03), showing the model as {@code commit} left it. The caller closes it.
	 *
	 * @param commit  one of {@link #getCommits}
	 * @param options as for Open; {@link EDocument#OPTION_READ_ONLY} is implied
	 * @throws EDocumentException EDOC-602 (CDO) or EDOC-601 (EMFStore, Vellum) if the server can't
	 *                            be reached
	 */
	EDocument open(EDocumentCommit commit, Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * @param element an element of this document, or of a document opened on the same model ({@link #open})
	 * @param other   this document, or one {@link #open} returned
	 * @return the element of {@code other} with the same identity as {@code element}, or null if it has none there
	 */
	EObject getCounterpart(EObject element, EDocument other);
}
