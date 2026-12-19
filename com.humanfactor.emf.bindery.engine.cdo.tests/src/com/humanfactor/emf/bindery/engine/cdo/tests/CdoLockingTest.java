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

import java.util.Map;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/**
 * Locks other users hold (ON-02, EDOC-704), as 02-engines.md, CDO engine, Conflicts and locks, describes them.
 * Here Dana's application takes the lock through CDO directly; CdoSharingTest takes them through
 * {@code EDocument.getLocks()} (ON-10).
 */
class CdoLockingTest {

	CdoTestServer server;
	EDocumentEngines engines;
	/** Sam's client. */
	CdoDocumentEngine engine;
	/** Dana's client. */
	CdoDocumentEngine other;

	@BeforeEach
	void setUp() {
		server = new CdoTestServer(Map.of("sam", "secret", "dana", "secret"), "repo");
		engines = new EDocumentEngines();
		engine = CdoTestServer.engine(engines);
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
		server.close();
	}

	static Map<String, Object> as(String user) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request -> //
		new EDocumentCredentialProvider.Credentials(user, "secret".toCharArray()));
	}

	/** Sam's document with issue One, and Dana's view of it with a write lock on One. */
	EDocument[] lockedByDana() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		EDocument mine = engine.create(uri, Tracker.newTracker("Orders", "One"), as("sam"), null);
		EDocument theirs = other.open(uri, as("dana"), null);
		CDOUtil.getCDOObject(Tracker.issues(theirs.getRoot()).get(0)).cdoWriteLock().lock(5000);
		return new EDocument[] { mine, theirs };
	}

	@Test
	void edoc704_saveFailsAtOnceNamingTheElementAndWhoHoldsTheLock() throws Exception {
		EDocument mine = lockedByDana()[0];
		EObject one = Tracker.issues(mine.getRoot()).get(0);
		CdoDocumentEngineTest.set(mine, one, Tracker.TITLE, "Mine");

		long start = System.nanoTime();
		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.save(null, null));

		assertTrue(System.nanoTime() - start < 5_000_000_000L, "not after CDO's lock timeout");
		assertEquals(EDocumentError.LOCKED, e.getError());
		assertEquals("dana", e.getDiagnostic().getValues().get("user"));
		String element = (String) e.getDiagnostic().getValues().get("element");
		assertTrue(element.contains("Mine") || element.contains("One"), element);
		assertFalse(element.contains("OID"), "no object IDs in the message");
		assertTrue(mine.isSaveNeeded(), "the transaction keeps its changes");
	}

	@Test
	void edoc704_saveCommitsOnceTheLockIsReleased() throws Exception {
		EDocument[] docs = lockedByDana();
		EDocument mine = docs[0];
		CdoDocumentEngineTest.set(mine, Tracker.issues(mine.getRoot()).get(0), Tracker.TITLE, "Mine");
		assertThrows(EDocumentException.class, () -> mine.save(null, null));

		CDOObject theirs = CDOUtil.getCDOObject(Tracker.issues(docs[1].getRoot()).get(0));
		theirs.cdoWriteLock().unlock();
		CDOObject seen = CDOUtil.getCDOObject(Tracker.issues(mine.getRoot()).get(0));
		for (int i = 0; i < 100 && seen.cdoWriteLock().isLockedByOthers(); i++) {
			Thread.sleep(50); // CDO tells other sessions of the unlock after it
		}
		mine.save(null, null);

		assertFalse(mine.isSaveNeeded());
	}

	@Test
	void spi11_lockOverlaysFollowTheLocksCdoReports() throws Exception {
		EDocument[] docs = lockedByDana();
		CdoDocument mine = (CdoDocument) docs[0];
		CdoDocument theirs = (CdoDocument) docs[1];
		java.util.concurrent.atomic.AtomicInteger heard = new java.util.concurrent.atomic.AtomicInteger();
		mine.addListener(new com.humanfactor.emf.bindery.core.EDocumentListener() {
			@Override
			public void locksChanged(EDocument document) {
				heard.incrementAndGet();
			}
		});

		assertTrue(await(mine::isLockedByOthers), "Sam sees Dana's lock");
		assertFalse(mine.isLockedByYou());
		assertTrue(theirs.isLockedByYou(), "Dana sees her own lock");
		assertFalse(theirs.isLockedByOthers());

		CDOUtil.getCDOObject(Tracker.issues(theirs.getRoot()).get(0)).cdoWriteLock().unlock();

		assertTrue(await(() -> !mine.isLockedByOthers()));
		assertFalse(theirs.isLockedByYou());
		// The document records the new lock states before it tells its listeners, on CDO's notification thread, so
		// the overlay can clear a moment before locksChanged arrives: wait for it rather than check at once.
		assertTrue(await(() -> heard.get() > 0), "SPI-11: the document's listeners heard locksChanged");
		mine.close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertFalse(mine.isLockedByOthers(), "closed");
	}

	/** @return whether {@code condition} held within 5 seconds: CDO tells other sessions of locks after it takes them */
	static boolean await(java.util.function.BooleanSupplier condition) throws InterruptedException {
		for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
			Thread.sleep(50);
		}
		return condition.getAsBoolean();
	}

	@Test
	void on02_changesToElementsNobodyLockedCommit() throws Exception {
		EDocument mine = lockedByDana()[0];

		CdoDocumentEngineTest.set(mine, mine.getRoot(), Tracker.NAME, "Mine");
		mine.save(null, null);

		assertFalse(mine.isSaveNeeded());
	}
}
