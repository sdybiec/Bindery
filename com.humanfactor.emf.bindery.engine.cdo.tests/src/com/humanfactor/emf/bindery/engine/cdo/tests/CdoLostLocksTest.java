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

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.RemoveCommand;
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
import com.humanfactor.emf.bindery.core.EDocumentLocks.LockState;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** What becomes of the user's locks when the connection is lost and back (ON-10, EDOC-602), as 02-engines.md has it. */
@Timeout(60)
class CdoLostLocksTest {

	private CdoTestServer server;
	private EDocumentEngines engines;
	private CdoDocumentEngine engine;
	private CdoDocumentEngine other;
	/** Sam's document, and Ann's view of it. */
	private EDocument doc;
	private EDocument theirs;
	private EObject one;
	private final List<Boolean> heard = new CopyOnWriteArrayList<>();
	private final List<EObject> lost = new CopyOnWriteArrayList<>();
	/** Runs before Sam's engine connects, on the connecting thread. */
	private volatile Runnable connecting = () -> {
	};

	@BeforeEach
	void setUp() throws Exception {
		server = new CdoTestServer(Map.of("sam", "secret", "ann", "secret"), "repo");
		engines = new EDocumentEngines();
		engine = new CdoDocumentEngine(() -> engines, (container, name) -> {
			connecting.run();
			server.awaitBack();
			return CdoTestServer.JVM.connect(container, name);
		});
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		doc = engine.create(server.uri("repo/Orders.tracker"), Tracker.newTracker("Orders", "One", "Two"), as("sam"),
				null);
		((CDONet4jSession) CDOUtil.getCDOObject(doc.getRoot()).cdoView()
				.getSession()).options().setSignalTimeout(2000);
		one = Tracker.issues(doc.getRoot()).get(0);
		doc.addListener(new EDocumentListener() {
			@Override
			public void connectionChanged(EDocument changed) {
				heard.add(changed.isConnected());
			}

			@Override
			public void locksLost(EDocument document, Collection<? extends EObject> elements) {
				assertEquals(2, heard.size(), "after the document said that the connection is back");
				lost.addAll(elements);
			}
		});
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
		server.close();
	}

	private static Map<String, Object> as(String user) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user,
						"secret".toCharArray()));
	}

	private static void await(BooleanSupplier condition, String what) throws InterruptedException {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (!condition.getAsBoolean()) {
			assertTrue(System.nanoTime() < end, what);
			Thread.sleep(10);
		}
	}

	interface Step {
		void run() throws Exception;
	}

	/** Drops the connection, runs {@code meanwhile} before Sam's engine is connected again, and waits for that. */
	private void drop(Step meanwhile) throws Exception {
		heard.clear();
		CountDownLatch done = new CountDownLatch(1);
		connecting = () -> {
			try {
				done.await(20, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
		};
		server.disconnect();
		await(() -> heard.size() == 1, "hears that the connection is lost");
		server.reconnect();
		meanwhile.run();
		done.countDown();
		await(() -> heard.size() == 2, "hears that the connection is back");
		Thread.sleep(200); // it hears of lost locks right after
	}

	private EObject annsOne() throws Exception {
		theirs = other.open(doc.getURI(), as("ann"), null);
		return Tracker.issues(theirs.getRoot()).get(0);
	}

	private void lock(EObject element) throws EDocumentException {
		doc.getLocks().lock(List.of(element), null);
	}

	@Test
	void on10_theLockIsTakenAgain() throws Exception {
		lock(one);

		drop(() -> {
		});

		assertEquals(List.of(), lost);
		assertEquals(LockState.YOURS, doc.getLocks().getLockState(one));
		assertTrue(((CdoDocument) doc).isLockedByYou());
		assertFalse(((CdoDocument) doc).isLockedByOthers());
		EObject seen = annsOne();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> theirs.getLocks().lock(List.of(seen), null));
		assertEquals(EDocumentError.LOCKED, e.getError());
		assertEquals("sam", e.getDiagnostic().getValues().get("user"));
		CdoDocumentEngineTest.set(doc, one, Tracker.TITLE, "Uno");
		doc.save(null, null);
		assertEquals(LockState.NONE, doc.getLocks().getLockState(one), "Save releases it, as always");
		theirs.getLocks().lock(List.of(seen), null);
	}

	@Test
	void on10_aLockTakenAfterwardsIsTheUsersOwn() throws Exception {
		drop(() -> {
		});

		lock(one);

		assertEquals(LockState.YOURS, doc.getLocks().getLockState(one));
		assertFalse(((CdoDocument) doc).isLockedByOthers());
		CdoDocumentEngineTest.set(doc, one, Tracker.TITLE, "Uno");
		doc.save(null, null);
		assertFalse(doc.isSaveNeeded());
	}

	@Test
	void on10_anotherUsersLockTakenMeanwhileShows() throws Exception {
		drop(() -> {
			EObject seen = annsOne();
			theirs.getLocks().lock(List.of(seen), null);
		});

		assertEquals(LockState.OTHERS, doc.getLocks().getLockState(one));
		assertEquals("ann", doc.getLocks().getLockHolder(one));
	}

	@Test
	void on10_anotherUsersLockReleasedMeanwhileIsGone() throws Exception {
		EObject seen = annsOne();
		theirs.getLocks().lock(List.of(seen), null);
		await(() -> doc.getLocks().getLockState(one) == LockState.OTHERS, "sees Ann's lock");

		drop(() -> { // Ann's connection was cut too, and she closes
			theirs.close(EDocument.UnsavedChanges.DISCARD, null, null);
		});

		assertEquals(LockState.NONE, doc.getLocks().getLockState(one));
	}

	@Test
	void spi11_saysWhichLocksAreLost() throws Exception {
		EObject two = Tracker.issues(doc.getRoot()).get(1);
		doc.getLocks().lock(List.of(one, two, doc.getRoot()), null);

		drop(() -> {
			EObject seen = annsOne();
			CdoDocumentEngineTest.set(theirs, seen, Tracker.TITLE, "Theirs");
			theirs.save(null, null);
			theirs.getLocks().lock(List.of(Tracker.issues(theirs.getRoot()).get(1)), null);
		});

		assertEquals(List.of(one, two), lost);
		assertEquals("Theirs", one.eGet(Tracker.TITLE));
		assertEquals(LockState.NONE, doc.getLocks().getLockState(one), "changed meanwhile");
		assertEquals(LockState.OTHERS, doc.getLocks().getLockState(two), "locked meanwhile");
		assertEquals("ann", doc.getLocks().getLockHolder(two));
		assertEquals(LockState.YOURS, doc.getLocks().getLockState(doc.getRoot()));
	}

	@Test
	void spi11_theLockOnADeletedElementIsLost() throws Exception {
		lock(one);

		drop(() -> {
			EObject seen = annsOne();
			theirs.getEditingDomain().getCommandStack().execute(RemoveCommand
					.create(theirs.getEditingDomain(), theirs.getRoot(), Tracker.ISSUES, seen));
			theirs.save(null, null);
		});

		assertEquals(List.of(one), lost);
		assertEquals(List.of("Two"), Tracker.titles(doc.getRoot()));
	}

	@Test
	void on10_rollbackWithoutAConnectionGivesTheLockUp() throws Exception {
		lock(one);
		CdoDocumentEngineTest.set(doc, one, Tracker.TITLE, "Uno");

		drop(() -> {
			((CdoDocument) doc).rollback();
			assertEquals(LockState.NONE, doc.getLocks().getLockState(one));
		});

		assertEquals(LockState.NONE, doc.getLocks().getLockState(one));
		assertEquals(List.of(), lost);
		EObject seen = annsOne();
		theirs.getLocks().lock(List.of(seen), null);
	}

	@Test
	void on10_theLockSurvivesSeveralDrops() throws Exception {
		lock(one);
		for (int i = 0; i < 3; i++) {
			drop(() -> {
			});
			assertEquals(LockState.YOURS, doc.getLocks().getLockState(one));
		}
		doc.getLocks().unlock(List.of(one));
		drop(() -> {
		});
		assertEquals(LockState.NONE, doc.getLocks().getLockState(one), "released, so not taken again");
		assertEquals(List.of(), lost);
	}

	/** The network swallowed the connection, so the server keeps it, and its locks, until it notices. */
	@Test
	void on10_theLockIsTakenAgainOnceTheServerReleasesIt() throws Exception {
		try (CdoKeeperTest.Relay relay = new CdoKeeperTest.Relay(server.listen())) {
			CdoDocumentEngine remote = new CdoDocumentEngine(() -> engines,
					(container, name) -> TCPUtil.getConnector(container, "localhost:" + relay.port()));
			remote.setCheckInterval(Duration.ofMillis(300));
			try {
				EDocument mine = remote.open(doc.getURI(), as("sam"), null);
				CDONet4jSession session = (CDONet4jSession) CDOUtil.getCDOObject(mine.getRoot()).cdoView().getSession();
				session.options().setSignalTimeout(1000);
				Runnable serverNotices = server.ending("repo", session.getSessionID());
				mine.getLocks().lock(List.of(mine.getRoot()), null);
				mine.addListener(new EDocumentListener() {
					@Override
					public void locksLost(EDocument document, Collection<? extends EObject> elements) {
						lost.addAll(elements);
					}
				});

				relay.swallow(true);
				await(() -> !mine.isConnected(), "notices");
				relay.swallow(false);
				await(mine::isConnected, "connects again");
				await(() -> mine.getLocks().getLockState(mine.getRoot()) == LockState.OTHERS, "the old connection has it");
				Thread.sleep(1000);
				assertEquals(LockState.OTHERS, mine.getLocks().getLockState(mine.getRoot()));
				serverNotices.run();

				await(() -> mine.getLocks().getLockState(mine.getRoot()) == LockState.YOURS, "has it again");
				assertEquals(List.of(), lost);
			} finally {
				remote.dispose();
			}
		}
	}

	@Test
	void on02_aSaveWhoseAnswerIsLostReleasesTheLock() throws Exception {
		lock(one);
		CdoDocumentEngineTest.set(doc, one, Tracker.TITLE, "Uno");
		server.cutAtNextCommit("repo", "sam", CdoTestServer.Cut.AFTER);

		doc.save(null, null);
		server.awaitBack();

		assertEquals(LockState.NONE, doc.getLocks().getLockState(one));
		EObject seen = annsOne();
		theirs.getLocks().lock(List.of(seen), null);
	}
}
