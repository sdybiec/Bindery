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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentBranches;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** Queries run on the server (ON-05) and their failures (EDOC-306). */
class CdoQueryTest {

	static final String STARTS_WITH_A = "Issue.allInstances()->select(i | i.title.startsWith('A'))";

	CdoTestServer server;
	EDocumentEngines engines;
	CdoDocumentEngine engine;
	URI uri;

	@BeforeEach
	void setUp() {
		server = new CdoTestServer(Map.of("sam", "secret"), true, "repo");
		engines = new EDocumentEngines();
		engine = CdoTestServer.engine(engines);
		uri = server.uri("repo/Orders.tracker");
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		server.close();
	}

	/** Sam's Orders, with issues Apple and Banana, and Other, with Avocado, in the same repository. */
	EDocument created() throws Exception {
		engine.create(server.uri("repo/Other.tracker"), Tracker.newTracker("Other", "Avocado"), as("sam"), null)
				.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		return engine.create(uri, Tracker.newTracker("Orders", "Apple", "Banana"), as("sam"), null);
	}

	static Set<Object> titles(List<EObject> elements) {
		return elements.stream().map(element -> element.eGet(Tracker.TITLE)).collect(Collectors.toSet());
	}

	static EObject issue(EDocument doc, int index) {
		return Tracker.issues(doc.getRoot()).get(index);
	}

	static List<EObject> query(EDocument doc, String expression) throws EDocumentException {
		return doc.getQueries().query(expression, null, Map.of(), null);
	}

	@Test
	void on05_aQueryReturnsTheDocumentsMatchingElementsOnly() throws Exception {
		EDocument doc = created();
		List<EObject> found = query(doc, STARTS_WITH_A);
		assertEquals(Set.of("Apple"), titles(found));
		assertTrue(found.contains(issue(doc, 0)), "the document's own element, not a copy");
	}

	@Test
	void on05_theContextIsSelf() throws Exception {
		EDocument doc = created();
		List<EObject> found = doc.getQueries().query("self.issues->select(i | i.title.endsWith('a'))",
				doc.getRoot(), Map.of(), null);
		assertEquals(Set.of("Banana"), titles(found));
	}

	@Test
	void on05_parametersGiveTheExpressionsVariables() throws Exception {
		EDocument doc = created();
		List<EObject> found = doc.getQueries().query("Issue.allInstances()->select(i | i.title = wanted)", null,
				Map.of("wanted", "Banana"), null);
		assertEquals(Set.of("Banana"), titles(found));
	}

	@Test
	void on05_theUncommittedChangesAreSeen() throws Exception {
		EDocument doc = created();
		set(doc, issue(doc, 1), Tracker.TITLE, "Apricot");
		EObject almond = Tracker.PACKAGE.getEFactoryInstance().create(Tracker.ISSUE);
		almond.eSet(Tracker.TITLE, "Almond");
		Tracker.issues(doc.getRoot()).add(almond);
		Tracker.issues(doc.getRoot()).remove(0);
		List<EObject> found = query(doc, STARTS_WITH_A);
		assertEquals(Set.of("Apricot", "Almond"), titles(found));
		assertTrue(found.contains(almond), "a new element is returned as itself");
	}

	@Test
	void on05_anotherUsersCommitIsSeen() throws Exception {
		EDocument doc = created();
		// A query sees the document as this client has heard of it, so wait for the commit to arrive.
		CountDownLatch arrived = CdoSharingTest.updated(doc);
		CdoDocumentEngine other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		try {
			EDocument theirs = other.open(uri, as("sam"), null);
			set(theirs, issue(theirs, 1), Tracker.TITLE, "Apricot");
			theirs.save(Map.of(), null);
		} finally {
			other.dispose();
		}
		assertTrue(arrived.await(10, TimeUnit.SECONDS));
		assertEquals(Set.of("Apple", "Apricot"), titles(query(doc, STARTS_WITH_A)));
	}

	@Test
	void on05_aPastCommitIsQueriedAsItLeftTheDocument() throws Exception {
		EDocument doc = created();
		set(doc, issue(doc, 1), Tracker.TITLE, "Apricot");
		doc.save(Map.of(), null);
		List<EDocumentCommit> commits = doc.getHistory().getCommits(null);
		EDocument past = doc.getHistory().open(commits.get(commits.size() - 1), as("sam"), null);
		try {
			assertNotNull(past.getQueries());
			assertEquals(Set.of("Apple"), titles(query(past, STARTS_WITH_A)));
		} finally {
			past.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		}
		assertEquals(Set.of("Apple", "Apricot"), titles(query(doc, STARTS_WITH_A)));
	}

	@Test
	void on05_aBranchIsQueriedAsItIsOnThatBranch() throws Exception {
		EDocument doc = created();
		String dev = doc.getBranches().createBranch("dev", null, null);
		doc.getBranches().switchTo(dev, null);
		set(doc, issue(doc, 1), Tracker.TITLE, "Apricot");
		doc.save(Map.of(), null);
		assertEquals(Set.of("Apple", "Apricot"), titles(query(doc, STARTS_WITH_A)));
		doc.getBranches().switchTo(EDocumentBranches.MAIN, null);
		assertEquals(Set.of("Apple"), titles(query(doc, STARTS_WITH_A)));
	}

	@Test
	void on05_aContextFromAnotherDocumentIsRefused() throws Exception {
		EDocument doc = created();
		EObject loose = Tracker.PACKAGE.getEFactoryInstance().create(Tracker.ISSUE);
		assertThrows(IllegalArgumentException.class,
				() -> doc.getQueries().query("self.title", loose, Map.of(), null));
	}

	@Test
	void edoc306_anExpressionTheServerCantParseFails() throws Exception {
		EDocument doc = created();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> query(doc, "Issue.allInstances()->select(i | i.nothing)"));
		assertEquals(EDocumentError.QUERY_FAILED, e.getError());
		assertEquals("A query on Orders could not run: Unrecognized variable: (nothing).", e.getMessage());
	}

	@Test
	void edoc306_aResultThatIsntAnElementFails() throws Exception {
		EDocument doc = created();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> query(doc, "Issue.allInstances()->size()"));
		assertEquals(EDocumentError.QUERY_FAILED, e.getError());
		assertEquals("A query on Orders could not run: it doesn't evaluate to elements.", e.getMessage());
	}

	@Test
	void edoc306_aServerWithoutOclQueriesFails() throws Exception {
		try (CdoTestServer plain = new CdoTestServer(Map.of("sam", "secret"), false, false, "plain")) {
			EDocument doc = engine.create(plain.uri("plain/Plain.tracker"), Tracker.newTracker("Plain", "Apple"),
					as("sam"), null);
			EDocumentException e = assertThrows(EDocumentException.class, () -> query(doc, STARTS_WITH_A));
			assertEquals(EDocumentError.QUERY_FAILED, e.getError());
			assertEquals("A query on Plain could not run: the server doesn't run OCL queries.", e.getMessage());
			doc.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		}
	}
}
