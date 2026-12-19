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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/**
 * A dropped connection (EDOC-602), as 02-engines.md, CDO engine, Connection lost, describes it: the document stays
 * open with its uncommitted changes, Save fails at once until the server can be reached, then commits.
 */
class CdoConnectionTest {

	@TempDir
	Path dir;

	CdoTestServer server;
	EDocumentEngines engines;
	CdoDocumentEngine engine;
	CdoDocumentEngine other;
	URI uri;
	EDocument doc;

	@BeforeEach
	void setUp() throws Exception {
		server = new CdoTestServer("repo");
		engines = new EDocumentEngines();
		engine = CdoTestServer.engine(engines);
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		engines.register(new XmiDocumentEngine(() -> engines), "file");
		uri = server.uri("repo/Orders.tracker");
		doc = engine.create(uri, Tracker.newTracker("Orders", "One"), null, null);
		CdoDocumentEngineTest.set(doc, doc.getRoot(), Tracker.NAME, "Mine");
		CdoDocumentEngineTest.set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.TITLE, "Uno");
		server.disconnect();
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
		server.close();
	}

	@Test
	void edoc602_theDocumentStaysOpenWithItsChanges() {
		assertTrue(doc.isSaveNeeded());
		assertEquals("Mine", doc.getRoot().eGet(Tracker.NAME));
		assertEquals(List.of("Uno"), Tracker.titles(doc.getRoot()));
	}

	@Test
	void edoc602_saveFailsAtOnceAndKeepsTheChanges() {
		long start = System.nanoTime();
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(null, null));

		assertTrue(System.nanoTime() - start < 5_000_000_000L, "at once, not after retries");
		assertEquals(EDocumentError.CONNECTION_LOST, e.getError());
		assertEquals(server.name, e.getDiagnostic().getValues().get("server"));
		assertTrue(doc.isSaveNeeded());
		assertEquals("Mine", doc.getRoot().eGet(Tracker.NAME));
	}

	@Test
	void edoc602_saveCommitsOnceTheServerIsBack() throws Exception {
		assertThrows(EDocumentException.class, () -> doc.save(null, null));
		server.reconnect();

		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		EDocument seen = other.open(uri, null, null);
		assertEquals("Mine", seen.getRoot().eGet(Tracker.NAME));
		assertEquals(List.of("Uno"), Tracker.titles(seen.getRoot()));

		// Other users' commits reach the document again (ON-03).
		CountDownLatch updated = new CountDownLatch(1);
		doc.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				updated.countDown();
			}
		});
		CdoDocumentEngineTest.set(seen, seen.getRoot(), Tracker.NAME, "Theirs");
		seen.save(null, null);
		assertTrue(updated.await(10, TimeUnit.SECONDS));
		assertEquals("Theirs", doc.getRoot().eGet(Tracker.NAME));
	}

	@Test
	void sh07_reconnectingSignsInAgainWithTheProviderOpenWasGiven() throws Exception {
		CdoTestServer secured = new CdoTestServer(Map.of("sam", "secret"), "repo");
		try {
			List<String> asked = new ArrayList<>();
			Map<String, Object> options = Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
					(EDocumentCredentialProvider) request -> {
						asked.add(request.userName());
						return new EDocumentCredentialProvider.Credentials("sam", "secret".toCharArray());
					});
			EDocument mine = engine.create(secured.uri("repo/Orders.tracker"), Tracker.newTracker("Orders"), options,
					null);
			CdoDocumentEngineTest.set(mine, mine.getRoot(), Tracker.NAME, "Mine");
			secured.disconnect();
			secured.reconnect();

			mine.save(null, null);

			assertFalse(mine.isSaveNeeded());
			assertEquals(2, asked.size(), "Bindery keeps no passwords, so the provider is asked again");
			assertEquals("sam", asked.get(1), "offering the user name that signed in");
		} finally {
			secured.close();
		}
	}

	@Test
	void edoc602_saveOnKeepsTheChangesInALocalFile() throws Exception {
		URI local = URI.createFileURI(dir.resolve("Orders.tracker").toString());

		EDocument copy = doc.saveOn(local, java.util.Map.of(EDocument.OPTION_WARNING_HANDLER,
				com.humanfactor.emf.bindery.core.EDocumentWarningHandler.CONTINUE_ALL), null); // EDOC-801: history stays behind

		assertEquals("Mine", copy.getRoot().eGet(Tracker.NAME));
		assertEquals(List.of("Uno"), Tracker.titles(copy.getRoot()));
	}

	@Test
	void edoc602_closeWithSaveFailsAndLeavesTheDocumentOpen() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> doc.close(EDocument.UnsavedChanges.SAVE, null, null));

		assertEquals(EDocumentError.CONNECTION_LOST, e.getError());
		assertTrue(doc.isSaveNeeded());
		assertEquals("Mine", doc.getRoot().eGet(Tracker.NAME));
	}

	@Test
	void edoc602_closeWithDiscardCloses() throws Exception {
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);

		server.reconnect();
		EDocument again = engine.open(uri, null, null);
		assertEquals("Orders", again.getRoot().eGet(Tracker.NAME));
	}
}
