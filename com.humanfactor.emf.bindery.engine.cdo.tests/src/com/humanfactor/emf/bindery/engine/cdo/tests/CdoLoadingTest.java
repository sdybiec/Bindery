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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.spi.cdo.InternalCDOView;
import org.eclipse.net4j.signal.ISignalProtocol;
import org.eclipse.net4j.signal.SignalCounter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentBranches;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.board.Board;
import com.humanfactor.emf.bindery.core.tests.contract.board.BoardFactory;
import com.humanfactor.emf.bindery.core.tests.contract.board.Task;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** How often the CDO engine asks the server while it loads a document (02-engines.md, CDO engine, Loading, ON-04). */
class CdoLoadingTest {

	/** Enough that asking for each element would show. */
	private static final int MANY = 300;
	/** What loading a document may take, however many elements it has. */
	private static final int FEW = 20;

	private CdoTestServer server;
	private EDocumentEngines engines;
	private CdoDocumentEngine writer;
	private CdoDocumentEngine reader;
	private SignalCounter requests;

	@BeforeEach
	void setUp() throws Exception {
		server = new CdoTestServer(Map.of(), true, "repo");
		engines = new EDocumentEngines();
		writer = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		reader = CdoTestServer.engine(engines);
		// A document that stays open, so that the reader's session is there to count on.
		URI small = server.uri("repo/Small.tracker");
		writer.create(small, Tracker.newTracker("Small", "One"), null, null);
		requests = countOn(reader.open(small, null, null));
	}

	@AfterEach
	void tearDown() {
		reader.dispose();
		writer.dispose();
		server.close();
	}

	/** @return a counter of what the document's session asks the server */
	static SignalCounter countOn(EDocument document) {
		CDONet4jSession session = (CDONet4jSession) CDOUtil.getCDOObject(document.getRoot()).cdoView().getSession();
		return new SignalCounter((ISignalProtocol<?>) session.options().getNet4jProtocol());
	}

	/** @return how many requests have been sent since the last call */
	static int count(SignalCounter requests) {
		int count = requests.getSignals().stream().distinct().mapToInt(requests::getCountFor).sum();
		requests.clearCounts();
		return count;
	}

	private void assertFew(String what) {
		int count = count(requests);
		assertTrue(count > 0 && count <= FEW, what + " asked the server " + count + " times");
	}

	/** A board, whose generated classes are plain EMF ones: CDO loads all of it with its root. */
	private static Board newBoard() {
		Board board = BoardFactory.eINSTANCE.createBoard();
		for (int i = 0; i < MANY; i++) {
			Task task = BoardFactory.eINSTANCE.createTask();
			task.setTitle("Task " + i);
			board.getTasks().add(task);
		}
		return board;
	}

	private static List<String> titles(EDocument document) {
		return ((Board) document.getRoot()).getTasks().stream().map(Task::getTitle).toList();
	}

	private static final List<String> TITLES = IntStream.range(0, MANY).mapToObj(i -> "Task " + i).toList();

	@Test
	void on04_plainEmfClassesAreFetchedInOneGo() throws Exception {
		URI uri = server.uri("repo/Large.board");
		writer.create(uri, newBoard(), null, null);
		count(requests);

		EDocument document = reader.open(uri, null, null);

		assertEquals(TITLES, titles(document));
		assertFew("Open");
	}

	@Test
	void on04_aPastCommitIsFetchedInOneGo() throws Exception {
		URI uri = server.uri("repo/Large.board");
		EDocument theirs = writer.create(uri, newBoard(), null, null);
		EDocumentCommit first = theirs.getHistory().getCommits(null).get(0);
		((Board) theirs.getRoot()).getTasks().forEach(task -> task.setTitle(task.getTitle() + ", changed"));
		theirs.save(null, null);
		EDocument document = reader.open(uri, null, null);
		count(requests);

		EDocument past = document.getHistory().open(first, null, null);

		assertEquals(TITLES, titles(past));
		assertFew("Opening a past commit");
	}

	@Test
	void on04_anotherBranchIsFetchedInOneGo() throws Exception {
		URI uri = server.uri("repo/Large.board");
		EDocumentBranches theirs = writer.create(uri, newBoard(), null, null).getBranches();
		String release = theirs.createBranch("release", null, null);
		EDocument document = reader.open(uri, null, null);
		count(requests);

		document.getBranches().switchTo(release, null);

		assertEquals(TITLES, titles(document));
		assertFew("Switching to a branch");
	}

	@Test
	void on04_cdosOwnClassesLoadAsTheyAreReachedAndTogether() throws Exception {
		URI uri = server.uri("repo/Large.tracker");
		writer.create(uri, Tracker.newTracker("Large", TITLES.toArray(String[]::new)), null, null);
		count(requests);

		EDocument document = reader.open(uri, null, null);

		CDOView view = CDOUtil.getCDOObject(document.getRoot()).cdoView();
		int loaded = ((InternalCDOView) view).getObjectsList().size();
		assertTrue(loaded <= FEW, loaded + " elements are loaded");
		assertFew("Open");
		assertEquals(TITLES, Tracker.titles(document.getRoot()));
		assertFew("Reading every title");
	}
}
