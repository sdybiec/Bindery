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
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.ChangeCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentRecoveryHandler;
import com.humanfactor.emf.bindery.core.EDocumentRecoveryHandler.Decision;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.core.tests.contract.board.Board;
import com.humanfactor.emf.bindery.core.tests.contract.board.BoardFactory;
import com.humanfactor.emf.bindery.core.tests.contract.board.Task;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** Unsaved edits that outlast a crash (EDOC-409), as 02-engines.md, CDO engine, Recovery files, has it. */
@Timeout(90)
class CdoRecoveryTest {

	@TempDir
	Path temp;
	private CdoTestServer server;
	private EDocumentEngines engines;
	private final List<CdoDocumentEngine> made = new ArrayList<>();
	private CdoDocumentEngine engine;
	private Path folder;
	private EDocument doc;
	private final List<Instant> asked = new ArrayList<>();
	private Decision answer = Decision.RESTORE;
	private volatile boolean away;

	@BeforeEach
	void setUp() throws Exception {
		start(new CdoTestServer(Map.of("sam", "secret", "ann", "secret"), true, "repo"));
	}

	private void start(CdoTestServer with) throws Exception {
		server = with;
		engines = new EDocumentEngines();
		folder = temp.resolve("first");
		engine = newEngine();
		doc = engine.create(server.uri("repo/Orders.tracker"), Tracker.newTracker("Orders", "One", "Two", "Three"),
				options("sam", folder), null);
	}

	@AfterEach
	void tearDown() {
		made.forEach(CdoDocumentEngine::dispose);
		server.close();
	}

	private CdoDocumentEngine newEngine() {
		CdoDocumentEngine result = new CdoDocumentEngine(() -> engines, (container, name) -> {
			server.awaitBack();
			if (away) {
				throw new IllegalStateException("The server is away");
			}
			return CdoTestServer.JVM.connect(container, name);
		});
		result.setCheckInterval(Duration.ZERO); // only calls connect again
		made.add(result);
		return result;
	}

	private Map<String, Object> options(String user, Path recovery) {
		Map<String, Object> options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user,
						"secret".toCharArray()));
		if (recovery != null) {
			options.put(EDocument.OPTION_RECOVERY_FOLDER, recovery.toFile());
			options.put(EDocumentRecoveryHandler.OPTION_RECOVERY_HANDLER,
					(EDocumentRecoveryHandler) (question, time) -> {
						assertEquals(EDocumentError.UNSAVED_EDITS_FOUND, question.getError());
						asked.add(time);
						return answer;
					});
		}
		return options;
	}

	private static List<Path> files(Path folder) throws IOException {
		if (!Files.exists(folder)) {
			return List.of();
		}
		try (Stream<Path> all = Files.walk(folder)) {
			return all.filter(each -> each.getFileName().toString().equals("edits")).toList();
		}
	}

	/** @return whether the edits kept in {@code folder} have {@code text} */
	static boolean holds(Path folder, String text) throws IOException {
		for (Path each : files(folder)) {
			if (new String(Files.readAllBytes(each), java.nio.charset.StandardCharsets.ISO_8859_1).contains(text)) {
				return true;
			}
		}
		return false;
	}

	/** Copies a folder as it is at one time, although the document may be replacing or deleting a file in it. */
	static void copy(Path from, Path to) throws IOException {
		while (true) {
			try (Stream<Path> all = Files.walk(from)) {
				for (Path each : all.toList()) {
					Files.copy(each, to.resolve(from.relativize(each).toString()));
				}
				return;
			} catch (NoSuchFileException | UncheckedIOException e) {
				assertTrue(Files.exists(from), from + " is there");
				delete(to);
			}
		}
	}

	private static void delete(Path folder) throws IOException {
		if (Files.exists(folder)) {
			try (Stream<Path> all = Files.walk(folder)) {
				for (Path each : all.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(each);
				}
			}
		}
	}

	interface Check {
		boolean holds() throws Exception;
	}

	private static void await(Check condition, String what) throws Exception {
		long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (!condition.holds()) {
			assertTrue(System.nanoTime() < end, what);
			Thread.sleep(20);
		}
	}

	/** Waits until the file has the edits made so far: one begun before the last of them may end after it. */
	private void awaitWritten() throws Exception {
		long now = System.currentTimeMillis();
		await(() -> written() > now, "the edits are written");
	}

	/** @return when the edits in the newest file were taken from the document, or 0 if there is no file */
	private long written() {
		long newest = 0;
		try {
			for (Path file : files(folder)) {
				try (DataInputStream in = new DataInputStream(Files.newInputStream(file))) {
					in.readInt();
					for (int i = 0; i < 3; i++) {
						in.readUTF(); // document, branch and user
					}
					newest = Math.max(newest, in.readLong());
				}
			}
		} catch (IOException e) {
			return 0; // it is being replaced or deleted
		}
		return newest;
	}

	/** What a crash leaves: the folder as it is now, which no program has locked. */
	private Path crash() throws Exception {
		Path left = temp.resolve("left" + made.size());
		copy(folder, left);
		engine.dispose();
		away = false;
		return left;
	}

	/** Opens the document after a crash, with what was left in {@code left}. */
	private EDocument reopen(Path left) throws Exception {
		folder = left;
		engine = newEngine();
		doc = engine.open(doc.getURI(), options("sam", left), null);
		return doc;
	}

	private EObject issue(int index) {
		return Tracker.issues(doc.getRoot()).get(index);
	}

	private static List<Object> titles(EDocument document) {
		List<Object> titles = new ArrayList<>();
		Tracker.issues(document.getRoot()).forEach(each -> titles.add(each.eGet(Tracker.TITLE)));
		return titles;
	}

	private static void run(EDocument document, Runnable change) {
		document.getEditingDomain().getCommandStack().execute(new ChangeCommand(document.getRoot()) {
			@Override
			protected void doExecute() {
				change.run();
			}
		});
	}

	private void edit(Runnable change) {
		run(doc, change);
	}

	/** @return the titles that the server has */
	private List<Object> saved() throws Exception {
		CdoDocumentEngine other = newEngine();
		EDocument theirs = other.open(doc.getURI(), options("ann", null), null);
		List<Object> titles = titles(theirs);
		theirs.close(UnsavedChanges.DISCARD, null, null);
		return titles;
	}

	/** Ann changes the document and saves. */
	private void ann(java.util.function.Consumer<EDocument> change) throws Exception {
		CdoDocumentEngine other = newEngine();
		EDocument theirs = other.open(doc.getURI(), options("ann", null), null);
		run(theirs, () -> change.accept(theirs));
		theirs.save(null, null);
		theirs.close(UnsavedChanges.DISCARD, null, null);
	}

	private void editAll() {
		edit(() -> {
			List<EObject> issues = Tracker.issues(doc.getRoot());
			EObject two = issues.get(1);
			issues.get(0).eSet(Tracker.TITLE, "Uno");
			issues.add(Tracker.newIssue("Four"));
			issues.get(3).eSet(Tracker.DUPLICATE_OF, issues.get(0));
			EcoreUtil.remove(two);
		});
	}

	@Test
	void edoc409_editsAreRestoredAfterACrash() throws Exception {
		editAll();
		awaitWritten();
		Instant before = Instant.now();

		reopen(crash());

		assertEquals(1, asked.size());
		assertTrue(Duration.between(asked.get(0), before).abs().toSeconds() < 20);
		assertEquals(List.of("Uno", "Three", "Four"), titles(doc));
		assertSame(issue(0), issue(2).eGet(Tracker.DUPLICATE_OF));
		assertTrue(doc.isSaveNeeded());
		assertEquals(List.of(), doc.getConflicts().getConflicts());
		assertEquals(List.of("One", "Two", "Three"), saved());

		edit(() -> Tracker.issues(doc.getRoot()).add(Tracker.newIssue("Five")));
		edit(() -> issue(0).eSet(Tracker.TITLE, "Eins"));
		doc.save(null, null);
		assertEquals(List.of("Eins", "Three", "Four", "Five"), saved());
		assertEquals(List.of(), files(folder));
	}

	@Test
	void edoc409_restoredEditsSurviveTheNextCrash() throws Exception {
		editAll();
		awaitWritten();
		reopen(crash());
		edit(() -> issue(1).eSet(Tracker.TITLE, "Tres"));
		awaitWritten();

		reopen(crash());

		assertEquals(List.of("Uno", "Tres", "Four"), titles(doc));
		((CdoDocument) doc).rollback();
		assertEquals(List.of("One", "Two", "Three"), titles(doc));
		assertEquals(List.of(), files(folder));
	}

	@Test
	void edoc409_discardDeletesThem() throws Exception {
		editAll();
		awaitWritten();
		Path left = crash();
		answer = Decision.DISCARD;

		reopen(left);

		assertEquals(List.of("One", "Two", "Three"), titles(doc));
		assertFalse(doc.isSaveNeeded());
		assertEquals(List.of(), files(left));
	}

	@Test
	void edoc409_cancelOpensNothingAndKeepsThem() throws Exception {
		editAll();
		awaitWritten();
		Path left = crash();
		answer = Decision.CANCEL;

		EDocumentException e = assertThrows(EDocumentException.class, () -> reopen(left));
		assertEquals(EDocumentError.UNSAVED_EDITS_FOUND, e.getError());
		assertEquals(1, files(left).size());

		answer = Decision.RESTORE;
		reopen(left);
		assertEquals(List.of("Uno", "Three", "Four"), titles(doc));
	}

	@Test
	void edoc409_withoutAHandlerOpenFails_andContinueRestores() throws Exception {
		editAll();
		awaitWritten();
		Path left = crash();
		Map<String, Object> options = options("sam", left);
		options.remove(EDocumentRecoveryHandler.OPTION_RECOVERY_HANDLER);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> newEngine().open(doc.getURI(), options, null));
		assertEquals(EDocumentError.UNSAVED_EDITS_FOUND, e.getError());

		options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
		assertEquals(List.of("Uno", "Three", "Four"), titles(newEngine().open(doc.getURI(), options, null)));
	}

	@Test
	void edoc409_onlyTheSameUserIsAsked() throws Exception {
		editAll();
		awaitWritten();
		Path left = crash();

		EDocument anns = newEngine().open(doc.getURI(), options("ann", left), null);

		assertEquals(List.of(), asked);
		assertEquals(List.of("One", "Two", "Three"), titles(anns));
		assertEquals(1, files(left).size());
	}

	@Test
	void edoc409_aReadOnlyDocumentDoesNotAsk() throws Exception {
		editAll();
		awaitWritten();
		Path left = crash();
		Map<String, Object> options = options("sam", left);
		options.put(EDocument.OPTION_READ_ONLY, true);

		newEngine().open(doc.getURI(), options, null);

		assertEquals(List.of(), asked);
		assertEquals(1, files(left).size());
	}

	@Test
	void edoc409_editsOfAnOpenDocumentAreNotOffered() throws Exception {
		editAll();
		awaitWritten();

		EDocument second = newEngine().open(doc.getURI(), options("sam", folder), null);

		assertEquals(List.of(), asked);
		assertEquals(List.of("One", "Two", "Three"), titles(second));
		run(second, () -> second.getRoot().eSet(Tracker.NAME, "Bills"));
		await(() -> files(folder).size() == 2, "each has its own file");
	}

	@Test
	void edoc409_theFileGoesWithSaveRollbackUndoAndClose() throws Exception {
		editAll();
		awaitWritten();
		doc.save(null, null);
		assertEquals(List.of(), files(folder));

		edit(() -> issue(0).eSet(Tracker.TITLE, "Uno!"));
		awaitWritten();
		((CdoDocument) doc).rollback();
		assertEquals(List.of(), files(folder));

		CdoDocumentEngineTest.set(doc, issue(0), Tracker.TITLE, "Uno?");
		awaitWritten();
		doc.getEditingDomain().getCommandStack().undo();
		await(() -> files(folder).isEmpty(), "undone: there is nothing to restore");

		EObject one = issue(0);
		edit(() -> Tracker.issues(doc.getRoot()).add(2, Tracker.issues(doc.getRoot()).remove(0)));
		awaitWritten();
		edit(() -> Tracker.issues(doc.getRoot()).add(0, Tracker.issues(doc.getRoot()).remove(2)));
		assertEquals(one, issue(0));
		await(() -> files(folder).isEmpty(), "moved back: there is nothing to restore");

		edit(() -> issue(0).eSet(Tracker.TITLE, "Uno."));
		awaitWritten();
		doc.close(UnsavedChanges.DISCARD, null, null);
		try (Stream<Path> left = Files.list(folder)) {
			assertEquals(0, left.count());
		}
	}

	@Test
	void edoc409_aRefusedSaveKeepsTheFile() throws Exception {
		edit(() -> issue(0).eSet(Tracker.TITLE, "Uno"));
		awaitWritten();
		ann(theirs -> Tracker.issues(theirs.getRoot()).get(0).eSet(Tracker.TITLE, "Eins"));
		assertThrows(EDocumentException.class, () -> doc.save(null, null));

		reopen(crash());

		assertEquals(1, asked.size());
		assertEquals(List.of("Uno", "Two", "Three"), titles(doc));
		assertEquals(1, doc.getConflicts().getConflicts().size());
	}

	@Test
	void sh09_editsOfWhatOthersChangedAreConflicts() throws Exception {
		editAll();
		awaitWritten();
		Path left = crash();
		ann(theirs -> {
			List<EObject> issues = Tracker.issues(theirs.getRoot());
			issues.get(0).eSet(Tracker.TITLE, "Eins");
			issues.add(Tracker.newIssue("Ann's"));
		});

		reopen(left);

		assertEquals(List.of("Uno", "Three", "Four"), titles(doc));
		List<EDocumentConflict> conflicts = doc.getConflicts().getConflicts();
		EDocumentConflict one = conflicts.stream().filter(each -> each.element() == issue(0)).findFirst().orElseThrow();
		assertFalse(one.deleted());
		assertEquals("Uno", one.features().get(0).mine());
		assertEquals("Eins", one.features().get(0).theirs());
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(null, null));
		assertEquals(EDocumentError.COMMIT_REFUSED, e.getError());

		Map<EObject, EDocumentConflict.Resolution> choices = new HashMap<>();
		conflicts.forEach(each -> choices.put(each.element(), EDocumentConflict.Resolution.KEEP_MINE));
		doc.getConflicts().resolve(choices, null);
		doc.save(null, null);
		List<Object> all = saved();
		assertEquals(4, all.size());
		assertTrue(all.containsAll(List.of("Uno", "Three", "Four", "Ann's")), all::toString);
	}

	/** Resolving puts new elements back under the IDs they had: the next one must get another. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void sh09_elementsAddedAfterResolving(boolean crash) throws Exception {
		edit(() -> Tracker.issues(doc.getRoot()).add(Tracker.newIssue("Four")));
		awaitWritten();
		Path left = crash ? crash() : null;
		ann(theirs -> Tracker.issues(theirs.getRoot()).add(Tracker.newIssue("Ann's")));
		if (crash) {
			reopen(left);
		}
		await(() -> !doc.getConflicts().getConflicts().isEmpty(), "both changed the list");
		doc.getConflicts().resolve(Map.of(doc.getRoot(), EDocumentConflict.Resolution.KEEP_MINE), null);

		edit(() -> Tracker.issues(doc.getRoot()).add(Tracker.newIssue("Five")));
		doc.save(null, null);

		List<Object> all = saved();
		assertEquals(6, all.size(), all::toString);
		assertTrue(all.containsAll(List.of("One", "Two", "Three", "Four", "Five", "Ann's")), all::toString);
	}

	@Test
	void sh09_keepTheirsAfterRestoring() throws Exception {
		edit(() -> issue(0).eSet(Tracker.TITLE, "Uno"));
		edit(() -> issue(1).eSet(Tracker.TITLE, "Dos"));
		awaitWritten();
		Path left = crash();
		ann(theirs -> Tracker.issues(theirs.getRoot()).get(0).eSet(Tracker.TITLE, "Eins"));
		reopen(left);

		doc.getConflicts().resolve(Map.of(issue(0), EDocumentConflict.Resolution.KEEP_THEIRS), null);

		assertEquals(List.of("Eins", "Dos", "Three"), titles(doc));
		doc.save(null, null);
		assertEquals(List.of("Eins", "Dos", "Three"), saved());
	}

	@Test
	void sh09_anEditedElementThatAnotherUserDeleted() throws Exception {
		edit(() -> issue(0).eSet(Tracker.TITLE, "Uno"));
		edit(() -> issue(1).eSet(Tracker.TITLE, "Dos"));
		awaitWritten();
		Path left = crash();
		ann(theirs -> EcoreUtil.remove(Tracker.issues(theirs.getRoot()).get(0)));

		reopen(left);

		List<EDocumentConflict> conflicts = doc.getConflicts().getConflicts();
		assertEquals(1, conflicts.size());
		assertTrue(conflicts.get(0).deleted());
		assertThrows(EDocumentException.class, () -> doc.save(null, null));
		doc.getConflicts().resolve(Map.of(), null);
		assertEquals(List.of("Dos", "Three"), titles(doc));
		doc.save(null, null);
		assertEquals(List.of("Dos", "Three"), saved());
	}

	/** CDO's server takes the deletion of a version the user never saw, whether or not there was a crash. */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void sh09_aDeletedElementThatAnotherUserEdited_isAsInADocumentThatStayedOpen(boolean crash) throws Exception {
		edit(() -> EcoreUtil.remove(issue(0)));
		awaitWritten();
		Path left = crash ? crash() : null;
		ann(theirs -> Tracker.issues(theirs.getRoot()).get(0).eSet(Tracker.TITLE, "Eins"));
		if (crash) {
			reopen(left);
		}

		assertEquals(List.of(), doc.getConflicts().getConflicts());
		doc.save(null, null);
		assertEquals(List.of("Two", "Three"), saved());
	}

	/** Two programs crashed with the document open: Open asks about the later edits first. */
	@Test
	void edoc409_severalLeftoversAreAskedLatestFirst() throws Exception {
		edit(() -> issue(0).eSet(Tracker.TITLE, "Uno"));
		await(() -> holds(folder, "Uno"), "the edits are written");
		Path left = crash();
		Path second = temp.resolve("second");
		folder = second;
		engine = newEngine();
		doc = engine.open(doc.getURI(), options("sam", second), null);
		edit(() -> issue(1).eSet(Tracker.TITLE, "Dos"));
		await(() -> holds(folder, "Dos"), "the edits are written");
		engine.dispose();
		try (Stream<Path> all = Files.list(second)) {
			for (Path each : all.toList()) {
				Path to = left.resolve(each.getFileName().toString());
				Files.createDirectories(to);
				copyInto(each, to);
			}
		}
		assertEquals(2, files(left).size());

		answer = Decision.CANCEL;
		assertThrows(EDocumentException.class, () -> reopen(left));
		assertEquals(1, asked.size());
		answer = Decision.RESTORE;
		reopen(left);
		assertEquals(2, asked.size());
		assertEquals(asked.get(0), asked.get(1));
		assertEquals(List.of("One", "Dos", "Three"), titles(doc));
		doc.close(UnsavedChanges.DISCARD, null, null);

		reopen(left);
		assertEquals(3, asked.size());
		assertTrue(asked.get(2).isBefore(asked.get(0)));
		assertEquals(List.of("Uno", "Two", "Three"), titles(doc));
	}

	private static void copyInto(Path from, Path to) throws IOException {
		try (Stream<Path> all = Files.list(from)) {
			for (Path each : all.toList()) {
				if (Files.isDirectory(each)) {
					copy(each, to.resolve(each.getFileName().toString()));
				} else {
					Files.copy(each, to.resolve(each.getFileName().toString()));
				}
			}
		}
	}

	/** A merge and the edits after it aren't kept: CDO merges only into a document without other changes. */
	@Test
	void on06_aMergeIsNotKept() throws Exception {
		String release = doc.getBranches().createBranch("release", null, null);
		ann(theirs -> Tracker.issues(theirs.getRoot()).get(2).eSet(Tracker.TITLE, "Ann's"));
		edit(() -> issue(0).eSet(Tracker.TITLE, "Uno"));
		awaitWritten();
		assertThrows(EDocumentException.class, () -> doc.getBranches().merge(release, null));
		edit(() -> issue(1).eSet(Tracker.TITLE, "Dos"));
		await(() -> holds(folder, "Dos"), "a merge that CDO refused changes nothing");
		doc.save(null, null);

		doc.getBranches().merge(release, null);
		edit(() -> issue(1).eSet(Tracker.TITLE, "Deux"));
		Thread.sleep(3000); // longer than an edit takes to be written
		assertEquals(List.of(), files(folder));
		doc.save(null, null);

		edit(() -> issue(1).eSet(Tracker.TITLE, "Zwei"));
		await(() -> holds(folder, "Zwei"), "after the merge is committed, edits are kept again");
	}

	/** Generated classes that aren't CDO's own keep their values in the objects, not in CDO's revisions. */
	@Test
	void edoc409_plainEmfClasses() throws Exception {
		doc.close(UnsavedChanges.DISCARD, null, null);
		Board board = BoardFactory.eINSTANCE.createBoard();
		for (String title : List.of("One", "Two", "Three")) {
			board.getTasks().add(task(title));
		}
		doc = engine.create(server.uri("repo/Plans.board"), board, options("sam", folder), null);
		edit(() -> {
			List<Task> tasks = ((Board) doc.getRoot()).getTasks();
			tasks.get(0).setTitle("Uno");
			tasks.remove(1);
			tasks.add(0, task("Zero"));
		});
		awaitWritten();

		reopen(crash());

		List<String> expected = List.of("Zero", "Uno", "Three");
		assertEquals(expected, tasks(doc));
		doc.save(null, null);
		assertEquals(expected, tasks(newEngine().open(doc.getURI(), options("ann", null), null)));
	}

	private static Task task(String title) {
		Task task = BoardFactory.eINSTANCE.createTask();
		task.setTitle(title);
		return task;
	}

	private static List<String> tasks(EDocument document) {
		return ((Board) document.getRoot()).getTasks().stream().map(Task::getTitle).toList();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void edoc409_anElementMovedOutOfADeletedOneIsKept(boolean conflict) throws Exception {
		doc.close(UnsavedChanges.DISCARD, null, null);
		doc = engine.create(server.uri("repo/Nested.tree"), Tree.node("root", Tree.node("old", Tree.node("leaf", Tree.node("sub"))),
				Tree.node("new")), options("sam", folder), null);
		edit(() -> {
			List<EObject> top = Tree.children(doc.getRoot());
			EObject old = top.get(0);
			Tree.children(top.get(1)).add(Tree.children(old).get(0));
			EcoreUtil.remove(old);
		});
		awaitWritten();
		Path left = crash();
		if (conflict) {
			ann(theirs -> Tree.children(theirs.getRoot()).add(Tree.node("Ann's")));
		}

		reopen(left);

		assertEquals("root(new(leaf(sub)))", Tree.text(doc.getRoot()));
		if (conflict) {
			doc.getConflicts().resolve(Map.of(doc.getRoot(), EDocumentConflict.Resolution.KEEP_MINE), null);
			assertEquals("root(new(leaf(sub)),Ann's)", Tree.text(doc.getRoot()));
		}
		doc.save(null, null);
		EDocument theirs = newEngine().open(doc.getURI(), options("ann", null), null);
		assertEquals("root(new(leaf(sub))" + (conflict ? ",Ann's)" : ")"), Tree.text(theirs.getRoot()));
	}

	/** A model whose elements nest. */
	static final class Tree {
		private static final EClass NODE = EcoreFactory.eINSTANCE.createEClass();
		static final EAttribute NAME = EcoreFactory.eINSTANCE.createEAttribute();
		private static final EReference CHILDREN = EcoreFactory.eINSTANCE.createEReference();

		static {
			NODE.setName("Node");
			NAME.setName("name");
			NAME.setEType(EcorePackage.Literals.ESTRING);
			CHILDREN.setName("children");
			CHILDREN.setEType(NODE);
			CHILDREN.setContainment(true);
			CHILDREN.setUpperBound(-1);
			NODE.getEStructuralFeatures().addAll(List.of(NAME, CHILDREN));
			EPackage tree = EcoreFactory.eINSTANCE.createEPackage();
			tree.setName("tree");
			tree.setNsPrefix("tree");
			tree.setNsURI("http://bindery.test/cdo/tree/1.0.0");
			tree.getEClassifiers().add(NODE);
			CDOUtil.prepareDynamicEPackage(tree);
			EPackage.Registry.INSTANCE.put(tree.getNsURI(), tree);
		}

		static EObject node(String name, EObject... children) {
			EObject node = EcoreUtil.create(NODE);
			node.eSet(NAME, name);
			children(node).addAll(List.of(children));
			return node;
		}

		@SuppressWarnings("unchecked")
		static List<EObject> children(EObject node) {
			return (List<EObject>) node.eGet(CHILDREN);
		}

		static String text(EObject node) {
			String inner = children(node).stream().map(Tree::text).collect(Collectors.joining(","));
			return node.eGet(NAME) + (inner.isEmpty() ? "" : "(" + inner + ")");
		}
	}

	@Test
	void sh05_attachmentContentIsRestored() throws Exception {
		byte[] content = "a picture".getBytes();
		EDocumentAttachment value = doc.getAttachments().create(new ByteArrayInputStream(content), "image/png",
				"shot.png");
		edit(() -> issue(0).eSet(Tracker.SCREENSHOT, value));
		awaitWritten();

		reopen(crash());

		EDocumentAttachment restored = (EDocumentAttachment) issue(0).eGet(Tracker.SCREENSHOT);
		assertEquals("a picture", new String(doc.getAttachments().read(restored).readAllBytes()));
		doc.save(null, null);
		doc.close(UnsavedChanges.DISCARD, null, null);
		EDocument theirs = newEngine().open(doc.getURI(), options("ann", null), null);
		EObject first = Tracker.issues(theirs.getRoot()).get(0);
		assertEquals("a picture", new String(
				theirs.getAttachments().read((EDocumentAttachment) first.eGet(Tracker.SCREENSHOT)).readAllBytes()));
	}

	@Test
	void on02_aSaveThatTheServerTookIsNotOfferedAgain() throws Exception {
		editAll();
		Path left = crashWithoutAnswer();

		reopen(left);

		assertEquals(List.of(), asked);
		assertEquals(List.of("Uno", "Three", "Four"), titles(doc));
		assertFalse(doc.isSaveNeeded());
		assertEquals(List.of(), files(left));
	}

	/** The write that was due for the edits comes after the Save, and has nothing that it didn't send. */
	@Test
	void on02_aSaveThatTheServerTookIsNotOfferedAgain_writtenAfterIt() throws Exception {
		editAll();
		saveWithoutAnswer();
		long sent = written();
		edit(() -> issue(0).eSet(Tracker.TITLE, "Eins"));
		doc.getEditingDomain().getCommandStack().undo();
		await(() -> written() > sent, "the file is written again");

		reopen(crash());

		assertEquals(List.of(), asked);
		assertFalse(doc.isSaveNeeded());
	}

	@Test
	void on02_editsAfterASaveThatTheServerTook() throws Exception {
		editsAfterALostAnswer();
	}

	@Test
	void on02_editsAfterASaveThatTheServerTook_whereClientsMakeTheIds() throws Exception {
		tearDown();
		made.clear();
		start(new CdoTestServer(Map.of("sam", "secret", "ann", "secret"), true, true, true, "repo"));
		editsAfterALostAnswer();
	}

	private void editsAfterALostAnswer() throws Exception {
		editAll();
		saveWithoutAnswer();
		edit(() -> Tracker.issues(doc.getRoot()).add(Tracker.newIssue("Five")));
		edit(() -> issue(0).eSet(Tracker.TITLE, "Eins"));
		awaitWritten();

		reopen(crash());

		assertEquals(1, asked.size());
		assertEquals(List.of("Eins", "Three", "Four", "Five"), titles(doc));
		assertEquals(List.of(), doc.getConflicts().getConflicts());
		assertEquals(List.of("Uno", "Three", "Four"), saved());
		doc.save(null, null);
		assertEquals(List.of("Eins", "Three", "Four", "Five"), saved());
		assertFalse(doc.isSaveNeeded());
	}

	/** The server takes the Save, but the connection is gone before its answer. */
	private void saveWithoutAnswer() {
		((CDONet4jSession) CDOUtil.getCDOObject(doc.getRoot()).cdoView().getSession()).options()
				.setSignalTimeout(2000);
		server.cutAtNextCommit("repo", "sam", CdoTestServer.Cut.AFTER);
		away = true;
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(null, null));
		assertEquals(EDocumentError.CONNECTION_LOST, e.getError());
	}

	private Path crashWithoutAnswer() throws Exception {
		saveWithoutAnswer();
		return crash();
	}

	@Test
	void on06_editsBelongToTheirBranch() throws Exception {
		String branch = doc.getBranches().createBranch("next", null, null);
		doc.getBranches().switchTo(branch, null);
		edit(() -> issue(0).eSet(Tracker.TITLE, "Uno"));
		awaitWritten();
		Path left = crash();

		reopen(left);
		assertEquals(List.of(), asked);
		doc.close(UnsavedChanges.DISCARD, null, null);

		Map<String, Object> options = options("sam", left);
		options.put(EDocument.OPTION_BRANCH, branch);
		EDocument next = newEngine().open(doc.getURI(), options, null);
		assertEquals(1, asked.size());
		assertEquals(List.of("Uno", "Two", "Three"), titles(next));
		next.save(null, null);

		for (String title : List.of("Eins", "Un")) { // the restored element goes on like any other
			doc = next;
			edit(() -> issue(0).eSet(Tracker.TITLE, title));
			next.save(null, null);
		}
		assertEquals(List.of("Un", "Two", "Three"), titles(next));
	}

	@Test
	void spi03_saveAsTakesTheFileAlong() throws Exception {
		editAll();
		awaitWritten();
		doc.saveAs(server.uri("repo/Copy.tracker"), null, null);
		assertEquals(List.of(), files(folder));
		edit(() -> issue(0).eSet(Tracker.TITLE, "Eins"));
		awaitWritten();

		reopen(crash());

		assertEquals(List.of("Eins", "Three", "Four"), titles(doc));
	}

	@Test
	void edoc301_editsThatCannotBeReadStay() throws Exception {
		editAll();
		awaitWritten();
		Path left = crash();
		Path file = files(left).get(0);
		byte[] all = Files.readAllBytes(file);
		Files.write(file, java.util.Arrays.copyOf(all, all.length - 40));

		EDocumentException e = assertThrows(EDocumentException.class, () -> reopen(left));
		assertEquals(EDocumentError.UNREADABLE, e.getError());
		assertEquals(1, files(left).size());

		answer = Decision.DISCARD;
		reopen(left);
		assertEquals(List.of("One", "Two", "Three"), titles(doc));
		assertEquals(List.of(), files(left));
	}

	@Test
	void edoc301_editsOfAnotherDocumentAtTheSameAddress() throws Exception {
		editAll();
		awaitWritten();
		Path left = crash();
		CdoDocumentEngine other = newEngine();
		Map<String, Object> anyway = options("ann", null);
		anyway.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
		other.getAdministration().delete(doc.getURI(), anyway, null);
		other.create(doc.getURI(), Tracker.newTracker("Other", "New"), options("ann", null), null);

		EDocumentException e = assertThrows(EDocumentException.class, () -> reopen(left));
		assertEquals(EDocumentError.UNREADABLE, e.getError());
		assertEquals(1, files(left).size());
	}

	@Test
	void edoc409_theEngineShutDownWithAnOpenDocument() throws Exception {
		editAll();
		engine.dispose();

		reopen(folder);

		assertEquals(List.of("Uno", "Three", "Four"), titles(doc));
	}

	@Test
	void edoc409_noFolderNoFile() throws Exception {
		engine.dispose();
		File[] before = temp.toFile().listFiles();
		doc = newEngine().open(doc.getURI(), options("sam", null), null);
		editAll();
		Thread.sleep(2500);
		assertEquals(before.length, temp.toFile().listFiles().length);
		doc.save(null, null);
	}

	@Test
	void edoc409_aFolderThatCannotBeUsedStopsNothing() throws Exception {
		engine.dispose();
		Path file = Files.writeString(temp.resolve("file"), "not a folder");
		doc = newEngine().open(doc.getURI(), options("sam", file), null);
		EDocumentAttachment value = doc.getAttachments().create(new ByteArrayInputStream(new byte[3]), "image/png", "a");
		edit(() -> issue(0).eSet(Tracker.SCREENSHOT, value));
		Thread.sleep(2500);
		doc.save(null, null);
		assertEquals("not a folder", Files.readString(file));
	}

	@Test
	void edoc409_onlyTheUserCanReadTheFolder() throws Exception {
		editAll();
		awaitWritten();
		FileStore store = Files.getFileStore(folder);
		if (store.supportsFileAttributeView(PosixFileAttributeView.class)) {
			assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(folder)));
			assertEquals("rwx------", PosixFilePermissions
					.toString(Files.getPosixFilePermissions(files(folder).get(0).getParent())));
		}
	}
}
