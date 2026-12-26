/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.keys;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.emf.ecore.EObject;

/**
 * Two or more elements of one reference that have the same key, from {@link EDocumentKeyCheck}.
 *
 * @param policy   the policy they break, with the reference and its keys
 * @param owner    the element whose list they are in, or null when the whole document was compared
 * @param values   the first element's value of each key, null for one that is unset. The others' may be written
 *                 differently, where the policy's comparison lets them.
 * @param elements the elements, in the document's order
 */
public record EDocumentDuplicateKey(EDocumentKeyPolicy policy, EObject owner, List<Object> values,
		List<EObject> elements) {

	public EDocumentDuplicateKey {
		values = Collections.unmodifiableList(new ArrayList<>(values));
		elements = List.copyOf(elements);
	}
}
