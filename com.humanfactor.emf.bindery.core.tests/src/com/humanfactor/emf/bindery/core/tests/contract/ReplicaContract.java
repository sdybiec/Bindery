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

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.BLOCKS;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.ISSUE;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.ISSUES;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.TITLE;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.TRACKER;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.addIssue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.block;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.content;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.issue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.rename;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.titles;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.common.command.CompoundCommand;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.MoveCommand;
import org.eclipse.emf.edit.command.RemoveCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.edit.domain.EditingDomain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAdministration.Role;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentReplicaChange;
import com.humanfactor.emf.bindery.core.EDocumentReplicaListener;
import com.humanfactor.emf.bindery.core.EDocumentReplicaModel;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.tests.contract.board.Board;
import com.humanfactor.emf.bindery.core.tests.contract.board.BoardFactory;
import com.humanfactor.emf.bindery.core.tests.contract.board.Priority;
import com.humanfactor.emf.bindery.core.tests.contract.board.Task;

/**
 * What every engine with replicas must do (REP-01 to REP-05). Each engine's test bundle has a subclass that says how
 * to connect a client and trouble its server. A document's owner commits, and a user who may only read it has the
 * replica. How a replica takes another metamodel version is tested where an engine's upgrades are.
 */
@Timeout(300)
public abstract class ReplicaContract {

	/** The account that creates every document. */
	protected static final String OWNER = "owner";

	/** The account of every replica, which may only read the document. */
	protected static final String READER = "reader";

	private final List<EDocumentEngine> engines = new ArrayList<>();
	private final List<EDocumentReplica> replicas = new ArrayList<>();
	private final Heard heard = new Heard();
	private final ExecutorService threads = Executors.newCachedThreadPool();
	private EDocumentEngine reader;

	@TempDir
	protected Path folder;

	/** What a replica told its listener. */
	private static final class Heard implements EDocumentReplicaListener {
		final BlockingQueue<EDocumentReplicaChange> changes = new LinkedBlockingQueue<>();
		final AtomicInteger deletions = new AtomicInteger();

		@Override
		public void changed(EDocumentReplica replica, EDocumentReplicaChange change) {
			assertEquals(change.version(), replica.getVersion(), "readers can see the version it tells of");
			changes.add(change);
		}

		@Override
		public void deleted(EDocumentReplica replica) {
			deletions.incrementAndGet();
		}

		EDocumentReplicaChange next() throws InterruptedException {
			EDocumentReplicaChange change = changes.poll(30, TimeUnit.SECONDS);
			assertNotNull(change, "the listener heard of a change");
			return change;
		}
	}

	// --- What a subclass provides ---

	/** @return a new engine for {@code account} */
	protected abstract EDocumentEngine connect(String account) throws Exception;

	/** Closes an engine's documents, replicas and connections. */
	protected abstract void disconnect(EDocumentEngine engine) throws Exception;

	/** @return the options to work as {@code account} with */
	protected abstract Map<String, Object> options(String account);

	/** @return the options to try {@code account} with a wrong password */
	protected abstract Map<String, Object> wrongPassword(String account);

	/** Makes sure the server has {@link #READER}, without giving it access to anything. */
	protected void createReader() throws Exception {
		// some servers in these tests start with it
	}

	/** @return the name the server knows {@code account} by */
	protected String user(String account) {
		return account;
	}

	/** @return the address of a new document no other test uses */
	protected abstract URI newUri();

	/** @return an address of this engine that names no document: a server or a repository */
	protected abstract URI container();

	/** @return the address of a document the server doesn't have */
	protected abstract URI missing();

	/** @return the address of a document on a server that doesn't run */
	protected abstract URI unreachable();

	/** Stops the server. {@link #startServer} runs before the test ends. */
	protected abstract void stopServer() throws Exception;

	/** Starts the server again, with what it had. */
	protected abstract void startServer() throws Exception;

	/** Ends every session of {@code account} on the server. */
	protected abstract void endSessions(String account) throws Exception;

	/** Changes the password of {@code account}, or sets it back to the one {@link #options} gives. */
	protected abstract void changePassword(String account, boolean back) throws Exception;

	/**
	 * Makes the server answer replicas as if it had been restored from a backup made at {@code version}.
	 *
	 * @return what ends that
	 */
	protected abstract AutoCloseable restore(URI uri, String version) throws Exception;

	/** Damages the model a replica saved in {@code folder}. */
	protected abstract void damage(Path folder) throws Exception;

	// --- Setup ---

	private EDocumentEngine engine(String account) throws Exception {
		EDocumentEngine engine = connect(account);
		engines.add(engine);
		return engine;
	}

	/** @return a new document its owner has open, which {@link #READER} may read */
	private EDocument share(EObject root) throws Exception {
		createReader();
		EDocumentEngine engine = engine(OWNER);
		EDocument document = engine.create(newUri(), root, options(OWNER), null);
		engine.getAdministration().grant(document.getURI(), user(READER), Role.READER, options(OWNER), null);
		return document;
	}

	private EDocumentReplica open(URI uri) throws Exception {
		return open(uri, Map.of());
	}

	private EDocumentReplica open(URI uri, Map<String, ?> more) throws Exception {
		return open(uri, options(READER), more);
	}

	private EDocumentReplica open(URI uri, Map<String, Object> account, Map<String, ?> more) throws Exception {
		if (reader == null) {
			reader = engine(READER);
		}
		Map<String, Object> options = new HashMap<>(account);
		options.put(EDocumentReplicas.OPTION_UPDATE_DELAY, Duration.ofMillis(50));
		options.putAll(more);
		EDocumentReplica replica = reader.getReplicas().open(uri, options, heard, null);
		replicas.add(replica);
		return replica;
	}

	private Map<String, ?> saved() {
		return Map.of(EDocumentReplicas.OPTION_FOLDER, folder.resolve("replica").toFile());
	}

	@AfterEach
	void closeAll() throws Exception {
		threads.shutdownNow();
		for (EDocumentReplica replica : replicas) {
			replica.close();
		}
		for (EDocumentEngine engine : engines) {
			disconnect(engine);
		}
	}

	private static void commit(EDocument document) throws Exception {
		document.getSynchronization().commit(null, null);
	}

	private static void await(String what, Callable<Boolean> condition) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
		while (!condition.call()) {
			assertTrue(System.nanoTime() < deadline, () -> "waited too long: " + what);
			Thread.sleep(20);
		}
	}

	private static void awaitTitles(EDocumentReplica replica, String... titles) throws Exception {
		await("the titles are " + Arrays.toString(titles), () -> titlesOf(replica).equals(List.of(titles)));
	}

	private static List<String> titlesOf(EDocumentReplica replica) {
		return replica.read(model -> titles(issues(model.getRoot())));
	}

	@SuppressWarnings("unchecked")
	private static EList<EObject> issues(EObject tracker) {
		return (EList<EObject>) tracker.eGet(ISSUES);
	}

	private static Map<String, String> titlesById(EDocumentReplicaModel model) {
		Map<String, String> titles = new HashMap<>();
		issues(model.getRoot()).forEach(issue -> titles.put(model.getID(issue), (String) issue.eGet(TITLE)));
		return titles;
	}

	private static EDocumentException assertFails(EDocumentError error, Executable call) {
		EDocumentException e = assertThrows(EDocumentException.class, call);
		assertEquals(error, e.getError(), e.getMessage());
		return e;
	}

	private static EDocumentException awaitProblem(EDocumentReplica replica, EDocumentError error) throws Exception {
		await("the problem is " + error, () -> replica.getProblem() != null && replica.getProblem().getError() == error);
		return replica.getProblem();
	}

	// --- Following ---

	@Test
	void rep01_startsWithTheNewestVersionAndFollows() throws Exception {
		EDocument document = share(tracker("One"));
		EDocumentReplica replica = open(document.getURI());

		assertEquals(document.getURI(), replica.getURI());
		assertEquals(List.of("One"), titlesOf(replica));
		assertNull(replica.getProblem());
		assertNotNull(replica.getLastCurrent());
		String first = replica.getVersion();

		addIssue(document, "Two");
		commit(document);

		EDocumentReplicaChange change = heard.next();
		assertEquals(List.of("One", "Two"), titlesOf(replica));
		assertEquals(first, change.previousVersion());
		assertEquals(replica.getVersion(), change.version());
		assertNotEquals(first, change.version());
		assertEquals(change.version(), replica.<String, RuntimeException>read(EDocumentReplicaModel::getVersion));
	}

	@Test
	void rep03_followsRandomEditsAndReportsEveryChange() throws Exception {
		EDocument document = share(tracker("One", "Two", "Three", "Four"));
		EDocumentReplica replica = open(document.getURI());
		Random random = new Random(42);
		for (int round = 0; round < 25; round++) {
			Map<String, String> before = describe(replica);
			String version = replica.getVersion();
			for (int i = 0; i <= random.nextInt(4); i++) {
				edit(document, random, round + "." + i);
			}
			if (!document.getSynchronization().isCommitNeeded()) {
				continue;
			}
			commit(document);
			await("the version follows", () -> !replica.getVersion().equals(version));
			EDocumentReplicaChange change = heard.next();

			assertEquals(content(document, true),
					replica.<List<String>, RuntimeException>read(model -> content(model.getRoot(), true)));
			Map<String, String> after = describe(replica);
			Set<String> different = new HashSet<>(before.keySet());
			different.addAll(after.keySet());
			different.removeIf(id -> before.containsKey(id) && before.get(id).equals(after.get(id)));
			if (!change.reloaded()) {
				assertTrue(change.elements().containsAll(different),
						() -> "changed: " + different + ", reported: " + change.elements());
				assertTrue(Set.<EClass>of(TRACKER, ISSUE).containsAll(change.types()));
				assertFalse(change.types().isEmpty());
			}
		}
	}

	/** @return each element's own content, by its ID, with a deleted element missing */
	private static Map<String, String> describe(EDocumentReplica replica) {
		return replica.read(model -> {
			Map<String, String> described = new HashMap<>();
			EObject root = model.getRoot();
			described.put(model.getID(root), issues(root).stream().map(model::getID).toList().toString());
			for (EObject issue : issues(root)) {
				@SuppressWarnings("unchecked")
				List<EObject> blocks = (List<EObject>) issue.eGet(BLOCKS);
				described.put(model.getID(issue), issue.eGet(TITLE) + " " + blocks.stream().map(model::getID).toList());
			}
			return described;
		});
	}

	private static void edit(EDocument document, Random random, String title) {
		EditingDomain domain = document.getEditingDomain();
		EList<EObject> issues = issues(document.getRoot());
		int size = issues.size();
		switch (size < 3 ? 0 : random.nextInt(5)) {
		case 0 -> addIssue(document, "New " + title);
		case 1 -> rename(document, random.nextInt(size), "Renamed " + title);
		case 2 -> domain.getCommandStack().execute(MoveCommand.create(domain, document.getRoot(), ISSUES,
				issues.get(random.nextInt(size)), random.nextInt(size)));
		case 3 -> domain.getCommandStack().execute(
				RemoveCommand.create(domain, document.getRoot(), ISSUES, issues.get(random.nextInt(size))));
		default -> {
			int blocking = random.nextInt(size);
			int blocked = random.nextInt(size);
			@SuppressWarnings("unchecked")
			List<EObject> blocks = (List<EObject>) issues.get(blocking).eGet(BLOCKS);
			if (blocking != blocked && !blocks.contains(issues.get(blocked))) {
				block(document, blocking, blocked);
			}
		}
		}
	}

	@Test
	void rep03_aCommitWhileItOpensIsNotMissed() throws Exception {
		EDocument document = share(tracker("One"));
		for (int i = 0; i < 5; i++) {
			String title = "Round " + i;
			Future<?> committing = threads.submit(() -> {
				rename(document, 0, title);
				commit(document);
				return null;
			});
			EDocumentReplica replica = open(document.getURI());
			committing.get(60, TimeUnit.SECONDS);
			awaitTitles(replica, title);
			replica.close();
		}
	}

	@Test
	void rep03_aListenerThatThrowsHearsTheNextChange() throws Exception {
		EDocument document = share(tracker("One"));
		BlockingQueue<String> versions = new LinkedBlockingQueue<>();
		reader = engine(READER);
		EDocumentReplica replica = reader.getReplicas().open(document.getURI(), options(READER),
				new EDocumentReplicaListener() {
					@Override
					public void changed(EDocumentReplica changed, EDocumentReplicaChange change) {
						versions.add(change.version());
						throw new IllegalStateException("on purpose");
					}
				}, null);
		replicas.add(replica);
		for (String title : List.of("Two", "Three")) {
			rename(document, 0, title);
			commit(document);
			assertNotNull(versions.poll(30, TimeUnit.SECONDS), "heard of " + title);
			assertEquals(List.of(title), titlesOf(replica));
		}
		assertNull(replica.getProblem());
	}

	// --- Reading ---

	/** Every commit gives all issues the same title, so a reader that sees two titles sees two versions. */
	@Test
	void rep02_readersAlwaysSeeOneWholeVersion() throws Exception {
		EDocument document = share(tracker("0", "0", "0", "0", "0"));
		EDocumentReplica replica = open(document.getURI());
		AtomicBoolean done = new AtomicBoolean();
		List<Future<Integer>> readers = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			readers.add(threads.submit(() -> {
				Set<String> seen = new HashSet<>();
				while (!done.get()) {
					Set<String> titles = replica.read(model -> {
						Set<String> first = new HashSet<>(titles(issues(model.getRoot())));
						String version = model.getVersion();
						Thread.yield();
						first.addAll(replica.<List<String>, RuntimeException>read(
								inner -> titles(issues(inner.getRoot()))));
						assertEquals(version, model.getVersion());
						return first;
					});
					assertEquals(1, titles.size(), () -> "one read saw " + titles);
					seen.addAll(titles);
				}
				return seen.size();
			}));
		}
		for (int round = 1; round <= 15; round++) {
			CompoundCommand all = new CompoundCommand();
			for (EObject issue : issues(document.getRoot())) {
				all.append(SetCommand.create(document.getEditingDomain(), issue, TITLE, String.valueOf(round)));
			}
			document.getEditingDomain().getCommandStack().execute(all);
			commit(document);
			heard.next();
		}
		done.set(true);
		for (Future<Integer> each : readers) {
			assertTrue(each.get(30, TimeUnit.SECONDS) > 1, "it read while updates arrived");
		}
	}

	@Test
	void rep02_findsElementsByIdInEveryVersionAndReplica() throws Exception {
		EDocument document = share(tracker("One", "Two"));
		EDocumentReplica replica = open(document.getURI());
		EDocumentReplica other = open(document.getURI());
		Map<String, String> ids = replica.read(ReplicaContract::titlesById);
		assertEquals(ids, other.<Map<String, String>, RuntimeException>read(ReplicaContract::titlesById));
		String two = ids.entrySet().stream().filter(e -> e.getValue().equals("Two")).findFirst().orElseThrow().getKey();

		rename(document, 1, "Renamed");
		commit(document);
		awaitTitles(replica, "One", "Renamed");

		replica.<Void, RuntimeException>read(model -> {
			assertEquals("Renamed", model.getElement(two).eGet(TITLE));
			assertEquals(two, model.getID(model.getElement(two)));
			assertNull(model.getElement("no such element"));
			assertNull(model.getID(issue("elsewhere")));
			return null;
		});
	}

	@Test
	void rep02_aReaderMustNotRefreshOrClose() throws Exception {
		EDocument document = share(tracker("One"));
		EDocumentReplica replica = open(document.getURI());

		replica.<Void, RuntimeException>read(model -> {
			assertThrows(IllegalStateException.class, () -> replica.refresh(null));
			assertThrows(IllegalStateException.class, replica::close);
			return null;
		});

		rename(document, 0, "Still follows");
		commit(document);
		awaitTitles(replica, "Still follows");
	}

	@Test
	void rep02_whatAReaderThrowsReachesTheCaller() throws Exception {
		EDocumentReplica replica = open(share(tracker("One")).getURI());
		java.io.IOException thrown = new java.io.IOException("mine");
		assertSame(thrown, assertThrows(java.io.IOException.class, () -> replica.read(model -> {
			throw thrown;
		})));
		IllegalStateException unchecked = new IllegalStateException("mine too");
		assertSame(unchecked, assertThrows(IllegalStateException.class, () -> replica.read(model -> {
			throw unchecked;
		})));
	}

	@Test
	void rep02_valuesOfAnApplicationsOwnEnumType() throws Exception {
		Board board = BoardFactory.eINSTANCE.createBoard();
		Task task = BoardFactory.eINSTANCE.createTask();
		task.setPriority(Priority.VERY_HIGH);
		task.getHistory().addAll(List.of(Priority.LOW, Priority.VERY_HIGH));
		board.getTasks().add(task);
		EDocument document = share(board);
		EDocumentReplica replica = open(document.getURI());

		assertEquals(List.of(Priority.VERY_HIGH, Priority.LOW, Priority.VERY_HIGH), priorities(replica));

		Task mine = ((Board) document.getRoot()).getTasks().get(0);
		ContractModel.set(document, mine,
				com.humanfactor.emf.bindery.core.tests.contract.board.BoardPackage.Literals.TASK__PRIORITY, Priority.LOW);
		commit(document);
		heard.next();
		assertEquals(List.of(Priority.LOW, Priority.LOW, Priority.VERY_HIGH), priorities(replica));
	}

	private static List<Priority> priorities(EDocumentReplica replica) {
		return replica.read(model -> {
			Task task = ((Board) model.getRoot()).getTasks().get(0);
			List<Priority> priorities = new ArrayList<>(List.of(task.getPriority()));
			priorities.addAll(task.getHistory());
			return priorities;
		});
	}

	// --- A server that isn't there, or lost something ---

	@Test
	void rep04_goesOnWithoutTheServerAndCatchesUp() throws Exception {
		EDocument document = share(tracker("One"));
		URI uri = document.getURI();
		EDocumentReplica replica = open(uri);
		Instant current;
		stopServer();
		try {
			assertFails(EDocumentError.SERVER_UNREACHABLE, () -> replica.refresh(null));
			current = replica.getLastCurrent();
			EDocumentException problem = replica.getProblem();
			assertEquals(EDocumentError.SERVER_UNREACHABLE, problem.getError());
			assertEquals(List.of("One"), titlesOf(replica));
			assertNotNull(current);
		} finally {
			startServer();
		}
		EDocumentEngine again = engine(OWNER);
		EDocument reopened = again.open(uri, options(OWNER), null);
		rename(reopened, 0, "Back");
		commit(reopened);

		awaitTitles(replica, "Back");
		await("no problem", () -> replica.getProblem() == null);
		assertTrue(replica.getLastCurrent().isAfter(current));
	}

	@Test
	void rep05_startsFromItsFolderWithoutTheServer() throws Exception {
		EDocument document = share(tracker("One"));
		URI uri = document.getURI();
		open(uri, saved()).close();
		EDocumentReplica replica;
		stopServer();
		try {
			replica = open(uri, saved());
			assertEquals(List.of("One"), titlesOf(replica));
			assertNull(replica.getLastCurrent());
			awaitProblem(replica, EDocumentError.SERVER_UNREACHABLE);
		} finally {
			startServer();
		}
		await("it is current again", () -> replica.getLastCurrent() != null && replica.getProblem() == null);
	}

	@Test
	void rep05_startsFromItsFolderAndReceivesWhatItMissed() throws Exception {
		EDocument document = share(tracker("One"));
		open(document.getURI(), saved()).close();
		addIssue(document, "Missed");
		commit(document);

		EDocumentReplica replica = open(document.getURI(), saved());

		awaitTitles(replica, "One", "Missed");
	}

	@Test
	void rep05_aDamagedFileIsNoError() throws Exception {
		EDocument document = share(tracker("One"));
		open(document.getURI(), saved()).close();
		damage(folder.resolve("replica"));

		EDocumentReplica replica = open(document.getURI(), saved());

		assertEquals(List.of("One"), titlesOf(replica));
		assertNotNull(replica.getLastCurrent(), "it loaded the model from the server");
	}

	@Test
	void edoc308_aFolderThatCannotBeUsed() throws Exception {
		URI uri = share(tracker("One")).getURI();
		EDocumentReplica first = open(uri, saved());
		EDocumentException e = assertFails(EDocumentError.FOLDER_NOT_USABLE, () -> open(uri, saved()));
		assertTrue(e.getMessage().endsWith(": another replica uses it."), e.getMessage());
		first.close();
		open(uri, saved()).close();

		File file = Files.createFile(folder.resolve("file")).toFile();
		e = assertFails(EDocumentError.FOLDER_NOT_USABLE,
				() -> open(uri, Map.of(EDocumentReplicas.OPTION_FOLDER, file)));
		assertTrue(e.getMessage().endsWith(": it can't be written to."), e.getMessage());
	}

	@Test
	void rep04_takesTheOlderStateOfARestoredServer() throws Exception {
		EDocument document = share(tracker("One"));
		rename(document, 0, "Backed up");
		commit(document);
		EDocumentReplica replica = open(document.getURI());
		String older = replica.getVersion();
		rename(document, 0, "Lost");
		commit(document);
		assertFalse(heard.next().reloaded() && titlesOf(replica).contains("Backed up"));

		try (AutoCloseable restored = restore(document.getURI(), older)) {
			replica.refresh(null);
			EDocumentReplicaChange change = heard.next();
			assertTrue(change.reloaded());
			assertEquals(Set.of(), change.elements());
			assertEquals(Set.of(), change.types());
			assertEquals(older, change.version());
			assertEquals(older, replica.getVersion());
			assertEquals(List.of("Backed up"), titlesOf(replica));
		}
	}

	@Test
	void rep04_aDeletedDocumentCanStillBeRead() throws Exception {
		EDocument document = share(tracker("One"));
		URI uri = document.getURI();
		EDocumentReplica replica = open(uri);
		// what a reader is told of at once needs the connection that listens
		rename(document, 0, "Two");
		commit(document);
		heard.next();
		document.close(UnsavedChanges.DISCARD, null, null);

		Map<String, Object> options = new HashMap<>(options(OWNER));
		options.put(EDocument.OPTION_WARNING_HANDLER,
				(EDocumentWarningHandler) warning -> EDocumentWarningHandler.Decision.CONTINUE);
		engines.get(0).getAdministration().delete(uri, options, null);

		await("it is told", () -> heard.deletions.get() == 1);
		assertEquals(EDocumentError.NOT_FOUND, replica.getProblem().getError());
		assertEquals(List.of("Two"), titlesOf(replica));
		assertFails(EDocumentError.NOT_FOUND, () -> replica.refresh(null));
		assertEquals(1, heard.deletions.get());
		assertFails(EDocumentError.NOT_FOUND, () -> open(uri));
	}

	// --- Signing in ---

	@Test
	void rep04_signsInAgainWhenItsSessionEnded() throws Exception {
		EDocument document = share(tracker("One"));
		EDocumentReplica replica = open(document.getURI());

		endSessions(READER);
		rename(document, 0, "Two");
		commit(document);

		awaitTitles(replica, "Two");
		await("no problem", () -> replica.getProblem() == null);
	}

	@Test
	void edoc501_aPasswordRefusedLater() throws Exception {
		EDocument document = share(tracker("One"));
		EDocumentReplica replica = open(document.getURI());
		changePassword(READER, false);
		try {
			endSessions(READER);
			awaitProblem(replica, EDocumentError.SIGN_IN_NEEDED);
			assertSame(replica.getProblem(), replica.getProblem());
			assertEquals(List.of("One"), titlesOf(replica));
		} finally {
			changePassword(READER, true);
		}
		replica.refresh(null);
		assertNull(replica.getProblem());
	}

	@Test
	void edoc501_open() throws Exception {
		URI uri = share(tracker("One")).getURI();
		assertFails(EDocumentError.SIGN_IN_NEEDED, () -> open(uri, wrongPassword(READER), Map.of()));
		reader = engine(READER);
		assertFails(EDocumentError.SIGN_IN_NEEDED, () -> reader.getReplicas().open(uri, Map.of(), null, null));
	}

	@Test
	void edoc502_aReaderWhoMayNoLongerRead() throws Exception {
		EDocument document = share(tracker("One"));
		EDocumentReplica replica = open(document.getURI());
		engines.get(0).getAdministration().revoke(document.getURI(), user(READER), options(OWNER), null);
		rename(document, 0, "Two");
		commit(document);

		assertFails(EDocumentError.ACCESS_DENIED, () -> replica.refresh(null));
		assertEquals(EDocumentError.ACCESS_DENIED, replica.getProblem().getError());
		assertEquals(List.of("One"), titlesOf(replica));
	}

	// --- Opening and closing ---

	@Test
	void rep01_openFailures() throws Exception {
		createReader();
		assertFails(EDocumentError.INVALID_URI, () -> open(container()));
		assertFails(EDocumentError.INVALID_URI, () -> open(URI.createURI("mailto:someone")));
		assertFails(EDocumentError.NOT_FOUND, () -> open(missing()));
		assertFails(EDocumentError.SERVER_UNREACHABLE, () -> open(unreachable()));
		assertThrows(IllegalArgumentException.class,
				() -> open(missing(), Map.of(EDocumentReplicas.OPTION_FOLDER, "text")));
		assertThrows(IllegalArgumentException.class,
				() -> open(missing(), Map.of(EDocumentReplicas.OPTION_UPDATE_DELAY, Duration.ofSeconds(-1))));
	}

	@Test
	void rep01_aClosedReplicaKeepsItsVersion() throws Exception {
		EDocument document = share(tracker("One"));
		EDocumentReplica replica = open(document.getURI());
		EDocumentReplica other = open(document.getURI());

		replica.close();
		replica.close();
		rename(document, 0, "Two");
		commit(document);

		awaitTitles(other, "Two");
		assertEquals(List.of("One"), titlesOf(replica));
		assertThrows(IllegalStateException.class, () -> replica.refresh(null));
	}

	@Test
	void rep01_disconnectingTheEngineClosesItsReplicas() throws Exception {
		EDocument document = share(tracker("One"));
		EDocumentReplica replica = open(document.getURI(), saved());
		engines.remove(reader);
		disconnect(reader);

		assertThrows(IllegalStateException.class, () -> replica.refresh(null));
		reader = null;
		open(document.getURI(), saved()); // the folder is free again
	}
}
