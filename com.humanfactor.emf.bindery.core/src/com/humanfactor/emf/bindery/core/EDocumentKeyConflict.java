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
import java.util.Map;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;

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
		KEEP_THEIRS,
		/**
		 * Make one of them: the first of theirs, or of mine when all are mine, takes what only the other ones of mine
		 * have, which are then dropped (06-keys.md, Combining). Where they differ, the user chooses.
		 */
		COMBINE
	}

	/**
	 * A feature the elements to combine have different values of, from {@link EDocumentConflicts#getKeyDifferences}.
	 *
	 * @param feature  the feature
	 * @param key      for a map, the key whose entries differ, and otherwise null
	 * @param elements the elements to choose from, one for each value, with the one to keep first if it has a value.
	 *                 Where {@code readOnly}, the one to keep, if it has the feature, and those whose value is lost.
	 * @param readOnly whether the value of the one to keep can't be changed, so there is nothing to choose
	 */
	public record Difference(EStructuralFeature feature, Object key, List<EObject> elements, boolean readOnly) {

		public Difference {
			elements = List.copyOf(elements);
		}
	}

	public EDocumentKeyConflict {
		keys = List.copyOf(keys);
		values = Collections.unmodifiableList(new ArrayList<>(values));
		mine = List.copyOf(mine);
		theirs = List.copyOf(theirs);
	}

	/** @return the element that {@code resolution} keeps in place of others; null for one that keeps them all */
	public EObject getKept(Resolution resolution) {
		return switch (resolution) {
		case KEEP_ALL -> null;
		case KEEP_MINE -> mine.get(0);
		case KEEP_THEIRS -> theirs.isEmpty() ? null : theirs.get(0);
		case COMBINE -> theirs.isEmpty() ? mine.get(0) : theirs.get(0);
		};
	}

	/** @return the elements that {@code resolution} drops */
	public List<EObject> getDropped(Resolution resolution) {
		return switch (resolution) {
		case KEEP_ALL -> List.of();
		case KEEP_MINE -> theirs;
		case KEEP_THEIRS -> mine;
		case COMBINE -> theirs.isEmpty() ? mine.subList(1, mine.size()) : mine;
		};
	}

	/**
	 * Checks that the elements can be resolved so, before anything is changed.
	 *
	 * @param values for {@link Resolution#COMBINE}, the element whose value to take for each of {@code differences}
	 * @throws IllegalArgumentException if mine or theirs are to be kept and all of them are mine; if one to be dropped
	 *                                  contains the one to keep; or if they are to be combined and are in a list that
	 *                                  only refers to them, or a difference is undecided
	 */
	public void check(Resolution resolution, List<Difference> differences, Map<Difference, ? extends EObject> values) {
		if (resolution == Resolution.KEEP_ALL) {
			return;
		}
		if (resolution != Resolution.COMBINE && theirs.isEmpty()) {
			throw new IllegalArgumentException("All the elements with this key are mine");
		}
		if (resolution == Resolution.COMBINE && !reference.isContainment()) {
			throw new IllegalArgumentException("Only the elements of a list that contains them can be combined");
		}
		if (reference.isContainment() && EcoreUtil.isAncestor(getDropped(resolution), getKept(resolution))) {
			throw new IllegalArgumentException("The element to keep is in one that would be deleted");
		}
		if (resolution == Resolution.COMBINE) {
			for (Difference difference : differences) {
				EObject chosen = values.get(difference);
				if (!difference.readOnly() && (chosen == null || !difference.elements().contains(chosen))) {
					throw new IllegalArgumentException(
							"Whose " + difference.feature().getName() + " to take isn't decided");
				}
			}
		}
	}
}
