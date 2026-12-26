/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests.contract;

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.add;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.addIssue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.block;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.content;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.issue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.rename;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.set;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.titles;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;
import com.humanfactor.emf.bindery.core.tests.contract.board.Board;
import com.humanfactor.emf.bindery.core.tests.contract.board.BoardFactory;
import com.humanfactor.emf.bindery.core.tests.contract.board.BoardPackage;
import com.humanfactor.emf.bindery.core.tests.contract.board.Priority;
import com.humanfactor.emf.bindery.core.tests.contract.board.Task;

/**
 * What Commit, Update and Sync (OFF-01, OFF-02) must do on every engine with a server, so an application can switch
 * engines without changing how it syncs. Each engine's test bundle has a subclass that says how to connect a client;
 * the tests use only what engines have in common.
 *
 * <p>An engine lists the tests it doesn't pass yet in {@link #knownGaps()}. They show as skipped, and fail once the
 * engine passes them, except those whose result depends on timing.</p>
 */
@ExtendWith(KnownGaps.class)
@Timeout(180)
public abstract class SynchronizationContract {

	/** One user's application: an engine with local copies of its own, and the document it has open. */
	protected static final class Client {
		public final EDocumentEngine engine;
		final String account;
		public EDocument document;
		public EDocumentSynchronization actions;

		Client(EDocumentEngine engine, String account) {
			this.engine = engine;
			this.account = account;
		}
	}

	private final List<Client> clients = new ArrayList<>();
	private final ExecutorService threads = Executors.newCachedThreadPool();

	// --- What a subclass provides ---

	/** @return a new engine for {@code account}, which shares no local copy with another */
	protected abstract EDocumentEngine connect(String account) throws Exception;

	/** Closes an engine's documents and connections. */
	protected abstract void disconnect(EDocumentEngine engine) throws Exception;

	/** @return the options to create and open documents with, which sign in as {@code account} */
	protected abstract Map<String, Object> options(String account);

	/** @return the address of a new document no other test uses */
	protected abstract URI newUri();

	/** Update, after which the document has every change the server had, on an engine that is told of them later too. */
	protected void update(EDocument document) throws Exception {
		document.getSynchronization().update(null, null);
	}

	/** Opens the document in a local copy of the engine's own. */
	protected EDocument open(EDocumentEngine engine, URI uri, Map<String, Object> options) throws Exception {
		return engine.open(uri, options, null);
	}

	/** Lets the accounts change the document {@code owner} created. By default every account may. */
	protected void admit(EDocument document, Collection<String> accounts) throws Exception {
		// every account may
	}

	/** @return the tests this engine doesn't pass yet, by method name, with the reason */
	protected Map<String, String> knownGaps() {
		return Map.of();
	}

	/** @return whether several clients can work at the same time in one Java runtime */
	protected boolean hasConcurrentClients() {
		return true;
	}

	/**
	 * Holds the document's project as another user's Sync does, until closed.
	 *
	 * @return null if this engine's Sync holds nothing on the server
	 */
	protected AutoCloseable hold(EDocument document) throws Exception {
		return null;
	}

	/**
	 * Makes the next commit the engine sends reach the server, whose answer is lost.
	 *
	 * @return false if the test can't do that with this engine
	 */
	protected boolean loseNextCommitAnswer(EDocumentEngine engine) {
		return false;
	}

	/**
	 * Breaks the connection when the engine next asks for other users' changes.
	 *
	 * @return false if the test can't do that with this engine
	 */
	protected boolean breakNextUpdate(EDocumentEngine engine) {
		return false;
	}

	// --- Users who get in each other's way ---

	@Test
	@KnownGaps.TimingDependent
	void off01_twoUsersSyncDifferentChangesAtOnce() throws Exception {
		syncAtOnce(10, "u1", "u2");
	}

	@Test
	@KnownGaps.TimingDependent
	void off01_oneAccountSyncsFromTwoClientsAtOnce() throws Exception {
		syncAtOnce(10, "u1", "u1");
	}

	@Test
	@KnownGaps.TimingDependent
	void off01_tenUsersSyncAtOnce() throws Exception {
		syncAtOnce(5, IntStream.rangeClosed(1, 10).mapToObj(i -> "u" + i).toArray(String[]::new));
	}

	/** Each client changes an issue of its own and syncs, at the same time as the others, {@code rounds} times. */
	private void syncAtOnce(int rounds, String... accounts) throws Exception {
		assumeTrue(hasConcurrentClients(), "one Java runtime holds one client of this engine");
		List<Client> users = share(IntStream.range(0, accounts.length).mapToObj(i -> "Issue " + i).toArray(String[]::new),
				accounts);
		CyclicBarrier start = new CyclicBarrier(accounts.length);
		List<Future<?>> running = new ArrayList<>();
		for (int i = 0; i < accounts.length; i++) {
			int own = i;
			Client user = users.get(i);
			running.add(threads.submit(() -> {
				start.await(60, TimeUnit.SECONDS);
				for (int round = 1; round <= rounds; round++) {
					rename(user.document, own, "Issue " + own + " round " + round);
					user.actions.sync(null, null);
				}
				return null;
			}));
		}
		List<Throwable> failures = new ArrayList<>();
		for (Future<?> each : running) {
			try {
				each.get(150, TimeUnit.SECONDS);
			} catch (java.util.concurrent.ExecutionException e) {
				failures.add(e.getCause());
			}
		}
		if (!failures.isEmpty()) {
			throw new AssertionError(failures.size() + " of " + accounts.length
					+ " users had a Sync fail because of the others: " + failures, failures.get(0));
		}
		List<String> expected = IntStream.range(0, accounts.length).mapToObj(i -> "Issue " + i + " round " + rounds)
				.toList();
		for (Client user : users) {
			update(user.document);
			assertEquals(expected, titles(user.document));
			assertFalse(user.actions.isCommitNeeded());
		}
	}

	/**
	 * The other user commits again as soon as Sync has brought in their first change, which is before it commits on an
	 * engine whose Sync is an Update and then a Commit.
	 */
	@Test
	@KnownGaps.TimingDependent
	void off01_syncSucceedsWhenAnotherUserCommitsMeanwhile() throws Exception {
		List<Client> users = share(new String[] { "One", "Two" }, "u1", "u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		rename(theirs.document, 1, "Theirs");
		theirs.actions.commit(null, null);
		rename(mine.document, 0, "Mine");

		List<Future<?>> second = new ArrayList<>();
		mine.document.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				if (!second.isEmpty()) {
					return;
				}
				second.add(threads.submit(() -> {
					rename(theirs.document, 1, "Theirs again");
					theirs.actions.commit(null, null);
					return null;
				}));
				try {
					second.get(0).get(3, TimeUnit.SECONDS);
				} catch (TimeoutException e) {
					// The engine makes them wait for this Sync, which is as good.
				} catch (Exception e) {
					// Their commit was refused; whether it may be is another test's business.
				}
			}
		});
		mine.actions.sync(null, null);

		assertEquals(1, second.size(), "the other user got in between");
		assertFalse(mine.actions.isCommitNeeded());
		assertEquals("Mine", titles(mine.document).get(0));
	}

	@Test
	void off01_syncWaitsForAnotherUsersSync() throws Exception {
		Client mine = share(new String[] { "One" }, "u1").get(0);
		AutoCloseable held = hold(mine.document);
		assumeTrue(held != null, "this engine's Sync holds nothing on the server");
		rename(mine.document, 0, "Mine");
		Future<?> released = threads.submit(() -> {
			Thread.sleep(1500);
			held.close();
			return null;
		});
		try {
			mine.actions.sync(null, null);
			assertFalse(mine.actions.isCommitNeeded());
		} finally {
			released.get(30, TimeUnit.SECONDS);
		}
	}

	@Test
	void edoc707_syncGivesUpOnABusyProjectAndTheChangesStayPending() throws Exception {
		Client mine = share(new String[] { "One" }, "u1").get(0);
		AutoCloseable held = hold(mine.document);
		assumeTrue(held != null, "this engine's Sync holds nothing on the server");
		rename(mine.document, 0, "Mine");
		try {
			long start = System.nanoTime();
			EDocumentException e = assertThrows(EDocumentException.class,
					() -> mine.actions.sync(Map.of(EDocument.OPTION_SYNC_TIMEOUT, Duration.ofSeconds(1)), null));
			assertEquals(EDocumentError.BUSY, e.getError());
			long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			assertTrue(millis >= 900 && millis < 10_000, "gave up after " + millis + " ms");
			assertTrue(mine.actions.isCommitNeeded());
		} finally {
			held.close();
		}
		mine.actions.sync(null, null);
		assertFalse(mine.actions.isCommitNeeded());
	}

	@Test
	void off01_cancelingEndsTheWaitForAnotherUsersSync() throws Exception {
		Client mine = share(new String[] { "One" }, "u1").get(0);
		AutoCloseable held = hold(mine.document);
		assumeTrue(held != null, "this engine's Sync holds nothing on the server");
		try {
			rename(mine.document, 0, "Mine");
			AtomicBoolean canceled = new AtomicBoolean();
			Monitor monitor = new BasicMonitor() {
				@Override
				public boolean isCanceled() {
					return canceled.get();
				}
			};
			Future<?> syncing = threads.submit(() -> {
				mine.actions.sync(null, monitor);
				return null;
			});
			assertThrows(TimeoutException.class, () -> syncing.get(1, TimeUnit.SECONDS), "Sync waits");
			canceled.set(true);
			assertThrows(java.util.concurrent.ExecutionException.class, () -> syncing.get(10, TimeUnit.SECONDS));
			assertTrue(mine.actions.isCommitNeeded(), "my change stays pending");
		} finally {
			held.close();
		}
		mine.actions.sync(null, null);
		assertFalse(mine.actions.isCommitNeeded(), "the canceled Sync holds nothing");
	}

	@Test
	void off01_syncWithNothingToSendBringsInChangesAndTellsListeners() throws Exception {
		List<Client> users = share(new String[] { "One" }, "u1", "u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		rename(theirs.document, 0, "Theirs");
		theirs.actions.sync(null, null);
		AtomicBoolean heard = new AtomicBoolean();
		mine.document.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				heard.set(true);
			}
		});

		mine.actions.sync(null, null);

		assertEquals(List.of("Theirs"), titles(mine.document));
		assertTrue(heard.get(), "SPI-11: the document's listeners heard updated");
	}

	@Test
	void off01_theQuestionsFollowTheDocument() throws Exception {
		Client mine = share(new String[] { "One" }, "u1").get(0);
		assertTrue(mine.actions.isShared());
		assertTrue(mine.actions.hasLocalCopy());
		assertFalse(mine.actions.isCommitNeeded());
		assertFalse(mine.actions.isOutOfDate());
		assertFalse(mine.actions.hasConflicts());

		rename(mine.document, 0, "Mine");
		assertTrue(mine.actions.isCommitNeeded(), "an unsaved change counts");
		mine.actions.share(null, null); // already shared
		mine.actions.commit(null, null);
		assertFalse(mine.actions.isCommitNeeded());
	}

	// --- Refused commits and conflicts ---

	@Test
	void edoc703_commitBehindTheServerIsRefusedAndTheChangesStayPending() throws Exception {
		List<Client> users = share(new String[] { "One", "Two" }, "u1", "u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		rename(theirs.document, 1, "Theirs");
		theirs.actions.commit(null, null);
		rename(mine.document, 0, "Mine");

		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.actions.commit(null, null));

		assertEquals(EDocumentError.OUT_OF_DATE, e.getError());
		assertTrue(mine.actions.isCommitNeeded());
		assertEquals(List.of("Mine", "Two"), titles(mine.document));
		mine.actions.sync(null, null);
		update(theirs.document);
		assertEquals(List.of("Mine", "Theirs"), titles(theirs.document));
	}

	@Test
	void edoc702_conflictingSyncCommitsNothingAndCanBeResolved() throws Exception {
		List<Client> users = share(new String[] { "One", "Two" }, "u1", "u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		rename(theirs.document, 0, "Theirs");
		theirs.actions.commit(null, null);
		rename(mine.document, 0, "Mine");
		rename(mine.document, 1, "Mine too");

		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.actions.sync(null, null));

		assertEquals(EDocumentError.MERGE_NEEDED, e.getError());
		assertTrue(mine.actions.isCommitNeeded());
		assertTrue(mine.actions.hasConflicts());
		update(theirs.document);
		assertEquals(List.of("Theirs", "Two"), titles(theirs.document), "nothing was committed");
		rename(theirs.document, 0, "Theirs again");
		theirs.actions.sync(null, null); // the project isn't held while I decide

		assertEquals(1, mine.document.getConflicts().getConflicts().size());
		mine.document.getConflicts().resolve(
				Map.of(issue(mine.document, 0), EDocumentConflict.Resolution.KEEP_MINE), null);
		assertFalse(mine.actions.hasConflicts());
		mine.actions.sync(null, null);
		update(theirs.document);
		assertEquals(List.of("Mine", "Mine too"), titles(theirs.document));
	}

	// --- Lost connections ---

	@Test
	void off01_syncAfterALostAnswerCommitsNothingTwice() throws Exception {
		List<Client> users = share(new String[] { "One" }, "u1", "u2");
		Client mine = users.get(0);
		assumeTrue(loseNextCommitAnswer(mine.engine), "the test can't lose this engine's answers");
		addIssue(mine.document, "Mine");
		assertThrows(EDocumentException.class, () -> mine.actions.sync(null, null), "the answer was lost");

		mine.actions.sync(null, null);

		assertFalse(mine.actions.isCommitNeeded());
		assertEquals(List.of("One", "Mine"), titles(mine.document));
		Client theirs = users.get(1);
		update(theirs.document);
		assertEquals(List.of("One", "Mine"), titles(theirs.document));
	}

	@Test
	void off01_anUpdateThatLosesItsConnectionChangesNothing() throws Exception {
		List<Client> users = share(new String[] { "One", "Two" }, "u1", "u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		rename(theirs.document, 0, "Theirs");
		addIssue(theirs.document, "Three");
		theirs.actions.commit(null, null);
		assumeTrue(breakNextUpdate(mine.engine), "the test can't break this engine's connection");

		assertThrows(EDocumentException.class, () -> mine.actions.update(null, null));

		assertEquals(List.of("One", "Two"), titles(mine.document));
		update(mine.document);
		assertEquals(List.of("Theirs", "Two", "Three"), titles(mine.document));
	}

	// --- Content ---

	@Test
	void off01_aNewCopyAfterManyVersionsHoldsTheSameContent() throws Exception {
		compareWithANewCopy(false);
	}

	/** By default every engine returns the lists at both ends of a two-way reference in the same order. */
	@Test
	void off01_aNewCopyAfterManyVersionsKeepsTheOrderOfTwoWayReferences() throws Exception {
		compareWithANewCopy(true);
	}

	private void compareWithANewCopy(boolean ordered) throws Exception {
		List<Client> users = share(new String[] { "One", "Two", "Three" }, "u1", "u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		for (int i = 0; i < 10; i++) {
			addIssue(mine.document, "Added " + i);
			block(mine.document, i + 1, i);
			mine.actions.sync(null, null);
			update(theirs.document);
			rename(theirs.document, i, "Renamed " + i);
			theirs.actions.sync(null, null);
			update(mine.document);
		}
		for (int i = 12; i > 1; i -= 2) { // not the order the issues have in the document
			block(mine.document, i, 0);
			mine.actions.sync(null, null);
		}
		update(theirs.document);
		Client late = client("u1");
		open(late, mine.document.getURI());

		assertEquals(13, titles(mine.document).size());
		assertEquals(content(mine.document, ordered), content(theirs.document, ordered), "the other user's copy");
		assertEquals(content(mine.document, ordered), content(late.document, ordered), "a new copy");
		assertFalse(late.actions.isCommitNeeded(), "a new copy has no changes");
	}

	@Test
	void sh05_attachmentsSurviveCommitAndUpdate() throws Exception {
		List<Client> users = share(new String[] { "One" }, "u1", "u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		byte[] pixels = { 1, 2, 3, 0, -1 };
		EDocumentAttachment shot = mine.document.getAttachments().create(new ByteArrayInputStream(pixels), "image/png",
				"shot.png");
		set(mine.document, issue(mine.document, 0), ContractModel.SCREENSHOT, shot);
		mine.actions.commit(null, null);

		update(theirs.document);

		EDocumentAttachment received = (EDocumentAttachment) issue(theirs.document, 0).eGet(ContractModel.SCREENSHOT);
		assertEquals(shot, received);
		try (InputStream in = theirs.document.getAttachments().read(received)) {
			assertArrayEquals(pixels, in.readAllBytes());
		}
	}

	/**
	 * An application's enum is a Java type of its own, and its literals' names, literals and values differ. Generated
	 * code casts what the engine sets to it, so nothing else will do.
	 */
	@Test
	void off01_applicationEnumValuesSurviveCommitAndUpdate() throws Exception {
		Task task = BoardFactory.eINSTANCE.createTask();
		task.setPriority(Priority.VERY_HIGH);
		task.getHistory().addAll(List.of(Priority.LOW, Priority.VERY_HIGH, Priority.LOW));
		List<Client> users = share(board(task, BoardFactory.eINSTANCE.createTask()), "u1", "u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		assertPriorities(theirs, 0, Priority.VERY_HIGH, Priority.LOW, Priority.VERY_HIGH, Priority.LOW);
		assertPriorities(theirs, 1, Priority.NORMAL);

		set(mine.document, task(mine, 0), BoardPackage.Literals.TASK__PRIORITY, Priority.LOW);
		add(mine.document, task(mine, 0), BoardPackage.Literals.TASK__HISTORY, Priority.VERY_HIGH);
		set(mine.document, task(mine, 1), BoardPackage.Literals.TASK__PRIORITY, Priority.VERY_HIGH);
		mine.actions.commit(null, null);
		update(theirs.document);
		assertPriorities(theirs, 0, Priority.LOW, Priority.LOW, Priority.VERY_HIGH, Priority.LOW, Priority.VERY_HIGH);
		assertPriorities(theirs, 1, Priority.VERY_HIGH);

		// The other way, and back to the default, which a model doesn't store
		set(theirs.document, task(theirs, 1), BoardPackage.Literals.TASK__PRIORITY, Priority.NORMAL);
		set(theirs.document, task(theirs, 0), BoardPackage.Literals.TASK__HISTORY, List.of(Priority.NORMAL));
		theirs.actions.sync(null, null);
		mine.actions.sync(null, null);
		Client late = client("u1");
		open(late, mine.document.getURI());
		for (Client client : List.of(mine, theirs, late)) {
			assertPriorities(client, 0, Priority.LOW, Priority.NORMAL);
			assertPriorities(client, 1, Priority.NORMAL);
			assertFalse(client.actions.isCommitNeeded());
		}
	}

	@Test
	void edoc702_aConflictShowsBothApplicationEnumValuesAndEitherCanBeKept() throws Exception {
		List<Client> users = share(board(BoardFactory.eINSTANCE.createTask(), BoardFactory.eINSTANCE.createTask()), "u1",
				"u2");
		Client mine = users.get(0);
		Client theirs = users.get(1);
		for (int i = 0; i < 2; i++) {
			set(theirs.document, task(theirs, i), BoardPackage.Literals.TASK__PRIORITY, Priority.VERY_HIGH);
			set(mine.document, task(mine, i), BoardPackage.Literals.TASK__PRIORITY, Priority.LOW);
		}
		theirs.actions.commit(null, null);
		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.actions.sync(null, null));
		assertEquals(EDocumentError.MERGE_NEEDED, e.getError());

		List<EDocumentConflict> conflicts = mine.document.getConflicts().getConflicts();
		assertEquals(2, conflicts.size());
		for (EDocumentConflict conflict : conflicts) {
			assertEquals(List.of(new EDocumentConflict.FeatureConflict(BoardPackage.Literals.TASK__PRIORITY, Priority.LOW,
					Priority.VERY_HIGH)), conflict.features());
		}
		mine.document.getConflicts().resolve(Map.of(task(mine, 0), EDocumentConflict.Resolution.KEEP_MINE, task(mine, 1),
				EDocumentConflict.Resolution.KEEP_THEIRS), null);
		mine.actions.sync(null, null);
		update(theirs.document);

		for (Client client : users) {
			assertPriorities(client, 0, Priority.LOW);
			assertPriorities(client, 1, Priority.VERY_HIGH);
		}
	}

	private static Board board(Task... tasks) {
		Board board = BoardFactory.eINSTANCE.createBoard();
		board.getTasks().addAll(List.of(tasks));
		return board;
	}

	private static Task task(Client client, int index) {
		return ((Board) client.document.getRoot()).getTasks().get(index);
	}

	private static void assertPriorities(Client client, int index, Priority priority, Priority... history) {
		Task task = task(client, index);
		assertSame(priority, task.getPriority());
		assertEquals(List.of(history), List.copyOf(task.getHistory()));
	}

	// --- Helpers ---

	/** @return a client for each account, all with the same new document open, which the first created */
	protected final List<Client> share(String[] titles, String... accounts) throws Exception {
		return share(ContractModel.tracker(titles), accounts);
	}

	private List<Client> share(EObject root, String... accounts) throws Exception {
		Client first = client(accounts[0]);
		use(first, first.engine.create(newUri(), root, options(first.account), null));
		if (first.actions.isCommitNeeded()) {
			first.actions.commit(null, null); // CDO's offline mode creates the document in the local copy
		}
		admit(first.document, List.of(accounts));
		List<Client> all = new ArrayList<>(List.of(first));
		for (int i = 1; i < accounts.length; i++) {
			Client other = client(accounts[i]);
			open(other, first.document.getURI());
			all.add(other);
		}
		return all;
	}

	private Client client(String account) throws Exception {
		Client client = new Client(connect(account), account);
		clients.add(client);
		return client;
	}

	private void open(Client client, URI uri) throws Exception {
		use(client, open(client.engine, uri, options(client.account)));
	}

	private void use(Client client, EDocument document) {
		client.document = document;
		client.actions = document.getSynchronization();
		assertNotNull(client.actions, "an engine with a server has Commit, Update and Sync");
	}

	@AfterEach
	void disconnectClients() throws Exception {
		threads.shutdownNow();
		threads.awaitTermination(30, TimeUnit.SECONDS);
		for (Client client : clients) {
			disconnect(client.engine);
		}
	}
}
