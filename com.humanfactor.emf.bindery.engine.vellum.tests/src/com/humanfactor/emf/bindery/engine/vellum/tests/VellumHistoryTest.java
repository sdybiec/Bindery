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

import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.NAME;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.TITLE;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.add;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.issue;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.issues;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.name;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.set;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.signedIn;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.titles;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.RemoveCommand;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.repository.launch.ServerLauncher;

/**
 * Version history of Vellum documents (ON-06, OFF-05; 02-engines.md, Vellum engine, History), against a Vellum
 * server started in process, which asks for a sign-in. Most tests make a project with three versions: the one New
 * shared, a tracker "Orders" with an issue "One"; "Renamed", which renames the tracker to "Sales"; and "Added Two",
 * which adds an issue "Two".
 */
class VellumHistoryTest {

	static ServerLauncher.Node server;

	@TempDir
	Path dir;

	EDocumentEngines engines;
	VellumDocumentEngine engine;
	/** Another user: its own engine and local workspace. */
	VellumDocumentEngine other;
	String project;
	private final List<String> compared = new ArrayList<>();

	@BeforeAll
	static void startServer() {
		server = ServerLauncher.launch(new ServerLauncher.Config(0, 0, -1, null, null, null, Map.of("admin", "admin"),
				Set.of("admin"), ServerLauncher.Config.Auth.memory(), null, null, 5, 4, null, null, null, null, null,
				null, 10, ServerLauncher.Config.Tuning.none()));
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

	@Test
	void on06_off05_commitsAreListedNewestFirstWithTheirTimesUsersAndComments() throws Exception {
		Instant before = Instant.now().minusSeconds(60);
		VellumDocument document = withThreeVersions();
		List<EDocumentCommit> commits = document.getHistory().getCommits(null);

		assertEquals(List.of("Added Two", "Renamed", "Created by Bindery"), comments(commits));
		for (EDocumentCommit commit : commits) {
			assertEquals("admin", commit.user(), "the user name Bindery signed in with");
			assertTrue(commit.time().isAfter(before), "the commit time Vellum recorded: " + commit.time());
		}
		assertFalse(commits.get(0).time().isBefore(commits.get(1).time()));
		assertFalse(commits.get(1).time().isBefore(commits.get(2).time()));
		assertEquals(3, commits.stream().map(EDocumentCommit::id).distinct().count());
	}

	@Test
	void on06_aCommitWithoutACommentRecordsBinderysDefault() throws Exception {
		VellumDocument document = create();
		set(document, document.getRoot(), NAME, "Sales");
		document.commit(null, null);
		assertEquals("Committed by Bindery", document.getHistory().getCommits(null).get(0).comment());
	}

	@Test
	void on06_off05_anotherUsersCommitsAreListedOnceUpdateBringsThemIn() throws Exception {
		VellumDocument mine = withThreeVersions();
		VellumDocument theirs = (VellumDocument) other.open(uri(), signedIn(), null);
		add(theirs, issue("Three"));
		theirs.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Added Three"), null);

		assertEquals(List.of("Added Two", "Renamed", "Created by Bindery"),
				comments(mine.getHistory().getCommits(null)), "up to the version the local copy is based on");
		mine.update(null, null);
		assertEquals(List.of("Added Three", "Added Two", "Renamed", "Created by Bindery"),
				comments(mine.getHistory().getCommits(null)));
	}

	@Test
	void on06_commitsOfAnElementAreThoseThatAddedOrChangedIt() throws Exception {
		VellumDocument document = withThreeVersions();
		EDocumentHistory history = document.getHistory();

		assertEquals(List.of("Created by Bindery"), comments(history.getCommits(issueTitled(document, "One"), null)));
		assertEquals(List.of("Added Two"), comments(history.getCommits(issueTitled(document, "Two"), null)));
		assertEquals(List.of("Added Two", "Renamed", "Created by Bindery"),
				comments(history.getCommits(document.getRoot(), null)), "adding an issue changes the tracker");

		EObject pending = issue("Pending");
		add(document, pending);
		assertEquals(List.of(), history.getCommits(pending, null), "no commit holds an uncommitted element");
		assertEquals(List.of(), history.getCommits(issue("Elsewhere"), null));
	}

	@Test
	void on06_changedAreTheDocumentsElementsTheCommitAddedOrChangedAsTheyAreNow() throws Exception {
		VellumDocument document = withThreeVersions();
		EDocumentHistory history = document.getHistory();
		List<EDocumentCommit> commits = history.getCommits(null);
		EObject one = issueTitled(document, "One");
		EObject two = issueTitled(document, "Two");

		List<EObject> added = history.getChanged(commits.get(0), null);
		assertTrue(added.contains(two), added.toString());
		assertTrue(added.contains(document.getRoot()), added.toString());
		assertFalse(added.contains(one));
		assertEquals(List.of(document.getRoot()), history.getChanged(commits.get(1), null));
		List<EObject> shared = history.getChanged(commits.get(2), null);
		assertTrue(shared.contains(document.getRoot()) && shared.contains(one), shared.toString());
		assertFalse(shared.contains(two), "Two came later");

		VellumDocumentEngineTest.execute(document,
				RemoveCommand.create(document.getEditingDomain(), document.getRoot(), VellumDocumentEngineTest.ISSUES, two));
		document.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Removed Two"), null);
		assertEquals(List.of(document.getRoot()), history.getChanged(commits.get(0), null),
				"elements deleted since are left out");
		EDocumentCommit foreign = new EDocumentCommit("no-such-version", Instant.now(), "", "");
		assertThrows(IllegalArgumentException.class, () -> history.getChanged(foreign, null));
	}

	@Test
	void on06_openShowsTheModelAsTheCommitLeftItReadOnly() throws Exception {
		VellumDocument document = withThreeVersions();
		List<String> workspaceBefore = files(dir.resolve("mine"));
		List<EDocumentCommit> commits = document.getHistory().getCommits(null);

		EDocument renamed = document.getHistory().open(commits.get(1), null, null);
		try {
			assertNotSame(document, renamed);
			assertEquals(document.getURI(), renamed.getURI());
			assertTrue(renamed.isReadOnly());
			assertEquals("Sales", name(renamed));
			assertEquals(List.of("One"), titles(renamed));
			assertEquals(EDocumentError.READ_ONLY,
					assertThrows(EDocumentException.class, () -> renamed.save(null, null)).getError());
			assertEquals(EDocumentError.READ_ONLY,
					assertThrows(EDocumentException.class, () -> ((VellumDocument) renamed).commit(null, null))
							.getError());
			assertSame(document, engine.open(document.getURI(), signedIn(), null),
					"Open of the URI still returns the document as it is now (EDOC-105)");
			assertEquals(List.of("Renamed", "Created by Bindery"), comments(renamed.getHistory().getCommits(null)),
					"its history stops at its commit");
			((VellumDocument) renamed).update(null, null);
			assertEquals(List.of("One"), titles(renamed), "Update leaves it at its commit");
			assertFalse(((VellumDocument) renamed).isOutOfDate());
			assertEquals(workspaceBefore, files(dir.resolve("mine")), "the past version is not a local copy");
		} finally {
			renamed.close(UnsavedChanges.DISCARD, null, null);
		}
		assertFalse(renamed.isOpen());
		assertNull(renamed.getHistory());

		EDocument first = document.getHistory().open(commits.get(2), signedIn(), null);
		assertEquals("Orders", name(first));
		first.close(UnsavedChanges.DISCARD, null, null);
		assertEquals("Sales", name(document), "the document is as it was");
		assertEquals(List.of("One", "Two"), titles(document));
		assertTrue(document.isOpen());
		assertSame(document, engine.open(document.getURI(), signedIn(), null), "closing a past version leaves it open");
	}

	@Test
	void on06_counterpartsMatchElementsAcrossVersions() throws Exception {
		VellumDocument document = withThreeVersions();
		EDocumentHistory history = document.getHistory();
		EDocument past = history.open(history.getCommits(null).get(1), null, null);
		try {
			EObject pastOne = issues(past.getRoot()).get(0);
			EObject one = issueTitled(document, "One");
			assertSame(one, history.getCounterpart(pastOne, document));
			assertSame(pastOne, history.getCounterpart(one, past));
			assertSame(past.getRoot(), history.getCounterpart(document.getRoot(), past));
			assertSame(one, history.getCounterpart(one, document));
			assertNull(history.getCounterpart(issueTitled(document, "Two"), past), "Two came later");
			assertNull(history.getCounterpart(issue("Elsewhere"), past));

			project = project + "-other";
			EDocument another = engine.create(uri(), tracker("Another", "One"), signedIn(), null);
			assertNull(history.getCounterpart(one, another), "another project is another model");
		} finally {
			past.close(UnsavedChanges.DISCARD, null, null);
		}
	}

	@Test
	void on06_aPastVersionComparesWithNow() throws Exception {
		VellumDocument vellumDocument = withThreeVersions();
		EObject element = issueTitled(vellumDocument, "Two"); // added by the newest version
		Monitor monitor = new BasicMonitor();
		// docs:start vellum-history
		EDocumentHistory history = vellumDocument.getHistory();
		if (history != null) {
			EDocumentCommit previous = history.getCommits(monitor).get(1);
			EDocument then = history.open(previous, Map.of(), monitor);
			try {
				EObject before = history.getCounterpart(element, then); // null if it didn't exist yet
				compare(before, element);
			} finally {
				then.close(EDocument.UnsavedChanges.DISCARD, Map.of(), monitor);
			}
		}
		// docs:end vellum-history
		assertEquals(List.of("none -> Two"), compared);
	}

	@Test
	void on06_off05_aDocumentNeverSharedHasNoHistory() throws Exception {
		Map<String, Object> local = new HashMap<>(signedIn());
		local.put(VellumDocumentEngine.OPTION_SHARE_ON_NEW, false);
		VellumDocument document = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), local, null);
		assertNull(document.getHistory(), "the server holds no versions of it");

		document.share(signedIn(), null);
		assertNotNull(document.getHistory());
		assertEquals(List.of("Shared by Bindery"), comments(document.getHistory().getCommits(null)));

		document.close(UnsavedChanges.SAVE, null, null);
		assertNull(document.getHistory(), "a closed document has none");
	}

	@Test
	void on06_off05_withoutTheServerHistoryFailsWithEdoc601() throws Exception {
		withThreeVersions().close(UnsavedChanges.DISCARD, null, null);
		int dead = VellumDocumentEngineTest.freePort();
		VellumDocumentEngine offline = new VellumDocumentEngine(() -> engines,
				name -> VellumDocumentEngine.HTTP.connect("localhost:" + dead), () -> dir.resolve("mine"));
		try {
			EDocument document = offline.open(uri(), signedIn(), null);
			EDocumentHistory history = document.getHistory();
			assertNotNull(history, "a shared document opened offline has history, which needs the server");
			assertEquals(EDocumentError.SERVER_UNREACHABLE,
					assertThrows(EDocumentException.class, () -> history.getCommits(null)).getError());
			assertEquals(EDocumentError.SERVER_UNREACHABLE,
					assertThrows(EDocumentException.class, () -> history.getCommits(document.getRoot(), null))
							.getError());
			EDocumentCommit commit = new EDocumentCommit("any", Instant.now(), "", "");
			assertEquals(EDocumentError.SERVER_UNREACHABLE,
					assertThrows(EDocumentException.class, () -> history.open(commit, null, null)).getError());
			assertEquals(List.of("One", "Two"), titles(document), "the local copy is as it was");
		} finally {
			offline.dispose();
		}
		EDocument online = engine.open(uri(), signedIn(), null);
		assertEquals(3, online.getHistory().getCommits(null).size());
	}

	// --- Helpers ---

	private void compare(EObject before, EObject now) {
		compared.add((before == null ? "none" : (String) before.eGet(TITLE)) + " -> " + now.eGet(TITLE));
	}

	private URI uri() {
		return URI.createURI("vellum://localhost:" + server.repositoryPort() + "/" + project + "/" + project);
	}

	private VellumDocument create() throws EDocumentException {
		return (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
	}

	/** @return a shared document with three versions: as New shared it, "Renamed" and "Added Two" */
	private VellumDocument withThreeVersions() throws Exception {
		VellumDocument document = create();
		set(document, document.getRoot(), NAME, "Sales");
		document.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Renamed"), null);
		add(document, issue("Two"));
		document.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Added Two"), null);
		return document;
	}

	private static EObject issueTitled(EDocument document, String title) {
		return issues(document.getRoot()).stream().filter(i -> title.equals(i.eGet(TITLE))).findFirst().orElseThrow();
	}

	private static List<String> comments(List<EDocumentCommit> commits) {
		return commits.stream().map(EDocumentCommit::comment).toList();
	}

	/** @return the files under {@code folder} with their sizes, to see that nothing was written there */
	private static List<String> files(Path folder) throws IOException {
		try (Stream<Path> walk = Files.walk(folder)) {
			return walk.filter(Files::isRegularFile).map(p -> {
				try {
					return folder.relativize(p) + " " + Files.size(p) + " " + Files.getLastModifiedTime(p);
				} catch (IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			}).sorted().toList();
		}
	}
}
