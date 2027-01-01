/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOChangeSet;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;

/**
 * A state of the repository's elements: those at a point of a branch, except for the ones that a merge changed. A merge
 * of branches (ON-06) is worked out as such states, and only its result is applied to the document.
 */
final class CdoStates {

	private final CDOBranchPoint point;
	private final Function<CDOID, InternalCDORevision> there;
	private final Map<CDOID, InternalCDORevision> read;
	/** The elements that differ from the point's; null for one that is deleted. */
	private final Map<CDOID, InternalCDORevision> changed;

	private CdoStates(CDOBranchPoint point, Function<CDOID, InternalCDORevision> there,
			Map<CDOID, InternalCDORevision> read, Map<CDOID, InternalCDORevision> changed) {
		this.point = point;
		this.read = read;
		this.there = there;
		this.changed = changed;
	}

	static CdoStates at(CDORevisionManager revisions, CDOBranchPoint point) {
		Map<CDOID, InternalCDORevision> read = new HashMap<>();
		return new CdoStates(point, id -> {
			if (!read.containsKey(id)) {
				read.put(id, (InternalCDORevision) revisions.getRevision(id, point, CDORevision.UNCHUNKED,
						CDORevision.DEPTH_NONE, true));
			}
			return read.get(id);
		}, read, Map.of());
	}

	/** @return the revision of the element with {@code id}, or null if there is none */
	InternalCDORevision get(CDOID id) {
		return changed.containsKey(id) ? changed.get(id) : there.apply(id);
	}

	/** Takes what the server has at the point for the element with {@code id}; null if there is none. */
	void learn(CDOID id, InternalCDORevision revision) {
		read.put(id, revision);
	}

	CDOBranchPoint point() {
		return point;
	}

	/** @return the elements that may differ from those at the point */
	Set<CDOID> changed() {
		return changed.keySet();
	}

	/** @return this state with {@code revisions} instead of what it has; null for an element that is deleted */
	CdoStates with(Map<CDOID, InternalCDORevision> revisions) {
		Map<CDOID, InternalCDORevision> all = new LinkedHashMap<>(changed);
		all.putAll(revisions);
		return new CdoStates(point, there, read, all);
	}

	/** @return what leads from this state to another, for the elements with {@code ids} */
	CDOChangeSet changes(CdoStates to, Set<CDOID> ids) {
		return CDORevisionUtil.createChangeSet(point, to.point,
				CDORevisionUtil.createChangeSetData(ids, this::get, to::get));
	}

	/**
	 * Makes the changes that lead from one state to another in this one, by the rules of {@link CdoResolution}.
	 *
	 * @param ids    the elements that may differ between {@code from} and {@code to}
	 * @param theirs whether this state's value of a feature is kept, or its place of an element if the feature is null
	 */
	CdoStates plus(CdoStates from, CdoStates to, Collection<CDOID> ids,
			BiPredicate<CDOID, EStructuralFeature> theirs) {
		Map<CDOID, InternalCDORevision> added = new LinkedHashMap<>();
		Map<CDOID, InternalCDORevision> changes = new LinkedHashMap<>();
		Set<CDOID> deleted = new LinkedHashSet<>();
		for (CDOID id : ids) {
			InternalCDORevision before = from.get(id);
			InternalCDORevision after = to.get(id);
			if (after == null) {
				if (before != null) {
					deleted.add(id);
				}
			} else if (before == null && get(id) == null) {
				added.put(id, after);
			} else if (before == null || !after.compare(before).isEmpty()) {
				changes.put(id, after);
			}
		}
		// An element that both states have gained is one that this state has: the changes to it start there.
		Function<CDOID, InternalCDORevision> origin = id -> from.get(id) != null ? from.get(id) : get(id);
		CdoResolution resolution = new CdoResolution(new CdoResolution.Mine(added, changes, deleted), theirs, origin,
				this::get, (id, holder) -> from.get(id));
		Map<CDOID, InternalCDORevision> result = new LinkedHashMap<>(resolution.changed());
		resolution.added().forEach(each -> result.put(each.getID(), each));
		resolution.deleted().forEach(id -> result.put(id, null));
		return with(result);
	}

	/**
	 * Brings back elements that this state lacks, with what they contain.
	 *
	 * @param before has the elements, and is what this state was made from
	 * @param mine   lacks those that the user deleted, which stay deleted
	 */
	CdoStates keeping(Collection<CDOID> elements, CdoStates before, CdoStates mine) {
		Set<CDOID> back = new LinkedHashSet<>();
		for (CDOID id : elements) {
			keep(id, before, mine, back);
		}
		for (CDOID id : List.copyOf(back)) {
			for (CDOID at = holder(before.get(id)); at != null && get(at) == null && back.add(at);) {
				at = holder(before.get(at));
			}
		}
		Map<CDOID, InternalCDORevision> revisions = new LinkedHashMap<>();
		Set<CDOID> holders = new LinkedHashSet<>(back);
		for (CDOID id : back) {
			CDOID holder = holder(before.get(id));
			if (holder != null) {
				holders.add(holder);
			}
		}
		for (CDOID id : holders) {
			InternalCDORevision old = before.get(id);
			InternalCDORevision revision = (back.contains(id) ? old : get(id)).copy();
			for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures()) {
				if (!(feature instanceof EReference reference) || reference.isContainer()) {
					continue;
				}
				if (back.contains(id)) {
					retain(revision, reference, value -> reference.isContainment() ? back.contains(value)
							: back.contains(value) || get(value) != null);
				} else if (reference.isContainment() && old != null) {
					putBack(revision, reference, old, back);
				}
			}
			revisions.put(id, revision);
		}
		return with(revisions);
	}

	private void keep(CDOID id, CdoStates before, CdoStates mine, Set<CDOID> back) {
		InternalCDORevision revision = before.get(id);
		if (revision == null || get(id) != null || mine.get(id) == null || !back.add(id)) {
			return;
		}
		for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures()) {
			if (feature instanceof EReference reference && reference.isContainment()) {
				for (Object each : CdoResolution.values(revision, feature)) {
					if (each instanceof CDOID child) {
						keep(child, before, mine, back);
					}
				}
			}
		}
	}

	private static void retain(InternalCDORevision revision, EReference reference,
			Predicate<CDOID> kept) {
		List<Object> values = CdoResolution.values(revision, reference);
		List<Object> left = new ArrayList<>(values);
		left.removeIf(value -> value instanceof CDOID id && !id.isExternal() && !kept.test(id));
		if (left.size() != values.size()) {
			CdoResolution.set(revision, reference, left);
		}
	}

	/** Puts the elements that are back where they were among those that {@code revision} has. */
	private static void putBack(InternalCDORevision revision, EReference reference, InternalCDORevision old,
			Set<CDOID> back) {
		List<Object> before = CdoResolution.values(old, reference);
		List<Object> without = new ArrayList<>(before);
		without.removeIf(back::contains);
		if (without.size() != before.size()) {
			List<Object> now = CdoResolution.values(revision, reference);
			if (reference.isMany() || now.isEmpty()) {
				CdoResolution.set(revision, reference, CdoResolution.merge(without, before, now));
			}
		}
	}

	private static CDOID holder(InternalCDORevision revision) {
		if (revision == null) {
			return null;
		}
		CDOID container = CdoResolution.id(revision.getContainerID());
		return container != null ? container : CdoResolution.id(revision.getResourceID());
	}
}
