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

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Comparison;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.EmptyKeys;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Scope;

/**
 * What one source says about a reference's key policy (06-keys.md, Where it comes from). A setting that is null is
 * left to the sources before it.
 *
 * @param keys the names of the key attributes, or null
 */
public record EDocumentKeySettings(List<String> keys, Scope scope, Comparison comparison, EmptyKeys emptyKeys,
		OnDuplicate onDuplicate) {

	/** The detail that names the keys, separated by spaces. */
	public static final String KEY = "key";
	/** {@code owner} or {@code document}. */
	public static final String SCOPE = "key.scope";
	/** {@code exact}, {@code ignoreCase} or {@code normalized}. */
	public static final String COMPARE = "key.compare";
	/** {@code ignore} or {@code compare}. */
	public static final String EMPTY = "key.empty";
	/** {@code allow}, {@code warn}, {@code conflict} or {@code reject}. */
	public static final String ON_DUPLICATE = "key.onDuplicate";

	private static final Map<String, Scope> SCOPES = Map.of("owner", Scope.OWNER, "document", Scope.DOCUMENT);
	private static final Map<String, Comparison> COMPARISONS = Map.of("exact", Comparison.EXACT, "ignoreCase",
			Comparison.IGNORE_CASE, "normalized", Comparison.NORMALIZED);
	private static final Map<String, EmptyKeys> EMPTIES = Map.of("ignore", EmptyKeys.IGNORE, "compare",
			EmptyKeys.COMPARE);
	private static final Map<String, OnDuplicate> ON_DUPLICATES = Map.of("allow", OnDuplicate.ALLOW, "warn",
			OnDuplicate.WARN, "conflict", OnDuplicate.CONFLICT, "reject", OnDuplicate.REJECT);

	/** Settings that say nothing. */
	public static final EDocumentKeySettings NONE = new EDocumentKeySettings(null, null, null, null, null);

	public EDocumentKeySettings {
		keys = keys == null || keys.isEmpty() ? null : List.copyOf(keys);
	}

	/** Settings that only say what a duplicate means. */
	public static EDocumentKeySettings onDuplicate(OnDuplicate onDuplicate) {
		return new EDocumentKeySettings(null, null, null, null, onDuplicate);
	}

	public boolean isEmpty() {
		return equals(NONE);
	}

	/**
	 * Reads settings written as text, as the annotation and a project's settings are. A blank value says nothing, and
	 * a detail that isn't about keys, such as {@code order}, is left alone.
	 *
	 * @throws IllegalArgumentException if a value, or a detail that starts with {@code key.}, isn't one of those above
	 */
	public static EDocumentKeySettings parse(Map<String, String> details) {
		for (String detail : details.keySet()) {
			if (detail != null && detail.startsWith("key.")
					&& !List.of(SCOPE, COMPARE, EMPTY, ON_DUPLICATE).contains(detail)) {
				throw new IllegalArgumentException("\"" + detail + "\" isn't a key setting");
			}
		}
		String key = text(details, KEY);
		return new EDocumentKeySettings(
				key == null ? null : Arrays.stream(key.split("\\s+")).distinct().toList(),
				value(details, SCOPE, SCOPES), value(details, COMPARE, COMPARISONS), value(details, EMPTY, EMPTIES),
				value(details, ON_DUPLICATE, ON_DUPLICATES));
	}

	private static String text(Map<String, String> details, String detail) {
		return Optional.ofNullable(details.get(detail)).map(String::strip).filter(s -> !s.isEmpty()).orElse(null);
	}

	private static <E extends Enum<E>> E value(Map<String, String> details, String detail, Map<String, E> values) {
		String text = text(details, detail);
		if (text == null) {
			return null;
		}
		E value = values.get(text);
		if (value == null) {
			throw new IllegalArgumentException("\"" + text + "\" isn't a value of " + detail + ", which can be "
					+ values.entrySet().stream().sorted(Map.Entry.comparingByValue()).map(Map.Entry::getKey)
							.collect(Collectors.joining(", ")));
		}
		return value;
	}
}
