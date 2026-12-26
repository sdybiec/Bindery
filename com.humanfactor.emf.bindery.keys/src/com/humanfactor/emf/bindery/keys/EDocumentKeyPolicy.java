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
import java.util.List;
import java.util.Locale;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EReference;

/**
 * What makes two elements of one many-valued reference duplicates, and what to do about them (06-keys.md, The key
 * policy). {@link EDocumentKeyPolicies} works it out.
 *
 * @param reference   the many-valued reference
 * @param keys        the single-valued attributes compared, all together; at least one
 * @param scope       which elements are compared with each other
 * @param comparison  when two texts are equal
 * @param emptyKeys   whether elements with no key at all are compared
 * @param onDuplicate what a duplicate means
 */
public record EDocumentKeyPolicy(EReference reference, List<EAttribute> keys, Scope scope, Comparison comparison,
		EmptyKeys emptyKeys, OnDuplicate onDuplicate) {

	// Each enum lists its values from the loosest to the strictest: EDocumentKeyPolicies compares them.

	/** Which elements are compared with each other. */
	public enum Scope {
		/** The elements of one owner's list. */
		OWNER,
		/** The elements of the reference in every owner's list, across the document. */
		DOCUMENT
	}

	/** When two texts are equal. Values that aren't text are always compared exactly. */
	public enum Comparison {
		/** Only when they are the same text. */
		EXACT,
		/** Whatever their case. */
		IGNORE_CASE,
		/** Whatever their case, and whatever spaces they start with, end with or repeat. */
		NORMALIZED
	}

	/** Whether elements with no key at all are compared. An element with only some of its keys set always is. */
	public enum EmptyKeys {
		/** An element whose keys are all unset or blank is no duplicate: it is new, or not named yet. */
		IGNORE,
		/** Two elements whose keys are all unset are duplicates, as they are in EMF's validation. */
		COMPARE
	}

	/** What a duplicate means. */
	public enum OnDuplicate {
		/** Nothing: it isn't reported. */
		ALLOW,
		/** It is reported, and can be committed. */
		WARN,
		/** The user has to decide it before it can be committed. */
		CONFLICT,
		/** It can't be committed. */
		REJECT
	}

	public EDocumentKeyPolicy {
		keys = List.copyOf(keys);
		if (keys.isEmpty()) {
			throw new IllegalArgumentException("A key policy needs at least one key");
		}
	}

	/**
	 * Whether two elements with these values have the same key.
	 *
	 * @param one   an element's value of each of {@link #keys}, in their order, null for one that is unset
	 * @param other another element's, the same way
	 */
	public boolean isSameKey(List<?> one, List<?> other) {
		return comparable(one).equals(comparable(other));
	}

	/** The values as they are compared: equal exactly when the keys are the same. */
	List<Object> comparable(List<?> values) {
		List<Object> key = new ArrayList<>(values.size());
		for (Object value : values) {
			key.add(value instanceof String text ? comparable(text) : value);
		}
		return key;
	}

	private String comparable(String text) {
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

	static boolean isSpace(char c) {
		return Character.isWhitespace(c) || Character.isSpaceChar(c); // the second has the no-break spaces
	}
}
