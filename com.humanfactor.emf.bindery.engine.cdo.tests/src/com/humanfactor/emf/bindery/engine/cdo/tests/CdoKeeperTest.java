/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.common.util.URI;
import org.eclipse.net4j.tcp.TCPUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/**
 * Watching the connection, as 02-engines.md, CDO engine, describes it: the engine notices that a server no longer
 * answers, connects again by itself, and tells the documents (EDOC-602, SPI-11).
 */
@Timeout(60)
class CdoKeeperTest {

	private CdoTestServer server;
	private EDocumentEngines engines;
	private CdoDocumentEngine engine;
	private CdoDocumentEngine other;
	private EDocument doc;
	/** What the document said each time it reported a change, oldest first. */
	private final List<Boolean> heard = new CopyOnWriteArrayList<>();
	/** Runs before Sam's engine connects, on the connecting thread. */
	private volatile Runnable connecting = () -> {
	};

	@BeforeEach
	void setUp() throws Exception {
		server = new CdoTestServer(Map.of("sam", "secret", "ann", "secret"), "repo");
		engines = new EDocumentEngines();
		engine = new CdoDocumentEngine(() -> engines, (container, name) -> {
			connecting.run();
			return CdoTestServer.JVM.connect(container, name);
		});
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		doc = engine.create(server.uri("repo/Orders.tracker"), Tracker.newTracker("Orders", "One"), as("sam"), null);
		listen(doc);
	}

	@AfterEach
	void tearDown() {
		CdoTestServer.waitForRunningCalls(true);
		engine.dispose();
		other.dispose();
		server.close();
	}

	private static Map<String, Object> as(String user) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user,
						"secret".toCharArray()));
	}

	private void listen(EDocument document) {
		document.addListener(new EDocumentListener() {
			@Override
			public void connectionChanged(EDocument changed) {
				heard.add(changed.isConnected());
			}
		});
	}

	private static void await(BooleanSupplier condition, String what) throws InterruptedException {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (!condition.getAsBoolean()) {
			assertTrue(System.nanoTime() < end, what);
			Thread.sleep(10);
		}
	}

	private static CDOView view(EDocument document) {
		return CDOUtil.getCDOObject(document.getRoot()).cdoView();
	}

	private void set(EDocument document, String name) {
		CdoDocumentEngineTest.set(document, document.getRoot(), Tracker.NAME, name);
	}

	@Test
	void edoc602_connectsAgainByItselfAndBringsInWhatOthersChanged() throws Exception {
		assertTrue(doc.isConnected());
		CdoDocumentEngineTest.set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.TITLE, "Uno");
		CountDownLatch theirs = new CountDownLatch(1);
		connecting = () -> { // Sam's engine is without a connection until Ann has saved
			try {
				theirs.await(20, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
		};

		server.disconnect();
		await(() -> heard.size() == 1, "hears that the connection is lost");
		assertFalse(doc.isConnected());
		server.reconnect();
		EDocument seen = other.open(doc.getURI(), as("ann"), null);
		set(seen, "Theirs");
		seen.save(null, null);
		theirs.countDown();

		await(() -> heard.size() == 2, "hears that the connection is back");
		assertEquals(List.of(false, true), heard);
		assertTrue(doc.isConnected());
		assertEquals("Theirs", doc.getRoot().eGet(Tracker.NAME), "already there when the document says so");
		assertEquals(List.of("Uno"), Tracker.titles(doc.getRoot()), "with the uncommitted change");
		doc.save(null, null);
		assertFalse(doc.isSaveNeeded());
	}

	@Test
	void edoc602_noticesThatTheServerEndedTheSession() throws Exception {
		engine.setCheckInterval(java.time.Duration.ofMillis(200));
		CdoDocumentEngineTest.set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.TITLE, "Uno");
		server.endSessions("repo", "sam");
		EDocument seen = other.open(doc.getURI(), as("ann"), null);
		set(seen, "Theirs");
		seen.save(null, null);

		await(() -> heard.size() == 2, "hears that the connection was lost and is back");

		assertEquals(List.of(false, true), heard);
		assertEquals("Theirs", doc.getRoot().eGet(Tracker.NAME));
		doc.save(null, null);
		assertEquals(List.of("Uno"), Tracker.titles(doc.getRoot()));
	}

	@Test
	void edoc602_keepsTryingWhileTheServerIsAway() throws Exception {
		AtomicInteger tries = new AtomicInteger();
		connecting = tries::incrementAndGet;
		server.disconnect();

		await(() -> tries.get() >= 3, "tries again and again");
		assertEquals(List.of(false), heard, "says so once");
		server.reconnect();

		await(doc::isConnected, "connects once the server is back");
	}

	@Test
	void sh07_neverAsksTheUserByItself() throws Exception {
		AtomicInteger asked = new AtomicInteger();
		AtomicBoolean changed = new AtomicBoolean();
		EDocument mine = other.create(server.uri("repo/Mine.tracker"), Tracker.newTracker("Mine"),
				Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request -> {
					asked.incrementAndGet();
					return new EDocumentCredentialProvider.Credentials("ann",
							(changed.get() ? "changed" : "secret").toCharArray());
				}), null);
		set(mine, "Edited");
		server.changePassword("repo", "ann", "changed");
		changed.set(true);

		server.disconnect();
		server.reconnect();
		await(doc::isConnected, "Sam's password still works");
		Thread.sleep(4000);

		assertFalse(mine.isConnected());
		assertEquals(1, asked.get());
		mine.save(null, null);
		assertTrue(mine.isConnected());
		assertEquals(2, asked.get(), "Save asks");
	}

	@Test
	void edoc602_withoutChecksOnlyACallConnectsAgain() throws Exception {
		engine.setCheckInterval(Duration.ZERO);
		server.disconnect();
		server.reconnect();
		await(() -> heard.size() == 1, "still hears that the connection is lost");
		Thread.sleep(2500);
		assertFalse(doc.isConnected());

		set(doc, "Mine");
		doc.save(null, null);

		await(() -> heard.size() == 2, "hears that Save connected again");
		assertEquals(List.of(false, true), heard);
	}

	/** The user's thread has the document's lock while it waits for a connection that another thread is making. */
	@Test
	void edoc602_saveWaitsForTheConnectionThatIsBeingMade() throws Exception {
		CountDownLatch trying = new CountDownLatch(1);
		CountDownLatch go = new CountDownLatch(1);
		AtomicInteger tries = new AtomicInteger();
		connecting = () -> {
			tries.incrementAndGet();
			trying.countDown();
			try {
				go.await(20, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
		};
		set(doc, "Mine");
		server.disconnect();
		server.reconnect();
		assertTrue(trying.await(20, TimeUnit.SECONDS));

		CompletableFuture<Void> save = CompletableFuture.runAsync(() -> {
			synchronized (view(doc)) {
				save(doc);
			}
		});
		assertThrows(TimeoutException.class, () -> save.get(500, TimeUnit.MILLISECONDS));
		go.countDown();

		save.get(8, TimeUnit.SECONDS);
		assertEquals(1, tries.get(), "one connection for both");
		assertFalse(doc.isSaveNeeded());
	}

	/** CDO needs every document's lock to bring in changes; a commit before that would wait for its turn in vain. */
	@Test
	void edoc602_saveWaitsForTheChangesAnotherThreadBringsIn() throws Exception {
		EDocument second = engine.create(server.uri("repo/Second.tracker"), Tracker.newTracker("Second"), null, null);
		EDocument seen = other.open(doc.getURI(), as("ann"), null);
		set(doc, "Mine");
		CompletableFuture<Void> save;
		synchronized (view(second)) {
			CountDownLatch theirs = new CountDownLatch(1);
			connecting = () -> {
				try {
					theirs.await(20, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					throw new IllegalStateException(e);
				}
			};
			server.disconnect();
			server.reconnect();
			CdoDocumentEngineTest.set(seen, Tracker.issues(seen.getRoot()).get(0), Tracker.TITLE, "Theirs");
			seen.save(null, null);
			theirs.countDown();
			await(doc::isConnected, "connected, and waiting for the second document");
			save = CompletableFuture.runAsync(() -> save(doc));
			CompletableFuture<Void> running = save;
			assertThrows(TimeoutException.class, () -> running.get(1, TimeUnit.SECONDS));
		}
		save.get(8, TimeUnit.SECONDS);
		assertFalse(doc.isSaveNeeded());
		assertEquals(List.of("Theirs"), Tracker.titles(doc.getRoot()));
	}

	/**
	 * Two documents saved on two threads while the connection drops at any moment, also while the documents are still
	 * catching up after the last time: nothing stalls or gets lost.
	 */
	@Test
	void edoc602_savesOnSeveralThreadsSurviveManyDrops() throws Exception {
		EDocument second = engine.create(server.uri("repo/Second.tracker"), Tracker.newTracker("Second"), null, null);
		session(doc).options().setSignalTimeout(2000);
		CdoTestServer.waitForRunningCalls(false);
		AtomicBoolean done = new AtomicBoolean();
		AtomicInteger saved = new AtomicInteger();
		List<CompletableFuture<String>> users = new ArrayList<>();
		for (EDocument document : List.of(doc, second)) {
			users.add(CompletableFuture.supplyAsync(() -> {
				String last = null;
				for (int i = 0; !done.get(); i++) {
					last = document.getDisplayName() + i;
					set(document, last);
					while (true) {
						try {
							document.save(null, null);
							saved.incrementAndGet();
							break;
						} catch (EDocumentException e) {
							assertTrue(e.getError() == EDocumentError.CONNECTION_LOST
									|| e.getError() == EDocumentError.TIMED_OUT, () -> "unexpected: " + e);
						}
					}
				}
				return last;
			}));
		}
		for (int i = 0; i < 25; i++) {
			Thread.sleep(ThreadLocalRandom.current().nextInt(50, 700));
			server.disconnect();
			server.reconnect();
		}
		done.set(true);

		String first = users.get(0).get(30, TimeUnit.SECONDS);
		String last = users.get(1).get(30, TimeUnit.SECONDS);
		assertTrue(saved.get() > 6);
		assertEquals(first, other.open(doc.getURI(), as("ann"), null).getRoot().eGet(Tracker.NAME));
		assertEquals(last, other.open(second.getURI(), as("ann"), null).getRoot().eGet(Tracker.NAME));
	}

	/** The network swallows everything, so nothing says that the connection is gone. */
	@Test
	void edoc602_noticesAServerThatNoLongerAnswers() throws Exception {
		try (Relay relay = new Relay(server.listen())) {
			CdoDocumentEngine remote = new CdoDocumentEngine(() -> engines,
					(container, name) -> TCPUtil.getConnector(container, "localhost:" + relay.port()));
			remote.setCheckInterval(Duration.ofSeconds(1));
			try {
				EDocument mine = remote.open(doc.getURI(), as("sam"), null);
				session(mine).options().setSignalTimeout(1000);
				listen(mine);
				Thread.sleep(3000);
				assertTrue(heard.isEmpty(), "the checks themselves lose nothing");
				set(mine, "Mine");

				relay.swallow(true);
				await(() -> heard.contains(false), "notices");
				assertFalse(mine.isConnected());
				relay.swallow(false);
				await(mine::isConnected, "connects again");
				mine.save(null, null);
				assertEquals("Mine", other.open(doc.getURI(), as("ann"), null).getRoot().eGet(Tracker.NAME));
			} finally {
				remote.dispose();
			}
		}
	}

	/** The server notices a dead connection only after the user has a new one, which must not suffer from it. */
	@Test
	void on03_changesArriveAfterTheServerNoticesTheOldConnectionToo() throws Exception {
		try (Relay relay = new Relay(server.listen())) {
			CdoDocumentEngine remote = new CdoDocumentEngine(() -> engines,
					(container, name) -> TCPUtil.getConnector(container, "localhost:" + relay.port()));
			remote.setCheckInterval(Duration.ofMillis(300));
			try {
				EDocument mine = remote.open(doc.getURI(), as("sam"), null);
				session(mine).options().setSignalTimeout(1000);
				Runnable serverNotices = server.ending("repo", session(mine).getSessionID());
				relay.swallow(true);
				await(() -> !mine.isConnected(), "notices");
				relay.swallow(false);
				await(mine::isConnected, "connects again");

				serverNotices.run();
				set(doc, "Theirs");
				doc.save(null, null);

				await(() -> "Theirs".equals(mine.getRoot().eGet(Tracker.NAME)), "still hears of others' changes");
			} finally {
				remote.dispose();
			}
		}
	}

	@Test
	void edoc602_closingEndsTheWatch() throws Exception {
		AtomicInteger tries = new AtomicInteger();
		connecting = tries::incrementAndGet;
		server.disconnect();
		await(() -> heard.size() == 1, "hears that the connection is lost");
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		await(() -> Thread.getAllStackTraces().keySet().stream()
				.noneMatch(t -> "Bindery CDO connection".equals(t.getName())), "its thread ends");
		int then = tries.get();
		Thread.sleep(2500);
		assertEquals(then, tries.get());
	}

	private static void save(EDocument document) {
		try {
			document.save(null, null);
		} catch (EDocumentException e) {
			throw new IllegalStateException(e);
		}
	}

	private static CDONet4jSession session(EDocument document) {
		return (CDONet4jSession) view(document).getSession();
	}

	/** Passes bytes between clients and a server's port, until told to swallow them. */
	static final class Relay implements Closeable {

		private final ServerSocket accepting = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
		private final List<Socket> sockets = new CopyOnWriteArrayList<>();
		private final int target;
		private volatile boolean swallow;
		private volatile boolean swallowSecondAnswers;

		Relay(int target) throws IOException {
			this.target = target;
			start(() -> {
				while (true) {
					Socket client = accepting.accept();
					Socket server = new Socket(InetAddress.getLoopbackAddress(), target());
					sockets.add(client);
					sockets.add(server);
					start(() -> pass(client.getInputStream(), server.getOutputStream(), false));
					start(() -> pass(server.getInputStream(), client.getOutputStream(), true));
				}
			});
		}

		private int target() {
			return target;
		}

		int port() {
			return accepting.getLocalPort();
		}

		void swallow(boolean on) {
			swallow = on;
		}

		/** Ends the connections there are, as a server that stops does, and goes on accepting new ones. */
		void cut() throws IOException {
			for (Socket socket : sockets) {
				socket.close();
			}
		}

		/** From now on, each new connection passes only the server's first answer on. */
		void swallowSecondAnswers() {
			swallowSecondAnswers = true;
		}

		/** A connection that lost bytes stays dead, as a firewall's would. */
		private void pass(InputStream in, OutputStream out, boolean answers) throws IOException {
			byte[] buffer = new byte[8192];
			boolean dead = false;
			boolean onlyOne = answers && swallowSecondAnswers;
			for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
				dead |= swallow;
				if (!dead) {
					out.write(buffer, 0, n);
					out.flush();
					dead = onlyOne;
				}
			}
		}

		private interface Work {
			void run() throws IOException;
		}

		private static void start(Work work) {
			Thread thread = new Thread(() -> {
				try {
					work.run();
				} catch (IOException e) {
					// Closed.
				}
			}, "Relay");
			thread.setDaemon(true);
			thread.start();
		}

		@Override
		public void close() throws IOException {
			accepting.close();
			for (Socket socket : sockets) {
				socket.close();
			}
		}
	}
}
