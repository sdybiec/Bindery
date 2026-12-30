/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.XMIException;
import org.eclipse.emf.ecore.xmi.XMIResource;

import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;
import com.humanfactor.emf.bindery.keys.EDocumentDuplicateKey;
import com.humanfactor.emf.bindery.keys.EDocumentKeyCheck;
import com.humanfactor.emf.bindery.keys.EDocumentKeyDifference;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Scope;
import com.humanfactor.emf.bindery.keys.EDocumentKeyProblem;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspaceProject;
import com.humanfactor.emf.repository.model.ModelElement;
import com.humanfactor.emf.repository.model.ModelElementId;
import com.humanfactor.emf.repository.model.Project;
import com.humanfactor.emf.repository.operation.AbstractOperation;
import com.humanfactor.emf.repository.operation.FeatureTouch;

/**
 * The duplicates a document's user has to decide before a Commit (SH-10; 02-engines.md, Vellum engine, Business
 * keys): those its key policies make a conflict or reject, and its uncommitted changes brought about.
 */
final class VellumKeys {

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
	private record Kept(EReference reference, Set<String> ids) {
	}

	private final EDocumentKeyPolicies policies;
	private final Set<Kept> kept = new HashSet<>();
	/** What the merge of another branch that waits to be committed wrote (ON-06), as {@link #addBrought} names it. */
	private Set<String> brought = Set.of();
	/** The mistakes in the key policies, once looked for. */
	private List<Resource.Diagnostic> mistakes;

	VellumKeys(Map<String, ?> options) {
		policies = new EDocumentKeyPolicies(null, EDocumentKeyPolicies.codeFrom(options));
	}

	/**
	 * Adds a warning to the model's resource for each mistake in the key policies of its metamodel, unless they are
	 * there: EMF clears a resource's warnings when it is saved.
	 */
	void report(Resource resource) {
		if (mistakes == null) {
			mistakes = new ArrayList<>();
			if (!resource.getContents().isEmpty()) {
				EPackage metamodel = resource.getContents().get(0).eClass().getEPackage();
				for (EDocumentKeyProblem problem : policies.getProblems(List.of(metamodel))) {
					mistakes.add(new XMIException(problem.message()));
				}
			}
		}
		if (!resource.getWarnings().containsAll(mistakes)) {
			resource.getWarnings().addAll(mistakes);
		}
	}

	/** Keeps these elements with the key they share, until they are committed or the document closes. */
	void keep(Found found, XMIResource resource) {
		kept.add(new Kept(found.conflict().reference(), ids(found.duplicate(), resource)));
	}

	/** Forgets what the user chose to keep and what was merged: it was committed, or another project is shown. */
	void forget() {
		kept.clear();
		brought = Set.of();
	}

	/**
	 * Remembers what a merge of another branch wrote, so that it is theirs in a duplicate though it isn't committed on
	 * this branch yet.
	 */
	void setBrought(Set<String> brought) {
		this.brought = brought;
	}

	/**
	 * Adds what {@code operations}, of a merge, wrote to that of an earlier merge that waits to be committed too.
	 *
	 * @return all of it: the ID of each element and the feature written, or that it was written whole
	 */
	Set<String> addBrought(List<AbstractOperation> operations) {
		Set<String> written = new TreeSet<>(brought);
		for (AbstractOperation operation : operations) {
			for (FeatureTouch touch : operation.involvedFeatures()) {
				written.add(touch.element().value() + (touch.isWholeElement() ? "" : " " + touch.feature()));
			}
		}
		brought = written;
		return written;
	}

	private boolean isBrought(EObject element, List<EAttribute> keys, XMIResource resource) {
		String id = resource.getID(element);
		return brought.contains(id)
				|| keys.stream().anyMatch(key -> brought.contains(id + " " + key.getName()));
	}

	/** The duplicates to decide in the model as it is now. */
	List<Found> find(EmfWorkspaceProject handle) {
		List<AbstractOperation> pending = handle.space().pendingOperations();
		if (pending.isEmpty()) {
			return List.of();
		}
		List<EDocumentDuplicateKey> duplicates = new ArrayList<>();
		for (EDocumentDuplicateKey each : new EDocumentKeyCheck(policies).check(handle.resource().getContents())) {
			if (each.policy().onDuplicate() == OnDuplicate.REJECT || each.policy().onDuplicate() == OnDuplicate.CONFLICT
					&& !isKept(each, handle.resource())) {
				duplicates.add(each);
			}
		}
		if (duplicates.isEmpty()) {
			return List.of();
		}
		return handle.space().onModelThread(() -> {
			Project now = handle.space().project();
			// What the server holds at the version this copy is based on: the copy without its pending changes.
			Project committed = now.copy();
			for (int i = pending.size() - 1; i >= 0; i--) {
				pending.get(i).reverse().apply(committed);
			}
			List<Found> found = new ArrayList<>();
			for (EDocumentDuplicateKey duplicate : duplicates) {
				EDocumentKeyConflict conflict = conflict(duplicate, now, committed, handle.resource());
				if (conflict != null) {
					found.add(new Found(conflict, duplicate));
				}
			}
			return found;
		});
	}

	/** The duplicate as a conflict, or null if it was committed as one already, on this branch or the one merged. */
	private EDocumentKeyConflict conflict(EDocumentDuplicateKey duplicate, Project now, Project committed,
			XMIResource resource) {
		List<EObject> mine = new ArrayList<>();
		List<EObject> theirs = new ArrayList<>();
		List<EObject> merged = new ArrayList<>(); // of another branch, whose merge isn't committed yet
		List<Object> first = null;
		boolean sameBefore = true;
		for (EObject element : duplicate.elements()) {
			List<Object> before = key(duplicate, element, committed, resource);
			List<Object> after = key(duplicate, element, now, resource);
			boolean had = before != null && after != null && duplicate.policy().isSameKey(before, after);
			(had ? theirs : mine).add(element);
			if (!had && isBrought(element, duplicate.policy().keys(), resource)) {
				merged.add(element);
			}
			first = first == null ? before : first;
			sameBefore &= before != null && duplicate.policy().isSameKey(first, before);
		}
		if (mine.isEmpty() || sameBefore) {
			return null;
		}
		if (!merged.isEmpty()) {
			mine = new ArrayList<>(duplicate.elements()); // committed on this branch or not
			mine.removeAll(merged);
			theirs = merged;
			if (mine.isEmpty()) {
				return null;
			}
		}
		return new EDocumentKeyConflict(duplicate.policy().reference(), duplicate.owner(), duplicate.policy().keys(),
				duplicate.values(), mine, theirs, duplicate.policy().onDuplicate() == OnDuplicate.REJECT);
	}

	/** The element's key in {@code project}, or null if it isn't there, or not in the owner's list. */
	private static List<Object> key(EDocumentDuplicateKey duplicate, EObject element, Project project,
			XMIResource resource) {
		ModelElement found = element(element, project, resource);
		if (found == null) {
			return null;
		}
		if (duplicate.policy().scope() == Scope.OWNER) {
			ModelElement owner = element(duplicate.owner(), project, resource);
			if (owner == null || !owner.allReferences().getOrDefault(duplicate.policy().reference().getName(), List.of())
					.contains(found.id())) {
				return null;
			}
		}
		List<Object> key = new ArrayList<>();
		for (EAttribute attribute : duplicate.policy().keys()) {
			key.add(found.getAttribute(attribute.getName()));
		}
		return key;
	}

	private static ModelElement element(EObject element, Project project, XMIResource resource) {
		String id = resource.getID(element);
		ModelElementId key = id == null ? null : ModelElementId.fromString(id);
		return key == null || !project.contains(key) ? null : project.elementForReading(key);
	}

	private boolean isKept(EDocumentDuplicateKey duplicate, XMIResource resource) {
		Set<String> ids = ids(duplicate, resource);
		return kept.stream().anyMatch(k -> k.reference() == duplicate.policy().reference() && k.ids().containsAll(ids));
	}

	private static Set<String> ids(EDocumentDuplicateKey duplicate, XMIResource resource) {
		Set<String> ids = new HashSet<>();
		duplicate.elements().forEach(element -> ids.add(resource.getID(element)));
		return ids;
	}
}
