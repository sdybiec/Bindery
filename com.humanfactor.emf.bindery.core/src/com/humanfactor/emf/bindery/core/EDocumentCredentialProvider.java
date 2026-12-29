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

import java.util.Arrays;
import java.util.Map;

/**
 * Gives a shared engine the credentials its server asks for (SH-07). The caller passes one with the
 * {@link EDocument#OPTION_CREDENTIAL_PROVIDER} option to New, Open and Save On.... When the server needs a
 * sign-in (EDOC-501) or a session expired (EDOC-503), the engine calls {@link #ask}, tries the answer, and
 * reports whether the server took it with {@link #accepted} or {@link #rejected}; after a rejection it asks
 * again. No answer fails the action with the error the engine asked about.
 * <p>
 * The engine calls the provider on the thread running the action. A provider that shows a dialog must
 * switch to the UI thread itself.
 */
public interface EDocumentCredentialProvider {

	/**
	 * What the engine needs credentials for.
	 *
	 * @param engineId the engine's short ID, such as {@code vellum}
	 * @param server   the server's address as users know it, such as {@code models.example.com}
	 * @param userName the user name last used on this server, or null if unknown
	 * @param reason   EDOC-501 or EDOC-503, ready to show the user
	 */
	record Request(String engineId, String server, String userName, EDocumentDiagnostic reason) {
	}

	/**
	 * A user name and its secret, such as a password or token. The engine clears these credentials
	 * with {@link #clear()} once the server answered. It keeps a secret the server took in memory, never stored, to
	 * sign in again when a session ends (SH-07).
	 */
	final class Credentials {
		private final String userName;
		private final char[] secret;

		public Credentials(String userName, char[] secret) {
			this.userName = userName;
			this.secret = secret.clone();
		}

		public String getUserName() {
			return userName;
		}

		/** @return the secret itself, not a copy */
		public char[] getSecret() {
			return secret;
		}

		/** Overwrites the secret. */
		public void clear() {
			Arrays.fill(secret, '\0');
		}

		@Override
		public String toString() {
			return "Credentials[" + userName + "]";
		}
	}

	/** @return credentials to try, or null if the user cancelled */
	Credentials ask(Request request);

	/** The server took {@code credentials}, which {@link #ask} gave for {@code request}. */
	default void accepted(Request request, Credentials credentials) {
	}

	/** The server refused {@code credentials}, which {@link #ask} gave for {@code request}. */
	default void rejected(Request request, Credentials credentials) {
	}

	/** @return the provider in {@code options}, or null if there is none (the engine then fails with EDOC-501) */
	static EDocumentCredentialProvider from(Map<String, ?> options) {
		Object value = options == null ? null : options.get(EDocument.OPTION_CREDENTIAL_PROVIDER);
		return value instanceof EDocumentCredentialProvider provider ? provider : null;
	}
}
