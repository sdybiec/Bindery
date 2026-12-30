/*
 * Copyright (c) 2026 Bindery contributors.
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.FeatureMapUtil;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdFactory;
import org.eclipse.emf.emfstore.common.model.ESObjectContainer;
import org.eclipse.emf.emfstore.server.ESConflict;
import org.eclipse.emf.emfstore.server.ESConflictSet;
import org.eclipse.emf.emfstore.server.model.ESElementChange;
import org.eclipse.emf.emfstore.server.model.ESElementChange.Kind;
import org.eclipse.emf.emfstore.server.model.ESOperation;

import com.humanfactor.emf.bindery.core.EDocumentConflict;

/**
 * Conflicts (SH-09) between a project's pending operations and the server's newer versions, as EMFStore's conflict
 * detection groups them: each {@link ESConflict} holds some of my operations and the incoming ones they conflict with,
 * and is decided as a whole, by accepting my operations and rejecting theirs, or the reverse. The elements of one
 * conflict are therefore linked (02-engines.md, EMFStore engine, Conflict resolution).
 */
final class EmfStoreConflicts {

	/** One element in conflict, by its EMFStore ID. */
	record Found(String id, EObject element, boolean deleted, List<EDocumentConflict.FeatureConflict> features,
			Set<String> linked) {
	}

	private EmfStoreConflicts() {
	}

	/**
	 * Lists each element of {@code project} that my operations in some conflict change, with the features both users
	 * changed: mine as the element has them, theirs as the server's newest version has them.
	 *
	 * @param project the local project, with my pending operations applied
	 */
	static List<Found> find(ESLocalProject project, ESConflictSet conflicts) {
		Map<String, Set<String>> myFeatures = new LinkedHashMap<>();
		Map<String, Set<String>> theirFeatures = new HashMap<>();
		Set<String> theirDeletes = new LinkedHashSet<>();
		Map<String, String> group = new HashMap<>();
		Set<String> changed = new LinkedHashSet<>();
		for (ESConflict conflict : conflicts.getConflicts()) {
			collect(conflict.getLocalOperations(), changed, myFeatures, null);
		}
		changed.removeIf(id -> project.getModelElement(id(id)) == null);
		for (ESConflict conflict : conflicts.getConflicts()) {
			Set<String> ids = linked(conflict);
			ids.retainAll(changed);
			collect(conflict.getRemoteOperations(), new LinkedHashSet<>(), theirFeatures, theirDeletes);
			String first = null;
			for (String id : ids) {
				if (first == null) {
					first = root(group, id);
				} else {
					group.put(root(group, id), first);
				}
			}
		}

		Map<String, Set<String>> members = new HashMap<>();
		for (String id : group.keySet()) {
			members.computeIfAbsent(root(group, id), r -> new LinkedHashSet<>()).add(id);
		}
		List<Found> found = new ArrayList<>();
		for (String id : group.keySet()) {
			EObject element = project.getModelElement(id(id));
			boolean deleted = theirDeletes.contains(id);
			List<EDocumentConflict.FeatureConflict> features = new ArrayList<>();
			Set<String> both = new LinkedHashSet<>(myFeatures.getOrDefault(id, Set.of()));
			both.retainAll(theirFeatures.getOrDefault(id, Set.of()));
			for (String name : both) {
				EStructuralFeature feature = element.eClass().getEStructuralFeature(name);
				if (feature == null) {
					continue;
				}
				features.add(new EDocumentConflict.FeatureConflict(feature, value(element.eGet(feature), null, null),
						deleted ? null : theirs(conflicts, id(id), feature, project)));
			}
			Set<String> linked = new LinkedHashSet<>(members.get(root(group, id)));
			linked.remove(id);
			found.add(new Found(id, element, deleted, features, linked));
		}
		return found;
	}

	/**
	 * Resolve: decides every conflict, keeping theirs where {@code keepTheirs} names one of the conflict's elements or
	 * another user deleted one of them, and mine, on top of theirs, otherwise.
	 */
	static void resolve(ESConflictSet conflicts, Set<String> keepTheirs) {
		for (ESConflict conflict : conflicts.getConflicts()) {
			Set<String> ids = new LinkedHashSet<>();
			collect(conflict.getLocalOperations(), ids, new HashMap<>(), null);
			Set<String> deletes = new LinkedHashSet<>();
			collect(conflict.getRemoteOperations(), new LinkedHashSet<>(), new HashMap<>(), deletes);
			deletes.retainAll(ids);
			boolean theirs = !deletes.isEmpty() || linked(conflict).stream().anyMatch(keepTheirs::contains);
			if (theirs) {
				conflict.keepRemote();
			} else {
				conflict.keepLocal();
			}
		}
	}

	// --- Internals ---

	/** @return the elements EMFStore decides together in {@code conflict}, other users' among them */
	private static Set<String> linked(ESConflict conflict) {
		Set<String> ids = new LinkedHashSet<>();
		for (ESModelElementId id : conflict.getLinkedElements()) {
			ids.add(id.getId());
		}
		return ids;
	}

	/**
	 * Collects what operations change.
	 *
	 * @param ids      the elements they create, delete or change for their own sake
	 * @param features the features they change, by element
	 * @param deletes  the elements they delete, with their contents; null if not wanted
	 */
	private static void collect(Collection<ESOperation> operations, Set<String> ids, Map<String, Set<String>> features,
			Set<String> deletes) {
		for (ESOperation operation : operations) {
			for (ESElementChange change : operation.getElementChanges()) {
				String id = change.getElementId().getId();
				if (change.getCause() == null) {
					ids.add(id);
				}
				if (change.getKind() == Kind.DELETED && deletes != null) {
					deletes.add(id);
				}
				if (change.getFeatureName() != null) {
					features.computeIfAbsent(id, k -> new LinkedHashSet<>()).add(change.getFeatureName());
				}
			}
		}
	}

	/**
	 * @return the feature's value as the server has it, as {@link EDocumentConflict.FeatureConflict} gives it, or null if
	 *         the server doesn't have the element or it can't be told
	 */
	private static Object theirs(ESConflictSet conflicts, ESModelElementId id, EStructuralFeature feature,
			ESLocalProject local) {
		try {
			if (FeatureMapUtil.isFeatureMap(feature)) {
				ESObjectContainer<ESModelElementId> state = conflicts.getRemoteState();
				EObject other = state.getModelElement(id);
				return other == null ? null : value(other.eGet(feature), state, local);
			}
			Object value = conflicts.getRemoteValue(id, feature);
			if (value instanceof List<?> list) {
				List<Object> result = new ArrayList<>(list.size());
				list.forEach(item -> result.add(theirElement(item, conflicts, local)));
				return result;
			}
			return theirElement(value, conflicts, local);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** Finds the element for an ID; one that only the server has comes from a copy of the project, which takes longer. */
	private static Object theirElement(Object value, ESConflictSet conflicts, ESLocalProject local) {
		if (value instanceof ESModelElementId id) {
			EObject mine = local.getModelElement(id);
			return mine != null ? mine : conflicts.getRemoteState().getModelElement(id);
		}
		return value;
	}

	/**
	 * A feature's value as {@link EDocumentConflict.FeatureConflict} gives it: a list for a many-valued feature, and
	 * elements of the local project, where they exist there, for references read from the copy {@code from}.
	 */
	private static Object value(Object value, ESObjectContainer<ESModelElementId> from, ESLocalProject local) {
		if (value instanceof List<?> list) {
			List<Object> result = new ArrayList<>(list.size());
			for (Object item : list) {
				result.add(value(item, from, local));
			}
			return result;
		}
		if (value instanceof EObject object && from != null) {
			ESModelElementId id = from.getModelElementId(object);
			EObject mine = id == null ? null : local.getModelElement(id);
			return mine != null ? mine : object;
		}
		return value;
	}

	private static ESModelElementId id(String id) {
		return ESModelElementIdFactory.fromString(id);
	}

	/** Union-find over element IDs: the representative of {@code id}'s group, adding it if new. */
	private static String root(Map<String, String> group, String id) {
		String parent = group.putIfAbsent(id, id);
		if (parent == null || parent.equals(id)) {
			return id;
		}
		String root = root(group, parent);
		group.put(id, root);
		return root;
	}
}
