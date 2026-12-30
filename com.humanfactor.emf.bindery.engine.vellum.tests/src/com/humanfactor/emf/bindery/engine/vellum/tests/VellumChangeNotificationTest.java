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

import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.add;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.issue;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.signedIn;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.titles;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.repository.launch.ServerLauncher;

/**
 * Change notification (02-engines.md, Vellum engine): while connected, an open document hears of versions other users
 * commit, shows Out of date (04-icons.md) and tells its listeners {@code serverChanged} (SPI-11), without changing
 * until Update or Sync. Against a server with its version-event stream on.
 */
class VellumChangeNotificationTest {

	/** How long a version event may take to arrive. */
	static final long WAIT_MILLIS = 10_000;

	static ServerLauncher.Node server;

	@TempDir
	Path dir;

	EDocumentEngines engines;
	VellumDocumentEngine engine;
	/** Another user: its own engine and local workspace. */
	VellumDocumentEngine other;
	String project;

	@BeforeAll
	static void startServer() {
		ServerLauncher.Config.Tuning none = ServerLauncher.Config.Tuning.none();
		ServerLauncher.Config.Tuning withEvents = new ServerLauncher.Config.Tuning(none.rateLimitMax(),
				none.rateLimitWindowMillis(), none.admissionMaxConcurrent(), none.logLevel(), none.tracingSampleRate(),
				none.httpProvider(), none.requestTimeoutMillis(), true, none.presenceEnabled(), none.presenceRelay(),
				none.speculationEnabled(), none.allowedOrigins(), none.uiDir(), none.blobDir(), none.region(),
				none.tenantRegions(), none.projectTenants(), none.operations());
		server = ServerLauncher.launch(new ServerLauncher.Config(0, 0, -1, null, null, null, Map.of("admin", "admin"),
				Set.of("admin"), ServerLauncher.Config.Auth.memory(), null, null, 5, 4, null, null, null, null, null,
				null, 10, withEvents));
	}

	@AfterAll
	static void stopServer() throws Exception {
		if (server != null) {
			server.close();
		}
	}

	@BeforeEach
	void setUp(TestInfo test) {
		engines = new EDocumentEngines();
		engine = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("mine"));
		other = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("theirs"));
		engines.register(engine, "vellum");
		project = test.getTestMethod().orElseThrow().getName().replaceAll("[^A-Za-z0-9]", "-").toLowerCase();
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
	}

	URI uri() {
		return URI.createURI("vellum://localhost:" + server.repositoryPort() + "/" + project + "/" + project);
	}

	/** Another user opens the project, adds an issue and commits it. */
	void theyCommit(String title) throws Exception {
		VellumDocument theirs = (VellumDocument) other.open(uri(), signedIn(), null);
		add(theirs, issue(title));
		theirs.commit(null, null);
		theirs.close(UnsavedChanges.DISCARD, null, null);
	}

	/** Counts {@code serverChanged}, which may arrive on a background thread. */
	static AtomicInteger serverChanges(EDocument document) {
		AtomicInteger heard = new AtomicInteger();
		document.addListener(new EDocumentListener() {
			@Override
			public void serverChanged(EDocument changed) {
				heard.incrementAndGet();
			}
		});
		return heard;
	}

	/**
	 * Waits for the listeners, then checks how often they heard. The document is out of date an instant before it tells
	 * them, so a test that has just seen {@code isOutOfDate()} may be ahead of them.
	 */
	static void assertHeard(int times, AtomicInteger heard, String message) throws InterruptedException {
		within(() -> heard.get() >= times);
		assertEquals(times, heard.get(), message);
	}

	static boolean within(BooleanSupplier condition) throws InterruptedException {
		long until = System.currentTimeMillis() + WAIT_MILLIS;
		while (System.currentTimeMillis() < until) {
			if (condition.getAsBoolean()) {
				return true;
			}
			Thread.sleep(50);
		}
		return condition.getAsBoolean();
	}

	@Test
	void spi11_anotherUsersCommitShowsOutOfDateAndUpdateClearsIt() throws Exception {
		VellumDocument mine = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		AtomicInteger heard = serverChanges(mine);
		assertFalse(mine.isOutOfDate());

		theyCommit("Theirs");

		assertTrue(within(mine::isOutOfDate), "Out of date (04-icons.md)");
		assertTrue(within(() -> heard.get() == 1), "SPI-11: listeners heard serverChanged");
		assertEquals(List.of("One"), titles(mine), "nothing changes until Update");

		mine.update(null, null);

		assertFalse(mine.isOutOfDate());
		assertEquals(List.of("One", "Theirs"), titles(mine));
	}

	@Test
	void syncClearsOutOfDate() throws Exception {
		VellumDocument mine = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		theyCommit("Theirs");
		assertTrue(within(mine::isOutOfDate));

		add(mine, issue("Mine"));
		mine.sync(null, null);

		assertFalse(mine.isOutOfDate());
		assertEquals(Set.of("One", "Theirs", "Mine"), Set.copyOf(titles(mine)));
	}

	@Test
	void theDocumentsOwnCommitDoesNotMakeItOutOfDate() throws Exception {
		VellumDocument mine = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		AtomicInteger heard = serverChanges(mine);
		add(mine, issue("Mine"));
		mine.commit(null, null);

		// The event for this commit and for theirs arrive in order: once theirs is seen, ours was too.
		theyCommit("Theirs");
		assertTrue(within(mine::isOutOfDate));
		assertHeard(1, heard, "only their commit");
	}

	@Test
	void theDocumentsOwnCommitAfterTheConnectionDroppedDoesNotMakeItOutOfDate() throws Exception {
		try (Relay relay = new Relay(server.repositoryPort())) {
			URI through = URI.createURI("vellum://localhost:" + relay.port() + "/" + project + "/" + project);
			VellumDocument mine = (VellumDocument) engine.create(through, tracker("Orders", "One"), signedIn(), null);
			theyCommit("Theirs");
			assertTrue(within(mine::isOutOfDate));
			mine.update(null, null);
			assertFalse(mine.isOutOfDate());

			// The stream that would announce the commit is gone, and what it announced last is now an older version.
			relay.setUp(false);
			Thread.sleep(3_000); // the stream tries again, fails, and waits longer before the next try
			relay.setUp(true);
			add(mine, issue("Mine"));
			mine.commit(null, null);

			assertFalse(mine.isOutOfDate());
		}
	}

	/** Passes connections on to the server, and can drop them, as a lost network does. */
	private static final class Relay implements AutoCloseable {

		private final java.net.ServerSocket listening = new java.net.ServerSocket(0, 50,
				java.net.InetAddress.getLoopbackAddress());
		private final List<java.net.Socket> sockets = new java.util.concurrent.CopyOnWriteArrayList<>();

		private volatile boolean up = true;

		Relay(int port) throws java.io.IOException {
			Thread.ofVirtual().start(() -> {
				while (!listening.isClosed()) {
					try {
						java.net.Socket from = listening.accept();
						if (!up) {
							shut(from);
							continue;
						}
						java.net.Socket to = new java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port);
						sockets.add(from);
						sockets.add(to);
						Thread.ofVirtual().start(() -> pass(from, to));
						Thread.ofVirtual().start(() -> pass(to, from));
					} catch (java.io.IOException e) {
						// closed, or the server refused: take the next one
					}
				}
			});
		}

		int port() {
			return listening.getLocalPort();
		}

		void setUp(boolean up) {
			this.up = up;
			if (!up) {
				drop();
			}
		}

		private void drop() {
			for (java.net.Socket socket : sockets) {
				shut(socket);
			}
			sockets.clear();
		}

		private static void pass(java.net.Socket from, java.net.Socket to) {
			try {
				from.getInputStream().transferTo(to.getOutputStream());
			} catch (java.io.IOException e) {
				// dropped
			} finally {
				shut(from);
				shut(to);
			}
		}

		private static void shut(java.net.Socket socket) {
			try {
				socket.close();
			} catch (java.io.IOException e) {
				// already closed
			}
		}

		@Override
		public void close() throws java.io.IOException {
			listening.close();
			drop();
		}
	}

	@Test
	void aVersionCommittedWhileTheDocumentWasClosedShowsOnOpen() throws Exception {
		// A copy with saved changes not yet committed opens as saved, without others' versions (a clean one is
		// caught up on Open), so only the server's head, asked once the stream connects, can tell.
		EDocument saved = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(saved, issue("Saved, not committed"));
		saved.save(null, null);
		saved.close(UnsavedChanges.DISCARD, null, null);
		theyCommit("Theirs");

		VellumDocument mine = (VellumDocument) engine.open(uri(), signedIn(), null);

		assertEquals(List.of("One", "Saved, not committed"), titles(mine), "the local copy, as last saved");
		assertTrue(within(mine::isOutOfDate), "the server's head is asked once the stream connects");
	}

	@Test
	void aClosedDocumentHearsNothing() throws Exception {
		VellumDocument mine = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		AtomicInteger heard = serverChanges(mine);
		mine.close(UnsavedChanges.DISCARD, null, null);
		VellumDocument sentinel = (VellumDocument) engine.open(uri(), signedIn(), null);

		theyCommit("Theirs");

		assertTrue(within(sentinel::isOutOfDate), "the version was announced");
		assertEquals(0, heard.get(), "but not to the closed document");
	}

	@Test
	void on06_onlyCommitsToTheBranchItIsOnMakeADocumentOutOfDate() throws Exception {
		VellumDocument mine = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		mine.getBranches().createBranch("draft", null, null);
		mine.getBranches().switchTo("draft", null);
		AtomicInteger heard = serverChanges(mine);
		VellumDocument theirs = (VellumDocument) other.open(uri(), signedIn(), null);
		VellumDocumentEngine third = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP,
				() -> dir.resolve("third"));
		try {
			VellumDocument sentinel = (VellumDocument) third.open(uri(), signedIn(), null);
			add(theirs, issue("Trunk"));
			theirs.commit(null, null);
			assertTrue(within(sentinel::isOutOfDate), "trunk's version was announced");
			Thread.sleep(200); // the server sends it to each client in turn
			assertFalse(mine.isOutOfDate());
		} finally {
			third.dispose();
		}
		theirs.getBranches().switchTo("draft", null);
		add(theirs, issue("Draft"));
		theirs.commit(null, null);

		assertTrue(within(mine::isOutOfDate));
		assertHeard(1, heard, "of the draft's version");
		mine.update(null, null);
		assertFalse(mine.isOutOfDate());
		assertEquals(List.of("One", "Draft"), titles(mine));

		mine.getBranches().switchTo("trunk", null);
		assertEquals(List.of("One", "Trunk"), titles(mine), "a copy without changes is brought up to date, as on Open");
	}
}
