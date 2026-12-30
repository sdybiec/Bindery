/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.XMIException;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.common.model.ESObjectContainer;

import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;
import com.humanfactor.emf.bindery.keys.EDocumentDuplicateKey;
import com.humanfactor.emf.bindery.keys.EDocumentKeyCheck;
import com.humanfactor.emf.bindery.keys.EDocumentKeyDifference;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Scope;
import com.humanfactor.emf.bindery.keys.EDocumentKeyProblem;

/**
 * The duplicates a document's user has to decide before a Commit (SH-10; 02-engines.md, EMFStore engine, Business
 * keys): those its key policies make a conflict or reject, and its uncommitted changes brought about.
 */
final class EmfStoreKeys {

	/** A duplicate to decide, as callers see it and as the check found it. */
	record Found(EDocumentKeyConflict conflict, EDocumentDuplicateKey duplicate) {

		/** What the user has to choose, or loses, when the elements are combined. */
		List<EDocumentKeyConflict.Difference> differences() {
			if (!conflict.reference().isContainment()) {
				return List.of();
			}
			return duplicate.getDifferences(conflict.getKept(Resolution.COMBINE), conflict.getDropped(Resolution.COMBINE))
					.stream().map(Found::difference).toList();
		}

		/** Keeps one of the elements, or combines them into it. */
		void settle(Resolution resolution, EObject kept, List<EObject> dropped,
				Map<EDocumentKeyConflict.Difference, EObject> values, List<? extends EObject> roots) {
			if (resolution != Resolution.COMBINE) {
				duplicate.keep(kept, dropped, roots);
				return;
			}
			// Another choice of the same command may have changed what they differ in, so by the feature.
			duplicate.combine(kept, dropped, now -> values.entrySet().stream()
					.filter(each -> each.getKey().feature() == now.feature()
							&& Objects.equals(each.getKey().key(), now.key()))
					.map(Map.Entry::getValue).findFirst().orElse(null), roots);
		}

		private static EDocumentKeyConflict.Difference difference(EDocumentKeyDifference each) {
			return new EDocumentKeyConflict.Difference(each.feature(), each.key(), each.elements(), each.readOnly());
		}
	}

	/** Elements the user chose to keep though they share a key, by ID. */
	record Kept(EReference reference, Set<String> ids) {
	}

	private final EDocumentKeyPolicies policies;
	/** What the user chose to keep, for every document of the project, since Commit sends them all. */
	private Set<Kept> kept = new HashSet<>();

	EmfStoreKeys(Map<String, ?> options) {
		policies = new EDocumentKeyPolicies(null, EDocumentKeyPolicies.codeFrom(options));
	}

	/** Makes the mistakes in the key policies of the model's metamodel the warnings of {@code resource}. */
	void report(Resource resource) {
		resource.getWarnings().clear();
		if (!resource.getContents().isEmpty()) {
			EPackage metamodel = resource.getContents().get(0).eClass().getEPackage();
			for (EDocumentKeyProblem problem : policies.getProblems(List.of(metamodel))) {
				resource.getWarnings().add(new XMIException(problem.message()));
			}
		}
	}

	/** Keeps these elements with the key they share, until they are committed or the document closes. */
	void keep(Found found, ESLocalProject project) {
		kept.add(new Kept(found.conflict().reference(), ids(found.duplicate(), project)));
	}

	/** Uses the choices of another project, or of this one's other documents. */
	void share(Set<Kept> kept) {
		this.kept = kept;
	}

	/** Forgets what the user chose to keep: it was committed, or the document shows another project. */
	void forget() {
		kept.clear();
	}

	/**
	 * The duplicates to decide in the model as it is now.
	 *
	 * @param project the local copy, with the pending changes
	 * @param roots   the root element of each document in it; {@link Scope#DOCUMENT} is within one of them
	 */
	List<Found> find(ESLocalProject project, List<EObject> roots) {
		if (project.getUncommittedOperationCount() == 0) {
			return List.of();
		}
		List<EDocumentDuplicateKey> duplicates = new ArrayList<>();
		for (EObject root : roots) {
			for (EDocumentDuplicateKey each : new EDocumentKeyCheck(policies).check(List.of(root))) {
				if (each.policy().onDuplicate() == OnDuplicate.REJECT
						|| each.policy().onDuplicate() == OnDuplicate.CONFLICT && !isKept(each, project)) {
					duplicates.add(each);
				}
			}
		}
		if (duplicates.isEmpty()) {
			return List.of();
		}
		// What the server holds at the version this copy is based on: the copy without its pending changes.
		ESObjectContainer<ESModelElementId> committed = project.getCommittedState();
		List<Found> found = new ArrayList<>();
		for (EDocumentDuplicateKey duplicate : duplicates) {
			EDocumentKeyConflict conflict = conflict(duplicate, project, committed);
			if (conflict != null) {
				found.add(new Found(conflict, duplicate));
			}
		}
		return found;
	}

	/** The duplicate as a conflict, or null if it was committed as one already. */
	private static EDocumentKeyConflict conflict(EDocumentDuplicateKey duplicate, ESLocalProject now,
			ESObjectContainer<ESModelElementId> committed) {
		List<EObject> mine = new ArrayList<>();
		List<EObject> theirs = new ArrayList<>();
		List<Object> first = null;
		boolean sameBefore = true;
		for (EObject element : duplicate.elements()) {
			List<Object> before = key(duplicate, element, now, committed);
			boolean had = before != null && duplicate.policy().isSameKey(before, values(duplicate, element));
			(had ? theirs : mine).add(element);
			first = first == null ? before : first;
			sameBefore &= before != null && duplicate.policy().isSameKey(first, before);
		}
		if (mine.isEmpty() || sameBefore) {
			return null;
		}
		return new EDocumentKeyConflict(duplicate.policy().reference(), duplicate.owner(), duplicate.policy().keys(),
				duplicate.values(), mine, theirs, duplicate.policy().onDuplicate() == OnDuplicate.REJECT);
	}

	/** The element's key in {@code committed}, or null if it wasn't there, or not in the owner's list. */
	private static List<Object> key(EDocumentDuplicateKey duplicate, EObject element, ESLocalProject now,
			ESObjectContainer<ESModelElementId> committed) {
		EObject before = counterpart(element, now, committed);
		if (before == null) {
			return null;
		}
		if (duplicate.policy().scope() == Scope.OWNER) {
			EObject owner = counterpart(duplicate.owner(), now, committed);
			if (owner == null || !((List<?>) owner.eGet(duplicate.policy().reference())).contains(before)) {
				return null;
			}
		}
		return values(duplicate, before);
	}

	private static List<Object> values(EDocumentDuplicateKey duplicate, EObject element) {
		List<Object> values = new ArrayList<>();
		for (EAttribute attribute : duplicate.policy().keys()) {
			values.add(element.eGet(attribute));
		}
		return values;
	}

	private static EObject counterpart(EObject element, ESLocalProject now,
			ESObjectContainer<ESModelElementId> committed) {
		ESModelElementId id = now.getModelElementId(element);
		return id == null ? null : committed.getModelElement(id);
	}

	private boolean isKept(EDocumentDuplicateKey duplicate, ESLocalProject project) {
		Set<String> ids = ids(duplicate, project);
		return kept.stream().anyMatch(k -> k.reference() == duplicate.policy().reference() && k.ids().containsAll(ids));
	}

	private static Set<String> ids(EDocumentDuplicateKey duplicate, ESLocalProject project) {
		Set<String> ids = new HashSet<>();
		for (EObject element : duplicate.elements()) {
			ids.add(project.getModelElementId(element).getId());
		}
		return ids;
	}
}
