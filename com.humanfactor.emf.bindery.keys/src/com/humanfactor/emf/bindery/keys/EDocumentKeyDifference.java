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

import java.util.List;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;

/**
 * A feature that elements to be combined have different values of (06-keys.md, Combining), from
 * {@link EDocumentDuplicateKey#getDifferences}.
 *
 * @param feature  the feature
 * @param key      for a map, the key whose entries differ, and otherwise null
 * @param elements the elements whose values differ, one for each value, with the element to keep first if it has one.
 *                 Where {@code readOnly}, the element to keep, if it has the feature, and those whose value is lost.
 * @param readOnly whether the kept element's value can't be changed, so there is nothing to choose
 */
public record EDocumentKeyDifference(EStructuralFeature feature, Object key, List<EObject> elements, boolean readOnly) {

	public EDocumentKeyDifference {
		elements = List.copyOf(elements);
	}
}
