/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.tests;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.spec.PBEKeySpec;

import org.eclipse.equinox.security.storage.ISecurePreferences;
import org.eclipse.equinox.security.storage.SecurePreferencesFactory;
import org.eclipse.equinox.security.storage.provider.IProviderHints;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider.Credentials;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider.Request;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.ui.EDocumentSignIn;
import com.humanfactor.emf.bindery.ui.EDocumentSignIn.Answer;
import com.humanfactor.emf.bindery.ui.EDocumentSignIn.PasswordStore;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentSignInDialog;
import com.humanfactor.emf.bindery.ui.internal.SecurePasswordStore;

/** Sign-in for shared engines (SH-07, EDOC-501, EDOC-503). */
class EDocumentSignInTest {

	/** Passwords in a map, by "engine server user". */
	static final class MapStore implements PasswordStore {
		final Map<String, String> passwords = new HashMap<>();

		@Override
		public char[] load(String engineId, String server, String userName) {
			String password = passwords.get(engineId + " " + server + " " + userName);
			return password == null ? null : password.toCharArray();
		}

		@Override
		public void save(String engineId, String server, String userName, char[] password) {
			passwords.put(engineId + " " + server + " " + userName, new String(password));
		}

		@Override
		public void delete(String engineId, String server, String userName) {
			passwords.remove(engineId + " " + server + " " + userName);
		}
	}

	@TempDir
	Path dir;
	final MapStore store = new MapStore();
	final List<Request> asked = new ArrayList<>();
	Answer answer;
	EDocumentSignIn signIn;
	Display display;
	Shell parent;
	DialogDriver driver;

	@BeforeEach
	void setUp() {
		signIn = new EDocumentSignIn(request -> {
			asked.add(request);
			return answer == null ? null
					: new Answer(answer.userName(), answer.password().clone(), answer.remember());
		}, store);
		display = Display.getDefault();
		parent = new Shell(display);
		driver = new DialogDriver(display, parent);
	}

	@AfterEach
	void tearDown() {
		driver.stop();
		parent.dispose();
	}

	static Request request(String userName) {
		EDocumentDiagnostic reason = EDocumentDiagnostic.of(EDocumentError.SIGN_IN_NEEDED).engine("vellum")
				.value("server", "models.example.com")
				.document(org.eclipse.emf.common.util.URI.createURI("vellum:Orders"), "Orders").build();
		return new Request("vellum", "models.example.com", userName, reason);
	}

	@Test
	void sh07_asksAndForgetsAPasswordNotChosenToRemember() {
		answer = new Answer("ada", "secret".toCharArray(), false);
		Credentials credentials = signIn.ask(request("ada"));
		assertEquals("ada", credentials.getUserName());
		assertArrayEquals("secret".toCharArray(), credentials.getSecret());
		signIn.accepted(request("ada"), credentials);
		assertTrue(store.passwords.isEmpty());
		assertEquals(1, asked.size());
	}

	@Test
	void sh07_keepsAChosenPasswordOnlyOnceTheServerTookIt() {
		answer = new Answer("ada", "wrong".toCharArray(), true);
		signIn.rejected(request(null), signIn.ask(request(null)));
		assertTrue(store.passwords.isEmpty(), "a refused password is not kept");

		answer = new Answer("ada", "secret".toCharArray(), true);
		signIn.accepted(request(null), signIn.ask(request(null)));
		assertEquals(Map.of("vellum models.example.com ada", "secret"), store.passwords);
	}

	@Test
	void sh07_offersARememberedPasswordBeforeAsking() {
		store.save("vellum", "models.example.com", "ada", "secret".toCharArray());
		Credentials credentials = signIn.ask(request("ada"));
		assertArrayEquals("secret".toCharArray(), credentials.getSecret());
		assertTrue(asked.isEmpty(), "the dialog is not shown");
		signIn.accepted(request("ada"), credentials);
		assertEquals(1, store.passwords.size());
	}

	@Test
	void sh07_aRefusedRememberedPasswordIsDeletedAndTheDialogShown() {
		store.save("vellum", "models.example.com", "ada", "old".toCharArray());
		signIn.rejected(request("ada"), signIn.ask(request("ada")));
		assertTrue(store.passwords.isEmpty());

		answer = new Answer("ada", "new".toCharArray(), false);
		assertArrayEquals("new".toCharArray(), signIn.ask(request("ada")).getSecret());
		assertEquals(1, asked.size());
	}

	@Test
	void sh07_signingInWithRememberClearedForgetsAKeptPassword() {
		store.save("vellum", "models.example.com", "ada", "old".toCharArray());
		answer = new Answer("ada", "new".toCharArray(), false);
		signIn.accepted(request(null), signIn.ask(request(null)));
		assertTrue(store.passwords.isEmpty());
	}

	@Test
	void edoc501_cancelGivesNoCredentials() {
		assertNull(signIn.ask(request(null)));
		assertNull(EDocumentCredentialProvider.from(Map.of()));
		assertEquals(signIn,
				EDocumentCredentialProvider.from(Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, signIn)));
	}

	@Test
	void sh07_secureStorageKeepsPasswordsEncryptedByEngineServerAndUser() throws Exception {
		Map<String, Object> options = Map.of(IProviderHints.DEFAULT_PASSWORD,
				new PBEKeySpec("test-only".toCharArray()), IProviderHints.PROMPT_USER, false);
		ISecurePreferences root = SecurePreferencesFactory.open(dir.resolve("secure_storage").toUri().toURL(),
				options);
		SecurePasswordStore secure = new SecurePasswordStore(() -> root);
		assertNull(secure.load("vellum", "https://models.example.com:8443", "ada@example.com"));
		secure.save("vellum", "https://models.example.com:8443", "ada@example.com", "secret".toCharArray());
		assertArrayEquals("secret".toCharArray(),
				secure.load("vellum", "https://models.example.com:8443", "ada@example.com"));
		assertNull(secure.load("cdo", "https://models.example.com:8443", "ada@example.com"));
		assertTrue(root.node("com.humanfactor.emf.bindery.ui/signIn/vellum/https%3A%2F%2Fmodels.example.com%3A8443/"
				+ "ada%40example.com").isEncrypted("password"));

		secure.delete("vellum", "https://models.example.com:8443", "ada@example.com");
		assertNull(secure.load("vellum", "https://models.example.com:8443", "ada@example.com"));
		assertNull(new SecurePasswordStore(() -> null).load("vellum", "server", "ada"),
				"without secure storage nothing is remembered");
	}

	static Text text(Composite root, int index) {
		List<Text> texts = new ArrayList<>();
		collect(root, texts);
		return texts.get(index);
	}

	private static void collect(Composite root, List<Text> texts) {
		for (Control child : root.getChildren()) {
			if (child instanceof Text t) {
				texts.add(t);
			} else if (child instanceof Composite c) {
				collect(c, texts);
			}
		}
	}

	@Test
	void sh07_theDialogShowsTheMessageAndRememberIsClearedByDefault() {
		driver.when(EDocumentSignInDialog.TITLE, shell -> {
			Button remember = EDocumentDialogsTest.button(shell, "&Remember password");
			assertNotNull(remember);
			assertFalse(remember.getSelection());
			assertEquals("ada", text(shell, 0).getText());
			assertTrue((text(shell, 1).getStyle() & SWT.PASSWORD) != 0);
			text(shell, 1).setText("secret");
			remember.setSelection(true);
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Sign In"));
		});
		Answer typed = EDocumentDialogs.signIn(() -> parent).ask(request("ada"));
		assertEquals("ada", typed.userName());
		assertArrayEquals("secret".toCharArray(), typed.password());
		assertTrue(typed.remember());
	}

	@Test
	void edoc501_cancellingTheDialogGivesNoAnswer() {
		driver.press(EDocumentSignInDialog.TITLE, "Cancel");
		assertNull(EDocumentDialogs.signIn(() -> parent).ask(request(null)));
	}

	@Test
	void sh07_signInIsDisabledWithoutAUserName() {
		driver.when(EDocumentSignInDialog.TITLE, shell -> {
			Button signInButton = EDocumentDialogsTest.button(shell, "Sign In");
			assertFalse(signInButton.isEnabled());
			text(shell, 0).setText("ada");
			assertTrue(signInButton.isEnabled());
			shell.close();
		});
		assertNull(EDocumentDialogs.signIn(() -> parent).ask(request(null)));
	}
}
