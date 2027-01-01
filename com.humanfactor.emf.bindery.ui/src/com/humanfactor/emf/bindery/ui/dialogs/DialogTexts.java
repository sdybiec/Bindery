/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.dialogs;

import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;

import com.humanfactor.emf.bindery.core.EDocumentMessages;

/**
 * The dialogs' texts that can be translated, from {@code messages.properties} and its translations. As in the
 * error catalog, a {@code {name}} is filled in by name, so a translation can put it where it belongs.
 */
final class DialogTexts {

	private static final String BUNDLE = "com.humanfactor.emf.bindery.ui.dialogs.messages";

	private DialogTexts() {
	}

	static String get(String key) {
		return ResourceBundle.getBundle(BUNDLE, Locale.getDefault(), DialogTexts.class.getClassLoader()).getString(key);
	}

	static String get(String key, Map<String, ?> values) {
		return EDocumentMessages.fill(get(key), values);
	}
}
