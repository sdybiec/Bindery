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

import static com.humanfactor.emf.bindery.engine.cdo.tests.CdoLockingTest.as;
import static com.humanfactor.emf.bindery.engine.cdo.tests.CdoLockingTest.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.RemoveCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/**
 * The CDO engine's offline mode (02-engines.md, CDO engine, Offline mode): Sam works on a local copy of the
 * repository (OFF-01), and Dana works online on the same server, so their changes meet at Commit and Update (OFF-02).
 */
class CdoOfflineTest {

	@TempDir
	Path folder;

	private CdoTestServer server;
	private CdoDocumentEngine dana;
	private CdoDocumentEngine sam;
	private URI uri;
	private EDocument online;
	/** Runs before Sam's engine connects to the server. */
	private Runnable beforeConnecting = () -> {
	};

	@BeforeEach
	void setUp() throws Exception {
		server = new CdoTestServer(Map.of("sam", "secret", "dana", "secret"), true, true, true, "repo");
		dana = CdoTestServer.engine(new EDocumentEngines());
		sam = CdoTestServer.engine(new EDocumentEngines(), server -> beforeConnecting.run());
		sam.setOfflineFolder(folder.toFile());
		uri = server.uri("repo/Orders.tracker");
		online = dana.create(uri, Tracker.newTracker("Orders", "One", "Two"), as("dana"), null);
	}

	@AfterEach
	void tearDown() {
		sam.dispose();
		dana.dispose();
		server.close();
	}

	static Map<String, Object> offline(String user) {
		Map<String, Object> options = new HashMap<>(as(user));
		options.put(CdoDocumentEngine.OPTION_OFFLINE, true);
		return options;
	}

	private CdoDocument openOffline() throws EDocumentException {
		return (CdoDocument) sam.open(uri, offline("sam"), null);
	}

	private static EObject issue(EDocument document, int index) {
		return Tracker.issues(document.getRoot()).get(index);
	}

	private static Object title(EDocument document, int index) {
		return issue(document, index).eGet(Tracker.TITLE);
	}

	/** Dana changes an issue's title online and commits. */
	private void danaSets(int index, String title) throws EDocumentException {
		CdoDocumentEngineTest.set(online, issue(online, index), Tracker.TITLE, title);
		online.save(null, null);
	}

	// --- Opening and saving (OFF-01) ---

	@Test
	void off01_openChecksOutAndSaveKeepsChangesInTheLocalCopy() throws Exception {
		CdoDocument mine = openOffline();
		assertTrue(mine.isOffline());
		assertEquals(List.of("One", "Two"), Tracker.titles(mine.getRoot()));

		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(null, null);

		assertTrue(mine.isCommitNeeded(), "saved, not committed");
		assertFalse(mine.isSaveNeeded());
		assertEquals(EDocumentObjectState.CHANGED, mine.getObjectState(issue(mine, 0)), "changed since the last Commit");
		Thread.sleep(300);
		assertEquals("One", title(online, 0), "Save sends nothing to the server");
	}

	@Test
	void off01_closeAndOpenResumeTheLocalCopyWithoutTheServer() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.close(EDocument.UnsavedChanges.SAVE, null, null);

		server.disconnect();
		CdoDocument again = openOffline();
		assertEquals("Uno", title(again, 0), "the last save, from the local copy");
		assertEquals(EDocumentObjectState.CHANGED, again.getObjectState(issue(again, 0)), "still to commit");
		assertTrue(again.isCommitNeeded());
		CdoDocumentEngineTest.set(again, issue(again, 1), Tracker.TITLE, "Dos");
		again.save(null, null); // Save works without the server

		EDocumentException failure = assertThrows(EDocumentException.class, () -> again.commit(null, null));
		assertEquals(EDocumentError.SERVER_UNREACHABLE, failure.getError(), "Commit needs the server (EDOC-601)");
		server.reconnect();
	}

	@Test
	void off01_commitSendsTheSavedChangesAsOneCommit() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(null, null);
		CdoDocumentEngineTest.set(mine, issue(mine, 1), Tracker.TITLE, "Dos"); // unsaved: Commit saves first
		List<String> heard = new ArrayList<>();
		mine.addListener(new EDocumentListener() {
			@Override
			public void committed(EDocument document) {
				heard.add("committed");
			}
		});

		mine.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Sam's titles"), null);

		assertFalse(mine.isCommitNeeded());
		assertEquals(EDocumentObjectState.CLEAN, mine.getObjectState(issue(mine, 0)), "clears on Commit");
		assertTrue(heard.contains("committed"));
		assertTrue(await(() -> "Uno".equals(title(online, 0)) && "Dos".equals(title(online, 1))),
				"Dana sees both changes");
		assertEquals("Sam's titles", dana.open(uri, as("dana"), null).getHistory().getCommits(null).get(0).comment());
	}

	@Test
	void off01_newCreatesTheDocumentInTheLocalCopyAndCommitPublishesIt() throws Exception {
		URI newUri = server.uri("repo/Later.tracker");
		CdoDocument mine = (CdoDocument) sam.create(newUri, Tracker.newTracker("Later", "A"), offline("sam"), null);
		assertEquals(EDocumentObjectState.NEW, mine.getObjectState(mine.getRoot()));
		assertTrue(mine.isCommitNeeded());
		EDocumentException absent = assertThrows(EDocumentException.class, () -> dana.open(newUri, as("dana"), null));
		assertEquals(EDocumentError.NOT_FOUND, absent.getError(), "not on the server until Commit");

		mine.share(null, null);

		assertEquals(List.of("A"), Tracker.titles(dana.open(newUri, as("dana"), null).getRoot()));
	}

	@Test
	void spi11_updateBringsInADeletionAndSaysSo() throws Exception {
		CdoDocument mine = openOffline();
		java.util.concurrent.CountDownLatch deleted = new java.util.concurrent.CountDownLatch(1);
		CdoSharingTest.events(mine, deleted);
		CdoSharingTest.deleteAsDana(online);
		assertFalse(mine.isDeleted(), "not before Update");

		mine.update(null, null);

		assertTrue(deleted.await(10, java.util.concurrent.TimeUnit.SECONDS));
		assertTrue(mine.isDeleted());
		assertEquals(EDocumentError.NOT_FOUND,
				assertThrows(EDocumentException.class, () -> mine.save(null, null)).getError());
	}

	@Test
	void off01_rollbackDiscardsUnsavedEditsAndKeepsSavedChanges() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(null, null);
		CdoDocumentEngineTest.set(mine, issue(mine, 1), Tracker.TITLE, "Dos");

		mine.rollback();

		assertEquals("Uno", title(mine, 0), "saved");
		assertEquals("Two", title(mine, 1), "not saved");
		assertTrue(mine.isCommitNeeded());
	}

	@Test
	void sh05_attachmentsReachTheServerWithCommit() throws Exception {
		CdoDocument mine = openOffline();
		com.humanfactor.emf.bindery.core.EDocumentAttachment shot = mine.getAttachments()
				.create(CdoDocumentEngineTest.bytes("pixels"), "image/png", "shot.png");
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.SCREENSHOT, shot);
		mine.save(null, null);
		assertEquals("pixels", CdoDocumentEngineTest.text(mine.getAttachments().read(shot)), "kept locally");

		mine.commit(null, null);

		CdoDocumentEngine another = CdoTestServer.engine(new EDocumentEngines());
		try {
			EDocument seen = another.open(uri, as("dana"), null);
			com.humanfactor.emf.bindery.core.EDocumentAttachment value = (com.humanfactor.emf.bindery.core.EDocumentAttachment) issue(
					seen, 0).eGet(Tracker.SCREENSHOT);
			assertEquals("pixels", CdoDocumentEngineTest.text(seen.getAttachments().read(value)), "on the server");
		} finally {
			another.dispose();
		}
	}

	@Test
	void edoc108_openWithoutCheckingOutFailsWhenThereIsNoLocalCopy() {
		Map<String, Object> options = offline("sam");
		options.put(CdoDocumentEngine.OPTION_CHECKOUT_ON_OPEN, false);
		EDocumentException failure = assertThrows(EDocumentException.class, () -> sam.open(uri, options, null));
		assertEquals(EDocumentError.NO_LOCAL_COPY, failure.getError());
	}

	@Test
	void off01_checkoutReplacesTheLocalCopy() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.close(EDocument.UnsavedChanges.SAVE, null, null);
		Map<String, Object> options = offline("sam");
		options.putAll(CdoDocumentEngineTest.answering(com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision.CONTINUE,
				new ArrayList<>()));

		CdoDocument fresh = (CdoDocument) sam.checkout(uri, options, null);

		assertEquals("One", title(fresh, 0), "the saved change went with the old copy");
		assertFalse(fresh.isCommitNeeded());
	}

	@Test
	void edoc109_aRepositoryNotSetUpForOfflineWorkCantBeCheckedOut() throws Exception {
		try (CdoTestServer plain = new CdoTestServer(Map.of("sam", "secret"), true, true, false, "repo")) {
			CdoDocumentEngine creator = CdoTestServer.engine(new EDocumentEngines());
			URI plainUri = plain.uri("repo/Orders.tracker");
			creator.create(plainUri, Tracker.newTracker("Orders", "One"), as("sam"), null);
			EDocumentException failure = assertThrows(EDocumentException.class,
					() -> sam.open(plainUri, offline("sam"), null));
			assertEquals(EDocumentError.OFFLINE_UNAVAILABLE, failure.getError());
			creator.dispose();
		}
	}

	@Test
	void edoc109_offlineModeWorksOnMainOnly() {
		Map<String, Object> options = offline("sam");
		options.put(EDocument.OPTION_BRANCH, "MAIN/release");
		EDocumentException failure = assertThrows(EDocumentException.class, () -> sam.open(uri, options, null));
		assertEquals(EDocumentError.OFFLINE_UNAVAILABLE, failure.getError());
	}

	@Test
	void locksHistoryBranchesAndQueriesBelongToTheOnlineMode() throws Exception {
		CdoDocument mine = openOffline();
		assertNull(mine.getLocks());
		assertNull(mine.getHistory());
		assertNull(mine.getBranches());
		assertNull(mine.getQueries());
	}

	// --- Update and Out of date (OFF-01) ---

	@Test
	void off01_updateBringsInOtherUsersCommitsAndClearsOutOfDate() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(null, null);
		List<String> heard = new ArrayList<>();
		mine.addListener(new EDocumentListener() {
			@Override
			public void serverChanged(EDocument document) {
				heard.add("serverChanged");
			}

			@Override
			public void updating(EDocument document) {
				heard.add("updating");
			}

			@Override
			public void updated(EDocument document) {
				heard.add("updated");
			}
		});

		danaSets(1, "Dos");
		assertTrue(await(mine::isOutOfDate), "the watch hears Dana's commit");
		assertEquals(List.of("serverChanged"), heard);
		assertEquals("Two", title(mine, 1), "nothing changes until Update");

		mine.update(null, null);

		assertEquals("Dos", title(mine, 1), "Dana's change");
		assertEquals("Uno", title(mine, 0), "Sam's saved change stays");
		assertFalse(mine.isOutOfDate());
		assertTrue(heard.containsAll(List.of("updating", "updated")), heard.toString());
		assertTrue(mine.isCommitNeeded(), "Sam's change is still to commit");
	}

	@Test
	void off01_ownCommitDoesNotMakeTheCopyOutOfDate() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.commit(null, null);
		Thread.sleep(500);
		assertFalse(mine.isOutOfDate());
	}

	@Test
	void edoc703_commitBehindTheServerSendsNothing() throws Exception {
		CdoDocument mine = openOffline();
		danaSets(1, "Dos");
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");

		EDocumentException failure = assertThrows(EDocumentException.class, () -> mine.commit(null, null));

		assertEquals(EDocumentError.OUT_OF_DATE, failure.getError());
		Thread.sleep(300);
		assertEquals("One", title(online, 0), "nothing was sent");
		mine.sync(null, null); // Update, then Commit
		assertTrue(await(() -> "Uno".equals(title(online, 0))));
		assertEquals("Dos", title(mine, 1));
	}

	private interface Change {
		void run(int connection) throws EDocumentException;
	}

	/** Runs before each connection Sam's engine makes from now on, with its number; returns how many it made. */
	private AtomicInteger beforeEachConnection(Change change) {
		AtomicInteger made = new AtomicInteger();
		beforeConnecting = () -> {
			try {
				change.run(made.incrementAndGet());
			} catch (EDocumentException e) {
				throw new IllegalStateException(e);
			}
		};
		return made;
	}

	/** Commit asks for the server's newest commit with one connection, and sends the changes with the next. */
	@Test
	void off01_aCommitThatLandsJustBeforeMineIsNotSkipped() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(null, null);
		List<String> heard = new ArrayList<>();
		mine.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				heard.add("updated");
			}

			@Override
			public void committed(EDocument document) {
				heard.add("committed");
			}
		});
		beforeEachConnection(connection -> {
			if (connection == 2) {
				danaSets(1, "Dos");
			}
		});

		mine.commit(null, null);

		assertTrue(await(() -> "Uno".equals(title(online, 0))));
		assertEquals("Dos", title(online, 1), "Dana did commit first");
		assertFalse(mine.isCommitNeeded());
		mine.update(null, null);
		assertEquals("Uno", title(mine, 0));
		assertEquals("Dos", title(mine, 1), "Dana's change reaches the local copy");
		assertFalse(mine.isOutOfDate());
		assertEquals(List.of("updated", "committed"), heard);
	}

	/** Dana deletes the element Sam changed, just before the check-in, which can't apply the change. */
	@Test
	void edoc703_commitOfAnElementDeletedMeanwhileIsOutOfDate() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		beforeEachConnection(connection -> {
			if (connection == 2) {
				online.getEditingDomain().getCommandStack()
						.execute(RemoveCommand.create(online.getEditingDomain(), online.getRoot(),
								Tracker.ISSUES, issue(online, 0)));
				assertTrue(online.isSaveNeeded());
				online.save(null, null);
			}
		});

		EDocumentException failure = assertThrows(EDocumentException.class, () -> mine.commit(null, null));

		assertEquals(EDocumentError.OUT_OF_DATE, failure.getError());
		assertTrue(mine.isCommitNeeded());
		assertEquals("Uno", title(mine, 0));
	}

	// --- Sync while others commit (OFF-01, Several users at once) ---

	/** Sync's Update makes the first connection, and its Commit the second and third. */
	@Test
	void off01_syncTriesAgainWhenAnotherUserCommitsFirst() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		AtomicInteger made = beforeEachConnection(connection -> {
			if (connection <= 4 && connection % 2 == 0) { // after each of the first two Updates
				danaSets(1, "Dos " + connection);
			}
		});

		mine.sync(null, null);

		assertEquals(7, made.get(), "twice refused, then an Update and a Commit");
		assertTrue(await(() -> "Uno".equals(title(online, 0))));
		assertEquals("Dos 4", title(mine, 1));
		assertFalse(mine.isCommitNeeded());
		assertFalse(mine.isOutOfDate());
	}

	@Test
	void edoc703_syncStopsAtTheTimeLimit() throws Exception {
		Map<String, Object> options = offline("sam");
		options.put(EDocument.OPTION_SYNC_TIMEOUT, Duration.ZERO); // the document's, tried once
		CdoDocument mine = (CdoDocument) sam.open(uri, options, null);
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		AtomicInteger made = beforeEachConnection(connection -> danaSets(1, "Dos " + connection));

		EDocumentException once = assertThrows(EDocumentException.class, () -> mine.sync(null, null));
		assertEquals(EDocumentError.OUT_OF_DATE, once.getError());
		assertEquals(2, made.get());

		// One Sync's own limit wins over the document's.
		EDocumentException longer = assertThrows(EDocumentException.class,
				() -> mine.sync(Map.of(EDocument.OPTION_SYNC_TIMEOUT, Duration.ofMillis(700)), null));
		assertEquals(EDocumentError.OUT_OF_DATE, longer.getError());
		assertTrue(made.get() >= 6, "tried again: " + made);
		assertTrue(mine.isCommitNeeded());
		assertEquals("Uno", title(mine, 0));
		assertEquals("One", title(online, 0), "nothing was sent");

		beforeConnecting = () -> {
		};
		mine.sync(null, null);
		assertTrue(await(() -> "Uno".equals(title(online, 0))));
	}

	@Test
	void off01_cancelingEndsSyncsRetries() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		BasicMonitor monitor = new BasicMonitor();
		AtomicInteger made = beforeEachConnection(connection -> {
			danaSets(1, "Dos " + connection);
			if (connection == 4) {
				monitor.setCanceled(true);
			}
		});

		EDocumentException failure = assertThrows(EDocumentException.class, () -> mine.sync(null, monitor));

		assertEquals(EDocumentError.OUT_OF_DATE, failure.getError());
		assertEquals(4, made.get());
		assertTrue(mine.isCommitNeeded());
	}

	/** The commit that got in first changed the same title, so trying again finds a conflict. */
	@Test
	void edoc702_syncThatTriesAgainStopsAtAConflict() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		beforeEachConnection(connection -> {
			if (connection == 2) {
				danaSets(0, "Eins");
			}
		});

		EDocumentException failure = assertThrows(EDocumentException.class, () -> mine.sync(null, null));

		assertEquals(EDocumentError.MERGE_NEEDED, failure.getError());
		assertEquals("Uno", title(mine, 0));
		assertEquals("Eins", title(online, 0));
		assertTrue(mine.hasConflicts());
	}

	// --- Conflicts (OFF-02, SH-08, SH-09) ---

	/** Sam and Dana both change issue One's title; Sam's Update conflicts. */
	private CdoDocument conflicting() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(null, null);
		danaSets(0, "Eins");
		EDocumentException failure = assertThrows(EDocumentException.class, () -> mine.update(null, null));
		assertEquals(EDocumentError.MERGE_NEEDED, failure.getError());
		assertTrue(failure.getMessage().contains("1 conflict"), failure.getMessage());
		return mine;
	}

	@Test
	void off02_aConflictingUpdateLeavesTheLocalCopyAndListsMineAndTheirs() throws Exception {
		CdoDocument mine = conflicting();

		assertEquals("Uno", title(mine, 0), "untouched");
		assertTrue(mine.hasConflicts());
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(issue(mine, 0)));
		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size());
		EDocumentConflict conflict = conflicts.get(0);
		assertEquals(issue(mine, 0), conflict.element());
		assertFalse(conflict.deleted());
		assertTrue(conflict.linked().isEmpty());
		assertEquals(1, conflict.features().size());
		assertEquals(Tracker.TITLE, conflict.features().get(0).feature());
		assertEquals("Uno", conflict.features().get(0).mine());
		assertEquals("Eins", conflict.features().get(0).theirs());
	}

	@Test
	void sh09_keepingMineTakesTheirsWithMyChangesOnTop() throws Exception {
		CdoDocument mine = conflicting();
		danaSets(1, "Zwei"); // not in conflict: comes in too

		mine.getConflicts().resolve(Map.of(issue(mine, 0), EDocumentConflict.Resolution.KEEP_MINE), null);

		assertFalse(mine.hasConflicts());
		assertEquals("Uno", title(mine, 0));
		assertEquals("Zwei", title(mine, 1));
		assertTrue(mine.isCommitNeeded(), "resolved, not committed");
		mine.commit(null, null);
		assertTrue(await(() -> "Uno".equals(title(online, 0))), "Sam's value wins");
	}

	@Test
	void sh09_keepingTheirsDropsMyChange() throws Exception {
		CdoDocument mine = conflicting();

		mine.getConflicts().resolve(Map.of(issue(mine, 0), EDocumentConflict.Resolution.KEEP_THEIRS), null);

		assertEquals("Eins", title(mine, 0));
		assertFalse(mine.isCommitNeeded(), "nothing left to send");
		assertEquals(EDocumentObjectState.CLEAN, mine.getObjectState(issue(mine, 0)));
	}

	@Test
	void off02_changesToDifferentElementsMergeWithoutConflict() throws Exception {
		CdoDocument mine = openOffline();
		CdoDocumentEngineTest.set(mine, mine.getRoot(), Tracker.NAME, "Sam's orders");
		mine.save(null, null);
		danaSets(0, "Eins");

		mine.sync(null, null);

		assertFalse(mine.hasConflicts());
		assertEquals("Eins", title(mine, 0));
		assertTrue(await(() -> "Sam's orders".equals(online.getRoot().eGet(Tracker.NAME))));
	}
}
