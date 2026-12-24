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

import static com.humanfactor.emf.bindery.engine.cdo.tests.CdoDocumentEngineTest.set;
import static com.humanfactor.emf.bindery.engine.cdo.tests.CdoLockingTest.as;
import static com.humanfactor.emf.bindery.engine.cdo.tests.CdoLockingTest.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentLocks;
import com.humanfactor.emf.bindery.core.EDocumentLocks.LockState;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/**
 * Changes from other users as feature notifications between {@code updating} and {@code updated} (SPI-11, ON-03),
 * locks the user takes (ON-10, EDOC-704) and conflicts resolved element by element (SH-09).
 */
class CdoSharingTest {

	CdoTestServer server;
	EDocumentEngines engines;
	/** Sam's client. */
	CdoDocumentEngine engine;
	/** Dana's client. */
	CdoDocumentEngine other;

	@BeforeEach
	void setUp() {
		server = new CdoTestServer(Map.of("sam", "secret", "dana", "secret"), "repo");
		engines = new EDocumentEngines();
		engine = CdoTestServer.engine(engines);
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
		server.close();
	}

	/** Sam's document with issues One and Two, and Dana's view of it. */
	EDocument[] shared() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		EDocument mine = engine.create(uri, Tracker.newTracker("Orders", "One", "Two"), as("sam"), null);
		EDocument theirs = other.open(uri, as("dana"), null);
		return new EDocument[] { mine, theirs };
	}

	static EObject issue(EDocument doc, int index) {
		return Tracker.issues(doc.getRoot()).get(index);
	}

	/** Waits for Dana's commit to reach Sam's document. */
	static CountDownLatch updated(EDocument doc) {
		CountDownLatch latch = new CountDownLatch(1);
		doc.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				latch.countDown();
			}
		});
		return latch;
	}

	// --- Deleted by another user (SPI-11) ---

	/** Deletes Orders.tracker from Dana's client, as CDO tools can. */
	static void deleteAsDana(EDocument theirs) throws Exception {
		var resource = (org.eclipse.emf.cdo.eresource.CDOResource) theirs.getRootResource();
		var transaction = (org.eclipse.emf.cdo.transaction.CDOTransaction) resource.cdoView();
		resource.delete(null);
		transaction.commit();
	}

	static List<String> events(EDocument doc, CountDownLatch deleted) {
		List<String> heard = new CopyOnWriteArrayList<>();
		doc.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				heard.add("updated");
			}

			@Override
			public void deleted(EDocument document) {
				heard.add("deleted " + ((CdoDocument) document).isDeleted());
				deleted.countDown();
			}

			@Override
			public void closed(EDocument document) {
				heard.add("closed");
			}
		});
		return heard;
	}

	@Test
	void spi11_edoc101_aDocumentAnotherUserDeletedSaysSoAndStaysOpen() throws Exception {
		EDocument[] docs = shared();
		CdoDocument mine = (CdoDocument) docs[0];
		set(mine, issue(mine, 0), Tracker.TITLE, "Mine");
		CountDownLatch deleted = new CountDownLatch(1);
		List<String> heard = events(mine, deleted);
		assertFalse(mine.isDeleted());

		deleteAsDana(docs[1]);

		assertTrue(deleted.await(10, TimeUnit.SECONDS));
		assertEquals(List.of("updated", "deleted true"), heard);
		assertTrue(mine.isOpen());
		assertEquals(null, mine.getRoot());
		org.junit.jupiter.api.Assertions.assertSame(mine, engine.open(mine.getURI(), as("sam"), null),
				"Open gives the open document until it is closed");
		mine.hasConflicts(); // an editor asks for these whenever it redraws
		mine.isSaveNeeded();
		URI file = server.uri("repo/Copy.tracker");
		for (org.junit.jupiter.api.function.Executable action : List.<org.junit.jupiter.api.function.Executable>of(
				() -> mine.save(null, null), () -> mine.commit(null, null), () -> mine.saveAs(file, null, null),
				() -> mine.saveOn(file, null, null))) {
			assertEquals(EDocumentError.NOT_FOUND, assertThrows(EDocumentException.class, action).getError());
		}
		mine.rollback();
		assertTrue(mine.isDeleted(), "Rollback doesn't bring it back");

		mine.close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertFalse(mine.isOpen());
		assertEquals(List.of("updated", "deleted true", "closed"), heard);
		assertEquals(EDocumentError.NOT_FOUND, assertThrows(EDocumentException.class,
				() -> engine.open(server.uri("repo/Orders.tracker"), as("sam"), null)).getError());
	}

	@Test
	void spi11_deletedIsToldToADocumentWithNoChangesAndToAReadOnlyOne() throws Exception {
		EDocument[] docs = shared();
		CountDownLatch deleted = new CountDownLatch(1);
		events(docs[0], deleted);
		CdoDocumentEngine third = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		try {
			Map<String, Object> readOnly = new java.util.HashMap<>(as("sam"));
			readOnly.put(EDocument.OPTION_READ_ONLY, true);
			CountDownLatch viewed = new CountDownLatch(1);
			events(third.open(server.uri("repo/Orders.tracker"), readOnly, null), viewed);

			deleteAsDana(docs[1]);

			assertTrue(deleted.await(10, TimeUnit.SECONDS));
			assertTrue(viewed.await(10, TimeUnit.SECONDS));
			assertEquals(EDocumentError.NOT_FOUND,
					assertThrows(EDocumentException.class, () -> docs[0].save(null, null)).getError());
		} finally {
			third.dispose();
		}
	}

	// --- Changes from other users (SPI-11, ON-03) ---

	@Test
	void spi11_anotherUsersCommitArrivesAsFeatureNotificationsBetweenUpdatingAndUpdated() throws Exception {
		EDocument[] docs = shared();
		EDocument mine = docs[0];
		List<String> heard = new CopyOnWriteArrayList<>();
		CountDownLatch done = new CountDownLatch(1);
		mine.addListener(new EDocumentListener() {
			@Override
			public void updating(EDocument document) {
				heard.add("updating");
			}

			@Override
			public void updated(EDocument document) {
				heard.add("updated");
				done.countDown();
			}
		});
		issue(mine, 0).eAdapters().add(new AdapterImpl() {
			@Override
			public void notifyChanged(Notification n) {
				if (n.getFeature() == Tracker.TITLE) {
					heard.add("title " + n.getOldValue() + " -> " + n.getNewValue());
				}
			}
		});

		set(docs[1], issue(docs[1], 0), Tracker.TITLE, "Uno");
		docs[1].save(null, null);

		assertTrue(done.await(10, TimeUnit.SECONDS));
		assertEquals(List.of("updating", "title One -> Uno", "updated"), heard,
				"ON-03: the feature's old and new values, inside updating and updated");
	}

	@Test
	void spi11_updatedEvenWhenCdoFailsToNotify() throws Exception {
		EDocument[] docs = shared();
		EDocument mine = docs[0];
		List<String> heard = new CopyOnWriteArrayList<>();
		CountDownLatch done = new CountDownLatch(1);
		mine.addListener(new EDocumentListener() {
			@Override
			public void updating(EDocument document) {
				heard.add("updating");
			}

			@Override
			public void updated(EDocument document) {
				heard.add("updated");
				done.countDown();
			}
		});

		// CDO builds notifications only for elements with adapters, as a view's labels are, and CDO 4.28 throws
		// while it builds one for a single reference to a class of a dynamic model.
		issue(mine, 0).eAdapters().add(new AdapterImpl());
		set(docs[1], issue(docs[1], 0), Tracker.DUPLICATE_OF, issue(docs[1], 1));
		docs[1].save(null, null);

		assertTrue(done.await(10, TimeUnit.SECONDS), "updated, so listeners aren't left waiting");
		assertEquals(List.of("updating", "updated"), heard);
		assertEquals(issue(mine, 1), issue(mine, 0).eGet(Tracker.DUPLICATE_OF), "the change itself arrived");

		set(docs[1], issue(docs[1], 1), Tracker.TITLE, "Dos");
		CountDownLatch next = updated(mine);
		docs[1].save(null, null);
		assertTrue(next.await(10, TimeUnit.SECONDS), "later commits arrive as usual");
		assertEquals("Dos", issue(mine, 1).eGet(Tracker.TITLE));
	}

	// --- Locks (ON-10, EDOC-704) ---

	@Test
	void on10_aLockTheUserTakesShowsAsTheirsAndAsOthersElsewhere() throws Exception {
		EDocument[] docs = shared();
		EDocumentLocks mine = docs[0].getLocks();
		EDocumentLocks theirs = docs[1].getLocks();
		assertNotNull(mine, "the CDO engine offers locks");
		EObject one = issue(docs[0], 0);
		assertEquals(LockState.NONE, mine.getLockState(one));

		mine.lock(List.of(one), null);

		assertEquals(LockState.YOURS, mine.getLockState(one));
		EObject seen = issue(docs[1], 0);
		assertTrue(await(() -> theirs.getLockState(seen) == LockState.OTHERS), "Dana sees Sam's lock");
		assertEquals("sam", theirs.getLockHolder(seen));
		assertEquals(LockState.NONE, mine.getLockState(issue(docs[0], 1)), "only the element locked");

		mine.unlock(List.of(one));

		assertEquals(LockState.NONE, mine.getLockState(one));
		assertTrue(await(() -> theirs.getLockState(seen) == LockState.NONE));
	}

	@Test
	void edoc704_lockingAnElementAnotherUserLockedFails() throws Exception {
		EDocument[] docs = shared();
		docs[1].getLocks().lock(List.of(issue(docs[1], 0)), null);
		EObject one = issue(docs[0], 0);
		assertTrue(await(() -> docs[0].getLocks().getLockState(one) == LockState.OTHERS));

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> docs[0].getLocks().lock(List.of(one), null));

		assertEquals(EDocumentError.LOCKED, e.getError());
		assertEquals("dana", e.getDiagnostic().getValues().get("user"));
		assertEquals(LockState.OTHERS, docs[0].getLocks().getLockState(one));
	}

	@Test
	void on10_commitAndRollbackReleaseTheUsersLocks() throws Exception {
		EDocument mine = shared()[0];
		EDocumentLocks locks = mine.getLocks();
		EObject one = issue(mine, 0);

		locks.lock(List.of(one), null);
		set(mine, one, Tracker.TITLE, "Mine");
		mine.save(null, null);
		assertEquals(LockState.NONE, locks.getLockState(one), "released by the commit");

		locks.lock(List.of(one), null);
		set(mine, one, Tracker.TITLE, "Again");
		((com.humanfactor.emf.bindery.engine.cdo.CdoDocument) mine).rollback();
		assertEquals(LockState.NONE, locks.getLockState(one), "released by the rollback");
	}

	// --- Conflicts (SH-09) ---

	/** Sam changes One's title and the tracker's name; Dana commits a different title for One. */
	EDocument[] conflicting() throws Exception {
		EDocument[] docs = shared();
		EDocument mine = docs[0];
		set(mine, issue(mine, 0), Tracker.TITLE, "Mine");
		set(mine, mine.getRoot(), Tracker.NAME, "Sam's orders");
		CountDownLatch arrived = updated(mine);
		set(docs[1], issue(docs[1], 0), Tracker.TITLE, "Theirs");
		docs[1].save(null, null);
		assertTrue(arrived.await(10, TimeUnit.SECONDS));
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(issue(mine, 0)));
		return docs;
	}

	@Test
	void sh09_aConflictNamesTheElementAndBothValuesOfEachFeature() throws Exception {
		EDocument mine = conflicting()[0];

		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();

		assertEquals(1, conflicts.size(), "the tracker's name isn't in conflict");
		EDocumentConflict conflict = conflicts.get(0);
		assertEquals(issue(mine, 0), conflict.element());
		assertFalse(conflict.deleted());
		EDocumentConflict.FeatureConflict title = conflict.features().stream()
				.filter(f -> f.feature() == Tracker.TITLE).findFirst().orElseThrow();
		assertEquals("Mine", title.mine());
		assertEquals("Theirs", title.theirs());
	}

	@Test
	void sh09_keepTheirsTakesTheirValuesAndKeepsMyOtherChanges() throws Exception {
		EDocument[] docs = conflicting();
		EDocument mine = docs[0];
		EObject one = issue(mine, 0);

		mine.getConflicts().resolve(Map.of(one, Resolution.KEEP_THEIRS), null);

		assertEquals("Theirs", one.eGet(Tracker.TITLE));
		assertEquals("Sam's orders", mine.getRoot().eGet(Tracker.NAME), "changes outside the conflict kept");
		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		CountDownLatch arrived = updated(docs[1]);
		mine.save(null, null);
		assertTrue(arrived.await(10, TimeUnit.SECONDS));
		assertEquals("Sam's orders", docs[1].getRoot().eGet(Tracker.NAME), "the resolved transaction commits");
		assertEquals("Theirs", issue(docs[1], 0).eGet(Tracker.TITLE));
	}

	@Test
	void sh09_keepMineIsTheDefaultAndPutsMyChangesOnTheirs() throws Exception {
		EDocument[] docs = conflicting();
		EDocument mine = docs[0];

		mine.getConflicts().resolve(Map.of(), null);

		assertEquals("Mine", issue(mine, 0).eGet(Tracker.TITLE));
		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		CountDownLatch arrived = updated(docs[1]);
		mine.save(null, null);
		assertTrue(arrived.await(10, TimeUnit.SECONDS));
		assertEquals("Mine", issue(docs[1], 0).eGet(Tracker.TITLE));
	}

	@Test
	void sh09_anElementKeptAsMineCanBeEditedAndUndoneAgain() throws Exception {
		editAfterResolving(Resolution.KEEP_MINE, "Mine");
	}

	@Test
	void sh09_anElementKeptAsTheirsCanBeEditedAndUndoneAgain() throws Exception {
		editAfterResolving(Resolution.KEEP_THEIRS, "Theirs");
	}

	private void editAfterResolving(Resolution resolution, String resolved) throws Exception {
		EDocument[] docs = conflicting();
		EDocument mine = docs[0];
		EObject one = issue(mine, 0);
		mine.getConflicts().resolve(Map.of(one, resolution), null);

		set(mine, one, Tracker.TITLE, "Again");

		assertEquals("Again", one.eGet(Tracker.TITLE));
		assertTrue(mine.getEditingDomain().getCommandStack().canUndo(), "the edit is recorded");
		mine.getEditingDomain().getCommandStack().undo();
		assertEquals(resolved, one.eGet(Tracker.TITLE));
		mine.getEditingDomain().getCommandStack().redo();
		CountDownLatch arrived = updated(docs[1]);
		mine.save(null, null);
		assertTrue(arrived.await(10, TimeUnit.SECONDS));
		assertEquals("Again", issue(docs[1], 0).eGet(Tracker.TITLE));
	}

	@Test
	void sh09_newElementsAndLocksSurviveResolution() throws Exception {
		EDocument[] docs = shared();
		EDocument mine = docs[0];
		EObject two = issue(mine, 1);
		mine.getLocks().lock(List.of(two), null);
		EObject three = Tracker.newIssue("Three");
		mine.getEditingDomain().getCommandStack().execute(org.eclipse.emf.edit.command.AddCommand
				.create(mine.getEditingDomain(), mine.getRoot(), Tracker.ISSUES, three));
		set(mine, issue(mine, 0), Tracker.TITLE, "Mine");
		CountDownLatch arrived = updated(mine);
		set(docs[1], issue(docs[1], 0), Tracker.TITLE, "Theirs");
		docs[1].save(null, null);
		assertTrue(arrived.await(10, TimeUnit.SECONDS));

		mine.getConflicts().resolve(Map.of(issue(mine, 0), Resolution.KEEP_THEIRS), null);

		assertEquals(List.of("Theirs", "Two", "Three"), Tracker.titles(mine.getRoot()));
		assertEquals(LockState.YOURS, mine.getLocks().getLockState(two), "locks kept");
		mine.save(null, null);
		assertFalse(mine.isSaveNeeded());
	}

	@Test
	void sh09_anElementAnotherUserDeletedIsKeptAsTheirs() throws Exception {
		EDocument[] docs = shared();
		EDocument mine = docs[0];
		set(mine, issue(mine, 0), Tracker.TITLE, "Mine");
		CountDownLatch arrived = updated(mine);
		docs[1].getEditingDomain().getCommandStack().execute(org.eclipse.emf.edit.command.RemoveCommand
				.create(docs[1].getEditingDomain(), docs[1].getRoot(), Tracker.ISSUES, issue(docs[1], 0)));
		docs[1].save(null, null);
		assertTrue(arrived.await(10, TimeUnit.SECONDS));

		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size());
		assertTrue(conflicts.get(0).deleted());

		mine.getConflicts().resolve(Map.of(), null);

		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		assertEquals(List.of("Two"), Tracker.titles(mine.getRoot()));
		mine.save(null, null);
	}
}
