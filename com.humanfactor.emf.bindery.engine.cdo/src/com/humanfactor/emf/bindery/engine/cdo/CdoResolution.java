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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.model.CDOModelUtil;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.InternalEObject;

/**
 * What the user's changes and the other users' become together when conflicts are resolved (SH-09).
 * <p>
 * It compares three states of each element: the one the user started from, the user's and the server's. Lists are merged
 * by their values, not by positions, which mean something else in a list that both changed.
 * <p>
 * CDO stores where an element is in three places: in the element, in the one it left and in the one it went into. So that
 * these always agree, each element's place is decided once, and the containment lists follow from the places:
 * <ul>
 * <li>An element is where the user moved it, whatever is kept for the elements it was moved between, unless the other
 * user moved it too and theirs is kept for it.
 * <li>If that place is gone, the element is where the other user has it. If the user deleted the element it was in there,
 * that one is back, without what else it contained.
 * <li>An element that the other user moved into one that the user deleted is where the user has it.
 * <li>An element the user created is dropped if theirs is kept for the one it is in, or if that one is gone.
 * </ul>
 */
final class CdoResolution {

	/** The user's changes: whole revisions of the elements added and changed, and the elements deleted. */
	record Mine(Map<CDOID, InternalCDORevision> added, Map<CDOID, InternalCDORevision> changed, Set<CDOID> deleted) {
	}

	/** Where an element is contained, as its revision stores it, and the element and feature that contain it. */
	private record Place(CDOID holder, EStructuralFeature feature, Object containerID, int featureID,
			CDOID resourceID) {
		boolean isSame(Place other) {
			return other != null && holder.equals(other.holder) && feature == other.feature;
		}
	}

	/** A value of a list, and how many equal ones come before it. */
	private record Entry(Object value, int occurrence) {
	}

	private final Mine mine;
	private final BiPredicate<CDOID, EStructuralFeature> theirs;
	private final Function<CDOID, InternalCDORevision> origin;
	private final Function<CDOID, InternalCDORevision> server;
	private final BiFunction<CDOID, CDOID, InternalCDORevision> before;
	/** The elements the other user moved into ones that the user deleted, as they were before that. */
	private final Map<CDOID, InternalCDORevision> movedByOther = new HashMap<>();

	private final Map<CDOID, InternalCDORevision> servers = new HashMap<>();
	/** The elements deleted by the user that stay deleted, and those of the server that the user's replace. */
	private final Set<CDOID> deleted;
	private final Set<CDOID> restored = new LinkedHashSet<>();
	/** The elements whose place the user changed: those moved, and those added. */
	private final Set<CDOID> placed = new LinkedHashSet<>();
	private final Map<CDOID, Place> places = new HashMap<>();
	private final Set<CDOID> deciding = new HashSet<>();
	private final Map<CDOID, InternalCDORevision> goals = new LinkedHashMap<>();

	/**
	 * @param theirs whether theirs is kept for a feature of an element, or for where the element is if the feature is null
	 * @param origin gives the revision that the user's changes to an element started from
	 * @param server gives the server's revision of an element, or null if it has none
	 * @param before gives, for an element that the server has in one that the user deleted, and for that one, the
	 *               element's revision before the other user put it there, or null if the other user created it
	 */
	CdoResolution(Mine mine, BiPredicate<CDOID, EStructuralFeature> theirs, Function<CDOID, InternalCDORevision> origin,
			Function<CDOID, InternalCDORevision> server,
			BiFunction<CDOID, CDOID, InternalCDORevision> before) {
		this.mine = mine;
		this.theirs = theirs;
		this.origin = origin;
		this.server = server;
		this.before = before;
		deleted = new LinkedHashSet<>(mine.deleted());
		resolve();
	}

	/** @return the revision of each element that differs from the server's, or may, and isn't new */
	Map<CDOID, InternalCDORevision> changed() {
		Map<CDOID, InternalCDORevision> changed = new LinkedHashMap<>(goals);
		changed.keySet().removeAll(mine.added().keySet());
		return changed;
	}

	/** @return the revisions of the user's new elements that are kept */
	List<InternalCDORevision> added() {
		List<InternalCDORevision> added = new ArrayList<>();
		for (CDOID id : mine.added().keySet()) {
			if (exists(id)) {
				added.add(goal(id));
			}
		}
		return added;
	}

	/** @return the elements that are deleted: the user's deletions that stand, and elements that the user's replace */
	Set<CDOID> deleted() {
		return deleted;
	}

	/** @return the elements that the user deleted and that are back */
	Set<CDOID> restored() {
		return restored;
	}

	private void resolve() {
		for (CDOID id : mine.deleted()) {
			if (theirs.test(id, null) && server(id) != null) {
				restoreTree(id);
			}
		}
		placed.addAll(mine.added().keySet());
		mine.changed().forEach((id, revision) -> {
			InternalCDORevision from = origin.apply(id);
			if (server(id) != null && !CDOModelUtil.isResourceNode(revision.getEClass())
					&& !place(revision).isSame(place(from))) {
				placed.add(id);
			}
		});
		for (CDOID id : List.copyOf(deleted)) {
			emptied(id);
		}
		for (CDOID id : placed) {
			decide(id);
		}
		for (CDOID id : placed) {
			Place place = places.get(id);
			if (place != null) {
				restore(place.holder());
			}
		}
		mine.changed().forEach((id, revision) -> {
			if (server(id) != null) {
				merge(goal(id), revision, origin.apply(id));
			}
		});
		contain();
	}

	/**
	 * The element with {@code id} stays deleted: what the other user created in it goes with it, and what the other user
	 * moved into it needs another place.
	 */
	private void emptied(CDOID id) {
		InternalCDORevision revision = server(id);
		if (revision == null) {
			return;
		}
		for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures()) {
			if (feature instanceof EReference reference && reference.isContainment()) {
				for (Object each : values(revision, feature)) {
					if (!(each instanceof CDOID child) || mine.deleted().contains(child)) {
						continue;
					}
					if (mine.changed().containsKey(child)) {
						placed.add(child);
						continue;
					}
					InternalCDORevision from = before.apply(child, id);
					if (from == null) {
						deleted.add(child);
						emptied(child);
					} else {
						movedByOther.put(child, from);
						placed.add(child);
					}
				}
			}
		}
	}

	// --- Places ---

	/** @return where the element with {@code id} will be, or null if it will be nowhere */
	private Place decide(CDOID id) {
		if (places.containsKey(id)) {
			return places.get(id);
		}
		if (!placed.contains(id)) {
			return deleted.contains(id) ? null : place(server(id));
		}
		deciding.add(id);
		InternalCDORevision added = mine.added().get(id);
		Place place;
		if (added != null) {
			place = place(added);
			if (!CDOModelUtil.isResourceNode(added.getEClass())
					&& (place == null || theirs.test(place.holder(), place.feature()) || !isOpen(place, id, true))) {
				place = null;
			}
		} else {
			InternalCDORevision changed = mine.changed().get(id);
			place = place(changed != null ? changed : movedByOther.get(id));
			Place other = place(server(id));
			if (theirs.test(id, null) && (changed == null || !other.isSame(place(origin.apply(id)))) || !isOpen(place, id, false)) {
				place = other;
			}
		}
		deciding.remove(id);
		places.put(id, place);
		return place;
	}

	/** Whether the element can be at {@code place}: it is free, and in the document, and not in the element itself. */
	private boolean isOpen(Place place, CDOID id, boolean replacing) {
		if (place == null || !exists(place.holder())) {
			return false;
		}
		if (!place.feature().isMany() && !replacing) {
			InternalCDORevision holder = server(place.holder());
			CDOID there = holder == null ? null : id(holder.getValue(place.feature()));
			if (there != null && !there.equals(id) && !deleted.contains(there)
					&& (deciding.contains(there) || place.isSame(decide(there)))) {
				return false;
			}
		}
		Set<CDOID> seen = new HashSet<>();
		for (CDOID at = place.holder(); seen.add(at);) {
			if (at.equals(id) || deciding.contains(at) || !exists(at)) {
				return false;
			}
			InternalCDORevision revision = mine.added().containsKey(at) ? mine.added().get(at) : server(at);
			if (CDOModelUtil.isResourceNode(revision.getEClass())) {
				return true;
			}
			Place next = decide(at);
			if (next == null) {
				return false;
			}
			at = next.holder();
		}
		return false;
	}

	private boolean exists(CDOID id) {
		if (mine.added().containsKey(id)) {
			return !deciding.contains(id) && decide(id) != null;
		}
		return !deleted.contains(id) && server(id) != null;
	}

	/** Brings back the element with {@code id}, and those it is in, if the user deleted them. */
	private void restore(CDOID id) {
		for (CDOID at = id; at != null && deleted.remove(at);) {
			restored.add(at);
			Place place = place(server(at));
			at = place == null ? null : place.holder();
		}
	}

	/** Brings back the element with {@code id}, those it is in, and what it contains. */
	private void restoreTree(CDOID id) {
		restore(id);
		InternalCDORevision revision = server(id);
		for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures()) {
			if (feature instanceof EReference reference && reference.isContainment()) {
				for (Object each : values(revision, feature)) {
					if (id(each) instanceof CDOID child && deleted.contains(child)) {
						restoreTree(child);
					}
				}
			}
		}
	}

	// --- Values ---

	/** Merges the user's changes into {@code goal}, which has the server's values. */
	private void merge(InternalCDORevision goal, InternalCDORevision changed, InternalCDORevision from) {
		for (EStructuralFeature feature : goal.getClassInfo().getAllPersistentFeatures()) {
			if (feature instanceof EReference reference && reference.isContainer() || theirs.test(goal.getID(), feature)) {
				continue;
			}
			if (!feature.isMany()) {
				Object value = value(changed.getValue(feature));
				if (!(feature instanceof EReference reference && reference.isContainment())
						&& !Objects.equals(value, value(from.getValue(feature)))) {
					goal.setValue(feature, isKept(feature, value) ? changed.getValue(feature) : null);
				}
				continue;
			}
			List<Object> mineNow = values(changed, feature);
			List<Object> before = values(from, feature);
			if (!mineNow.equals(before)) {
				List<Object> theirsNow = values(goal, feature);
				List<Object> merged = theirsNow.equals(before) ? mineNow : merge(before, mineNow, theirsNow);
				merged = new ArrayList<>(merged);
				merged.removeIf(value -> !theirsNow.contains(value) && !isKept(feature, value));
				set(goal, feature, merged);
			}
		}
	}

	/** Whether a value the user set can stay: an element it refers to may be gone. */
	private boolean isKept(EStructuralFeature feature, Object value) {
		return !(feature instanceof EReference) || !(value instanceof CDOID id) || id.isExternal() || exists(id);
	}

	/**
	 * Merges two changes of a list: what one of them added is in it, and what one of them removed isn't. The order is the
	 * server's, or the user's if the user changed the order.
	 */
	static List<Object> merge(List<Object> before, List<Object> mine, List<Object> theirs) {
		Set<Entry> origin = entries(before);
		Set<Entry> mines = entries(mine);
		Set<Entry> others = entries(theirs);
		List<Entry> common = new ArrayList<>(origin);
		common.retainAll(mines);
		List<Entry> reordered = new ArrayList<>(mines);
		reordered.retainAll(origin);
		boolean myOrder = !common.equals(reordered);
		List<Entry> result = new ArrayList<>(myOrder ? mines : others);
		Set<Entry> removed = new HashSet<>(origin);
		removed.removeIf(each -> mines.contains(each) && others.contains(each));
		result.removeAll(removed);
		insert(result, myOrder ? others : mines, origin);
		List<Object> values = new ArrayList<>();
		result.forEach(each -> values.add(each.value()));
		return values;
	}

	/**
	 * Inserts what {@code list} added into {@code result}, each after the one it follows in {@code list}, and after what
	 * the other one added there.
	 */
	private static void insert(List<Entry> result, Collection<Entry> list, Set<Entry> origin) {
		Set<Entry> there = new HashSet<>(result);
		int at = 0;
		for (Entry each : list) {
			if (there.contains(each)) {
				at = result.indexOf(each) + 1;
			} else if (!origin.contains(each)) {
				while (at < result.size() && !origin.contains(result.get(at)) && !list.contains(result.get(at))) {
					at++;
				}
				result.add(at++, each);
				there.add(each);
			}
		}
	}

	private static Set<Entry> entries(List<Object> values) {
		Map<Object, Integer> counts = new HashMap<>();
		Set<Entry> entries = new LinkedHashSet<>();
		for (Object value : values) {
			entries.add(new Entry(value, counts.merge(value, 1, Integer::sum)));
		}
		return entries;
	}

	// --- Containment ---

	/** Makes the containment lists and the elements' own revisions say what was decided. */
	private void contain() {
		Set<CDOID> settled = new LinkedHashSet<>(placed);
		settled.addAll(mine.deleted());
		for (CDOID id : List.copyOf(settled)) {
			for (InternalCDORevision revision : new InternalCDORevision[] { server(id), mine.changed().get(id) }) {
				Place place = place(revision);
				if (place != null && exists(place.holder())) {
					goal(place.holder());
				}
			}
			Place place = decide(id);
			if (place != null) {
				goal(place.holder());
			}
		}
		restored.forEach(this::goal);
		for (CDOID id : List.copyOf(mine.added().keySet())) {
			if (exists(id)) {
				goal(id);
			}
		}
		goals.forEach((holder, goal) -> removeOthers(holder, goal, settled));
		for (CDOID id : settled) {
			Place place = decide(id);
			if (place != null) {
				put(id, place);
			}
		}
	}

	/** Takes out of {@code goal} the references to elements that aren't there. */
	private void removeOthers(CDOID holder, InternalCDORevision goal, Set<CDOID> settled) {
		InternalCDORevision before = server(holder);
		boolean back = restored.contains(holder);
		for (EStructuralFeature feature : goal.getClassInfo().getAllPersistentFeatures()) {
			if (!(feature instanceof EReference reference) || reference.isContainer()) {
				continue;
			}
			Set<Object> known = !reference.isContainment() || before == null ? Set.of()
					: new HashSet<>(values(before, feature));
			List<Object> values = values(goal, feature);
			List<Object> kept = new ArrayList<>(values);
			kept.removeIf(value -> {
				if (!(value instanceof CDOID id) || id.isExternal()) {
					return false;
				}
				if (reference.isContainment()) {
					// The server's lists agree with the places of its elements, unless the user's changes matter.
					if (known.contains(id) && !settled.contains(id)) {
						return false;
					}
					Place place = decide(id);
					return place == null || !place.holder().equals(holder) || place.feature() != feature;
				}
				return back && !isStill(id, holder, reference)
						|| mine.added().containsKey(holder) && mine.added().containsKey(id) && !exists(id);
			});
			if (kept.size() != values.size()) {
				set(goal, feature, kept);
			}
		}
	}

	/** Whether an element that is back still refers to another: the user's deletion may have taken that back. */
	private boolean isStill(CDOID id, CDOID holder, EReference reference) {
		if (!exists(id)) {
			return false;
		}
		EReference opposite = reference.getEOpposite();
		if (opposite == null || opposite.isTransient() || opposite.isContainment()) {
			return true;
		}
		InternalCDORevision revision = goals.containsKey(id) ? goals.get(id) : server(id);
		return values(revision, opposite).contains(holder);
	}

	private void put(CDOID id, Place place) {
		InternalCDORevision holder = goal(place.holder());
		EStructuralFeature feature = place.feature();
		List<Object> values = values(holder, feature);
		if (!values.contains(id)) {
			if (feature.isMany()) {
				holder.getOrCreateList(feature).add(id);
			} else {
				if (!values.isEmpty() && values.get(0) instanceof CDOID replaced) {
					deleted.add(replaced);
				}
				holder.setValue(feature, id);
			}
		}
		InternalCDORevision revision = goal(id);
		if (!place.isSame(place(revision))) {
			revision.setContainerID(place.containerID());
			revision.setContainingFeatureID(place.featureID());
			revision.setResourceID(place.resourceID());
		}
	}

	private InternalCDORevision goal(CDOID id) {
		return goals.computeIfAbsent(id,
				key -> (mine.added().containsKey(key) ? mine.added().get(key) : server(key)).copy());
	}

	// --- Reading ---

	private InternalCDORevision server(CDOID id) {
		if (!servers.containsKey(id)) {
			servers.put(id, mine.added().containsKey(id) ? null : server.apply(id));
		}
		return servers.get(id);
	}

	private static Object value(Object value) {
		CDOID id = id(value);
		return id != null ? id : value;
	}

	static List<Object> values(InternalCDORevision revision, EStructuralFeature feature) {
		if (!feature.isMany()) {
			Object value = value(revision.getValue(feature));
			return value == null || value instanceof CDOID id && CDOIDUtil.isNull(id) ? List.of() : List.of(value);
		}
		CDOList list = revision.getListOrNull(feature);
		List<Object> values = new ArrayList<>();
		if (list != null) {
			for (Object each : list) {
				values.add(value(each));
			}
		}
		return values;
	}

	static void set(InternalCDORevision revision, EStructuralFeature feature, List<Object> values) {
		if (feature.isMany()) {
			CDOList list = revision.getOrCreateList(feature);
			list.clear();
			list.addAll(values);
		} else {
			revision.setValue(feature, values.isEmpty() ? null : values.get(0));
		}
	}

	private Place place(InternalCDORevision revision) {
		if (revision == null) {
			return null;
		}
		CDOID container = id(revision.getContainerID());
		int featureID = revision.getContainingFeatureID();
		CDOID resource = revision.getResourceID();
		if (container == null) {
			return CDOIDUtil.isNull(resource) ? null
					: new Place(resource, EresourcePackage.Literals.CDO_RESOURCE__CONTENTS, revision.getContainerID(),
							featureID, resource);
		}
		EStructuralFeature feature;
		if (featureID <= InternalEObject.EOPPOSITE_FEATURE_BASE) {
			InternalCDORevision holder = mine.added().get(container);
			if (holder == null) {
				holder = mine.changed().get(container);
			}
			if (holder == null) {
				holder = server(container);
			}
			if (holder == null) {
				holder = origin.apply(container);
			}
			if (holder == null) {
				return new Place(container, null, revision.getContainerID(), featureID, resource); // deleted there
			}
			feature = holder.getEClass().getEStructuralFeature(InternalEObject.EOPPOSITE_FEATURE_BASE - featureID);
		} else {
			feature = ((EReference) revision.getEClass().getEStructuralFeature(featureID)).getEOpposite();
		}
		return new Place(container, feature, revision.getContainerID(), featureID, resource);
	}

	static CDOID id(Object value) {
		CDOID id = value instanceof CDOObject object ? object.cdoID() : value instanceof CDOID each ? each : null;
		return CDOIDUtil.isNull(id) ? null : id;
	}
}
