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
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.model.CDOModelUtil;
import org.eclipse.emf.cdo.common.model.EMFUtil;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.ObjectNotFoundException;
import org.eclipse.emf.cdo.util.ValidationException;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.InternalEList;
import org.eclipse.emf.ecore.xmi.XMIException;
import org.eclipse.emf.spi.cdo.InternalCDOObject;

import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;
import com.humanfactor.emf.bindery.keys.EDocumentDuplicateKey;
import com.humanfactor.emf.bindery.keys.EDocumentKeyCheck;
import com.humanfactor.emf.bindery.keys.EDocumentKeyDifference;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Scope;
import com.humanfactor.emf.bindery.keys.EDocumentKeyProblem;

/**
 * The duplicates a document's user has to decide before a Commit (SH-10; 02-engines.md, CDO engine, Business keys):
 * those its key policies make a conflict or reject, and its uncommitted changes brought about.
 */
final class CdoKeys {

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
	private record Kept(EReference reference, Set<CDOID> ids) {
	}

	/** What the server's check says when it refuses a commit: see CdoKeyCheck.REFUSAL in the server's bundle. */
	private static final Pattern REFUSAL = Pattern.compile("EDOC-708 (\\d+):");

	private final EDocumentKeyPolicies policies;
	private final Map<EClass, List<EDocumentKeyPolicy>> byClass = new IdentityHashMap<>();
	private final Set<Kept> kept = new HashSet<>();

	CdoKeys(Map<String, ?> options) {
		policies = new EDocumentKeyPolicies(null, EDocumentKeyPolicies.codeFrom(options));
	}

	/** @return how many elements the server refused to commit because of their keys, if that is why {@code e} failed */
	static OptionalInt refused(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof ValidationException && t.getMessage() != null) {
				Matcher matcher = REFUSAL.matcher(t.getMessage());
				if (matcher.find()) {
					return OptionalInt.of(Integer.parseInt(matcher.group(1)));
				}
			}
		}
		return OptionalInt.empty();
	}

	/** Adds a warning to the model's resource for each mistake in the key policies of its metamodel. */
	void report(Resource resource) {
		if (!resource.getContents().isEmpty()) {
			EPackage metamodel = resource.getContents().get(0).eClass().getEPackage();
			for (EDocumentKeyProblem problem : policies.getProblems(List.of(metamodel))) {
				resource.getWarnings().add(new XMIException(problem.message()));
			}
		}
	}

	/** Keeps these elements with the key they share, until they are committed or rolled back. */
	void keep(Found found) {
		kept.add(new Kept(found.conflict().reference(), ids(found.duplicate())));
	}

	/** Forgets what the user chose to keep. */
	void forget() {
		kept.clear();
	}

	/**
	 * The duplicates to decide.
	 *
	 * @param owners    the elements whose lists are read
	 * @param touched   those of {@code owners} whose own contents may have a new duplicate; of the others, only lists
	 *                  that refer to their elements, and keys compared across the document, are checked
	 * @param committed an element's revision without the uncommitted changes, or null if they add it
	 */
	List<Found> find(CDOView view, Collection<? extends EObject> owners, Set<? extends EObject> touched,
			Function<CDOObject, CDORevision> committed) {
		record Across(EDocumentKeyPolicy policy, Resource document) {
		}
		List<EDocumentDuplicateKey> duplicates = new ArrayList<>();
		Map<Across, Set<EObject>> across = new LinkedHashMap<>();
		for (EObject owner : owners) {
			for (EDocumentKeyPolicy policy : strict(owner.eClass())) {
				if (policy.scope() == Scope.DOCUMENT) {
					across.computeIfAbsent(new Across(policy, owner.eResource()), a -> new LinkedHashSet<>())
							.addAll(elements(view, owner, policy.reference()));
				} else if (!policy.reference().isContainment() || touched.contains(owner)) {
					duplicates.addAll(EDocumentKeyCheck.checkElements(policy, owner,
							elements(view, owner, policy.reference())));
				}
			}
		}
		across.forEach((key, elements) -> duplicates
				.addAll(EDocumentKeyCheck.checkElements(key.policy(), null, elements)));
		List<Found> found = new ArrayList<>();
		for (EDocumentDuplicateKey duplicate : duplicates) {
			boolean rejected = duplicate.policy().onDuplicate() == OnDuplicate.REJECT;
			if (!rejected && isKept(duplicate)) {
				continue;
			}
			List<EObject> mine = duplicate.getNew(element -> committedKey(duplicate, element, committed));
			if (!mine.isEmpty()) {
				List<EObject> theirs = new ArrayList<>(duplicate.elements());
				theirs.removeAll(mine);
				found.add(new Found(new EDocumentKeyConflict(duplicate.policy().reference(), duplicate.owner(),
						duplicate.policy().keys(), duplicate.values(), mine, theirs, rejected), duplicate));
			}
		}
		return found;
	}

	/** The policies of a class's references that don't let every duplicate through. */
	private List<EDocumentKeyPolicy> strict(EClass type) {
		return byClass.computeIfAbsent(type, t -> {
			List<EDocumentKeyPolicy> found = new ArrayList<>();
			for (EReference reference : t.getEAllReferences()) {
				if (reference.isMany()) {
					policies.getPolicy(reference).filter(p -> p.onDuplicate().compareTo(OnDuplicate.CONFLICT) >= 0)
							.ifPresent(found::add);
				}
			}
			return found;
		});
	}

	/** The element's key without the uncommitted changes; null if it wasn't there, or not in the owner's list. */
	private static List<Object> committedKey(EDocumentDuplicateKey duplicate, EObject element,
			Function<CDOObject, CDORevision> committed) {
		CDOObject object = CDOUtil.getCDOObject(element);
		CDORevision revision = committed.apply(object);
		if (revision == null) {
			return null;
		}
		EReference reference = duplicate.policy().reference();
		if (duplicate.policy().scope() == Scope.OWNER && EMFUtil.isPersistent(reference)) {
			CDORevision owner = committed.apply(CDOUtil.getCDOObject(duplicate.owner()));
			if (owner == null || !(((InternalCDORevision) owner).getValue(reference) instanceof List<?> list)
					|| !list.contains(object.cdoID())) {
				return null;
			}
		}
		List<Object> key = new ArrayList<>();
		for (EAttribute attribute : duplicate.policy().keys()) {
			if (EMFUtil.isPersistent(attribute)) {
				key.add(value(revision, attribute));
			} else if (revision == object.cdoRevision()) {
				key.add(element.eGet(attribute)); // derived, from an element that hasn't changed
			} else {
				return null; // derived: what it was isn't known
			}
		}
		return key;
	}

	private static Object value(CDORevision revision, EAttribute attribute) {
		Object value = ((InternalCDORevision) revision).getValue(attribute);
		if (value == null) {
			return attribute.getDefaultValue();
		}
		return value == CDORevisionData.NIL ? null
				: CDOModelUtil.getType(attribute).convertToEMF(attribute.getEType(), value);
	}

	/**
	 * The elements of the owner's list, fetched together if they aren't loaded (ON-04), without those that were
	 * deleted while the list still refers to them.
	 */
	private static List<EObject> elements(CDOView view, EObject owner, EReference reference) {
		InternalEList<?> list = (InternalEList<?>) owner.eGet(reference, false);
		if (list.size() < 2 && EMFUtil.isPersistent(reference) && reference.isContainment()) {
			return elements(list);
		}
		CDORevision revision = CDOUtil.getCDOObject(owner).cdoRevision();
		if (revision != null && EMFUtil.isPersistent(reference)
				&& ((InternalCDORevision) revision).getValue(reference) instanceof List<?> values) {
			List<CDOID> missing = new ArrayList<>();
			for (Object value : values) {
				if (value instanceof CDOID id && !id.isTemporary() && !isLoaded(view, id)) {
					missing.add(id);
				}
			}
			if (missing.size() > 1) {
				view.getSession().getRevisionManager().getRevisions(missing, view, CDORevision.UNCHUNKED,
						CDORevision.DEPTH_NONE, true);
			}
		}
		return elements(list);
	}

	private static boolean isLoaded(CDOView view, CDOID id) {
		CDOObject object = view.getObject(id, false);
		return object != null && ((InternalCDOObject) object).cdoRevision(false) != null;
	}

	private static List<EObject> elements(InternalEList<?> list) {
		List<EObject> elements = new ArrayList<>();
		for (int i = 0; i < list.size(); i++) {
			try {
				if (list.basicGet(i) instanceof EObject element && CDOUtil.getCDOObject(element, false) != null) {
					elements.add(element);
				}
			} catch (ObjectNotFoundException e) {
				// It has no key any more.
			}
		}
		return elements;
	}

	private boolean isKept(EDocumentDuplicateKey duplicate) {
		Set<CDOID> ids = ids(duplicate);
		return kept.stream().anyMatch(k -> k.reference() == duplicate.policy().reference() && k.ids().containsAll(ids));
	}

	private static Set<CDOID> ids(EDocumentDuplicateKey duplicate) {
		Set<CDOID> ids = new HashSet<>();
		duplicate.elements().forEach(element -> ids.add(CDOUtil.getCDOObject(element).cdoID()));
		return ids;
	}
}
