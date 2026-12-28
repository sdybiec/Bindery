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

import org.eclipse.emf.ecore.EObject;

/** What one read of a replica sees (REP-02). It is only valid until the reader returns. */
public interface EDocumentReplicaModel {

	/** @return the document's root element, or null if a commit deleted it */
	EObject getRoot();

	/** @return the version this read sees */
	String getVersion();

	/**
	 * @return the element's ID, the same in every version and every replica of the document; null if {@code element} isn't
	 *         in this model
	 */
	String getID(EObject element);

	/** @return the element with this ID, or null */
	EObject getElement(String id);
}
