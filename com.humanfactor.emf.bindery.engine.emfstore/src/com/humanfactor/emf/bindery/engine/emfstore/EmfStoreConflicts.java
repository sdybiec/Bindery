/*
 * Copyright (c) 2026 Bindery contributors.
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.emfstore.server.ESCloseableIterable;
import org.eclipse.emf.emfstore.internal.common.model.ModelElementId;
import org.eclipse.emf.emfstore.internal.common.model.Project;
import org.eclipse.emf.emfstore.internal.common.model.impl.NotifiableIdEObjectCollectionImpl;
import org.eclipse.emf.emfstore.internal.server.conflictDetection.ChangeConflictSet;
import org.eclipse.emf.emfstore.internal.server.conflictDetection.ConflictBucket;
import org.eclipse.emf.emfstore.internal.server.impl.api.ESConflictSetImpl;
import org.eclipse.emf.emfstore.internal.server.model.versioning.AbstractChangePackage;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.AbstractOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.CompositeOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.CreateDeleteOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.FeatureOperation;
import org.eclipse.emf.emfstore.server.ESConflictSet;

import com.humanfactor.emf.bindery.core.EDocumentConflict;

/**
 * Conflicts (SH-09) between a project's pending operations and the server's newer versions, as EMFStore's conflict
 * detection groups them: each of its buckets holds some of my operations and the incoming ones they conflict with,
 * and is decided as a whole, by accepting my operations and rejecting theirs, or the reverse. The elements of one
 * bucket are therefore linked (02-engines.md, EMFStore engine, Conflict resolution).
 */
final class EmfStoreConflicts {

	/** One element in conflict, by its EMFStore ID. */
	record Found(String id, EObject element, boolean deleted, List<EDocumentConflict.FeatureConflict> features,
			Set<String> linked) {
	}

	private EmfStoreConflicts() {
	}

	/** @return the internal conflict set behind EMFStore's API one */
	static ChangeConflictSet internal(ESConflictSet set) {
		return ((ESConflictSetImpl) set).toInternalAPI();
	}

	/**
	 * Lists each element of {@code project} that my operations in some bucket change, with the features both users
	 * changed: mine as the element has them, theirs as the server's newest version has them, which is worked out on
	 * a copy of the project with my pending operations undone and the incoming ones applied.
	 *
	 * @param project the local project, with my pending operations applied
	 * @param mine    my pending operations
	 */
	static List<Found> find(Project project, AbstractChangePackage mine, ChangeConflictSet conflicts) {
		Map<String, Set<String>> myFeatures = new LinkedHashMap<>();
		Map<String, Set<String>> theirFeatures = new HashMap<>();
		Set<String> theirDeletes = new LinkedHashSet<>();
		Map<String, String> group = new HashMap<>();
		Set<String> changed = new LinkedHashSet<>();
		for (ConflictBucket bucket : conflicts.getConflictBuckets()) {
			for (AbstractOperation operation : bucket.getMyOperations()) {
				collect(operation, changed, myFeatures, null);
			}
		}
		changed.removeIf(id -> project.getModelElement(id(id)) == null);
		for (ConflictBucket bucket : conflicts.getConflictBuckets()) {
			Set<String> ids = linked(bucket);
			ids.retainAll(changed);
			for (AbstractOperation operation : bucket.getTheirOperations()) {
				collect(operation, new LinkedHashSet<>(), theirFeatures, theirDeletes);
			}
			String first = null;
			for (String id : ids) {
				if (first == null) {
					first = root(group, id);
				} else {
					group.put(root(group, id), first);
				}
			}
		}

		Project theirs = theirs(project, mine, conflicts.getRightChanges());
		Map<String, Set<String>> members = new HashMap<>();
		for (String id : group.keySet()) {
			members.computeIfAbsent(root(group, id), r -> new LinkedHashSet<>()).add(id);
		}
		List<Found> found = new ArrayList<>();
		for (String id : group.keySet()) {
			EObject element = project.getModelElement(id(id));
			EObject other = theirs == null ? null : theirs.getModelElement(id(id));
			boolean deleted = theirDeletes.contains(id);
			List<EDocumentConflict.FeatureConflict> features = new ArrayList<>();
			Set<String> both = new LinkedHashSet<>(myFeatures.getOrDefault(id, Set.of()));
			both.retainAll(theirFeatures.getOrDefault(id, Set.of()));
			for (String name : both) {
				EStructuralFeature feature = element.eClass().getEStructuralFeature(name);
				if (feature == null) {
					continue;
				}
				Object theirValue = other == null || deleted ? null : value(other.eGet(feature), theirs, project);
				features.add(new EDocumentConflict.FeatureConflict(feature, value(element.eGet(feature), null, null),
						theirValue));
			}
			Set<String> linked = new LinkedHashSet<>(members.get(root(group, id)));
			linked.remove(id);
			found.add(new Found(id, element, deleted, features, linked));
		}
		return found;
	}

	/**
	 * Resolve: decides every bucket, keeping theirs where {@code keepTheirs} names one of the bucket's elements or
	 * another user deleted one of them, and mine, on top of theirs, otherwise.
	 */
	static void resolve(ChangeConflictSet conflicts, Set<String> keepTheirs) {
		for (ConflictBucket bucket : conflicts.getConflictBuckets()) {
			Set<String> ids = new LinkedHashSet<>();
			for (AbstractOperation operation : bucket.getMyOperations()) {
				collect(operation, ids, new HashMap<>(), null);
			}
			Set<String> deletes = new LinkedHashSet<>();
			for (AbstractOperation operation : bucket.getTheirOperations()) {
				collect(operation, new LinkedHashSet<>(), new HashMap<>(), deletes);
			}
			deletes.retainAll(ids);
			boolean theirs = !deletes.isEmpty() || linked(bucket).stream().anyMatch(keepTheirs::contains);
			if (theirs) {
				bucket.resolveConflict(new LinkedHashSet<>(), new LinkedHashSet<>());
			} else {
				bucket.resolveConflict(new LinkedHashSet<>(bucket.getMyOperations()),
						new LinkedHashSet<>(bucket.getTheirOperations()));
			}
		}
	}

	// --- Internals ---

	/** @return the elements EMFStore decides together in {@code bucket}, other users' among them */
	private static Set<String> linked(ConflictBucket bucket) {
		Set<String> ids = new LinkedHashSet<>();
		for (ModelElementId id : bucket.getLinkedElements()) {
			ids.add(id.getId());
		}
		return ids;
	}

	/** Collects the elements {@code operation} changes, the features it changes on each, and the ones it deletes. */
	private static void collect(AbstractOperation operation, Set<String> ids, Map<String, Set<String>> features,
			Set<String> deletes) {
		if (operation instanceof CompositeOperation composite) {
			for (AbstractOperation sub : composite.getSubOperations()) {
				collect(sub, ids, features, deletes);
			}
			return;
		}
		ModelElementId id = operation.getModelElementId();
		if (id == null) {
			return;
		}
		ids.add(id.getId());
		if (operation instanceof CreateDeleteOperation createDelete) {
			if (deletes != null && createDelete.isDelete()) {
				deletes.add(id.getId());
				for (ModelElementId child : createDelete.getEObjectToIdMap().values()) {
					deletes.add(child.getId());
				}
			}
			for (AbstractOperation sub : createDelete.getSubOperations()) {
				collect(sub, new LinkedHashSet<>(), features, deletes);
			}
		} else if (operation instanceof FeatureOperation featureOperation) {
			features.computeIfAbsent(id.getId(), k -> new LinkedHashSet<>()).add(featureOperation.getFeatureName());
		}
	}

	/** The server's newest version: a copy of {@code project}, my operations undone, the incoming ones applied. */
	private static Project theirs(Project project, AbstractChangePackage mine, List<AbstractChangePackage> incoming) {
		Project copy;
		try {
			copy = ((NotifiableIdEObjectCollectionImpl) project).copy();
		} catch (RuntimeException e) {
			return null;
		}
		apply(copy, mine.reverse());
		for (AbstractChangePackage changes : incoming) {
			apply(copy, changes);
		}
		return copy;
	}

	private static void apply(Project project, AbstractChangePackage changes) {
		ESCloseableIterable<AbstractOperation> operations = changes.operations();
		try {
			for (AbstractOperation operation : operations.iterable()) {
				try {
					operation.apply(project);
				} catch (RuntimeException e) {
					// an operation that no longer applies leaves the copy as it was for that change
				}
			}
		} finally {
			operations.close();
		}
	}

	/**
	 * A feature's value as {@link EDocumentConflict.FeatureConflict} gives it: a list for a many-valued feature, and
	 * elements of the local project, where they exist there, for references read from the copy {@code from}.
	 */
	private static Object value(Object value, Project from, Project local) {
		if (value instanceof List<?> list) {
			List<Object> result = new ArrayList<>(list.size());
			for (Object item : list) {
				result.add(value(item, from, local));
			}
			return result;
		}
		if (value instanceof EObject object && from != null) {
			ModelElementId id = from.getModelElementId(object);
			EObject mine = id == null ? null : local.getModelElement(id);
			return mine != null ? mine : object;
		}
		return value;
	}

	private static ModelElementId id(String id) {
		ModelElementId result = org.eclipse.emf.emfstore.internal.common.model.ModelFactory.eINSTANCE
				.createModelElementId();
		result.setId(id);
		return result;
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
