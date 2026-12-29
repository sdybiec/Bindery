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

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;

import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Difference;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;

/**
 * The choices of the duplicate key dialog (SH-10, 01-base-spi.md, Deciding duplicate keys), without the widgets. A
 * duplicate has no choice until the user makes one, since equal keys don't prove that two elements are the same thing.
 */
public final class EDocumentKeyConflictChoices {

	private final List<EDocumentKeyConflict> conflicts;
	private final Function<EDocumentKeyConflict, List<Difference>> differences;
	private final Map<EDocumentKeyConflict, List<Difference>> known = new HashMap<>();
	private final Map<EDocumentKeyConflict, Resolution> choices = new LinkedHashMap<>();
	private final Map<EDocumentKeyConflict, Map<Difference, EObject>> values = new HashMap<>();

	/** Choices for {@code conflicts}, whose elements don't differ when combined. */
	public EDocumentKeyConflictChoices(List<EDocumentKeyConflict> conflicts) {
		this(conflicts, conflict -> List.of());
	}

	/** @param differences what a duplicate's elements differ in, as {@link EDocumentConflicts#getKeyDifferences} says */
	public EDocumentKeyConflictChoices(List<EDocumentKeyConflict> conflicts,
			Function<EDocumentKeyConflict, List<Difference>> differences) {
		this.conflicts = List.copyOf(conflicts);
		this.differences = differences;
	}

	/** @return the duplicates, in the order the engine listed them */
	public List<EDocumentKeyConflict> getConflicts() {
		return conflicts;
	}

	/** @return what the user chose for {@code conflict}, or null while it is undecided */
	public Resolution getChoice(EDocumentKeyConflict conflict) {
		return choices.get(conflict);
	}

	/**
	 * @return whether {@code resolution} would work for {@code conflict}. Keeping all doesn't where the key policy
	 *         never lets a duplicate be committed; keeping mine or theirs doesn't where all of them are mine; combining
	 *         doesn't in a list that only refers to its elements; and none but keeping all does where the one to keep
	 *         is inside one that would be deleted
	 */
	public boolean canChoose(EDocumentKeyConflict conflict, Resolution resolution) {
		if (resolution == Resolution.KEEP_ALL) {
			return !conflict.rejected();
		}
		if (resolution == Resolution.COMBINE) {
			if (!conflict.reference().isContainment()) {
				return false;
			}
		} else if (conflict.theirs().isEmpty()) {
			return false;
		}
		return !conflict.reference().isContainment()
				|| !EcoreUtil.isAncestor(conflict.getDropped(resolution), conflict.getKept(resolution));
	}

	/** @return whether the choice was made: it isn't where {@link #canChoose} says no */
	public boolean choose(EDocumentKeyConflict conflict, Resolution resolution) {
		if (!conflicts.contains(conflict) || !canChoose(conflict, resolution)) {
			return false;
		}
		choices.put(conflict, resolution);
		return true;
	}

	/** @return what the elements of {@code conflict} differ in, to choose or to know about before combining them */
	public List<Difference> getDifferences(EDocumentKeyConflict conflict) {
		return known.computeIfAbsent(conflict, each -> List.copyOf(differences.apply(each)));
	}

	/** @return the element whose value the user takes when combining, or null while it is undecided */
	public EObject getValue(EDocumentKeyConflict conflict, Difference difference) {
		return values.getOrDefault(conflict, Map.of()).get(difference);
	}

	/** @return whether the value was taken: it isn't where the difference has none of {@code element}'s, or no choice */
	public boolean take(EDocumentKeyConflict conflict, Difference difference, EObject element) {
		if (difference.readOnly() || !getDifferences(conflict).contains(difference)
				|| !difference.elements().contains(element)) {
			return false;
		}
		values.computeIfAbsent(conflict, each -> new LinkedHashMap<>()).put(difference, element);
		return true;
	}

	/** @return whether {@code conflict} is to be combined and the user has yet to choose a value */
	public boolean isIncomplete(EDocumentKeyConflict conflict) {
		return getChoice(conflict) == Resolution.COMBINE && getDifferences(conflict).stream()
				.anyMatch(difference -> !difference.readOnly() && getValue(conflict, difference) == null);
	}

	/** @return whether there is a choice to apply, and none lacks a value */
	public boolean canResolve() {
		return !choices.isEmpty() && conflicts.stream().noneMatch(this::isIncomplete);
	}

	/** @return the values taken for the duplicates to combine, for {@link EDocumentConflicts#resolveKeys} */
	public Map<EDocumentKeyConflict, Map<Difference, EObject>> getValues() {
		Map<EDocumentKeyConflict, Map<Difference, EObject>> taken = new LinkedHashMap<>();
		choices.forEach((conflict, resolution) -> {
			if (resolution == Resolution.COMBINE && values.containsKey(conflict)) {
				taken.put(conflict, Map.copyOf(values.get(conflict)));
			}
		});
		return taken;
	}

	/** @return the choices made, for {@link EDocumentConflicts#resolveKeys} */
	public Map<EDocumentKeyConflict, Resolution> getChoices() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(choices));
	}
}
