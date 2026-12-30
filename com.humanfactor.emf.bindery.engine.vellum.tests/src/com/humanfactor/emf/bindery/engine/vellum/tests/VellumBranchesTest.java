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
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.SCREENSHOT;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.TITLE;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.add;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.bytes;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.issue;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.issues;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.name;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.set;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.signedIn;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.text;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.titles;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.tracker;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.with;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentBranches;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;

/**
 * Branches of Vellum documents (ON-06; 02-engines.md, Vellum engine, Branches), against a Vellum server started in
 * process. Each test starts with a shared tracker "Orders" with an issue "One", on {@code trunk}.
 */
class VellumBranchesTest {

	private static final String TRUNK = "trunk";
	private static final String DRAFT = "draft";

	@TempDir
	Path dir;

	private EDocumentEngines engines;
	private VellumDocumentEngine engine;
	/** Another user: its own engine and local workspace. */
	private VellumDocumentEngine other;
	private String project;
	private VellumDocument document;

	@BeforeAll
	static void startServer() throws Exception {
		VellumDocumentEngineTest.startServer();
	}

	@AfterAll
	static void stopServer() throws Exception {
		VellumDocumentEngineTest.stopServer();
	}

	@BeforeEach
	void setUp(TestInfo test) throws Exception {
		engines = new EDocumentEngines();
		engine = engine("mine");
		other = engine("theirs");
		engines.register(engine, "vellum");
		project = "b-" + test.getTestMethod().orElseThrow().getName().replaceAll("[^A-Za-z0-9]", "-").toLowerCase();
		document = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
	}

	// --- Listing and creating ---

	@Test
	void on06_aNewProjectIsOnTrunk() throws Exception {
		EDocumentBranches branches = document.getBranches();
		assertEquals(TRUNK, branches.getBranch());
		assertEquals(List.of(TRUNK), branches.getBranches(null));
		assertTrue(branches.isKeptPerBranch());
	}

	@Test
	void on06_aNewBranchStartsAtTheVersionTheCopyHasAndTheDocumentStays() throws Exception {
		EDocumentBranches branches = document.getBranches();
		add(document, issue("Uncommitted"));
		assertEquals(DRAFT, branches.createBranch(DRAFT, null, null));
		assertEquals("a branch/of 2.0 é", branches.createBranch("a branch/of 2.0 é", null, null));

		assertEquals(TRUNK, branches.getBranch());
		assertEquals(List.of(TRUNK, "a branch/of 2.0 é", DRAFT), branches.getBranches(null));
		branches.switchTo("a branch/of 2.0 é", null);
		assertEquals(List.of("One"), titles(document), "uncommitted changes stay on the branch they were made on");
		commit("On the odd branch", "Odd");
		assertEquals(List.of("One", "Odd"), titles(theirs("a branch/of 2.0 é")));
	}

	@Test
	void on06_aBranchCanStartAtAPastCommit() throws Exception {
		commit("Two", "Two");
		List<EDocumentCommit> commits = document.getHistory().getCommits(null);
		document.getBranches().createBranch(DRAFT, commits.get(1), null);
		document.getBranches().switchTo(DRAFT, null);
		assertEquals(List.of("One"), titles(document));

		EDocumentCommit foreign = new EDocumentCommit("no-such-version", java.time.Instant.now(), "", "");
		assertThrows(IllegalArgumentException.class, () -> document.getBranches().createBranch("x", foreign, null));
	}

	@Test
	void edoc107_aNameTheProjectHasIsRefused() throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> document.getBranches().createBranch(DRAFT, null, null));
		assertEquals(EDocumentError.BRANCH_EXISTS, e.getError());
		assertTrue(e.getMessage().contains("already has a branch named draft"), e.getMessage());
		assertEquals(EDocumentError.BRANCH_EXISTS, failure(() -> document.getBranches().createBranch(TRUNK, null, null)));
		assertThrows(IllegalArgumentException.class, () -> document.getBranches().createBranch(" ", null, null));
	}

	// --- Switching ---

	@Test
	void on06_eachBranchKeepsItsOwnUncommittedChanges() throws Exception {
		EDocumentBranches branches = document.getBranches();
		branches.createBranch(DRAFT, null, null);
		List<String> heard = listen();
		add(document, issue("On trunk")); // not even saved
		EObject before = document.getRoot();

		branches.switchTo(DRAFT, null);
		assertEquals(DRAFT, branches.getBranch());
		assertEquals(List.of("saved", "updated"), heard);
		assertNotSame(before, document.getRoot());
		assertSame(document.getRootResource(), document.getEditingDomain().getResourceSet().getResources().get(0));
		assertEquals(List.of("One"), titles(document));
		assertFalse(document.isCommitNeeded());
		assertFalse(document.isSaveNeeded());
		assertFalse(document.getEditingDomain().getCommandStack().canUndo());
		assertSame(document, engine.open(uri(), signedIn(), null), "EDOC-105: still the open document");
		add(document, issue("On draft"));

		branches.switchTo(TRUNK, null);
		assertEquals(List.of("One", "On trunk"), titles(document));
		assertTrue(document.isCommitNeeded());
		assertEquals(EDocumentObjectState.NEW, document.getObjectState(issues(document.getRoot()).get(1)));
		document.commit(null, null);

		branches.switchTo(DRAFT, null);
		assertEquals(List.of("One", "On draft"), titles(document));
		document.commit(null, null);
		assertEquals(List.of("One", "On trunk"), titles(theirs(TRUNK)));
		other.dispose();
		assertEquals(List.of("One", "On draft"), titles(theirs(DRAFT)));

		heard.clear();
		branches.switchTo(DRAFT, null);
		assertEquals(List.of(), heard, "it is on the branch already");
	}

	@Test
	void on06_openTakesABranchAndItsCopySurvivesAClose() throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		document.getBranches().switchTo(DRAFT, null);
		add(document, issue("Draft"));
		document.close(UnsavedChanges.SAVE, null, null);

		EDocument trunk = engine.open(uri(), signedIn(), null);
		assertEquals(TRUNK, trunk.getBranches().getBranch(), "without the option, on the first branch");
		assertEquals(List.of("One"), titles(trunk));
		trunk.close(UnsavedChanges.DISCARD, null, null);

		VellumDocument draft = (VellumDocument) engine.open(uri(), with(signedIn(), EDocument.OPTION_BRANCH, DRAFT), null);
		assertEquals(DRAFT, draft.getBranches().getBranch());
		assertEquals(List.of("One", "Draft"), titles(draft));
		assertTrue(draft.isCommitNeeded());
	}

	@Test
	void edoc106_aBranchTheProjectHasNotIsRefusedAndTheDocumentStays() throws Exception {
		add(document, issue("Mine"));
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> document.getBranches().switchTo("nowhere", null));
		assertEquals(EDocumentError.BRANCH_NOT_FOUND, e.getError());
		assertTrue(e.getMessage().contains("Branch nowhere of"), e.getMessage());
		assertEquals(TRUNK, document.getBranches().getBranch());
		assertEquals(List.of("One", "Mine"), titles(document));
		assertEquals(EDocumentError.BRANCH_NOT_FOUND, failure(() -> document.getBranches().merge("nowhere", null)));
		document.close(UnsavedChanges.DISCARD, null, null);
		assertEquals(EDocumentError.BRANCH_NOT_FOUND,
				failure(() -> engine.open(uri(), with(signedIn(), EDocument.OPTION_BRANCH, "nowhere"), null)));
		project += "-new";
		assertEquals(EDocumentError.BRANCH_NOT_FOUND, failure(() -> engine.create(uri(), tracker("New"),
				with(signedIn(), EDocument.OPTION_BRANCH, DRAFT), null)));
	}

	@Test
	void on06_aBranchTheDocumentWasOnNeedsNoServer() throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		document.getBranches().createBranch("never-opened", null, null);
		document.getBranches().switchTo(DRAFT, null);
		add(document, issue("Draft"));
		document.close(UnsavedChanges.SAVE, null, null);

		int dead = VellumDocumentEngineTest.freePort();
		VellumDocumentEngine offline = new VellumDocumentEngine(() -> engines,
				name -> VellumDocumentEngine.HTTP.connect("localhost:" + dead), () -> dir.resolve("mine"));
		try {
			EDocumentBranches branches;
			EDocument opened = offline.open(uri(), signedIn(), null);
			branches = opened.getBranches();
			assertEquals(List.of(TRUNK, DRAFT), branches.getBranches(null), "those with a local copy");
			branches.switchTo(DRAFT, null);
			assertEquals(List.of("One", "Draft"), titles(opened));
			branches.switchTo(TRUNK, null);
			assertEquals(List.of("One"), titles(opened));
			for (Executable needsServer : List.<Executable>of(() -> branches.switchTo("never-opened", null),
					() -> branches.createBranch("x", null, null), () -> branches.merge(DRAFT, null))) {
				assertEquals(EDocumentError.SERVER_UNREACHABLE, failure(needsServer));
			}
			assertEquals(TRUNK, branches.getBranch());
		} finally {
			offline.dispose();
		}
	}

	@Test
	void on06_aReadOnlyDocumentSwitchesAndKeepsNothing() throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		document.getBranches().switchTo(DRAFT, null);
		commit("Draft", "Draft");
		EDocument reader = other.open(uri(), with(signedIn(), EDocument.OPTION_READ_ONLY, true), null);
		reader.getBranches().switchTo(DRAFT, null);
		assertEquals(List.of("One", "Draft"), titles(reader));
		assertTrue(reader.isReadOnly());
		assertEquals(EDocumentError.READ_ONLY, failure(() -> reader.getBranches().merge(TRUNK, null)));
	}

	@Test
	void on06_onlySharedDocumentsAsTheyAreNowHaveBranches() throws Exception {
		EDocument past = document.getHistory().open(document.getHistory().getCommits(null).get(0), null, null);
		assertNull(past.getBranches());
		past.close(UnsavedChanges.DISCARD, null, null);
		document.close(UnsavedChanges.DISCARD, null, null);
		assertNull(document.getBranches());

		project += "-local";
		EDocument local = engine.create(uri(), tracker("Local"),
				with(signedIn(), VellumDocumentEngine.OPTION_SHARE_ON_NEW, false), null);
		assertNull(local.getBranches());
	}

	@Test
	void on06_saveAsMakesAProjectOnTrunk() throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		document.getBranches().switchTo(DRAFT, null);
		add(document, issue("Draft"));
		project += "-copy";
		document.saveAs(uri(), null, null);
		assertEquals(TRUNK, document.getBranches().getBranch());
		assertEquals(List.of(TRUNK), document.getBranches().getBranches(null));
		assertEquals(List.of("One", "Draft"), titles(document));
	}

	// --- A branch has its own versions ---

	@Test
	void on06_updateBringsInTheBranchsOwnCommits() throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		document.getBranches().switchTo(DRAFT, null);
		VellumDocument theirs = theirs(TRUNK);
		add(theirs, issue("Trunk"));
		theirs.commit(null, null);
		theirs.getBranches().switchTo(DRAFT, null);
		add(theirs, issue("Draft"));
		theirs.commit(null, null);
		document.update(null, null);
		assertEquals(List.of("One", "Draft"), titles(document));
	}

	@Test
	void on06_historyFollowsTheBranchBackPastWhereItStarted() throws Exception {
		commit("Two", "Two");
		document.getBranches().createBranch(DRAFT, null, null);
		commit("Three on trunk", "Three");
		document.getBranches().switchTo(DRAFT, null);
		commit("Draft", "Draft");
		List<EDocumentCommit> commits = document.getHistory().getCommits(null);
		assertEquals(List.of("Draft", "Two", "Created by Bindery"), comments(commits));
		EDocument past = document.getHistory().open(commits.get(1), null, null);
		assertEquals(List.of("One", "Two"), titles(past));
		assertSame(document.getRoot(), document.getHistory().getCounterpart(past.getRoot(), document));
		past.close(UnsavedChanges.DISCARD, null, null);
	}

	// --- Merging ---

	@Test
	void on06_aMergeIsUncommittedAndTheCommitRecordsIt() throws Exception {
		draftWith("Draft");
		add(document, issue("Mine"));
		List<String> heard = listen();
		document.getBranches().merge(DRAFT, null);

		assertEquals(List.of("updated"), heard);
		assertEquals(List.of("Draft", "Mine", "One"), titles(document).stream().sorted().toList());
		assertTrue(document.isCommitNeeded());
		assertFalse(document.isSaveNeeded(), "the local copy has it");
		assertFalse(document.getEditingDomain().getCommandStack().canUndo());
		assertEquals(List.of("One"), titles(theirs(TRUNK)), "nothing was sent");

		document.close(UnsavedChanges.DISCARD, null, null);
		document = (VellumDocument) engine.open(uri(), signedIn(), null);
		document.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Merged the draft"), null);
		List<EDocumentCommit> commits = document.getHistory().getCommits(null);
		assertEquals(List.of("Merged the draft", "Created by Bindery"), comments(commits));
		assertTrue(commits.get(0).isMerge(), "after a Close and an Open");
		assertFalse(commits.get(1).isMerge());
		document.getBranches().switchTo(DRAFT, null);
		assertEquals(document.getHistory().getCommits(null).get(0).id(), commits.get(0).mergedFrom());
	}

	@Test
	void on06_mergingAgainBringsOnlyWhatIsNewInEitherDirection() throws Exception {
		draftWith("Draft");
		document.getBranches().merge(DRAFT, null);
		document.commit(null, null);
		List<String> heard = listen();
		document.getBranches().merge(DRAFT, null);
		document.getBranches().merge(TRUNK, null);
		assertEquals(List.of(), heard, "nothing new, and its own branch");
		assertFalse(document.isCommitNeeded());

		set(document, issues(document.getRoot()).get(1), TITLE, "Reviewed");
		document.commit(null, null);
		document.getBranches().switchTo(DRAFT, null);
		document.getBranches().merge(TRUNK, null);
		assertEquals(List.of("One", "Reviewed"), titles(document));
		document.sync(null, null);
		assertTrue(document.getHistory().getCommits(null).get(0).isMerge());
	}

	@Test
	void on06_sh09_aConflictChangesNothingUntilItIsDecided() throws Exception {
		conflicting();
		EDocumentException e = assertThrows(EDocumentException.class, () -> document.getBranches().merge(DRAFT, null));
		assertEquals(EDocumentError.MERGE_NEEDED, e.getError());
		assertEquals(List.of("Trunk"), titles(document));
		assertFalse(document.isCommitNeeded());
		assertTrue(document.hasConflicts());

		List<EDocumentConflict> conflicts = document.getConflicts().getConflicts();
		assertEquals(1, conflicts.size());
		EObject issue = issues(document.getRoot()).get(0);
		assertSame(issue, conflicts.get(0).element());
		assertEquals(EDocumentObjectState.CONFLICT, document.getObjectState(issue));
		EDocumentConflict.FeatureConflict title = conflicts.get(0).features().get(0);
		assertEquals("Trunk", title.mine());
		assertEquals("Draft", title.theirs(), "the other branch's");

		document.getConflicts().resolve(Map.of(issue, Resolution.KEEP_THEIRS), null);
		assertEquals(List.of("Draft"), titles(document));
		assertFalse(document.hasConflicts());
		assertTrue(document.isCommitNeeded());
		document.commit(null, null);
		assertTrue(document.getHistory().getCommits(null).get(0).isMerge());
	}

	@Test
	void on06_aMergeThatKeepsMineThroughoutIsStillCommitted() throws Exception {
		conflicting();
		assertEquals(EDocumentError.MERGE_NEEDED, failure(() -> document.getBranches().merge(DRAFT, null)));
		document.getConflicts().resolve(Map.of(issues(document.getRoot()).get(0), Resolution.KEEP_MINE), null);
		assertEquals(List.of("Trunk"), titles(document));
		assertTrue(document.isCommitNeeded(), "or the next merge would ask again");

		document.close(UnsavedChanges.DISCARD, null, null);
		document = (VellumDocument) engine.open(uri(), signedIn(), null);
		assertTrue(document.isCommitNeeded(), "the local copy knows");
		document.commit(null, null);
		assertFalse(document.isCommitNeeded());
		document.getBranches().merge(DRAFT, null);
		assertEquals(List.of("Trunk"), titles(document));
	}

	@Test
	void sh09_anUpdateAfterAMergesConflictsResolvesTheUpdates() throws Exception {
		conflicting();
		assertEquals(EDocumentError.MERGE_NEEDED, failure(() -> document.getBranches().merge(DRAFT, null)));
		VellumDocument theirs = theirs(TRUNK);
		set(theirs, issues(theirs.getRoot()).get(0), TITLE, "Theirs");
		theirs.commit(null, null);
		set(document, issues(document.getRoot()).get(0), TITLE, "Mine");
		assertEquals(EDocumentError.MERGE_NEEDED, failure(() -> document.update(null, null)));
		assertEquals("Theirs", document.getConflicts().getConflicts().get(0).features().get(0).theirs());
		document.getConflicts().resolve(Map.of(issues(document.getRoot()).get(0), Resolution.KEEP_THEIRS), null);
		assertEquals(List.of("Theirs"), titles(document));
	}

	@Test
	void on06_aMergeSurvivesAnUpdateBeforeItsCommit() throws Exception {
		draftWith("Draft");
		document.getBranches().merge(DRAFT, null);
		VellumDocument theirs = theirs(TRUNK);
		set(theirs, theirs.getRoot(), NAME, "Sales");
		theirs.commit(null, null);
		assertEquals(EDocumentError.OUT_OF_DATE, failure(() -> document.commit(null, null)));
		document.update(null, null);
		document.commit(null, null);
		assertEquals("Sales", name(document));
		assertEquals(List.of("One", "Draft"), titles(document));
		assertTrue(document.getHistory().getCommits(null).get(0).isMerge());
	}

	@Test
	void edoc709_aThirdBranchWaitsForTheCommit() throws Exception {
		document.getBranches().createBranch("second", null, null);
		draftWith("Draft");
		document.getBranches().switchTo("second", null);
		commit("Second", "Second");
		document.getBranches().switchTo(TRUNK, null);
		document.getBranches().merge(DRAFT, null);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> document.getBranches().merge("second", null));
		assertEquals(EDocumentError.MERGE_NOT_COMMITTED, e.getError());
		assertEquals(List.of("One", "Draft"), titles(document));
		document.commit(null, null);
		document.getBranches().merge("second", null);
		assertEquals(List.of("Draft", "One", "Second"), titles(document).stream().sorted().toList());
	}

	@Test
	void on06_theGuidesExample() throws Exception {
		VellumDocument vellumDocument = document;
		org.eclipse.emf.common.util.Monitor monitor = null;
		// docs:start vellum-branches
		EDocumentBranches branches = vellumDocument.getBranches();
		if (branches != null) {
			branches.switchTo(branches.createBranch("draft", null, monitor), monitor);
			edit(vellumDocument); // and commit, any number of times
			vellumDocument.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Draft"), monitor);

			branches.switchTo("trunk", monitor);
			branches.merge("draft", monitor); // fails with EDOC-702 if there are conflicts to resolve
			vellumDocument.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Merge the draft"), monitor);
		}
		// docs:end vellum-branches
		assertEquals(List.of("One", "Edited"), titles(document));
		assertTrue(document.getHistory().getCommits(null).get(0).isMerge());
	}

	private static void edit(EDocument document) {
		add(document, issue("Edited"));
	}

	// --- Attachments (SH-05) ---

	@Test
	void sh05_eachBranchKeepsTheContentItHasNotCommittedAndAMergeBringsCommittedContent() throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		EDocumentAttachment trunk = attach("Trunk's", "trunk pixels");
		document.getBranches().switchTo(DRAFT, null);
		EDocumentAttachment draft = attach("Draft's", "draft pixels");
		document.save(null, null);
		document.commit(null, null);

		document.getBranches().switchTo(TRUNK, null);
		assertEquals("trunk pixels", text(document.getAttachments().read(trunk)), "not sent, and not lost");
		document.getBranches().merge(DRAFT, null);
		assertEquals("draft pixels", text(document.getAttachments().read(draft)));
		document.commit(null, null);
		VellumDocument theirs = theirs(TRUNK);
		assertEquals("trunk pixels", text(theirs.getAttachments().read(trunk)));
		assertEquals("draft pixels", text(theirs.getAttachments().read(draft)));
	}

	// --- Deleting the project ---

	@Test
	void adm02_deletingRemovesTheCopiesOfEveryBranchButThoseWithChanges() throws Exception {
		document.getBranches().createBranch("clean", null, null);
		document.getBranches().createBranch("changed", null, null);
		document.getBranches().switchTo("clean", null);
		document.getBranches().switchTo("changed", null);
		add(document, issue("Mine"));
		document.close(UnsavedChanges.SAVE, null, null);
		assertEquals(3, records().size());

		engine.getAdministration().delete(uri(), signedIn(Decision.CONTINUE, new ArrayList<>()), null);
		List<Path> left = records();
		assertEquals(1, left.size(), left.toString());
		assertEquals("changed", Files.readAllLines(left.get(0)).get(3));
		assertNotNull(engine.open(uri(), with(signedIn(), EDocument.OPTION_BRANCH, "changed"), null));
	}

	// --- Helpers ---

	private VellumDocumentEngine engine(String folder) {
		return new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve(folder));
	}

	private URI uri() {
		return URI.createURI("vellum://" + VellumDocumentEngineTest.host() + "/" + project + "/" + project);
	}

	/** @return the other user's document on {@code branch}, opened if it isn't open */
	private VellumDocument theirs(String branch) throws Exception {
		return (VellumDocument) other.open(uri(), with(signedIn(), EDocument.OPTION_BRANCH, branch), null);
	}

	private void commit(String comment, String title) throws Exception {
		add(document, issue(title));
		document.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, comment), null);
	}

	/** Creates the draft branch, commits an issue there, and comes back to trunk. */
	private void draftWith(String title) throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		document.getBranches().switchTo(DRAFT, null);
		commit("Draft", title);
		document.getBranches().switchTo(TRUNK, null);
	}

	/** The one issue is titled "Draft" on the draft branch and "Trunk" on trunk, where the document is. */
	private void conflicting() throws Exception {
		document.getBranches().createBranch(DRAFT, null, null);
		document.getBranches().switchTo(DRAFT, null);
		set(document, issues(document.getRoot()).get(0), TITLE, "Draft");
		document.commit(null, null);
		document.getBranches().switchTo(TRUNK, null);
		set(document, issues(document.getRoot()).get(0), TITLE, "Trunk");
		document.commit(null, null);
	}

	private List<String> listen() {
		List<String> heard = new ArrayList<>();
		document.addListener(new EDocumentListener() {
			@Override
			public void saved(EDocument d) {
				heard.add("saved");
			}

			@Override
			public void updating(EDocument d) {
				heard.add("updating");
			}

			@Override
			public void updated(EDocument d) {
				heard.add("updated");
			}
		});
		return heard;
	}

	private List<Path> records() throws Exception {
		try (var walk = Files.walk(dir.resolve("mine"))) {
			return walk.filter(p -> p.getFileName().toString().equals("model.record")).toList();
		}
	}

	private EDocumentAttachment attach(String title, String content) throws Exception {
		EDocumentAttachment shot = document.getAttachments().create(bytes(content), "image/png", "shot.png");
		EObject issue = issue(title);
		issue.eSet(SCREENSHOT, shot);
		add(document, issue);
		return shot;
	}

	private static EDocumentError failure(Executable call) {
		return assertThrows(EDocumentException.class, call).getError();
	}

	private static List<String> comments(List<EDocumentCommit> commits) {
		return commits.stream().map(EDocumentCommit::comment).toList();
	}
}
