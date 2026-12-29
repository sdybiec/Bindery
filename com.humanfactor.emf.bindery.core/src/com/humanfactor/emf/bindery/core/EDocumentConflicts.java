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
 * Conflicts between this user's uncommitted changes and other users' commits (SH-09), and elements that share a
 * business key (SH-10), from {@link EDocument#getConflicts}.
 */
public interface EDocumentConflicts {

	/** @return each element in conflict now, in no particular order; empty when there are none */
	List<EDocumentConflict> getConflicts();

	/**
	 * Resolves every conflict at once: each element as {@code choices} says, and
	 * {@link EDocumentConflict.Resolution#KEEP_MINE} for one it doesn't name. This user's changes to elements not
	 * in conflict are kept. The changes stay uncommitted, and the command stack is emptied, as by Rollback.
	 *
	 * @throws IllegalArgumentException if an element another user deleted is to be kept as mine
	 * @throws EDocumentException       EDOC-701 if other users' commits kept arriving while resolving; EDOC-602 if
	 *                                  the server can't be reached
	 */
	void resolve(Map<? extends EObject, EDocumentConflict.Resolution> choices, Monitor monitor)
			throws EDocumentException;

	/**
	 * The elements that share a key and have to be decided before the next Commit (SH-10). An Update or Sync that
	 * fails with EDOC-702, a Commit that fails with EDOC-708, and {@link #resolve} find them. Changing a key takes
	 * them off the list, as deciding does.
	 *
	 * @return the duplicates to decide now; empty when there are none, and on engines that don't check keys
	 */
	default List<EDocumentKeyConflict> getKeyConflicts() {
		return List.of();
	}

	/**
	 * What the elements of a duplicate differ in, for the user to choose before they are combined (06-keys.md,
	 * Combining).
	 *
	 * @param conflict one of {@link #getKeyConflicts}
	 * @return the differences, in the order of the features; empty if there are none, if the list only refers to its
	 *         elements, or if {@code conflict} isn't listed any more
	 */
	default List<EDocumentKeyConflict.Difference> getKeyDifferences(EDocumentKeyConflict conflict) {
		return List.of();
	}

	/**
	 * Decides duplicates, as {@link #resolveKeys(Map, Map)} does. Those that differ in something that can be chosen
	 * can't be combined this way.
	 */
	default void resolveKeys(Map<EDocumentKeyConflict, EDocumentKeyConflict.Resolution> choices) {
		resolveKeys(choices, Map.of());
	}

	/**
	 * Decides duplicates, each as {@code choices} says; one it doesn't name stays to be decided. The change is one
	 * command on the document's stack, so Undo takes it back, and it stays uncommitted. It doesn't need the server.
	 * Combining can bring together elements inside those combined that share a key: they are listed next.
	 *
	 * @param choices what to do with each of {@link #getKeyConflicts}
	 * @param values  for a duplicate to combine, the element whose value to take for each of its
	 *                {@link #getKeyDifferences} that isn't read-only
	 * @throws IllegalArgumentException if a choice can't be carried out, as {@link EDocumentKeyConflict#check} says;
	 *                                  nothing is changed
	 */
	default void resolveKeys(Map<EDocumentKeyConflict, EDocumentKeyConflict.Resolution> choices,
			Map<EDocumentKeyConflict, ? extends Map<EDocumentKeyConflict.Difference, EObject>> values) {
		if (!choices.isEmpty()) {
			throw new IllegalArgumentException("There are no duplicates to decide");
		}
	}
}
