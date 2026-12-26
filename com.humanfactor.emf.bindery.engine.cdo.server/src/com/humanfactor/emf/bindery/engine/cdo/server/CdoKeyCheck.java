/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.server;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.model.EMFUtil;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.server.CDOServerUtil;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.IStoreAccessor.CommitContext;
import org.eclipse.emf.cdo.server.ITransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.ObjectNotFoundException;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.InternalEList;
import org.eclipse.net4j.util.om.monitor.OMMonitor;

import com.humanfactor.emf.bindery.keys.EDocumentDuplicateKey;
import com.humanfactor.emf.bindery.keys.EDocumentKeyCheck;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Scope;

/**
 * Refuses a commit to a CDO repository that gives two elements the same business key, where the reference's key policy
 * is {@link OnDuplicate#REJECT} (SH-10; 02-engines.md, CDO engine, Business keys). It covers clients that don't check
 * keys, and two users who commit at the same moment. A duplicate that was there before never stops a commit.
 * <p>
 * The other policies are left to the client: under {@link OnDuplicate#CONFLICT} a user may have chosen to keep both
 * elements, which the server can't tell.
 * <p>
 * The policies come from the metamodel the repository stores, so the server doesn't need the application's own.
 */
public final class CdoKeyCheck implements IRepository.WriteAccessHandler {

	/**
	 * What the message of a refused commit starts with; then come a space, the number of elements the commit gave a key
	 * that is in use, and an explanation for clients other than Bindery.
	 */
	public static final String REFUSAL = "EDOC-708";

	private CdoKeyCheck() {
	}

	/**
	 * Adds the check to {@code repository}, before or after it is activated.
	 *
	 * @throws IllegalStateException if the repository doesn't serialize its commits: two commits at the same moment
	 *                               could then each miss the other's change, and store a duplicate
	 */
	public static void install(IRepository repository) {
		// The property, because the repository reads it only when it is activated.
		if (!Boolean.parseBoolean(repository.getProperties().get(IRepository.Props.SERIALIZE_COMMITS))) {
			throw new IllegalStateException("The repository " + repository.getName() + " can't check business keys: set its"
					+ " property " + IRepository.Props.SERIALIZE_COMMITS + " to true");
		}
		repository.addHandler(new CdoKeyCheck());
	}

	@Override
	public void handleTransactionBeforeCommitting(ITransaction transaction, CommitContext context, OMMonitor monitor) {
		if (context.getNewObjects().length == 0 && context.getDirtyObjectDeltas().length == 0) {
			return;
		}
		List<EDocumentKeyPolicy> policies = rejecting(context.getPackageRegistry().values());
		if (policies.isEmpty()) {
			return;
		}
		CDOView after = CDOServerUtil.openView(context);
		CDOView before = CDOServerUtil.openView(transaction);
		try {
			Set<EObject> elements = new LinkedHashSet<>();
			Set<String> where = new TreeSet<>();
			for (EDocumentDuplicateKey duplicate : new Check(policies, after).run(context)) {
				List<EObject> made = duplicate.getNew(element -> committedKey(duplicate, element, before));
				if (!made.isEmpty()) {
					elements.addAll(made);
					where.add(name(duplicate.policy().reference()) + " " + duplicate.values());
				}
			}
			if (!elements.isEmpty()) {
				throw new TransactionValidationException(REFUSAL + " " + elements.size() + ": a key is already in use, in "
						+ String.join("; ", where));
			}
		} finally {
			after.close();
			before.close();
		}
	}

	@Override
	public void handleTransactionAfterCommitted(ITransaction transaction, CommitContext context, OMMonitor monitor) {
		// Everything was checked before.
	}

	private static String name(EReference reference) {
		return reference.getEContainingClass().getName() + "." + reference.getName();
	}

	/**
	 * The policies that reject duplicates. One with a derived key is left out: the server has the metamodel but not
	 * the application's code, so it can't work the value out.
	 */
	private static List<EDocumentKeyPolicy> rejecting(Collection<?> packages) {
		EDocumentKeyPolicies policies = new EDocumentKeyPolicies();
		List<EDocumentKeyPolicy> found = new ArrayList<>();
		for (Object each : packages) {
			// Each subpackage is in the registry too.
			for (EClassifier classifier : each instanceof EPackage p ? p.getEClassifiers() : List.<EClassifier>of()) {
				if (classifier instanceof EClass type) {
					for (EReference reference : type.getEReferences()) {
						policies.getPolicy(reference).filter(p -> p.onDuplicate() == OnDuplicate.REJECT
								&& EMFUtil.isPersistent(reference) && p.keys().stream().allMatch(EMFUtil::isPersistent))
								.ifPresent(found::add);
					}
				}
			}
		}
		return found;
	}

	/** The element's key before the commit, or null if it wasn't there, or wasn't among those it is compared with. */
	private static List<Object> committedKey(EDocumentDuplicateKey duplicate, EObject element, CDOView before) {
		CDOObject now = CDOUtil.getCDOObject(element);
		EObject old = find(before, now.cdoID());
		if (old == null) {
			return null;
		}
		if (duplicate.policy().scope() == Scope.DOCUMENT) {
			CDOResource resource = CDOUtil.getCDOObject(old).cdoResource();
			if (resource == null || !resource.cdoID().equals(now.cdoResource().cdoID())) {
				return null;
			}
		} else {
			EObject owner = find(before, CDOUtil.getCDOObject(duplicate.owner()).cdoID());
			if (owner == null || !elements(owner, duplicate.policy().reference()).contains(old)) {
				return null;
			}
		}
		List<Object> key = new ArrayList<>();
		duplicate.policy().keys().forEach(attribute -> key.add(old.eGet(attribute)));
		return key;
	}

	private static EObject find(CDOView view, CDOID id) {
		try {
			return CDOUtil.getEObject(view.getObject(id));
		} catch (ObjectNotFoundException e) {
			return null;
		}
	}

	/** The elements of the owner's list, without those that were deleted while the list still refers to them. */
	private static Set<EObject> elements(EObject owner, EReference reference) {
		Set<EObject> elements = new LinkedHashSet<>();
		InternalEList<?> list = (InternalEList<?>) owner.eGet(reference, false);
		for (int i = 0; i < list.size(); i++) {
			try {
				if (list.basicGet(i) instanceof EObject element) {
					elements.add(element);
				}
			} catch (ObjectNotFoundException e) {
				// It has no key any more.
			}
		}
		return elements;
	}

	/** Finds the duplicates in the lists a commit touches. */
	private static final class Check {

		private final List<EDocumentKeyPolicy> policies;
		private final CDOView view;
		/** For each owner, the lists of its own to check. */
		private final Map<EObject, Set<EDocumentKeyPolicy>> lists = new LinkedHashMap<>();
		/** For each document, the policies that take all of it: where any list may hold a changed element. */
		private final Map<CDOResource, Set<EDocumentKeyPolicy>> documents = new LinkedHashMap<>();

		Check(List<EDocumentKeyPolicy> policies, CDOView view) {
			this.policies = policies;
			this.view = view;
		}

		List<EDocumentDuplicateKey> run(CommitContext context) {
			for (CDORevision revision : context.getNewObjects()) {
				add(revision.getID(), revision.getEClass(), null);
			}
			for (CDORevisionDelta delta : context.getDirtyObjectDeltas()) {
				add(delta.getID(), delta.getEClass(), delta);
			}
			List<EDocumentDuplicateKey> duplicates = new ArrayList<>();
			lists.forEach((owner, checked) -> checked.forEach(policy -> duplicates
					.addAll(EDocumentKeyCheck.checkElements(policy, owner, elements(owner, policy.reference())))));
			documents.forEach((resource, checked) -> checkDocument(resource, checked, duplicates));
			return duplicates;
		}

		/** @param delta what changed in the element, or null if it is new */
		private void add(CDOID id, EClass type, CDORevisionDelta delta) {
			for (EDocumentKeyPolicy policy : policies) {
				EReference reference = policy.reference();
				boolean list = reference.getEContainingClass().isSuperTypeOf(type) && changed(delta, reference);
				boolean key = reference.getEReferenceType().isSuperTypeOf(type)
						&& policy.keys().stream().anyMatch(attribute -> changed(delta, attribute));
				if (!list && !key) {
					continue;
				}
				CDOObject object = view.getObject(id);
				EObject element = CDOUtil.getEObject(object);
				if (policy.scope() == Scope.DOCUMENT) {
					documents.computeIfAbsent(object.cdoResource(), r -> new LinkedHashSet<>()).add(policy);
					continue;
				}
				if (list) {
					lists.computeIfAbsent(element, e -> new LinkedHashSet<>()).add(policy);
				}
				if (key && reference.isContainment()) {
					if (element.eContainmentFeature() == reference) {
						lists.computeIfAbsent(element.eContainer(), e -> new LinkedHashSet<>()).add(policy);
					}
				} else if (key && delta != null) { // a new element is only in lists that changed with it
					documents.computeIfAbsent(object.cdoResource(), r -> new LinkedHashSet<>()).add(policy);
				}
			}
		}

		private static boolean changed(CDORevisionDelta delta, EStructuralFeature feature) {
			return delta == null || delta.getFeatureDelta(feature) != null;
		}

		private void checkDocument(CDOResource resource, Set<EDocumentKeyPolicy> checked,
				List<EDocumentDuplicateKey> duplicates) {
			Map<EDocumentKeyPolicy, Set<EObject>> across = new LinkedHashMap<>();
			EcoreUtil.getAllContents(resource.getContents()).forEachRemaining(owner -> {
				for (EDocumentKeyPolicy policy : checked) {
					if (!policy.reference().getEContainingClass().isInstance(owner)) {
						continue;
					}
					Set<EObject> elements = elements((EObject) owner, policy.reference());
					if (policy.scope() == Scope.DOCUMENT) {
						across.computeIfAbsent(policy, p -> new LinkedHashSet<>()).addAll(elements);
					} else if (!lists.getOrDefault(owner, Set.of()).contains(policy)) {
						duplicates.addAll(EDocumentKeyCheck.checkElements(policy, (EObject) owner, elements));
					}
				}
			});
			across.forEach((policy, elements) -> duplicates
					.addAll(EDocumentKeyCheck.checkElements(policy, null, elements)));
		}
	}
}
