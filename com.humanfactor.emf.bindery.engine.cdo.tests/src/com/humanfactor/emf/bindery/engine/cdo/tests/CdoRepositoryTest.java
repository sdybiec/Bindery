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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.cdo.CdoRepository;
import com.humanfactor.emf.bindery.engine.cdo.CdoRepository.Offer;

/** What a repository offers, and the settings it lacks (ON-11). */
class CdoRepositoryTest {

	@TempDir
	Path folder;

	private CdoDocumentEngine engine;

	@BeforeEach
	void setUp() {
		engine = CdoTestServer.engine(new EDocumentEngines());
		engine.setOfflineFolder(folder.toFile());
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
	}

	@Test
	void on11_aPlainRepositoryNamesTheSettingsItLacks() throws Exception {
		try (CdoTestServer server = new CdoTestServer("repo")) {
			CdoRepository repository = engine.getRepository(server.uri("repo"), null, null);

			assertEquals(server.uri("repo"), repository.uri());
			assertEquals("mem", repository.storeType());
			for (Offer offer : Offer.values()) {
				assertFalse(repository.offers(offer), offer.name());
			}
			assertEquals(Map.of("supportingAudits", "true"), repository.getMissingSettings(Offer.HISTORY));
			assertEquals(Map.of("supportingBranches", "true"), repository.getMissingSettings(Offer.BRANCHES));
			assertEquals(Map.of("idGenerationLocation", "CLIENT", "supportingAudits", "true", "supportingBranches",
					"true"), repository.getMissingSettings(Offer.OFFLINE));
			assertEquals(0, server.sessions("repo"), "it leaves no session open");
		}
	}

	@Test
	void on11_historyAndBranchesAreNotEnoughForOfflineWork() throws Exception {
		try (CdoTestServer server = new CdoTestServer(Map.of(), true, "repo")) {
			CdoRepository repository = engine.getRepository(server.uri("repo/docs/Any.tracker"), null, null);

			assertTrue(repository.offers(Offer.HISTORY));
			assertTrue(repository.offers(Offer.BRANCHES));
			assertEquals(Map.of("idGenerationLocation", "CLIENT"), repository.getMissingSettings(Offer.OFFLINE));
		}
	}

	@Test
	void on11_anOpenDocumentKnowsWithoutTheServer() throws Exception {
		try (CdoTestServer server = new CdoTestServer(Map.of(), true, true, true, "repo")) {
			URI uri = server.uri("repo/Orders.tracker");
			CdoDocument document = (CdoDocument) engine.create(uri, Tracker.newTracker("Orders"), null, null);
			server.disconnect();

			CdoRepository repository = document.getRepository();
			for (Offer offer : Offer.values()) {
				assertTrue(repository.offers(offer), offer.name());
			}
			assertEquals(repository, engine.getRepository(uri, null, null), "from the session that is open");

			document.close(EDocument.UnsavedChanges.DISCARD, null, null);
			assertNull(document.getRepository(), "closed");
		}
	}

	@Test
	void on11_forAnOfflineDocumentTheEngineAsksTheServer() throws Exception {
		try (CdoTestServer server = new CdoTestServer(Map.of(), true, true, true, "repo")) {
			URI uri = server.uri("repo/Orders.tracker");
			Map<String, Object> offline = Map.of(CdoDocumentEngine.OPTION_OFFLINE, true);
			CdoDocument document = (CdoDocument) engine.create(uri, Tracker.newTracker("Orders"), offline, null);

			assertNull(document.getRepository());
			assertEquals("mem", engine.getRepository(uri, offline, null).storeType(), "not the local copy's database");
		}
	}

	@Test
	void edoc109_namesTheSettingsInItsCause() throws Exception {
		try (CdoTestServer server = new CdoTestServer(Map.of(), true, "repo")) {
			EDocumentException e = assertThrows(EDocumentException.class, () -> engine
					.checkout(server.uri("repo/Orders.tracker"), null, null));
			assertEquals(EDocumentError.OFFLINE_UNAVAILABLE, e.getError());
			assertNotNull(e.getCause());
			assertEquals("To be used offline, the repository " + server.uri("repo")
					+ " must have idGenerationLocation set to CLIENT", e.getCause().getMessage());
		}
	}

	@Test
	void edoc102_anotherAddressIsRefused() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.getRepository(URI.createFileURI("/Orders.tracker"), null, null));
		assertEquals(EDocumentError.INVALID_URI, e.getError());
	}

	@Test
	void edoc601_aServerThatCantBeReached() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.getRepository(URI.createURI("cdo://nowhere/repo"), null, null));
		assertEquals(EDocumentError.SERVER_UNREACHABLE, e.getError());
	}
}
