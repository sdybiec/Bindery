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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;

/**
 * Two or more elements that have the same business key, which the user has to decide before the next Commit (SH-10),
 * from {@link EDocumentConflicts#getKeyConflicts}.
 *
 * @param reference the reference whose elements are compared
 * @param owner     the element whose list they are in, or null when the whole document is compared
 * @param keys      the attributes that make up the key
 * @param values    the first element's value of each key, null for one that is unset
 * @param mine      the elements this user's uncommitted changes added, or gave this key; at least one
 * @param theirs    the elements that were committed with this key; empty when all of them are mine
 * @param rejected  whether the document's key policy never lets a duplicate be committed: keeping all of them then
 *                  leaves the user to give one another key
 */
public record EDocumentKeyConflict(EReference reference, EObject owner, List<EAttribute> keys, List<Object> values,
		List<EObject> mine, List<EObject> theirs, boolean rejected) {

	/** What to do with the elements that share a key. None is ever chosen for the user. */
	public enum Resolution {
		/** Keep every element, with the key they share. */
		KEEP_ALL,
		/** Drop theirs, and point the references to them at mine. */
		KEEP_MINE,
		/** Drop mine, and point the references to them at theirs. */
		KEEP_THEIRS
	}

	public EDocumentKeyConflict {
		keys = List.copyOf(keys);
		values = Collections.unmodifiableList(new ArrayList<>(values));
		mine = List.copyOf(mine);
		theirs = List.copyOf(theirs);
	}
}
