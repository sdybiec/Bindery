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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentBranches;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** History, commit comments and branches of a shared document (ON-06). */
class CdoHistoryTest {

	CdoTestServer server;
	EDocumentEngines engines;
	/** Sam's client. */
	CdoDocumentEngine engine;
	/** Dana's client. */
	CdoDocumentEngine other;
	URI uri;

	@BeforeEach
	void setUp() {
		server = new CdoTestServer(Map.of("sam", "secret", "dana", "secret"), true, "repo");
		engines = new EDocumentEngines();
		engine = CdoTestServer.engine(engines);
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		uri = server.uri("repo/Orders.tracker");
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
		server.close();
	}

	/** Sam's document with issues One and Two. */
	EDocument created() throws Exception {
		return engine.create(uri, Tracker.newTracker("Orders", "One", "Two"), as("sam"), null);
	}

	static EObject issue(EDocument doc, int index) {
		return Tracker.issues(doc.getRoot()).get(index);
	}

	static List<Object> titles(EDocument doc) {
		return Tracker.issues(doc.getRoot()).stream().map(issue -> issue.eGet(Tracker.TITLE)).toList();
	}

	/** @return the titles on main as committed, read by a third client */
	List<Object> committed() throws Exception {
		CdoDocumentEngine third = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		try {
			return titles(third.open(uri, as("dana"), null));
		} finally {
			third.dispose();
		}
	}

	static Map<String, Object> comment(String text) {
		return Map.of(EDocument.OPTION_COMMIT_COMMENT, text);
	}

	static Map<String, Object> on(String user, String branch) {
		Map<String, Object> options = new HashMap<>(as(user));
		options.put(EDocument.OPTION_BRANCH, branch);
		return options;
	}

	/** Records the listener events a document fires. */
	static List<String> events(EDocument doc) {
		List<String> events = new CopyOnWriteArrayList<>();
		doc.addListener(new EDocumentListener() {
			@Override
			public void updating(EDocument document) {
				events.add("updating");
			}

			@Override
			public void updated(EDocument document) {
				events.add("updated");
			}
		});
		return events;
	}

	// --- History (ON-06) ---

	@Test
	void on06_commitsAreListedNewestFirstWithTheirUserAndComment() throws Exception {
		EDocument mine = created();
		set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(comment("Rename One"), null);
		EDocument theirs = other.open(uri, as("dana"), null);
		set(theirs, issue(theirs, 1), Tracker.TITLE, "Dos");
		theirs.save(Map.of(), null);

		List<EDocumentCommit> commits = mine.getHistory().getCommits(null);

		assertEquals(3, commits.size(), commits.toString());
		assertEquals("dana", commits.get(0).user());
		assertEquals("", commits.get(0).comment());
		assertEquals("sam", commits.get(1).user());
		assertEquals("Rename One", commits.get(1).comment());
		assertEquals("sam", commits.get(2).user());
		assertTrue(commits.get(0).time().isAfter(commits.get(1).time()));
		assertTrue(commits.get(1).time().isAfter(commits.get(2).time()));
	}

	@Test
	void on06_commitsOfOtherDocumentsAreLeftOut() throws Exception {
		EDocument mine = created();
		EDocument elsewhere = engine.create(server.uri("repo/Returns.tracker"), Tracker.newTracker("Returns", "A"),
				as("sam"), null);
		set(elsewhere, issue(elsewhere, 0), Tracker.TITLE, "B");
		elsewhere.save(Map.of(), null);

		assertEquals(1, mine.getHistory().getCommits(null).size());
		assertEquals(2, elsewhere.getHistory().getCommits(null).size());
	}

	@Test
	void on06_anElementsCommitsAreThoseThatAddedOrChangedIt() throws Exception {
		EDocument mine = created();
		set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(comment("Rename One"), null);
		set(mine, issue(mine, 1), Tracker.TITLE, "Dos");
		mine.save(comment("Rename Two"), null);

		EDocumentHistory history = mine.getHistory();
		List<String> one = history.getCommits(issue(mine, 0), null).stream().map(EDocumentCommit::comment).toList();
		List<String> two = history.getCommits(issue(mine, 1), null).stream().map(EDocumentCommit::comment).toList();

		assertEquals(List.of("Rename One", ""), one);
		assertEquals(List.of("Rename Two", ""), two);
	}

	@Test
	void on06_changedGivesTheCommitsElementsAsTheyAreNow() throws Exception {
		EDocument mine = created();
		set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(comment("Rename One"), null);
		set(mine, issue(mine, 0), Tracker.TITLE, "Eins");
		mine.save(Map.of(), null);

		EDocumentCommit rename = mine.getHistory().getCommits(null).get(1);
		List<EObject> changed = mine.getHistory().getChanged(rename, null);

		assertEquals(1, changed.size(), changed.toString());
		assertSame(issue(mine, 0), changed.get(0));
		assertEquals("Eins", changed.get(0).eGet(Tracker.TITLE));
	}

	@Test
	void on06_changedLeavesOutElementsDeletedSince() throws Exception {
		EDocument mine = created();
		set(mine, issue(mine, 1), Tracker.TITLE, "Dos");
		mine.save(Map.of(), null);
		EcoreUtil.remove(issue(mine, 1));
		mine.save(Map.of(), null);

		EDocumentCommit rename = mine.getHistory().getCommits(null).get(1);

		assertEquals(List.of(), mine.getHistory().getChanged(rename, null));
	}

	@Test
	void on06_aPastCommitOpensReadOnlyAsItLeftTheModel() throws Exception {
		EDocument mine = created();
		set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(Map.of(), null);
		EDocumentCommit first = mine.getHistory().getCommits(null).get(1);

		EDocument past = mine.getHistory().open(first, as("sam"), null);
		try {
			assertEquals(List.of("One", "Two"), titles(past));
			assertTrue(past.isReadOnly());
			assertNull(past.getBranches());
			// Its history stops at its commit.
			assertEquals(1, past.getHistory().getCommits(null).size());
			// Open still returns the document as it is now (EDOC-105).
			assertSame(mine, engine.open(uri, as("sam"), null));
		} finally {
			past.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		}
		assertTrue(mine.isOpen());
		assertEquals(List.of("Uno", "Two"), titles(mine));
	}

	@Test
	void on06_counterpartsMatchElementsAcrossTimes() throws Exception {
		EDocument mine = created();
		set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(Map.of(), null);
		EDocumentHistory history = mine.getHistory();
		EDocument past = history.open(history.getCommits(null).get(1), as("sam"), null);
		try {
			EObject then = history.getCounterpart(issue(mine, 0), past);
			assertSame(issue(past, 0), then);
			assertEquals("One", then.eGet(Tracker.TITLE));
			assertSame(issue(mine, 0), history.getCounterpart(then, mine));
			assertSame(issue(mine, 1), history.getCounterpart(issue(mine, 1), mine));

			EObject added = Tracker.newTracker("x", "Three").eContents().get(0);
			Tracker.issues(mine.getRoot()).add(EcoreUtil.copy(added));
			assertNull(history.getCounterpart(issue(mine, 2), past), "not committed yet");
		} finally {
			past.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		}
	}

	@Test
	void on06_aRepositoryWithoutHistoryHasNoHistoryOrBranches() throws Exception {
		CdoTestServer plain = new CdoTestServer(Map.of("sam", "secret"), "plain");
		try {
			EDocument doc = engine.create(plain.uri("plain/Orders.tracker"), Tracker.newTracker("Orders", "One"),
					as("sam"), null);
			assertNull(doc.getHistory());
			assertNull(doc.getBranches());
		} finally {
			plain.close();
		}
	}

	// --- Branches (ON-06) ---

	@Test
	void on06_branchesAreCreatedUnderTheDocumentsBranchAndListedFromMain() throws Exception {
		EDocument mine = created();
		EDocumentBranches branches = mine.getBranches();

		assertEquals(EDocumentBranches.MAIN, branches.getBranch());
		assertEquals("MAIN/release", branches.createBranch("release", null, null));
		assertEquals("MAIN/feature", branches.createBranch("feature", null, null));

		assertEquals(List.of("MAIN", "MAIN/feature", "MAIN/release"), branches.getBranches(null));
		assertEquals(EDocumentBranches.MAIN, branches.getBranch(), "the document stays on its branch");
	}

	@Test
	void edoc107_aBranchNameCanBeUsedOnceUnderABranch() throws Exception {
		EDocument mine = created();
		mine.getBranches().createBranch("feature", null, null);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> mine.getBranches().createBranch("feature", null, null));

		assertEquals(EDocumentError.BRANCH_EXISTS, e.getError());
	}

	@Test
	void on06_aDocumentOpensOnTheBranchItsOptionNames() throws Exception {
		EDocument mine = created();
		mine.getBranches().createBranch("feature", null, null);

		EDocument theirs = other.open(uri, on("dana", "MAIN/feature"), null);
		set(theirs, issue(theirs, 0), Tracker.TITLE, "Feature One");
		theirs.save(Map.of(), null);

		assertEquals("MAIN/feature", theirs.getBranches().getBranch());
		assertEquals(List.of("Feature One", "Two"), titles(theirs));
		assertEquals(List.of("One", "Two"), titles(mine), "main doesn't change");
	}

	@Test
	void edoc106_openingOnABranchThatDoesntExistFails() throws Exception {
		created();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> other.open(uri, on("dana", "MAIN/nothing"), null));

		assertEquals(EDocumentError.BRANCH_NOT_FOUND, e.getError());
	}

	@Test
	void on06_aBranchFromACommitStartsAsThatCommitLeftTheModel() throws Exception {
		EDocument mine = created();
		set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(Map.of(), null);
		EDocumentCommit first = mine.getHistory().getCommits(null).get(1);

		assertEquals("MAIN/fix", mine.getBranches().createBranch("fix", first, null));
		EDocument fix = other.open(uri, on("dana", "MAIN/fix"), null);

		assertEquals(List.of("One", "Two"), titles(fix));
	}

	@Test
	void on06_aBranchsHistoryIncludesTheCommitsBeforeItWasCreated() throws Exception {
		EDocument mine = created();
		set(mine, issue(mine, 0), Tracker.TITLE, "Uno");
		mine.save(comment("On main"), null);
		mine.getBranches().createBranch("feature", null, null);
		set(mine, issue(mine, 0), Tracker.TITLE, "Eins");
		mine.save(comment("On main, later"), null);
		EDocument theirs = other.open(uri, on("dana", "MAIN/feature"), null);
		set(theirs, issue(theirs, 1), Tracker.TITLE, "Dos");
		theirs.save(comment("On feature"), null);

		List<String> comments = theirs.getHistory().getCommits(null).stream().map(EDocumentCommit::comment).toList();

		assertEquals(List.of("On feature", "On main", ""), comments);
	}

	@Test
	void on06_switchingShowsTheOtherBranchBetweenUpdatingAndUpdated() throws Exception {
		EDocument mine = created();
		mine.getBranches().createBranch("feature", null, null);
		EDocument theirs = other.open(uri, on("dana", "MAIN/feature"), null);
		set(theirs, issue(theirs, 0), Tracker.TITLE, "Feature One");
		theirs.save(Map.of(), null);
		List<String> events = events(mine);

		mine.getBranches().switchTo("MAIN/feature", null);

		assertEquals("MAIN/feature", mine.getBranches().getBranch());
		assertEquals(List.of("Feature One", "Two"), titles(mine));
		assertEquals(List.of("updating", "updated"), events);
		assertFalse(mine.getEditingDomain().getCommandStack().canUndo());

		mine.getBranches().switchTo(EDocumentBranches.MAIN, null);
		assertEquals(List.of("One", "Two"), titles(mine));
	}

	@Test
	void on06_switchingWithUncommittedChangesIsRefused() throws Exception {
		EDocument mine = created();
		mine.getBranches().createBranch("feature", null, null);
		set(mine, issue(mine, 0), Tracker.TITLE, "Uno");

		assertThrows(IllegalStateException.class, () -> mine.getBranches().switchTo("MAIN/feature", null));
		assertEquals(EDocumentBranches.MAIN, mine.getBranches().getBranch());
	}

	@Test
	void edoc106_switchingToABranchThatDoesntExistLeavesTheDocumentWhereItWas() throws Exception {
		EDocument mine = created();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> mine.getBranches().switchTo("MAIN/nothing", null));

		assertEquals(EDocumentError.BRANCH_NOT_FOUND, e.getError());
		assertEquals(EDocumentBranches.MAIN, mine.getBranches().getBranch());
		assertEquals(List.of("One", "Two"), titles(mine));
	}

	// --- Merging (ON-06, SH-09) ---

	/** Sam's document on main, with Dana's change to issue {@code index} committed on MAIN/feature. */
	EDocument withFeatureChange(int index, String title) throws Exception {
		EDocument mine = created();
		mine.getBranches().createBranch("feature", null, null);
		EDocument theirs = other.open(uri, on("dana", "MAIN/feature"), null);
		set(theirs, issue(theirs, index), Tracker.TITLE, title);
		theirs.save(Map.of(), null);
		return mine;
	}

	@Test
	void on06_aMergeTakesChangesMadeOnOneBranchOnlyForTheUserToCommit() throws Exception {
		EDocument mine = withFeatureChange(1, "Feature Two");
		set(mine, issue(mine, 0), Tracker.TITLE, "Main One");
		mine.save(Map.of(), null);
		List<String> events = events(mine);

		mine.getBranches().merge("MAIN/feature", null);

		assertEquals(List.of("Main One", "Feature Two"), titles(mine));
		assertEquals(List.of("updating", "updated"), events);
		assertTrue(mine.isSaveNeeded());
		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		mine.save(comment("Merge feature"), null);
		assertEquals(List.of("Main One", "Feature Two"), committed());
		List<EDocumentCommit> commits = mine.getHistory().getCommits(null);
		assertTrue(commits.get(0).isMerge());
		assertFalse(commits.get(1).isMerge());
		mine.getBranches().switchTo("MAIN/feature", null);
		String branch = mine.getHistory().getCommits(null).get(0).id();
		assertEquals(branch.substring(0, branch.indexOf(':')),
				commits.get(0).mergedFrom().substring(0, commits.get(0).mergedFrom().indexOf(':')), "the branch merged");
	}

	@Test
	void on06_whereBothBranchesChangedAFeatureThisBranchsValueIsKeptAndReported() throws Exception {
		EDocument mine = withFeatureChange(0, "Feature One");
		set(mine, issue(mine, 0), Tracker.TITLE, "Main One");
		mine.save(Map.of(), null);

		mine.getBranches().merge("MAIN/feature", null);

		assertEquals("Main One", issue(mine, 0).eGet(Tracker.TITLE));
		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size(), conflicts.toString());
		EDocumentConflict conflict = conflicts.get(0);
		assertSame(issue(mine, 0), conflict.element());
		assertFalse(conflict.deleted());
		assertEquals(1, conflict.features().size());
		assertEquals(Tracker.TITLE, conflict.features().get(0).feature());
		assertEquals("Main One", conflict.features().get(0).mine());
		assertEquals("Feature One", conflict.features().get(0).theirs());
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(issue(mine, 0)));
	}

	@Test
	void sh09_keepingTheirsAfterAMergeTakesTheMergedBranchsValue() throws Exception {
		EDocument mine = withFeatureChange(0, "Feature One");
		set(mine, issue(mine, 0), Tracker.TITLE, "Main One");
		mine.save(Map.of(), null);
		mine.getBranches().merge("MAIN/feature", null);

		mine.getConflicts().resolve(Map.of(issue(mine, 0), Resolution.KEEP_THEIRS), null);

		assertEquals("Feature One", issue(mine, 0).eGet(Tracker.TITLE));
		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		assertTrue(mine.isSaveNeeded());
		mine.save(Map.of(), null);
		assertEquals(List.of("Feature One", "Two"), committed());
	}

	@Test
	void sh09_committingAMergeKeepsThisBranchsValueOfOpenConflicts() throws Exception {
		EDocument mine = withFeatureChange(0, "Feature One");
		set(mine, issue(mine, 0), Tracker.TITLE, "Main One");
		mine.save(Map.of(), null);
		mine.getBranches().merge("MAIN/feature", null);

		mine.save(Map.of(), null);

		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		assertEquals(EDocumentObjectState.CLEAN, mine.getObjectState(issue(mine, 0)));
		assertEquals("Main One", issue(mine, 0).eGet(Tracker.TITLE));
	}

	@Test
	void on06_rollingBackDiscardsTheMerge() throws Exception {
		EDocument mine = withFeatureChange(1, "Feature Two");
		mine.getBranches().merge("MAIN/feature", null);
		assertEquals(List.of("One", "Feature Two"), titles(mine));

		((com.humanfactor.emf.bindery.engine.cdo.CdoDocument) mine).rollback();

		assertEquals(List.of("One", "Two"), titles(mine));
		assertFalse(mine.isSaveNeeded());
		assertTrue(mine.getConflicts().getConflicts().isEmpty());
	}

	@Test
	void on06_anElementTheMergedBranchDeletedIsReportedAndCanBeKept() throws Exception {
		EDocument mine = created();
		mine.getBranches().createBranch("feature", null, null);
		EDocument theirs = other.open(uri, on("dana", "MAIN/feature"), null);
		EcoreUtil.remove(issue(theirs, 1));
		theirs.save(Map.of(), null);
		set(mine, issue(mine, 1), Tracker.TITLE, "Main Two");
		mine.save(Map.of(), null);

		mine.getBranches().merge("MAIN/feature", null);

		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size(), conflicts.toString());
		assertTrue(conflicts.get(0).deleted());
		assertSame(issue(mine, 1), conflicts.get(0).element());

		mine.getConflicts().resolve(Map.of(issue(mine, 1), Resolution.KEEP_MINE), null);

		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		assertEquals(List.of("One", "Main Two"), titles(mine));
	}

	@Test
	void on06_keepingTheirsDeletesAnElementTheMergedBranchDeleted() throws Exception {
		EDocument mine = created();
		mine.getBranches().createBranch("feature", null, null);
		EDocument theirs = other.open(uri, on("dana", "MAIN/feature"), null);
		EcoreUtil.remove(issue(theirs, 1));
		theirs.save(Map.of(), null);
		set(mine, issue(mine, 1), Tracker.TITLE, "Main Two");
		mine.save(Map.of(), null);
		mine.getBranches().merge("MAIN/feature", null);

		mine.getConflicts().resolve(Map.of(issue(mine, 1), Resolution.KEEP_THEIRS), null);

		assertEquals(List.of("One"), titles(mine));
		mine.save(Map.of(), null);
		assertEquals(List.of("One"), committed());
	}

	@Test
	void edoc106_mergingABranchThatDoesntExistFails() throws Exception {
		EDocument mine = created();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> mine.getBranches().merge("MAIN/nothing", null));

		assertEquals(EDocumentError.BRANCH_NOT_FOUND, e.getError());
		assertNotNull(mine.getRoot());
	}
}
