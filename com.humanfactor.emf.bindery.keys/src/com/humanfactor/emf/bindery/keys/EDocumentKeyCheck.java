/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.keys;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.InternalEList;

import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Comparison;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.EmptyKeys;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Scope;

/**
 * Finds the elements that have the same key (06-keys.md, Finding duplicates). It looks at the model as it is, however
 * a duplicate arose, and skips references whose policy is {@link OnDuplicate#ALLOW}.
 * <p>
 * The check doesn't resolve proxies, so it never loads a resource. An element held as a proxy is compared if the
 * resource it is in is already loaded, and skipped if not.
 */
public final class EDocumentKeyCheck {

	private final EDocumentKeyPolicies policies;

	public EDocumentKeyCheck(EDocumentKeyPolicies policies) {
		this.policies = policies;
	}

	/**
	 * The duplicates in a whole document, in the order of the first element of each list.
	 *
	 * @param roots the contents of each of the document's resources
	 */
	public List<EDocumentDuplicateKey> check(Collection<? extends EObject> roots) {
		List<EDocumentDuplicateKey> duplicates = new ArrayList<>();
		// For each reference compared across the document, its elements so far.
		Map<EDocumentKeyPolicy, Set<EObject>> across = new LinkedHashMap<>();
		Set<EObject> seen = new LinkedHashSet<>(); // a child in a resource of its own is reached twice
		Deque<Iterator<? extends EObject>> path = new ArrayDeque<>();
		path.push(roots.iterator());
		while (!path.isEmpty()) {
			if (!path.peek().hasNext()) {
				path.pop();
				continue;
			}
			EObject owner = path.peek().next();
			if (owner.eIsProxy() || !seen.add(owner)) {
				continue;
			}
			for (EDocumentKeyPolicy policy : policies(owner)) {
				if (policy.scope() == Scope.DOCUMENT) {
					across.computeIfAbsent(policy, p -> new LinkedHashSet<>()).addAll(elements(owner, policy.reference()));
				} else {
					find(policy, owner, elements(owner, policy.reference()), duplicates);
				}
			}
			path.push(((InternalEList<EObject>) owner.eContents()).basicIterator());
		}
		across.forEach((policy, elements) -> find(policy, null, elements, duplicates));
		return duplicates;
	}

	/**
	 * The duplicates in one element's own lists, such as while it is being edited. Leaves out the references that are
	 * compared across the document, which takes the whole document.
	 */
	public List<EDocumentDuplicateKey> checkLists(EObject owner) {
		List<EDocumentDuplicateKey> duplicates = new ArrayList<>();
		for (EDocumentKeyPolicy policy : policies(owner)) {
			if (policy.scope() == Scope.OWNER) {
				find(policy, owner, elements(owner, policy.reference()), duplicates);
			}
		}
		return duplicates;
	}

	private List<EDocumentKeyPolicy> policies(EObject owner) {
		List<EDocumentKeyPolicy> found = new ArrayList<>(2);
		for (EReference reference : owner.eClass().getEAllReferences()) {
			if (reference.isMany()) {
				policies.getPolicy(reference).filter(p -> p.onDuplicate() != OnDuplicate.ALLOW).ifPresent(found::add);
			}
		}
		return found;
	}

	private static void find(EDocumentKeyPolicy policy, EObject owner, Set<EObject> elements,
			List<EDocumentDuplicateKey> duplicates) {
		if (elements.size() < 2) {
			return;
		}
		Map<List<Object>, List<EObject>> byKey = new LinkedHashMap<>();
		for (EObject element : elements) {
			if (policy.emptyKeys() == EmptyKeys.COMPARE
					|| !policy.keys().stream().allMatch(key -> isEmpty(element, key))) {
				byKey.computeIfAbsent(key(element, policy), k -> new ArrayList<>(1)).add(element);
			}
		}
		for (List<EObject> same : byKey.values()) {
			if (same.size() > 1) {
				duplicates.add(new EDocumentDuplicateKey(policy, owner,
						policy.keys().stream().map(same.get(0)::eGet).toList(), same));
			}
		}
	}

	private static List<Object> key(EObject element, EDocumentKeyPolicy policy) {
		List<Object> key = new ArrayList<>(policy.keys().size());
		for (EAttribute attribute : policy.keys()) {
			Object value = element.eGet(attribute);
			key.add(value instanceof String text ? comparable(text, policy.comparison()) : value);
		}
		return key;
	}

	private static String comparable(String text, Comparison comparison) {
		if (comparison == Comparison.EXACT) {
			return text;
		}
		String spaced = comparison == Comparison.NORMALIZED ? singleSpaced(text) : text;
		// Upper case first: "ß" and "SS", or the two forms of the Greek "s", are then the same.
		return spaced.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT);
	}

	private static String singleSpaced(String text) {
		StringBuilder result = new StringBuilder(text.length());
		boolean space = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (isSpace(c)) {
				space = true;
			} else {
				if (space && !result.isEmpty()) {
					result.append(' ');
				}
				space = false;
				result.append(c);
			}
		}
		return result.toString();
	}

	private static boolean isSpace(char c) {
		return Character.isWhitespace(c) || Character.isSpaceChar(c); // the second has the no-break spaces
	}

	private static boolean isEmpty(EObject element, EAttribute key) {
		if (!element.eIsSet(key)) {
			return true;
		}
		Object value = element.eGet(key);
		return value == null || value instanceof String text && text.chars().allMatch(c -> isSpace((char) c));
	}

	/** The elements of the owner's list that are loaded, each once. */
	private static Set<EObject> elements(EObject owner, EReference reference) {
		Set<EObject> elements = new LinkedHashSet<>();
		List<?> list = (List<?>) owner.eGet(reference, false);
		Iterator<?> each = list instanceof InternalEList<?> internal ? internal.basicIterator() : list.iterator();
		while (each.hasNext()) {
			if (each.next() instanceof EObject element) {
				EObject loaded = element.eIsProxy() ? loaded(owner, element) : element;
				if (loaded != null) {
					elements.add(loaded);
				}
			}
		}
		return elements;
	}

	/** The element a proxy stands for, if its resource is loaded, or null. */
	private static EObject loaded(EObject owner, EObject proxy) {
		URI uri = ((InternalEObject) proxy).eProxyURI();
		Resource from = owner.eResource();
		if (from == null || from.getResourceSet() == null || uri.fragment() == null) {
			return null;
		}
		Resource in = from.getResourceSet().getResource(uri.trimFragment(), false);
		return in == null || !in.isLoaded() ? null : in.getEObject(uri.fragment());
	}
}
