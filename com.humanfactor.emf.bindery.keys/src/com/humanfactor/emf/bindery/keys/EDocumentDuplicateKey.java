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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.function.Function;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;

/**
 * Two or more elements of one reference that have the same key, from {@link EDocumentKeyCheck}.
 *
 * @param policy   the policy they break, with the reference and its keys
 * @param owner    the element whose list they are in, or null when the whole document was compared
 * @param values   the first element's value of each key, null for one that is unset. The others' may be written
 *                 differently, where the policy's comparison lets them.
 * @param elements the elements, in the document's order
 */
public record EDocumentDuplicateKey(EDocumentKeyPolicy policy, EObject owner, List<Object> values,
		List<EObject> elements) {

	public EDocumentDuplicateKey {
		values = Collections.unmodifiableList(new ArrayList<>(values));
		elements = List.copyOf(elements);
	}

	/**
	 * The elements that got this key by changes that aren't committed: at the committed version they weren't in the
	 * list, or had another key.
	 *
	 * @param committedKey an element's values for the policy's keys at the committed version; null if it wasn't there,
	 *                     or, where one owner's list is compared, wasn't in the owner's list
	 * @return the elements, in the document's order; empty if the changes have no part in the duplicate, as when the
	 *         elements shared another key before and were changed together
	 */
	public List<EObject> getNew(Function<? super EObject, ? extends List<?>> committedKey) {
		List<EObject> changed = new ArrayList<>();
		List<?> first = null;
		boolean sameBefore = true;
		for (EObject element : elements) {
			List<?> before = committedKey.apply(element);
			List<Object> now = new ArrayList<>();
			policy.keys().forEach(key -> now.add(element.eGet(key)));
			if (before == null || !policy.isSameKey(before, now)) {
				changed.add(element);
			}
			first = first == null ? before : first;
			sameBefore &= before != null && policy.isSameKey(first, before);
		}
		return sameBefore ? List.of() : changed;
	}

	/**
	 * Keeps one of the elements in place of others (06-keys.md, Deciding a duplicate). In a list that contains its
	 * elements, the others are deleted with everything in them, and references to them then point to the one kept,
	 * except where it can't take them: a reference of the kept element's own, one whose type it doesn't have, and one
	 * whose opposite holds a single element and is set already. References to elements inside the others are removed.
	 * In a list that only refers to its elements, the others are taken out of the list, and stay in the document.
	 *
	 * @param kept    the element to keep
	 * @param dropped the others
	 * @param roots   the contents of the document's resources
	 * @throws IllegalArgumentException if one of {@code dropped} contains {@code kept}, or is it; nothing is changed
	 */
	public void keep(EObject kept, Collection<? extends EObject> dropped, Collection<? extends EObject> roots) {
		EReference reference = policy.reference();
		if (dropped.contains(kept) || reference.isContainment() && EcoreUtil.isAncestor(dropped, kept)) {
			throw new IllegalArgumentException("The element to keep is in one that would be dropped");
		}
		if (dropped.isEmpty()) {
			return;
		}
		if (!reference.isContainment()) {
			if (owner != null) {
				((List<?>) owner.eGet(reference)).removeAll(dropped);
				return;
			}
			for (Iterator<EObject> all = EcoreUtil.getAllContents(roots); all.hasNext();) {
				EObject each = all.next();
				if (reference.getEContainingClass().isInstance(each)) {
					((List<?>) each.eGet(reference)).removeAll(dropped);
				}
			}
			return;
		}
		replace(kept, dropped, roots);
	}

	/**
	 * What the elements differ in, for the user to choose before {@link #combine} (06-keys.md, Combining).
	 *
	 * @param kept    the element to keep
	 * @param dropped the others
	 * @return the differences, in the order of the features; empty if {@code kept} can take all the others have
	 */
	public List<EDocumentKeyDifference> getDifferences(EObject kept, Collection<? extends EObject> dropped) {
		return new KeyCombination(policy, kept, dropped).getDifferences();
	}

	/**
	 * Makes one element of several (06-keys.md, Combining): gives {@code kept} what only the others have, then deletes
	 * them as {@link #keep} does. Objects the others contain move to {@code kept}, with the references to them.
	 *
	 * @param kept    the element to keep
	 * @param dropped the others
	 * @param choices for each of {@link #getDifferences} that isn't read-only, the element whose value to take. For
	 *                null, or an element that isn't one of the difference's, the first of them is taken.
	 * @param roots   the contents of the document's resources
	 * @throws IllegalArgumentException if the list only refers to its elements, or one of {@code dropped} contains
	 *                                  {@code kept}, or is it; nothing is changed
	 */
	public void combine(EObject kept, Collection<? extends EObject> dropped,
			Function<? super EDocumentKeyDifference, ? extends EObject> choices, Collection<? extends EObject> roots) {
		if (!policy.reference().isContainment()) {
			throw new IllegalArgumentException("Only the elements of a list that contains them can be combined");
		}
		if (dropped.contains(kept) || EcoreUtil.isAncestor(dropped, kept)) {
			throw new IllegalArgumentException("The element to keep is in one that would be dropped");
		}
		new KeyCombination(policy, kept, dropped).fill(choices, roots);
		replace(kept, dropped, roots);
	}

	/** Deletes {@code dropped} with everything in them, and points the references to them at {@code kept}. */
	static void replace(EObject kept, Collection<? extends EObject> dropped, Collection<? extends EObject> roots) {
		if (dropped.isEmpty()) {
			return;
		}
		EcoreUtil.UsageCrossReferencer.findAll(dropped, roots).forEach((element, usages) -> {
			for (EStructuralFeature.Setting usage : List.copyOf(usages)) {
				if (usage.getEObject() != kept && !EcoreUtil.isAncestor(dropped, usage.getEObject())) {
					point(usage, element, kept);
				}
			}
		});
		EcoreUtil.deleteAll(dropped, true);
	}

	/** Points a reference to {@code from} at {@code to}, if it can hold it; deleting {@code from} clears it if not. */
	private static void point(EStructuralFeature.Setting usage, EObject from, EObject to) {
		if (!(usage.getEStructuralFeature() instanceof EReference reference) || !reference.isChangeable()
				|| reference.isDerived() || reference.isContainment() || reference.isContainer()
				|| !reference.getEReferenceType().isInstance(to)) {
			return;
		}
		EReference opposite = reference.getEOpposite();
		if (opposite != null && !opposite.isMany() && to.eIsSet(opposite)) {
			return; // the kept element has one of its own there
		}
		EObject holder = usage.getEObject();
		if (!reference.isMany()) {
			holder.eSet(reference, to);
			return;
		}
		@SuppressWarnings("unchecked")
		List<EObject> list = (List<EObject>) holder.eGet(reference);
		int index = list.indexOf(from);
		if (index >= 0 && !list.contains(to)) {
			list.set(index, to);
		}
	}
}
