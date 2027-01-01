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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.cdo.common.util.TransportException;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.RemoveCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.cdo.tests.CdoTestServer.Cut;

/**
 * The connection drops during a Save (EDOC-602, ON-02): before the server has the commit, or after it and before its
 * answer. Either way the user's changes are committed once, and Save says what happened.
 */
class CdoLostAnswerTest {

	private CdoTestServer server;
	private CdoDocumentEngine engine;
	private CdoDocumentEngine other;
	private URI uri;
	private EDocument doc;
	/** Who committed since the document was made. */
	private List<String> commits;
	/** Runs once, as Sam's engine connects again. */
	private final AtomicReference<Runnable> connecting = new AtomicReference<>();

	private void open(boolean history, String... titles) throws Exception {
		server = new CdoTestServer(Map.of("sam", "secret", "ann", "secret"), history, "repo");
		EDocumentEngines engines = new EDocumentEngines();
		engine = CdoTestServer.engine(engines, name -> {
			server.awaitBack();
			Runnable run = connecting.getAndSet(null);
			if (run != null) {
				run.run();
			}
		});
		engine.setCheckInterval(Duration.ZERO); // only calls connect again; CdoKeeperTest is about the rest
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		uri = server.uri("repo/Orders.tracker");
		doc = engine.create(uri, Tracker.newTracker("Orders", titles), as("sam"), null);
		commits = server.commits("repo");
		// CDO waits this long for an answer before it looks whether the connection is still there.
		session().options().setSignalTimeout(2000);
	}

	private CDONet4jSession session() {
		return (CDONet4jSession) CDOUtil.getCDOObject(doc.getRoot()).cdoView().getSession();
	}

	private static Map<String, Object> as(String user) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user,
						"secret".toCharArray()));
	}

	@BeforeEach
	void setUp() {
		connecting.set(null);
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
		server.close();
	}

	/** Renames the tracker, retitles its first issue, removes its second, and adds two new ones, one of them first. */
	private void edit() {
		CdoDocumentEngineTest.set(doc, doc.getRoot(), Tracker.NAME, "Mine");
		List<EObject> issues = Tracker.issues(doc.getRoot());
		CdoDocumentEngineTest.set(doc, issues.get(0), Tracker.TITLE, "Uno");
		doc.getEditingDomain().getCommandStack()
				.execute(RemoveCommand.create(doc.getEditingDomain(), doc.getRoot(), Tracker.ISSUES, issues.get(1)));
		add("Zero", 0);
		add("Four", 3);
		CdoDocumentEngineTest.set(doc, issues.get(0), Tracker.DUPLICATE_OF, issues.get(3));
	}

	private void add(String title, int index) {
		doc.getEditingDomain().getCommandStack().execute(AddCommand.create(doc.getEditingDomain(), doc.getRoot(),
				Tracker.ISSUES, List.of(Tracker.newIssue(title)), index));
	}

	private static final List<String> EDITED = List.of("Zero", "Uno", "Three", "Four");

	private void assertCommittedOnce() throws Exception {
		assertEquals(List.of("sam"), commits);
		assertServerHasTheEdits();
		assertEquals(List.of("sam", "sam"), commits);
	}

	private void assertServerHasTheEdits() throws Exception {
		assertFalse(doc.isSaveNeeded());
		assertEquals("Mine", doc.getRoot().eGet(Tracker.NAME));
		assertEquals(EDITED, Tracker.titles(doc.getRoot()));
		EDocument seen = other.open(uri, as("ann"), null);
		assertEquals("Mine", seen.getRoot().eGet(Tracker.NAME));
		assertEquals(2, CDOUtil.getCDOObject(seen.getRoot()).cdoRevision().getVersion());
		assertEquals(EDITED, Tracker.titles(seen.getRoot()));
		assertSame(Tracker.issues(seen.getRoot()).get(3),
				Tracker.issues(seen.getRoot()).get(0).eGet(Tracker.DUPLICATE_OF));

		// And the document goes on from there: its elements are the server's.
		CdoDocumentEngineTest.set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.TITLE, "Nought");
		doc.save(null, null);
		assertFalse(doc.isSaveNeeded());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc602_cutBeforeTheCommitSaveSendsItAgain(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		edit();
		server.cutAtNextCommit("repo", "sam", Cut.BEFORE);

		doc.save(null, null);

		assertCommittedOnce();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc602_cutAfterTheCommitSaveFindsIt(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		edit();
		List<EObject> issues = List.copyOf(Tracker.issues(doc.getRoot()));
		server.cutAtNextCommit("repo", "sam", Cut.AFTER);

		doc.save(null, null);

		assertEquals(issues, Tracker.issues(doc.getRoot()), "an editor's selection and undo history keep their elements");
		assertCommittedOnce();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc602_theServerStaysAwayAfterTheCommitAndTheNextSaveFindsIt(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		edit();
		server.cutAtNextCommit("repo", "sam", Cut.AFTER);
		connecting.set(() -> {
			throw new IllegalStateException("The server is away");
		});

		assertEquals(EDocumentError.CONNECTION_LOST,
				assertThrows(EDocumentException.class, () -> doc.save(null, null)).getError());
		assertTrue(doc.isSaveNeeded());

		doc.save(null, null);

		assertCommittedOnce();
	}

	/** The user goes on editing while the server is away: the next Save sends what is new, and only that. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc602_editsMadeWhileTheServerIsAwayAreCommittedToo(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		edit(); // Zero, Uno, Three, Four
		saveWhileTheServerGoesAway();
		List<EObject> issues = Tracker.issues(doc.getRoot());
		CdoDocumentEngineTest.set(doc, doc.getRoot(), Tracker.NAME, "Mine again"); // changed before too
		CdoDocumentEngineTest.set(doc, issues.get(0), Tracker.TITLE, "Nought"); // added before
		CdoDocumentEngineTest.set(doc, issues.get(2), Tracker.TITLE, "Tres"); // not touched before
		add("Five", 4);
		CdoDocumentEngineTest.set(doc, issues.get(2), Tracker.DUPLICATE_OF, issues.get(0));
		CdoDocumentEngineTest.set(doc, issues.get(4), Tracker.DUPLICATE_OF, issues.get(0));
		doc.getEditingDomain().getCommandStack()
				.execute(RemoveCommand.create(doc.getEditingDomain(), doc.getRoot(), Tracker.ISSUES, issues.get(1)));

		doc.save(null, null);

		List<String> expected = List.of("Nought", "Tres", "Four", "Five");
		assertEquals(List.of("sam", "sam"), commits);
		assertFalse(doc.isSaveNeeded());
		assertEquals(expected, Tracker.titles(doc.getRoot()));
		EDocument seen = other.open(uri, as("ann"), null);
		assertEquals("Mine again", seen.getRoot().eGet(Tracker.NAME));
		assertEquals(expected, Tracker.titles(seen.getRoot()));
		List<EObject> theirs = Tracker.issues(seen.getRoot());
		assertSame(theirs.get(0), theirs.get(1).eGet(Tracker.DUPLICATE_OF));
		assertSame(theirs.get(0), theirs.get(3).eGet(Tracker.DUPLICATE_OF));

		// Each element goes on from the version the server has.
		for (int i = 0; i < 4; i++) {
			CdoDocumentEngineTest.set(doc, issues.get(i), Tracker.TITLE, "Last " + i);
		}
		CdoDocumentEngineTest.set(doc, doc.getRoot(), Tracker.NAME, "Last");
		doc.save(null, null);
		assertEquals(List.of("sam", "sam", "sam"), commits);
	}

	private void saveWhileTheServerGoesAway() {
		server.cutAtNextCommit("repo", "sam", Cut.AFTER);
		connecting.set(() -> {
			throw new IllegalStateException("The server is away");
		});
		assertEquals(EDocumentError.CONNECTION_LOST,
				assertThrows(EDocumentException.class, () -> doc.save(null, null)).getError());
	}

	/** Any call of Sam's session that needs the server. */
	private void callTheServer() {
		assertEquals(EDocumentError.NOT_FOUND, assertThrows(EDocumentException.class,
				() -> engine.open(server.uri("repo/Nothing.tracker"), null, null)).getError());
	}

	/** Rollback goes back to what the server holds, which is the commit it took. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void on02_rollbackAfterwardsShowsWhatTheServerHas(boolean connectedAgain) throws Exception {
		open(false, "One", "Two", "Three");
		edit();
		saveWhileTheServerGoesAway();
		if (connectedAgain) {
			callTheServer();
			assertEquals("Mine", doc.getRoot().eGet(Tracker.NAME));
			assertTrue(doc.isSaveNeeded());
		}

		((CdoDocument) doc).rollback();
		callTheServer();
		if (!connectedAgain) { // the call connected again, and the document catches up in the background
			long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
			while (!"Mine".equals(doc.getRoot().eGet(Tracker.NAME)) && System.nanoTime() < end) {
				Thread.sleep(10);
			}
		}

		assertFalse(doc.isSaveNeeded());
		assertEquals("Mine", doc.getRoot().eGet(Tracker.NAME));
		assertEquals(EDITED, Tracker.titles(doc.getRoot()));
		assertEquals(List.of("sam"), commits);
	}

	/** Other documents share the connection: they work on, and see others' changes, while the commit is unsettled. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc602_otherDocumentsWorkOnMeanwhile(boolean close) throws Exception {
		open(false, "One", "Two", "Three");
		URI second = server.uri("repo/Second.tracker");
		EDocument sams = engine.create(second, Tracker.newTracker("Second", "A", "B"), as("sam"), null);
		EDocument anns = other.open(second, as("ann"), null);
		edit();
		saveWhileTheServerGoesAway();
		saveAs(anns, Tracker.issues(anns.getRoot()).get(0), "Ann's");

		saveAs(sams, Tracker.issues(sams.getRoot()).get(1), "Sam's"); // connects again
		assertEquals(List.of("Ann's", "Sam's"), Tracker.titles(sams.getRoot()));
		saveAs(anns, Tracker.issues(anns.getRoot()).get(0), "Ann's too");
		await(() -> Tracker.titles(sams.getRoot()).get(0).equals("Ann's too"));
		assertEquals(EDITED, Tracker.titles(doc.getRoot()));
		commits.clear();

		if (close) {
			doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
			doc = engine.open(uri, as("sam"), null);
			assertEquals(EDITED, Tracker.titles(doc.getRoot()));
		} else {
			doc.save(null, null);
			assertEquals(List.of(), commits);
			assertFalse(doc.isSaveNeeded());
		}
		saveAs(sams, Tracker.issues(sams.getRoot()).get(1), "Sam's too");
		saveAs(anns, Tracker.issues(anns.getRoot()).get(0), "Ann's last");
		await(() -> Tracker.titles(sams.getRoot()).get(0).equals("Ann's last"));
	}

	private static void await(BooleanSupplier condition) throws InterruptedException {
		for (long end = System.currentTimeMillis() + 5000; !condition.getAsBoolean();) {
			assertTrue(System.currentTimeMillis() < end, "Not in time");
			Thread.sleep(10);
		}
	}

	/** Undo takes back what the server has: the next Save commits that. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc602_undoAfterwardsIsCommitted(boolean history) throws Exception {
		open(history, "One", "Two");
		CdoDocumentEngineTest.set(doc, doc.getRoot(), Tracker.NAME, "Mine");
		add("Zero", 0);
		CdoDocumentEngineTest.set(doc, Tracker.issues(doc.getRoot()).get(1), Tracker.TITLE, "Uno");
		saveWhileTheServerGoesAway();
		for (int i = 0; i < 3; i++) {
			doc.getEditingDomain().getCommandStack().undo();
		}
		assertEquals(List.of("One", "Two"), Tracker.titles(doc.getRoot()));
		assertTrue(doc.isSaveNeeded());

		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertEquals("Orders", doc.getRoot().eGet(Tracker.NAME));

		EDocument seen = other.open(uri, as("ann"), null);
		assertEquals("Orders", seen.getRoot().eGet(Tracker.NAME));
		assertEquals(List.of("One", "Two"), Tracker.titles(seen.getRoot()));
		assertEquals(List.of("sam", "sam"), commits);
	}

	/** Undo brings back an element that the server removed: CDO can't add it again, and Save says so. */
	@Test
	void on02_undoOfARemovalConflictsWithTheUsersOwnCommit() throws Exception {
		open(false, "One", "Two");
		doc.getEditingDomain().getCommandStack().execute(RemoveCommand.create(doc.getEditingDomain(), doc.getRoot(),
				Tracker.ISSUES, Tracker.issues(doc.getRoot()).get(1)));
		saveWhileTheServerGoesAway();
		doc.getEditingDomain().getCommandStack().undo();
		assertTrue(doc.isSaveNeeded());

		for (int i = 0; i < 2; i++) {
			EDocumentException refused = assertThrows(EDocumentException.class, () -> doc.save(null, null));
			assertEquals(EDocumentError.COMMIT_REFUSED, refused.getError(), refused.getMessage());
			assertTrue(refused.getMessage().contains("sam"), refused.getMessage());
			assertTrue(doc.isSaveNeeded());
		}
		((CdoDocument) doc).rollback();
		assertEquals(List.of("One"), Tracker.titles(doc.getRoot()));
		assertFalse(doc.isSaveNeeded());
		assertEquals(List.of("sam"), commits);
	}

	/** The server takes the commit only after the user connected again and asked for it. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc602_cutWhileTheServerIsBusyWithTheCommit(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		edit();
		server.cutAtNextCommit("repo", "sam", Cut.DURING);

		doc.save(null, null);

		// Not by counting commits: the server doesn't tell its handlers of one that took too long.
		assertServerHasTheEdits();
	}

	/**
	 * Save gives up, and the engine connects again by itself while the server is still busy with the commit, so that
	 * the server announces it to the new session.
	 */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void on02_aCommitTakenWhileConnectingInTheBackgroundIsNotAnotherUsers(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		edit();
		server.cutAtNextCommit("repo", "sam", Cut.DURING);
		connecting.set(() -> {
			throw new TransportException("Not yet");
		});
		assertThrows(EDocumentException.class, () -> doc.save(null, null));

		engine.setCheckInterval(Duration.ofMillis(200));
		for (int i = 0; i < 1000 && !doc.isConnected(); i++) {
			Thread.sleep(10);
		}
		assertTrue(doc.isConnected());
		Thread.sleep(500);

		assertFalse(((CdoDocument) doc).hasConflicts(), "the user's own commit");
		assertTrue(doc.isSaveNeeded());
		doc.save(null, null);
		assertServerHasTheEdits();
	}

	/** Two Saves get no answer, with an edit between them, and it is the first that the server takes in the end. */
	@Test
	void on02_theFirstOfTwoCommitsArrivesLate() throws Exception {
		open(false, "One", "Two", "Three");
		edit();
		server.cutAtNextCommit("repo", "sam", Cut.LATE);
		assertThrows(EDocumentException.class, () -> doc.save(null, null));
		CdoDocumentEngineTest.set(doc, doc.getRoot(), Tracker.NAME, "Edited again");
		assertThrows(EDocumentException.class, () -> doc.save(null, null));

		server.takeLate();
		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertEquals("Edited again", other.open(uri, as("ann"), null).getRoot().eGet(Tracker.NAME));
	}

	/** The server takes the commit, then ends the user's session instead of answering; the connection holds. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc602_theServerEndsTheSessionAfterTheCommit(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		edit();
		server.loseNextCommitAnswer("repo", "sam");
		try {
			doc.save(null, null);
		} catch (EDocumentException e) {
			assertTrue(doc.isSaveNeeded());
			doc.save(null, null);
		}
		assertCommittedOnce();
	}

	/** Attachment content is in the same commit (SH-05). */
	@Test
	void sh05_attachmentContentIsStoredOnce() throws Exception {
		open(false, "One");
		EDocumentAttachment picture = doc.getAttachments().create(
				new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)), "image/png", "picture.png");
		CdoDocumentEngineTest.set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.SCREENSHOT, picture);
		saveWhileTheServerGoesAway();

		doc.save(null, null);

		assertEquals(List.of("sam"), commits);
		EDocument seen = other.open(uri, as("ann"), null);
		EDocumentAttachment theirs = (EDocumentAttachment) Tracker.issues(seen.getRoot()).get(0)
				.eGet(Tracker.SCREENSHOT);
		assertEquals("content", new String(seen.getAttachments().read(theirs).readAllBytes(), StandardCharsets.UTF_8));
	}

	/** Ann changes something else before Sam's client is back: both changes are kept, and Sam's Save succeeds. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void on02_anotherUserCommitsAfterwards(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		EDocument anns = other.open(uri, as("ann"), null);
		CdoDocumentEngineTest.set(doc, doc.getRoot(), Tracker.NAME, "Mine");
		server.cutAtNextCommit("repo", "sam", Cut.AFTER);
		connecting.set(() -> saveAs(anns, Tracker.issues(anns.getRoot()).get(2), "Tres"));

		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertEquals(List.of("sam", "ann"), commits);
		assertEquals("Mine", doc.getRoot().eGet(Tracker.NAME));
		assertEquals(List.of("One", "Two", "Tres"), Tracker.titles(doc.getRoot()));
	}

	/** The commit did not arrive, and Ann changed the same thing first: that is a conflict, as at any time. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void on02_aRealConflictIsStillOne(boolean history) throws Exception {
		open(history, "One", "Two", "Three");
		EDocument anns = other.open(uri, as("ann"), null);
		CdoDocumentEngineTest.set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.TITLE, "Uno");
		server.cutAtNextCommit("repo", "sam", Cut.BEFORE);
		connecting.set(() -> saveAs(anns, Tracker.issues(anns.getRoot()).get(0), "Eins"));

		assertEquals(EDocumentError.COMMIT_REFUSED,
				assertThrows(EDocumentException.class, () -> doc.save(null, null)).getError());

		assertTrue(doc.isSaveNeeded());
		assertEquals("Eins", Tracker.titles(anns.getRoot()).get(0));
		assertEquals(List.of("ann"), commits);
	}

	private static void saveAs(EDocument document, EObject issue, String title) {
		try {
			CdoDocumentEngineTest.set(document, issue, Tracker.TITLE, title);
			document.save(null, null);
		} catch (EDocumentException e) {
			throw new AssertionError(e);
		}
	}

	/** New (SPI-03) commits too: the document is there once, and opens. */
	@Test
	void spi03_newWhoseAnswerIsLost() throws Exception {
		open(false, "One");
		URI second = server.uri("repo/Second.tracker");
		server.cutAtNextCommit("repo", "sam", Cut.AFTER);

		EDocument created = engine.create(second, Tracker.newTracker("Second", "A", "B"), as("sam"), null);

		assertEquals(List.of("sam"), commits);
		assertEquals(List.of("A", "B"), Tracker.titles(created.getRoot()));
		CdoDocumentEngineTest.set(created, created.getRoot(), Tracker.NAME, "Still mine");
		created.save(null, null);
		assertEquals("Still mine", other.open(second, as("ann"), null).getRoot().eGet(Tracker.NAME));
	}
}
