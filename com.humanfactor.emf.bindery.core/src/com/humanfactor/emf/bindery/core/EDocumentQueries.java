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
 * Queries run on the server (ON-05), from {@link EDocument#getQueries}: finding a document's elements without loading
 * the rest.
 */
public interface EDocumentQueries {

	/**
	 * Runs an OCL expression on the server, as the document is seen: on its branch or past commit (ON-06), with its
	 * uncommitted changes.
	 *
	 * @param expression an OCL expression, such as {@code Issue.allInstances()->select(i | i.title.startsWith(t))}
	 * @param context    an element of the document, which the expression sees as {@code self}, or null for none
	 * @param parameters the values of the variables the expression names, by name; may be empty
	 * @return the elements of the document the expression evaluates to, in no particular order; elements of other
	 *         documents, and results that aren't elements, are left out
	 * @throws EDocumentException EDOC-306 if the server can't parse or evaluate the expression, or doesn't run OCL
	 *                            queries; EDOC-602 if the server can't be reached
	 */
	List<EObject> query(String expression, EObject context, Map<String, ?> parameters, Monitor monitor)
			throws EDocumentException;
}
