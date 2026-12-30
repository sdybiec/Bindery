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
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.emf.common.util.ECollections;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.ExtendedMetaData;
import org.eclipse.emf.ecore.util.FeatureMap;
import org.eclipse.emf.ecore.util.InternalEList;

/**
 * The value of a reference, or of the feature map it belongs to, with some links that can be taken out for a while and
 * put back in their places.
 */
final class EmfStoreLinkValues {

	private final EObject element;
	private final EStructuralFeature feature;
	private final List<Object> values;
	private final List<Object> others;

	private EmfStoreLinkValues(EObject element, EStructuralFeature feature, Predicate<EObject> which) {
		this.element = element;
		this.feature = feature;
		this.values = values();
		this.others = values.stream().filter(value -> !isLink(value, which)).toList();
	}

	/** @return the references in {@code root}'s tree with links to {@code which} elements */
	static List<EmfStoreLinkValues> find(EObject root, Predicate<EObject> which) {
		List<EmfStoreLinkValues> found = new ArrayList<>();
		for (Iterator<EObject> all = EcoreUtil.getAllContents(Set.of(root)); all.hasNext();) {
			EObject element = all.next();
			Set<EStructuralFeature> features = new LinkedHashSet<>();
			for (EReference reference : element.eClass().getEAllReferences()) {
				EStructuralFeature group = ExtendedMetaData.INSTANCE.getGroup(reference);
				EStructuralFeature feature = group == null ? reference : group;
				if (!reference.isContainment() && !reference.isContainer() && feature.isChangeable()
						&& !feature.isDerived() && !feature.isTransient()) {
					features.add(feature);
				}
			}
			for (EStructuralFeature feature : features) {
				EmfStoreLinkValues values = new EmfStoreLinkValues(element, feature, which);
				if (values.others.size() < values.values.size()) {
					found.add(values);
				}
			}
		}
		return found;
	}

	private static boolean isLink(Object value, Predicate<EObject> which) {
		boolean link = !(value instanceof FeatureMap.Entry entry)
				|| entry.getEStructuralFeature() instanceof EReference reference && !reference.isContainment();
		return link && target(value) instanceof EObject target && which.test(target);
	}

	private static Object target(Object value) {
		return value instanceof FeatureMap.Entry entry ? entry.getValue() : value;
	}

	EObject element() {
		return element;
	}

	private List<Object> values() {
		Object value = element.eGet(feature, false);
		return !feature.isMany() ? value == null ? List.of() : List.of(value)
				: value instanceof InternalEList<?> list ? new ArrayList<>(list.basicList())
						: new ArrayList<>((List<?>) value);
	}

	void takeOut() {
		set(others);
	}

	/** Makes the value what it was, when nothing but the links has changed. */
	void restore() {
		set(values);
	}

	/** Puts the links back: in their places, or at the end if other values changed meanwhile. */
	void putBack() {
		List<Object> now = values();
		if (now.equals(others)) {
			set(values);
		} else if (feature.isMany()) {
			List<Object> all = new ArrayList<>(now);
			values.stream().filter(value -> !others.contains(value) && !now.contains(value)).forEach(all::add);
			set(all);
		}
	}

	/** Does it without telling anybody, so neither EMFStore nor an editor sees a change. */
	void silently(Runnable change) {
		List<EObject> silent = new ArrayList<>();
		silent.add(element);
		values.stream().filter(value -> !others.contains(value) && target(value) instanceof EObject)
				.forEach(value -> silent.add((EObject) target(value)));
		silent.removeIf(each -> !each.eDeliver());
		silent.forEach(each -> each.eSetDeliver(false));
		try {
			change.run();
		} finally {
			silent.forEach(each -> each.eSetDeliver(true));
		}
	}

	@SuppressWarnings("unchecked")
	private void set(List<Object> to) {
		if (feature.isMany()) {
			ECollections.setEList((EList<Object>) element.eGet(feature), to);
		} else if (to.isEmpty()) {
			element.eUnset(feature);
		} else {
			element.eSet(feature, to.get(0));
		}
	}
}
