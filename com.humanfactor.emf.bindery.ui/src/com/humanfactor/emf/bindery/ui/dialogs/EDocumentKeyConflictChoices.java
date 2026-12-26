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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.ecore.util.EcoreUtil;

import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;

/**
 * The choices of the duplicate key dialog (SH-10, 01-base-spi.md, Deciding duplicate keys), without the widgets. A
 * duplicate has no choice until the user makes one, since equal keys don't prove that two elements are the same thing.
 */
public final class EDocumentKeyConflictChoices {

	private final List<EDocumentKeyConflict> conflicts;
	private final Map<EDocumentKeyConflict, Resolution> choices = new LinkedHashMap<>();

	public EDocumentKeyConflictChoices(List<EDocumentKeyConflict> conflicts) {
		this.conflicts = List.copyOf(conflicts);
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
	 *         never lets a duplicate be committed; keeping mine or theirs doesn't where all of them are mine, or where
	 *         the one to keep is inside one that would be deleted
	 */
	public boolean canChoose(EDocumentKeyConflict conflict, Resolution resolution) {
		if (resolution == Resolution.KEEP_ALL) {
			return !conflict.rejected();
		}
		if (conflict.theirs().isEmpty()) {
			return false;
		}
		boolean mine = resolution == Resolution.KEEP_MINE;
		return !conflict.reference().isContainment()
				|| !EcoreUtil.isAncestor(mine ? conflict.theirs() : conflict.mine(),
						(mine ? conflict.mine() : conflict.theirs()).get(0));
	}

	/** @return whether the choice was made: it isn't where {@link #canChoose} says no */
	public boolean choose(EDocumentKeyConflict conflict, Resolution resolution) {
		if (!conflicts.contains(conflict) || !canChoose(conflict, resolution)) {
			return false;
		}
		choices.put(conflict, resolution);
		return true;
	}

	/** @return the choices made, for {@link com.humanfactor.emf.bindery.core.EDocumentConflicts#resolveKeys} */
	public Map<EDocumentKeyConflict, Resolution> getChoices() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(choices));
	}
}
