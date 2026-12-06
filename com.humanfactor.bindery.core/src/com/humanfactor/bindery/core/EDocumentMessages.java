package com.humanfactor.bindery.core;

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

	private static final String BUNDLE = "com.humanfactor.bindery.core.messages";

	private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)\\}");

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
	 * Replaces each {@code {name}} in {@code template} with the matching value. A placeholder without
	 * a value is left as written, so a missing value shows up in testing rather than as a blank.
	 */
	public static String fill(String template, Map<String, ?> values) {
		Matcher matcher = PLACEHOLDER.matcher(template);
		StringBuilder result = new StringBuilder();
		while (matcher.find()) {
			Object value = values.get(matcher.group(1));
			String replacement = value == null ? matcher.group() : String.valueOf(value);
			matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
		}
		matcher.appendTail(result);
		return result.toString();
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
