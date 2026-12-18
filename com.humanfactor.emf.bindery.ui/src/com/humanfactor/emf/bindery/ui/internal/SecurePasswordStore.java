/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.internal;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

import org.eclipse.equinox.security.storage.ISecurePreferences;
import org.eclipse.equinox.security.storage.SecurePreferencesFactory;
import org.eclipse.equinox.security.storage.StorageException;

import com.humanfactor.emf.bindery.ui.EDocumentSignIn.PasswordStore;

/**
 * Remembered sign-in passwords in Eclipse secure storage (SH-07), encrypted, one node per engine, server and
 * user name under {@code com.humanfactor.emf.bindery.ui/signIn}. A storage failure means nothing is remembered.
 */
public final class SecurePasswordStore implements PasswordStore {

	private static final String ROOT = "com.humanfactor.emf.bindery.ui/signIn";
	private static final String PASSWORD = "password";

	private final Supplier<ISecurePreferences> root;
	private ISecurePreferences preferences;
	private boolean opened;

	/**
	 * @param root gives the secure storage root, such as {@link SecurePreferencesFactory#getDefault()}, the
	 *             first time a password is needed; null means nothing is remembered
	 */
	public SecurePasswordStore(Supplier<ISecurePreferences> root) {
		this.root = root;
	}

	/** @return the store over the default secure storage, opened the first time it is used */
	public static PasswordStore getDefault() {
		return new SecurePasswordStore(SecurePreferencesFactory::getDefault);
	}

	private synchronized ISecurePreferences preferences() {
		if (!opened) {
			opened = true;
			try {
				preferences = root.get();
			} catch (RuntimeException e) {
				preferences = null;
			}
		}
		return preferences;
	}

	@Override
	public char[] load(String engineId, String server, String userName) {
		ISecurePreferences preferences = preferences();
		if (preferences == null || !preferences.nodeExists(path(engineId, server, userName))) {
			return null;
		}
		try {
			String password = preferences.node(path(engineId, server, userName)).get(PASSWORD, null);
			return password == null ? null : password.toCharArray();
		} catch (StorageException e) {
			return null;
		}
	}

	@Override
	public void save(String engineId, String server, String userName, char[] password) {
		ISecurePreferences preferences = preferences();
		if (preferences == null) {
			return;
		}
		try {
			preferences.node(path(engineId, server, userName)).put(PASSWORD, new String(password), true);
			preferences.flush();
		} catch (StorageException | java.io.IOException e) {
			// Not remembered: the user is asked again next time.
		}
	}

	@Override
	public void delete(String engineId, String server, String userName) {
		ISecurePreferences preferences = preferences();
		if (preferences == null || !preferences.nodeExists(path(engineId, server, userName))) {
			return;
		}
		preferences.node(path(engineId, server, userName)).removeNode();
		try {
			preferences.flush();
		} catch (java.io.IOException e) {
			// The node is gone for this session either way.
		}
	}

	private static String path(String engineId, String server, String userName) {
		return ROOT + "/" + encode(engineId) + "/" + encode(server) + "/" + encode(userName);
	}

	/** Node names may not contain '/'. */
	private static String encode(String part) {
		return URLEncoder.encode(part, StandardCharsets.UTF_8);
	}
}
