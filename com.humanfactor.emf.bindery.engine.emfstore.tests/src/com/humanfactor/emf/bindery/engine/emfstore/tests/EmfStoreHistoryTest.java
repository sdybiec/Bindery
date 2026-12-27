/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.RemoveCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/**
 * Version history of EMFStore documents (ON-06, OFF-05; 02-engines.md, EMFStore engine, History), against an
 * EMFStore server in this JVM. Each test makes a project with three versions: the one New shared, with a class
 * Book; "Renamed", which renames Book to Volume; and "Added Author", which adds a class Author.
 */
class EmfStoreHistoryTest {

	private static TestServer server;

	private EmfStoreDocumentEngine engine;
	private Map<String, Object> options;
	private final List<String> compared = new ArrayList<>();

	@BeforeAll
	static void startServer() throws Exception {
		server = TestServer.start();
	}

	@BeforeEach
	void createEngine() {
		engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(Duration.ZERO);
		options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	@AfterEach
	void disposeEngine() {
		engine.dispose();
	}

	@Test
	void on06_off05_commitsAreListedNewestFirstWithTheirTimesUsersAndComments() throws Exception {
		EmfStoreDocument document = withThreeVersions("Listed");
		List<EDocumentCommit> commits = document.getHistory().getCommits(null);

		assertEquals(3, commits.size(), commits.toString());
		assertEquals("Added Author", commits.get(0).comment());
		assertEquals("Renamed", commits.get(1).comment());
		assertEquals("Initial commit", commits.get(2).comment(), "EMFStore's comment for the version Share made");
		for (EDocumentCommit commit : commits) {
			assertEquals(TestServer.SUPER_USER, commit.user());
		}
		assertFalse(commits.get(0).time().isBefore(commits.get(1).time()));
		assertFalse(commits.get(1).time().isBefore(commits.get(2).time()));
		assertEquals(3, commits.stream().map(EDocumentCommit::id).distinct().count());
	}

	@Test
	void on06_aCommitWithoutACommentRecordsBinderysDefault() throws Exception {
		EmfStoreDocument document = create("Default comment");
		rename(document, "Volume");
		document.commit(options, null);
		assertEquals("Committed by Bindery", document.getHistory().getCommits(null).get(0).comment());
	}

	@Test
	void on06_sh07_optionsWithOnlyACommentSignInAsTheDocumentDoes() throws Exception {
		options.put(EmfStoreDocumentEngine.OPTION_SHARE_ON_NEW, false);
		EmfStoreDocument document = create("CommentOnly"); // which hasn't signed in yet
		document.share(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Shared"), null);
		assertTrue(document.isShared());
	}

	@Test
	void on06_commitsOfAnElementAreThoseThatAddedOrChangedIt() throws Exception {
		EmfStoreDocument document = withThreeVersions("Per element");
		EDocumentHistory history = document.getHistory();

		assertEquals(List.of("Renamed", "Initial commit"), comments(history.getCommits(book(document), null)));
		assertEquals(List.of("Added Author"), comments(history.getCommits(classNamed(document, "Author"), null)));
		assertEquals(List.of("Added Author", "Initial commit"),
				comments(history.getCommits(document.getRoot(), null)), "adding a class changes the package");

		EClass pending = addClass(document, "Pending");
		assertEquals(List.of(), history.getCommits(pending, null), "no commit holds an uncommitted element");
		assertEquals(List.of(), history.getCommits(EcoreFactory.eINSTANCE.createEClass(), null));
	}

	@Test
	void on06_changedAreTheDocumentsElementsTheCommitAddedOrChangedAsTheyAreNow() throws Exception {
		EmfStoreDocument document = withThreeVersions("Changed");
		EDocumentHistory history = document.getHistory();
		List<EDocumentCommit> commits = history.getCommits(null);
		EClass book = book(document);
		EClass author = classNamed(document, "Author");

		List<EObject> added = history.getChanged(commits.get(0), null);
		assertTrue(added.contains(author), added.toString());
		assertTrue(added.contains(document.getRoot()), added.toString());
		assertFalse(added.contains(book));
		assertEquals(List.of(book), history.getChanged(commits.get(1), null));
		List<EObject> shared = history.getChanged(commits.get(2), null);
		assertTrue(shared.contains(document.getRoot()) && shared.contains(book), shared.toString());
		assertFalse(shared.contains(author), "Author came later");

		document.getEditingDomain().getCommandStack().execute(RemoveCommand.create(document.getEditingDomain(),
				document.getRoot(), EcorePackage.Literals.EPACKAGE__ECLASSIFIERS, author));
		Map<String, Object> removing = new HashMap<>(options);
		removing.put(EDocument.OPTION_COMMIT_COMMENT, "Removed Author");
		document.commit(removing, null);
		assertEquals(List.of(document.getRoot()), history.getChanged(commits.get(0), null),
				"elements deleted since are left out");
	}

	@Test
	void on06_openShowsTheModelAsTheCommitLeftItReadOnly() throws Exception {
		EmfStoreDocument document = withThreeVersions("Past");
		int localProjects = ESWorkspaceProvider.INSTANCE.getWorkspace().getLocalProjects().size();
		List<EDocumentCommit> commits = document.getHistory().getCommits(null);

		EDocument renamed = document.getHistory().open(commits.get(1), options, null);
		try {
			assertNotSame(document, renamed);
			assertEquals(document.getURI(), renamed.getURI());
			assertTrue(renamed.isReadOnly());
			assertEquals(List.of("Volume"), classNames(renamed));
			assertEquals(EDocumentError.READ_ONLY,
					assertThrows(EDocumentException.class, () -> renamed.save(null, null)).getError());
			assertSame(document, engine.open(document.getURI(), options, null),
					"Open of the URI still returns the document as it is now");
			assertEquals(List.of("Renamed", "Initial commit"),
					comments(renamed.getHistory().getCommits(null)), "its history stops at its commit");
			((EmfStoreDocument) renamed).update(options, null);
			assertEquals(List.of("Volume"), classNames(renamed), "Update leaves it at its commit");
			assertEquals(localProjects, ESWorkspaceProvider.INSTANCE.getWorkspace().getLocalProjects().size(),
					"the past version is not a local copy");
		} finally {
			renamed.close(UnsavedChanges.DISCARD, null, null);
		}
		assertFalse(renamed.isOpen());
		assertNull(renamed.getHistory());

		EDocument first = document.getHistory().open(commits.get(2), options, null);
		assertEquals(List.of("Book"), classNames(first));
		first.close(UnsavedChanges.DISCARD, null, null);
		assertEquals(List.of("Volume", "Author"), classNames(document), "the document is as it was");
	}

	@Test
	void on06_counterpartsMatchElementsAcrossVersions() throws Exception {
		EmfStoreDocument document = withThreeVersions("Counterparts");
		EDocumentHistory history = document.getHistory();
		EDocument past = history.open(history.getCommits(null).get(1), options, null);
		try {
			EClass pastBook = (EClass) ((EPackage) past.getRoot()).getEClassifiers().get(0);
			EClass book = book(document);
			assertSame(book, history.getCounterpart(pastBook, document));
			assertSame(pastBook, history.getCounterpart(book, past));
			assertSame(past.getRoot(), history.getCounterpart(document.getRoot(), past));
			assertSame(book, history.getCounterpart(book, document));
			assertNull(history.getCounterpart(classNamed(document, "Author"), past), "Author came later");
			assertNull(history.getCounterpart(EcoreFactory.eINSTANCE.createEClass(), past));

			EmfStoreDocument other = create("Another project");
			assertNull(history.getCounterpart(book, other), "another project is another model");
		} finally {
			past.close(UnsavedChanges.DISCARD, null, null);
		}
	}

	@Test
	void on06_aPastVersionComparesWithNow() throws Exception {
		EmfStoreDocument emfStoreDocument = withThreeVersions("Compared");
		EObject element = classNamed(emfStoreDocument, "Author"); // added by the newest version
		Monitor monitor = new BasicMonitor();
		// docs:start emfstore-history
		EDocumentHistory history = emfStoreDocument.getHistory();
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
		// docs:end emfstore-history
		assertEquals(List.of("none -> Author"), compared);
	}

	@Test
	void on06_off05_aDocumentNeverSharedHasNoHistory() throws Exception {
		Map<String, Object> local = new HashMap<>(options);
		local.put(EmfStoreDocumentEngine.OPTION_SHARE_ON_NEW, false);
		EmfStoreDocument document = (EmfStoreDocument) engine.create(newUri("Unshared"), library("Book"), local,
				null);
		assertNull(document.getHistory(), "the server holds no versions of it");

		document.share(options, null);
		assertNotNull(document.getHistory());
		assertEquals(1, document.getHistory().getCommits(null).size());

		document.close(UnsavedChanges.SAVE, null, null);
		assertNull(document.getHistory(), "a closed document has none");
	}

	// --- Helpers ---

	private void compare(EObject before, EObject now) {
		compared.add((before == null ? "none" : ((EClass) before).getName()) + " -> " + ((EClass) now).getName());
	}

	/** @return a shared document with three versions: as New shared it, "Renamed" and "Added Author" */
	private EmfStoreDocument withThreeVersions(String name) throws Exception {
		EmfStoreDocument document = create(name);
		rename(document, "Volume");
		document.commit(comment("Renamed"), null);
		addClass(document, "Author");
		document.commit(comment("Added Author"), null);
		return document;
	}

	private Map<String, Object> comment(String comment) {
		Map<String, Object> committing = new HashMap<>(options);
		committing.put(EDocument.OPTION_COMMIT_COMMENT, comment);
		return committing;
	}

	private URI newUri(String name) {
		return server.uri().appendSegment("new").appendSegment(name);
	}

	private EmfStoreDocument create(String name) throws EDocumentException {
		return (EmfStoreDocument) engine.create(newUri(name), library("Book"), options, null);
	}

	private static List<String> comments(List<EDocumentCommit> commits) {
		return commits.stream().map(EDocumentCommit::comment).toList();
	}

	private static List<String> classNames(EDocument document) {
		return ((EPackage) document.getRoot()).getEClassifiers().stream().map(EClassifier::getName).toList();
	}

	private static EPackage library(String className) {
		EPackage model = EcoreFactory.eINSTANCE.createEPackage();
		model.setName("library");
		EClass book = EcoreFactory.eINSTANCE.createEClass();
		book.setName(className);
		model.getEClassifiers().add(book);
		return model;
	}

	private static EClass book(EDocument document) {
		return (EClass) ((EPackage) document.getRoot()).getEClassifiers().get(0);
	}

	private static EClass classNamed(EDocument document, String name) {
		return (EClass) ((EPackage) document.getRoot()).getEClassifier(name);
	}

	private static void rename(EDocument document, String name) {
		document.getEditingDomain().getCommandStack().execute(SetCommand.create(document.getEditingDomain(),
				book(document), EcorePackage.Literals.ENAMED_ELEMENT__NAME, name));
	}

	private static EClass addClass(EDocument document, String name) {
		EClass added = EcoreFactory.eINSTANCE.createEClass();
		added.setName(name);
		document.getEditingDomain().getCommandStack().execute(AddCommand.create(document.getEditingDomain(),
				document.getRoot(), EcorePackage.Literals.EPACKAGE__ECLASSIFIERS, added));
		return added;
	}
}
