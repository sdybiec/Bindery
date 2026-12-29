/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum.tests;

import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumChangeNotificationTest.within;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.add;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.bytes;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.issue;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.text;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.titles;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.repository.api.BlobRef;
import com.humanfactor.emf.repository.blob.BlobStore;
import com.humanfactor.emf.repository.blob.InMemoryBlobStore;
import com.humanfactor.emf.repository.event.InMemoryNotificationTransport;
import com.humanfactor.emf.repository.security.AclAuthorizationStrategy;
import com.humanfactor.emf.repository.security.InMemoryAuthenticationStrategy;
import com.humanfactor.emf.repository.security.SessionManager;
import com.humanfactor.emf.repository.server.RepositoryService;
import com.humanfactor.emf.repository.server.SecuredRepositoryService;
import com.humanfactor.emf.repository.server.persistence.InMemoryPersistenceProvider;
import com.humanfactor.emf.repository.transport.http.server.RepositoryHttpServer;

/**
 * An expired session (SH-07, EDOC-503) on a server whose clock the tests move. Vellum's sessions last 30 minutes from
 * the sign-in, however busy they are.
 */
class VellumSessionTest {

	private static final long SESSION = 30 * 60 * 1000L;

	@TempDir
	Path dir;

	private final AtomicLong clock = new AtomicLong(System.currentTimeMillis());
	/** How often my credentials were asked for. */
	private final AtomicInteger asked = new AtomicInteger();
	private final InMemoryPersistenceProvider store = new InMemoryPersistenceProvider();
	private final AclAuthorizationStrategy grants = new AclAuthorizationStrategy();
	private final InMemoryAuthenticationStrategy accounts = new InMemoryAuthenticationStrategy().addUser("admin",
			"admin");
	/** What the user knows as the password. */
	private volatile String password = "admin";
	private final SessionManager sessions = new SessionManager(accounts, SESSION, clock::get);
	/** Runs each time the server has stored an attachment's content. */
	private volatile Runnable stored = () -> {
	};
	private final BlobStore blobs = new BlobStore() {
		private final InMemoryBlobStore kept = new InMemoryBlobStore();

		@Override
		public BlobRef put(byte[] data) {
			BlobRef ref = kept.put(data);
			stored.run();
			return ref;
		}

		@Override
		public byte[] get(BlobRef ref) {
			return kept.get(ref);
		}

		@Override
		public boolean contains(BlobRef ref) {
			return kept.contains(ref);
		}

		@Override
		public int gc(Set<BlobRef> reachable, Duration minimumAge) {
			return kept.gc(reachable, minimumAge);
		}
	};
	private RepositoryHttpServer server;
	private VellumDocumentEngine engine;
	private VellumDocumentEngine other;
	private VellumDocument document;

	@BeforeEach
	void setUp() throws Exception {
		server = start(0);
		EDocumentEngines engines = new EDocumentEngines();
		engine = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("mine"));
		other = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("theirs"));
		document = (VellumDocument) engine.create(uri(), tracker("Orders", "a"), counting(), null);
	}

	/** Starts a server on the tests' repository and sessions, with events of its own. */
	private RepositoryHttpServer start(int port) {
		InMemoryNotificationTransport events = new InMemoryNotificationTransport();
		return new RepositoryHttpServer(
				new SecuredRepositoryService(new RepositoryService(store).withNotifications(events), sessions, grants),
				sessions, port).withNotifications(events).withBlobStore(blobs).start();
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
		server.stop();
	}

	private URI uri() {
		return URI.createURI("vellum://localhost:" + server.port() + "/orders/orders");
	}

	private Map<String, Object> counting() {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request -> {
			asked.incrementAndGet();
			return new EDocumentCredentialProvider.Credentials("admin", password.toCharArray());
		});
	}

	private void expire() {
		clock.addAndGet(SESSION + 1);
	}

	/** The session expires, and the password the engine keeps is no longer the user's. */
	private void expireWithNewPassword() {
		password = "changed" + clock.get();
		accounts.addUser("admin", password);
		expire();
	}

	private Map<String, Object> theirSignIn() {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials("admin",
						password.toCharArray()));
	}

	private void theyCommit(VellumDocument theirs, String title) throws Exception {
		add(theirs, issue(title));
		theirs.commit(null, null);
	}

	private static EDocumentError refused(org.junit.jupiter.api.function.Executable call) {
		return assertThrows(EDocumentException.class, call).getError();
	}

	@Test
	void sh07_anExpiredSessionSignsInAgainWithoutAsking() throws Exception {
		EDocumentAttachment shot = document.getAttachments().create(bytes("pixels"), "image/png", "shot.png");
		var issue = issue("b");
		issue.eSet(VellumDocumentEngineTest.SCREENSHOT, shot);
		add(document, issue);
		expire();
		document.commit(null, null);
		expire();
		assertEquals(2, document.getHistory().getCommits(null).size());
		expire();
		assertEquals(1, engine.getNamespace().getChildren(engine.getNamespace().getRoots().get(0)).size());
		VellumDocument theirs = (VellumDocument) other.open(uri(), theirSignIn(), null);
		assertEquals(List.of("a", "b"), titles(theirs));
		expire();
		assertEquals("pixels", text(theirs.getAttachments().read(shot)));
		assertEquals(1, asked.get());
	}

	/** Vellum's client signs in again between two uploads; from 1 MiB on it does so before it sends the content. */
	@Test
	void sh05_sh07_aSessionThatExpiresBetweenUploadsIsNotNoticed() throws Exception {
		Map<EDocumentAttachment, String> contents = attach(1, 3_000_000, 70_000, 2_000_000);
		AtomicInteger uploads = new AtomicInteger();
		stored = () -> {
			uploads.incrementAndGet();
			expire();
		};
		document.commit(null, null);

		assertEquals(4, uploads.get(), "each once");
		assertEquals(1, asked.get());
		VellumDocument theirs = (VellumDocument) other.open(uri(), theirSignIn(), null);
		for (var each : contents.entrySet()) {
			assertEquals(each.getValue(), text(theirs.getAttachments().read(each.getKey())));
		}
	}

	@Test
	void edoc503_anUploadWhoseSignInIsRefusedLosesNothing() throws Exception {
		attach(3_000_000, 2_000_000);
		stored = () -> {
			stored = () -> {
			};
			expireWithNewPassword();
		};

		assertEquals(EDocumentError.SESSION_EXPIRED, refused(() -> document.commit(null, null)));
		assertTrue(document.isCommitNeeded());
		document.commit(null, null);
		assertFalse(document.isCommitNeeded());
		assertEquals(2, asked.get());
	}

	private Map<EDocumentAttachment, String> attach(int... sizes) throws Exception {
		Map<EDocumentAttachment, String> contents = new HashMap<>();
		for (int size : sizes) {
			String content = String.valueOf((char) ('a' + contents.size())).repeat(size);
			EDocumentAttachment shot = document.getAttachments().create(bytes(content), "image/png", size + ".png");
			var issue = issue("with " + size);
			issue.eSet(VellumDocumentEngineTest.SCREENSHOT, shot);
			add(document, issue);
			contents.put(shot, content);
		}
		return contents;
	}

	@Test
	void sh07_theDocumentKeepsHearingOfVersionsAcrossAnExpiredSession() throws Exception {
		Thread.sleep(500); // watching
		expire();
		int port = server.port();
		server.stop(); // the event stream has to connect again
		server = start(port);
		VellumDocument theirs = (VellumDocument) other.open(uri(), theirSignIn(), null);
		theyCommit(theirs, "b");

		assertTrue(within(document::isOutOfDate));
		assertEquals(1, asked.get());
	}

	@Test
	void edoc503_theUserIsAskedAgainOnceTheKeptPasswordIsRefused() throws Exception {
		add(document, issue("b"));
		assertEquals(1, asked.get());
		expireWithNewPassword();

		assertEquals(EDocumentError.SESSION_EXPIRED, refused(() -> document.commit(null, null)));
		assertTrue(document.isCommitNeeded(), "nothing is lost");
		document.commit(null, null);

		assertFalse(document.isCommitNeeded());
		assertEquals(2, asked.get());
		assertEquals(List.of("a", "b"), titles(other.open(uri(), theirSignIn(), null)));
	}

	@Test
	void edoc503_theHistoryAndTheNamespaceAskAgainToo() throws Exception {
		expireWithNewPassword();
		assertEquals(EDocumentError.SESSION_EXPIRED, refused(() -> document.getHistory().getCommits(null)));
		assertEquals(1, document.getHistory().getCommits(null).size());
		expireWithNewPassword();
		URI root = engine.getNamespace().getRoots().get(0);
		assertEquals(EDocumentError.SESSION_EXPIRED, refused(() -> engine.getNamespace().getChildren(root)));
		assertEquals(1, engine.getNamespace().getChildren(root).size());
		assertEquals(3, asked.get());
	}

	@Test
	void sh05_anExpiredSessionDoesntMakeAnAttachmentMissing() throws Exception {
		EDocumentAttachment shot = document.getAttachments().create(bytes("pixels"), "image/png", "shot.png");
		var issue = issue("With a screenshot");
		issue.eSet(VellumDocumentEngineTest.SCREENSHOT, shot);
		add(document, issue);
		document.commit(null, null);
		VellumDocument theirs = (VellumDocument) other.open(uri(), counting(), null);
		expireWithNewPassword();

		assertEquals(EDocumentError.SESSION_EXPIRED, refused(() -> theirs.getAttachments().read(shot)));
		assertFalse(theirs.getAttachments().contains(shot));
		theirs.update(null, null);
		assertEquals("pixels", text(theirs.getAttachments().read(shot)));
	}

	@Test
	void spi11_theDocumentHearsOfVersionsAgainAfterItsSessionExpired() throws Exception {
		AtomicInteger heard = VellumChangeNotificationTest.serverChanges(document);
		VellumDocument theirs = (VellumDocument) other.open(uri(), theirSignIn(), null);
		theyCommit(theirs, "b");
		assertTrue(within(document::isOutOfDate));
		document.update(null, null);
		assertFalse(document.isOutOfDate());

		expireWithNewPassword();
		int port = server.port();
		server.stop(); // ends the event streams, which can't connect again without a session
		server = start(port);
		Thread.sleep(3000);
		assertEquals(EDocumentError.SESSION_EXPIRED, refused(() -> theirs.update(null, null)));
		theyCommit(theirs, "c");
		assertEquals(EDocumentError.SESSION_EXPIRED, refused(() -> document.update(null, null)));
		document.update(null, null);
		assertEquals(List.of("a", "b", "c"), titles(document));
		Thread.sleep(500);
		int before = heard.get();

		theyCommit(theirs, "d");

		assertTrue(within(document::isOutOfDate), "watching again");
		VellumChangeNotificationTest.assertHeard(before + 1, heard, "once");
	}

	@Test
	void spi11_theDocumentHearsOfAVersionCommittedWhileItsStreamWasGone() throws Exception {
		AtomicInteger heard = VellumChangeNotificationTest.serverChanges(document);
		Thread.sleep(500); // watching
		int port = server.port();
		RepositoryHttpServer second = start(0); // on the same repository; the first one doesn't hear of its commits
		try {
			server.stop();
			VellumDocument theirs = (VellumDocument) other.open(
					URI.createURI("vellum://localhost:" + second.port() + "/orders/orders"), theirSignIn(), null);
			theyCommit(theirs, "b");
			assertFalse(document.isOutOfDate());

			server = start(port);

			assertTrue(within(document::isOutOfDate));
			VellumChangeNotificationTest.assertHeard(1, heard, "once");
		} finally {
			second.stop();
		}
	}
}
