/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core;

import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills the message and recovery templates of the error catalog (SPI-07). Templates come from the
 * generated {@code messages.properties} and use named placeholders such as {@code {uri}} and
 * {@code {server}}, so translations can reorder them freely.
 */
public final class EDocumentMessages {

	private static final String BUNDLE = "com.humanfactor.emf.bindery.core.messages";

	/** {@code {name}}, or {@code {name:singular/plural}} for a word that depends on the number {@code name}. */
	private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)(?::([^/}]*)/([^}]*))?\\}");

	private EDocumentMessages() {
	}

	/** @return the message template for {@code error}, such as {@code "{uri} was not found."} */
	public static String messageTemplate(EDocumentError error) {
		return template(error, "message");
	}

	/** @return the recovery template for {@code error}, such as {@code "Choose another document"} */
	public static String recoveryTemplate(EDocumentError error) {
		return template(error, "recovery");
	}

	/** @return the message for {@code error} with {@code values} filled in */
	public static String message(EDocumentError error, Map<String, ?> values) {
		return fill(messageTemplate(error), values);
	}

	/** @return the recovery text for {@code error} with {@code values} filled in */
	public static String recovery(EDocumentError error, Map<String, ?> values) {
		return fill(recoveryTemplate(error), values);
	}

	/**
	 * Replaces each {@code {name}} in {@code template} with the matching value, and each
	 * {@code {name:singular/plural}} with the singular form when the value is the number 1 and the plural
	 * form otherwise (03-errors.md, Localizable messages). A placeholder without a value is left as
	 * written, so a missing value shows up in testing rather than as a blank.
	 */
	public static String fill(String template, Map<String, ?> values) {
		Matcher matcher = PLACEHOLDER.matcher(template);
		StringBuilder result = new StringBuilder();
		while (matcher.find()) {
			Object value = values.get(matcher.group(1));
			String replacement;
			if (value == null) {
				replacement = matcher.group();
			} else if (matcher.group(2) != null) {
				replacement = isOne(value) ? matcher.group(2) : matcher.group(3);
			} else {
				replacement = String.valueOf(value);
			}
			matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
		}
		matcher.appendTail(result);
		return result.toString();
	}

	private static boolean isOne(Object value) {
		if (value instanceof Number number) {
			return number.doubleValue() == 1;
		}
		return "1".equals(String.valueOf(value).trim());
	}

	private static String template(EDocumentError error, String part) {
		ResourceBundle bundle = ResourceBundle.getBundle(BUNDLE, Locale.getDefault(),
				EDocumentMessages.class.getClassLoader());
		try {
			return bundle.getString(error.getCode() + "." + part);
		} catch (MissingResourceException e) {
			throw new IllegalStateException(
					"messages.properties has no " + part + " for " + error.getCode() + "; rerun tools/make_error_java.py", e);
		}
	}
}
