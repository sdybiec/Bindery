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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.FeatureMap;
import org.eclipse.emf.ecore.util.FeatureMapUtil;

/** Makes one element of several that share a key (06-keys.md, Combining). */
final class KeyCombination {

	private final EDocumentKeyPolicy policy;
	private final EObject kept;
	private final List<EObject> dropped;
	/** The element to keep, then the others. */
	private final List<EObject> all;

	/** What one element has where only one can be kept: a feature's value, or a map's entry for a key. */
	private record Held(EObject element, Object value) {
	}

	KeyCombination(EDocumentKeyPolicy policy, EObject kept, Collection<? extends EObject> dropped) {
		this.policy = policy;
		this.kept = kept;
		this.dropped = List.copyOf(dropped);
		all = new ArrayList<>();
		all.add(kept);
		all.addAll(dropped);
	}

	List<EDocumentKeyDifference> getDifferences() {
		List<EDocumentKeyDifference> differences = new ArrayList<>();
		for (EStructuralFeature feature : features()) {
			if (!isWritable(feature)) {
				List<EObject> losing = dropped.stream().filter(element -> loses(element, feature)).toList();
				if (!losing.isEmpty()) {
					List<EObject> elements = new ArrayList<>(has(kept, feature) ? List.of(kept) : List.of());
					elements.addAll(losing);
					differences.add(new EDocumentKeyDifference(feature, null, elements, true));
				}
			} else if (isMap(feature)) {
				for (Object key : mapKeys(feature)) {
					add(differences, feature, key, distinct(feature, entries(feature, key)));
				}
			} else if (!feature.isMany()) {
				add(differences, feature, null, distinct(feature, values(feature)));
			}
		}
		return differences;
	}

	private static void add(List<EDocumentKeyDifference> differences, EStructuralFeature feature, Object key,
			List<Held> held) {
		if (held.size() > 1) {
			differences.add(difference(feature, key, held));
		}
	}

	private static EDocumentKeyDifference difference(EStructuralFeature feature, Object key, List<Held> held) {
		return new EDocumentKeyDifference(feature, key, held.stream().map(Held::element).toList(), false);
	}

	/** Gives the kept element what the others have. They are left to be deleted. */
	void fill(Function<? super EDocumentKeyDifference, ? extends EObject> choices, Collection<? extends EObject> roots) {
		for (EStructuralFeature feature : features()) {
			if (!isWritable(feature)) {
				continue;
			}
			if (FeatureMapUtil.isFeatureMap(feature)) {
				dropped.forEach(element -> addEntries(element, feature));
			} else if (isMap(feature)) {
				for (Object key : mapKeys(feature)) {
					fillEntry(feature, key, choices, roots);
				}
			} else if (feature.isMany()) {
				dropped.forEach(element -> addValues(element, feature));
			} else {
				fillValue(feature, choices, roots);
			}
		}
	}

	private void fillValue(EStructuralFeature feature,
			Function<? super EDocumentKeyDifference, ? extends EObject> choices, Collection<? extends EObject> roots) {
		List<Held> held = values(feature);
		Held winner = choose(feature, null, held, choices);
		if (winner == null) {
			return;
		}
		if (isContainment(feature)) {
			replaceOthers(winner, held, roots);
		}
		if (winner.element() != kept) {
			kept.eSet(feature, winner.value());
		}
	}

	private void fillEntry(EStructuralFeature feature, Object key,
			Function<? super EDocumentKeyDifference, ? extends EObject> choices, Collection<? extends EObject> roots) {
		List<Held> held = entries(feature, key);
		Held winner = choose(feature, key, held, choices);
		if (winner == null) {
			return;
		}
		List<Object> entries = list(kept, feature);
		int index = held.get(0).element() == kept ? entries.indexOf(held.get(0).value()) : entries.size();
		replaceOthers(winner, held, roots);
		if (winner.element() != kept) {
			entries.add(index, winner.value());
		}
	}

	private static Held choose(EStructuralFeature feature, Object key, List<Held> held,
			Function<? super EDocumentKeyDifference, ? extends EObject> choices) {
		List<Held> distinct = distinct(feature, held);
		if (distinct.size() < 2) {
			return distinct.isEmpty() ? null : distinct.get(0);
		}
		EObject chosen = choices.apply(difference(feature, key, distinct));
		return distinct.stream().filter(each -> each.element() == chosen).findFirst().orElse(distinct.get(0));
	}

	/** Deletes the contained objects that lost their place to {@code winner}, which takes over references to them. */
	private static void replaceOthers(Held winner, List<Held> held, Collection<? extends EObject> roots) {
		List<EObject> others = held.stream().filter(each -> each.element() != winner.element()).map(Held::value)
				.filter(Objects::nonNull).map(EObject.class::cast).toList();
		if (winner.value() != null) {
			EDocumentDuplicateKey.replace((EObject) winner.value(), others, roots);
		} else {
			EcoreUtil.deleteAll(others, true);
		}
	}

	/** Moves what a list contains, and adds to one that contains nothing the values only {@code element}'s has. */
	private void addValues(EObject element, EStructuralFeature feature) {
		if (!has(element, feature)) {
			return;
		}
		List<Object> values = list(kept, feature);
		if (isContainment(feature)) {
			values.addAll(List.copyOf(list(element, feature)));
			return;
		}
		List<Object> matched = new ArrayList<>(values);
		for (Object value : new ArrayList<>(list(element, feature))) {
			if (!isBetweenThem(element, value) && !removeEqual(matched, feature, own(element, value))) {
				values.add(own(element, value));
			}
		}
	}

	private void addEntries(EObject element, EStructuralFeature feature) {
		if (!has(element, feature)) {
			return;
		}
		FeatureMap entries = (FeatureMap) kept.eGet(feature);
		List<FeatureMap.Entry> matched = new ArrayList<>(entries);
		for (FeatureMap.Entry entry : new ArrayList<>((FeatureMap) element.eGet(feature))) {
			EStructuralFeature type = entry.getEStructuralFeature();
			if (isContainment(type)) {
				entries.add(type, entry.getValue());
			} else if (!isBetweenThem(element, entry.getValue())) {
				Object value = own(element, entry.getValue());
				FeatureMap.Entry equal = matched.stream()
						.filter(each -> each.getEStructuralFeature() == type && equal(type, each.getValue(), value))
						.findFirst().orElse(null);
				if (equal == null) {
					entries.add(type, value);
				} else {
					matched.remove(equal);
				}
			}
		}
	}

	private static boolean removeEqual(List<Object> values, EStructuralFeature feature, Object value) {
		for (int i = 0; i < values.size(); i++) {
			if (equal(feature, values.get(i), value)) {
				values.remove(i);
				return true;
			}
		}
		return false;
	}

	// ---- what the elements have --------------------------------------------------------------------------------------

	/** The features to combine: not the keys, which are the same, nor what is computed or not stored. */
	private Set<EStructuralFeature> features() {
		Set<EStructuralFeature> features = new LinkedHashSet<>();
		all.forEach(element -> features.addAll(element.eClass().getEAllStructuralFeatures()));
		features.removeIf(feature -> !isStored(feature) || policy.keys().contains(feature));
		return features;
	}

	private boolean isWritable(EStructuralFeature feature) {
		return has(kept, feature) && feature.isChangeable()
				&& !(feature == kept.eClass().getEIDAttribute() && kept.eIsSet(feature));
	}

	/** Whether the kept element, which can't be given {@code element}'s value, doesn't have it. */
	private boolean loses(EObject element, EStructuralFeature feature) {
		if (!has(element, feature) || !element.eIsSet(feature)) {
			return false;
		}
		if (!has(kept, feature)) {
			return true;
		}
		if (FeatureMapUtil.isFeatureMap(feature)) {
			return !equalEntries((FeatureMap) kept.eGet(feature), (FeatureMap) element.eGet(feature));
		}
		if (feature.isMany()) {
			List<Object> matched = new ArrayList<>(list(kept, feature));
			return list(element, feature).stream().anyMatch(value -> !isBetweenThem(element, value)
					&& !removeEqual(matched, feature, own(element, value)));
		}
		Object value = element.eGet(feature);
		return !isBetweenThem(element, value)
				&& !(kept.eIsSet(feature) && equal(feature, kept.eGet(feature), own(element, value)));
	}

	/** Each element's value of a feature that has one, for those that have it set. */
	private List<Held> values(EStructuralFeature feature) {
		List<Held> held = new ArrayList<>();
		for (EObject element : all) {
			if (has(element, feature) && element.eIsSet(feature) && !isBetweenThem(element, element.eGet(feature))) {
				held.add(new Held(element, own(element, element.eGet(feature))));
			}
		}
		return held;
	}

	private List<Object> mapKeys(EStructuralFeature feature) {
		Set<Object> keys = new LinkedHashSet<>();
		for (EObject element : all) {
			if (has(element, feature)) {
				list(element, feature).forEach(entry -> keys.add(mapKey(entry)));
			}
		}
		return new ArrayList<>(keys);
	}

	private List<Held> entries(EStructuralFeature feature, Object key) {
		List<Held> held = new ArrayList<>();
		for (EObject element : all) {
			if (has(element, feature)) {
				list(element, feature).stream().filter(entry -> Objects.equals(mapKey(entry), key)).findFirst()
						.ifPresent(entry -> held.add(new Held(element, entry)));
			}
		}
		return held;
	}

	private static Object mapKey(Object entry) {
		EObject object = (EObject) entry;
		return object.eGet(object.eClass().getEStructuralFeature("key"));
	}

	private static List<Held> distinct(EStructuralFeature feature, List<Held> held) {
		List<Held> distinct = new ArrayList<>();
		for (Held each : held) {
			if (distinct.stream().noneMatch(other -> equal(feature, other.value(), each.value()))) {
				distinct.add(each);
			}
		}
		return distinct;
	}

	/** Whether a value is another of the elements to combine: a reference between them says nothing once they are one. */
	private boolean isBetweenThem(EObject element, Object value) {
		return value != element && value instanceof EObject object && all.contains(object);
	}

	/** An element's reference to itself is one to the kept element. */
	private Object own(EObject element, Object value) {
		return value == element ? kept : value;
	}

	// ---- comparing ---------------------------------------------------------------------------------------------------

	/** Whether two values are the same: attributes by value, references by target, contained objects by content. */
	private static boolean equal(EStructuralFeature feature, Object one, Object other) {
		if (one == other) {
			return true;
		}
		if (one == null || other == null) {
			return false;
		}
		if (!(feature instanceof EReference reference)) {
			return Objects.deepEquals(one, other);
		}
		EObject left = (EObject) one;
		EObject right = (EObject) other;
		if (left.eIsProxy() && right.eIsProxy()) {
			return ((InternalEObject) left).eProxyURI().equals(((InternalEObject) right).eProxyURI());
		}
		return reference.isContainment() && equalContent(left, right);
	}

	private static boolean equalContent(EObject one, EObject other) {
		if (one.eClass() != other.eClass()) {
			return false;
		}
		for (EStructuralFeature feature : one.eClass().getEAllStructuralFeatures()) {
			if (!isStored(feature)) {
				continue;
			}
			if (one.eIsSet(feature) != other.eIsSet(feature)) {
				return false;
			}
			if (FeatureMapUtil.isFeatureMap(feature)) {
				if (!equalEntries((FeatureMap) one.eGet(feature), (FeatureMap) other.eGet(feature))) {
					return false;
				}
			} else if (feature.isMany()) {
				List<Object> left = list(one, feature);
				List<Object> right = list(other, feature);
				if (left.size() != right.size()) {
					return false;
				}
				for (int i = 0; i < left.size(); i++) {
					if (!equal(feature, left.get(i), right.get(i))) {
						return false;
					}
				}
			} else if (!equal(feature, one.eGet(feature), other.eGet(feature))) {
				return false;
			}
		}
		return true;
	}

	private static boolean equalEntries(FeatureMap one, FeatureMap other) {
		if (one.size() != other.size()) {
			return false;
		}
		for (int i = 0; i < one.size(); i++) {
			EStructuralFeature feature = one.getEStructuralFeature(i);
			if (feature != other.getEStructuralFeature(i) || !equal(feature, one.getValue(i), other.getValue(i))) {
				return false;
			}
		}
		return true;
	}

	// ---- features ----------------------------------------------------------------------------------------------------

	private static boolean isStored(EStructuralFeature feature) {
		return !feature.isDerived() && !feature.isTransient()
				&& !(feature instanceof EReference reference && reference.isContainer());
	}

	private static boolean has(EObject element, EStructuralFeature feature) {
		return element.eClass().getEAllStructuralFeatures().contains(feature);
	}

	private static boolean isContainment(EStructuralFeature feature) {
		return feature instanceof EReference reference && reference.isContainment();
	}

	private static boolean isMap(EStructuralFeature feature) {
		return feature.isMany() && isContainment(feature) && Map.Entry.class.getName()
				.equals(((EReference) feature).getEReferenceType().getInstanceClassName());
	}

	@SuppressWarnings("unchecked")
	private static List<Object> list(EObject element, EStructuralFeature feature) {
		return (List<Object>) element.eGet(feature);
	}
}
