/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.dialogs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;

import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.Resolution;

/**
 * The choices of the conflict dialog (SH-09, 01-base-spi.md, Resolving conflicts), without the widgets: one
 * {@link Resolution} per element in conflict, {@link Resolution#KEEP_MINE} until the user chooses otherwise.
 * Elements resolved together ({@link EDocumentConflict#linked()}) always share a choice, so choosing for one chooses
 * for all of them; and a set holding an element another user deleted can only be {@link Resolution#KEEP_THEIRS}.
 */
public final class EDocumentConflictChoices {

	private final List<EDocumentConflict> conflicts;
	private final Map<EObject, Set<EObject>> together = new LinkedHashMap<>();
	private final Map<EObject, Resolution> choices = new LinkedHashMap<>();

	public EDocumentConflictChoices(List<EDocumentConflict> conflicts) {
		this.conflicts = List.copyOf(conflicts);
		for (EDocumentConflict conflict : this.conflicts) {
			together.put(conflict.element(), new LinkedHashSet<>(Set.of(conflict.element())));
		}
		// Join each element's set with its linked elements' sets, so the sets are closed whichever way the engine
		// reports the links.
		for (EDocumentConflict conflict : this.conflicts) {
			for (EObject other : conflict.linked()) {
				Set<EObject> mine = together.get(conflict.element());
				Set<EObject> theirs = together.get(other);
				if (theirs != null && theirs != mine) {
					mine.addAll(theirs);
					for (EObject member : theirs) {
						together.put(member, mine);
					}
				}
			}
		}
		for (EDocumentConflict conflict : this.conflicts) {
			choices.put(conflict.element(), canKeepMine(conflict.element()) ? Resolution.KEEP_MINE : Resolution.KEEP_THEIRS);
		}
	}

	/** @return the conflicts, in the order the engine listed them */
	public List<EDocumentConflict> getConflicts() {
		return conflicts;
	}

	/** @return {@code element}'s current choice, or null if it isn't in conflict */
	public Resolution getChoice(EObject element) {
		return choices.get(element);
	}

	/** @return the other elements in conflict that share {@code element}'s choice; empty when it is chosen alone */
	public List<EObject> getTogether(EObject element) {
		Set<EObject> set = together.get(element);
		if (set == null) {
			return List.of();
		}
		List<EObject> others = new ArrayList<>(set);
		others.remove(element);
		return Collections.unmodifiableList(others);
	}

	/** @return whether mine can be kept for {@code element}: no element sharing its choice was deleted by another user */
	public boolean canKeepMine(EObject element) {
		Set<EObject> set = together.get(element);
		if (set == null) {
			return false;
		}
		for (EDocumentConflict conflict : conflicts) {
			if (conflict.deleted() && set.contains(conflict.element())) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Chooses {@code resolution} for {@code element} and the elements that share its choice.
	 *
	 * @return whether the choice was made: {@link Resolution#KEEP_MINE} isn't, where {@link #canKeepMine} says no
	 */
	public boolean choose(EObject element, Resolution resolution) {
		Set<EObject> set = together.get(element);
		if (set == null || resolution == Resolution.KEEP_MINE && !canKeepMine(element)) {
			return false;
		}
		for (EObject member : set) {
			choices.put(member, resolution);
		}
		return true;
	}

	/** Chooses {@code resolution} for every element, leaving theirs where mine can't be kept. */
	public void chooseAll(Resolution resolution) {
		for (EObject element : choices.keySet()) {
			choose(element, resolution);
		}
	}

	/** @return the choices, for {@link com.humanfactor.emf.bindery.core.EDocumentConflicts#resolve} */
	public Map<EObject, Resolution> getChoices() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(choices));
	}
}
