/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;

import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.ui.internal.SecurePasswordStore;
import com.humanfactor.emf.bindery.ui.internal.Unattended;

/**
 * The credential provider shared engines use in the workbench (SH-07). It offers a password the user chose
 * to remember first, and otherwise asks with its {@link Prompt}, by default the sign-in dialog with a
 * Remember password check box, cleared by default. A password is kept only after the server took it, and
 * only when the user chose to remember it; a remembered password the server refuses is deleted, so the
 * engine's next ask shows the dialog. Signing in with the check box cleared forgets any password kept for
 * that user. Work the user didn't start, such as the Document History view's, is given none (ON-06).
 * Session tokens never reach this provider, so they are never stored.
 */
public final class EDocumentSignIn implements EDocumentCredentialProvider {

	/**
	 * What the user typed in the sign-in dialog.
	 *
	 * @param remember whether the user chose Remember password
	 */
	public record Answer(String userName, char[] password, boolean remember) {
	}

	/** Asks the user to sign in, such as with the sign-in dialog. */
	@FunctionalInterface
	public interface Prompt {
		/** @return what the user typed, or null if they cancelled */
		Answer ask(Request request);
	}

	/** Where remembered passwords are kept, by engine, server and user name. */
	public interface PasswordStore {
		/** @return the password kept for the user, or null */
		char[] load(String engineId, String server, String userName);

		void save(String engineId, String server, String userName, char[] password);

		void delete(String engineId, String server, String userName);

		/** @return the store in Eclipse secure storage */
		static PasswordStore secureStorage() {
			return SecurePasswordStore.getDefault();
		}
	}

	private enum Origin {
		/** Came from the store. */
		REMEMBERED,
		/** Typed, with Remember password chosen. */
		TO_REMEMBER,
		/** Typed, with Remember password cleared. */
		TYPED
	}

	private final Prompt prompt;
	private final PasswordStore store;
	private final Map<Credentials, Origin> given = new IdentityHashMap<>();

	public EDocumentSignIn(Prompt prompt, PasswordStore store) {
		this.prompt = prompt;
		this.store = store;
	}

	@Override
	public Credentials ask(Request request) {
		if (Unattended.isActive()) {
			return null; // the engine fails with EDOC-501, and the user signs in when they choose to
		}
		String user = request.userName();
		if (user != null && !user.isEmpty()) {
			char[] remembered = store.load(request.engineId(), request.server(), user);
			if (remembered != null) {
				return give(new Credentials(user, remembered), Origin.REMEMBERED, remembered);
			}
		}
		Answer answer = prompt.ask(request);
		if (answer == null) {
			return null;
		}
		return give(new Credentials(answer.userName(), answer.password()),
				answer.remember() ? Origin.TO_REMEMBER : Origin.TYPED, answer.password());
	}

	private synchronized Credentials give(Credentials credentials, Origin origin, char[] copied) {
		Arrays.fill(copied, '\0');
		given.put(credentials, origin);
		return credentials;
	}

	@Override
	public void accepted(Request request, Credentials credentials) {
		Origin origin = taken(credentials);
		if (origin == Origin.TO_REMEMBER) {
			store.save(request.engineId(), request.server(), credentials.getUserName(), credentials.getSecret());
		} else if (origin == Origin.TYPED) {
			store.delete(request.engineId(), request.server(), credentials.getUserName());
		}
	}

	@Override
	public void rejected(Request request, Credentials credentials) {
		if (taken(credentials) == Origin.REMEMBERED) {
			store.delete(request.engineId(), request.server(), credentials.getUserName());
		}
	}

	private synchronized Origin taken(Credentials credentials) {
		return given.remove(credentials);
	}
}
