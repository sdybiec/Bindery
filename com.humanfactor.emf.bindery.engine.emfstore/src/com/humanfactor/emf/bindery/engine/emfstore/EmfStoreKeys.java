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
import java.util.Set;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.XMIException;
import org.eclipse.emf.emfstore.internal.common.model.ModelElementId;
import org.eclipse.emf.emfstore.internal.common.model.Project;
import org.eclipse.emf.emfstore.internal.common.model.impl.NotifiableIdEObjectCollectionImpl;
import org.eclipse.emf.emfstore.internal.server.model.versioning.AbstractChangePackage;

import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.keys.EDocumentDuplicateKey;
import com.humanfactor.emf.bindery.keys.EDocumentKeyCheck;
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
	}

	/** Elements the user chose to keep though they share a key, by ID. */
	private record Kept(EReference reference, Set<String> ids) {
	}

	private final EDocumentKeyPolicies policies;
	private final Set<Kept> kept = new HashSet<>();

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
	void keep(Found found, Project project) {
		kept.add(new Kept(found.conflict().reference(), ids(found.duplicate(), project)));
	}

	/** Forgets what the user chose to keep: it was committed, or the document shows another project. */
	void forget() {
		kept.clear();
	}

	/**
	 * The duplicates to decide in the model as it is now.
	 *
	 * @param project the local copy, with the pending changes
	 * @param pending the changes the server hasn't received, or null
	 */
	List<Found> find(Project project, AbstractChangePackage pending) {
		if (pending == null || pending.isEmpty()) {
			return List.of();
		}
		List<EDocumentDuplicateKey> duplicates = new ArrayList<>();
		for (EDocumentDuplicateKey each : new EDocumentKeyCheck(policies).check(project.getModelElements())) {
			if (each.policy().onDuplicate() == OnDuplicate.REJECT || each.policy().onDuplicate() == OnDuplicate.CONFLICT
					&& !isKept(each, project)) {
				duplicates.add(each);
			}
		}
		if (duplicates.isEmpty()) {
			return List.of();
		}
		// What the server holds at the version this copy is based on: the copy without its pending changes.
		Project committed = ((NotifiableIdEObjectCollectionImpl) project).copy();
		pending.reverse().apply(committed);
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
	private static EDocumentKeyConflict conflict(EDocumentDuplicateKey duplicate, Project now, Project committed) {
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
	private static List<Object> key(EDocumentDuplicateKey duplicate, EObject element, Project now, Project committed) {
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

	private static EObject counterpart(EObject element, Project now, Project committed) {
		ModelElementId id = now.getModelElementId(element);
		return id == null ? null : committed.getModelElement(id);
	}

	private boolean isKept(EDocumentDuplicateKey duplicate, Project project) {
		Set<String> ids = ids(duplicate, project);
		return kept.stream().anyMatch(k -> k.reference() == duplicate.policy().reference() && k.ids().containsAll(ids));
	}

	private static Set<String> ids(EDocumentDuplicateKey duplicate, Project project) {
		Set<String> ids = new HashSet<>();
		for (EObject element : duplicate.elements()) {
			ids.add(project.getModelElementId(element).getId());
		}
		return ids;
	}
}
