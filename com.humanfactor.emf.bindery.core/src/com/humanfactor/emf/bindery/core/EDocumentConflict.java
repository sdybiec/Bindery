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

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;

/**
 * One element in conflict (SH-09), from {@link EDocumentConflicts#getConflicts}: another user committed a change to
 * it while this user's change to it was uncommitted.
 *
 * @param element   the element, with this user's values
 * @param deleted   whether the other user deleted it; then it can only be {@link Resolution#KEEP_THEIRS}
 * @param features  each feature both users changed, with both values; empty when they changed different features
 * @param linked    the other elements in conflict that are resolved together with this one, because one change of
 *                  the other user's conflicts with changes to each of them; choosing {@link Resolution#KEEP_THEIRS}
 *                  for any of them keeps theirs for all. Empty when the element is resolved alone, as on engines
 *                  that resolve every element alone.
 */
public record EDocumentConflict(EObject element, boolean deleted, List<FeatureConflict> features, Set<EObject> linked) {

	public EDocumentConflict {
		features = List.copyOf(features);
		linked = Collections.unmodifiableSet(new LinkedHashSet<>(linked));
	}

	/** An element resolved alone. */
	public EDocumentConflict(EObject element, boolean deleted, List<FeatureConflict> features) {
		this(element, deleted, features, Set.of());
	}

	/**
	 * A feature both users changed.
	 *
	 * @param mine   this user's value: for a many-valued feature a list, and elements for references
	 * @param theirs the other user's value, the same way
	 */
	public record FeatureConflict(EStructuralFeature feature, Object mine, Object theirs) {
	}

	/** How to resolve one element's conflict. */
	public enum Resolution {
		/** Drop this user's changes to the element and keep the other user's. */
		KEEP_THEIRS,
		/**
		 * Take the other user's changes, then apply this user's again on top: where both changed a feature, this
		 * user's value wins, and elsewhere both changes stay.
		 */
		KEEP_MINE
	}
}
