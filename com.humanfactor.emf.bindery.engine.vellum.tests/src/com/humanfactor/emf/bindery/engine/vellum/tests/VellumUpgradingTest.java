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

import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.signedIn;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.repository.launch.ServerLauncher;
import com.humanfactor.emf.upgrade.IModelUpgrader;
import com.humanfactor.emf.upgrade.ModelEvolutionException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * Upgrading Vellum projects stored under an older version of their metamodel (SPI-05; 02-engines.md, Vellum engine,
 * Upgrading). The tracker metamodel of {@link VellumDocumentEngineTest} is version 1.0.0; version 2.0.0 renames an
 * issue's {@code title} to {@code summary}. A writer that knows no upgrader shares projects at 1.0.0.
 */
class VellumUpgradingTest {

	static final String OLD = VellumDocumentEngineTest.NS_URI;
	static final String NEW = "http://bindery.test/vellum/tracker/2.0.0";
	static final String NEWER = "http://bindery.test/vellum/tracker/3.0.0";
	static final Version V2 = Version.register(NEW);
	static final Version V3 = Version.register(NEWER);

	/** A version of the tracker after 1.0.0: an Issue has a summary in place of a title. */
	record Version(EClass tracker, EClass issue, EAttribute name, EReference issues, EAttribute summary) {

		static Version register(String nsUri) {
			EcoreFactory f = EcoreFactory.eINSTANCE;
			EPackage pkg = f.createEPackage();
			pkg.setName("tracker");
			pkg.setNsPrefix("tracker");
			pkg.setNsURI(nsUri);
			EClass tracker = f.createEClass();
			tracker.setName("Tracker");
			EClass issue = f.createEClass();
			issue.setName("Issue");
			pkg.getEClassifiers().addAll(List.of(tracker, issue));
			EAttribute name = VellumDocumentEngineTest.attribute("name");
			tracker.getEStructuralFeatures().add(name);
			EReference issues = f.createEReference();
			issues.setName("issues");
			issues.setEType(issue);
			issues.setContainment(true);
			issues.setUpperBound(-1);
			tracker.getEStructuralFeatures().add(issues);
			EAttribute summary = f.createEAttribute();
			summary.setName("summary");
			summary.setEType(EcorePackage.Literals.ESTRING);
			issue.getEStructuralFeatures().add(summary);
			EPackage.Registry.INSTANCE.put(nsUri, pkg);
			return new Version(tracker, issue, name, issues, summary);
		}

		@SuppressWarnings("unchecked")
		List<String> summaries(EObject root) {
			return ((List<EObject>) root.eGet(issues)).stream().map(i -> (String) i.eGet(summary)).toList();
		}

		@SuppressWarnings("unchecked")
		EObject newTracker(String trackerName, String... summaries) {
			EObject root = tracker.getEPackage().getEFactoryInstance().create(tracker);
			root.eSet(name, trackerName);
			for (String s : summaries) {
				EObject i = issue.getEPackage().getEFactoryInstance().create(issue);
				i.eSet(summary, s);
				((List<EObject>) root.eGet(issues)).add(i);
			}
			return root;
		}
	}

	/** Upgrades 1.0.0 trackers to 2.0.0 by rewriting the XMI text, as Cambium would for a rename. */
	static final class FakeUpgrader implements IModelUpgrader {
		int upgrades;
		/** Thrown by the next upgrade instead of upgrading, if set. */
		ModelEvolutionException failure;

		@Override
		public InputStream upgradeModel(InputStream in, URI uri, String source, String target, Monitor monitor)
				throws IOException, ModelEvolutionException {
			return upgradeModel(in, source, target, monitor);
		}

		@Override
		public InputStream upgradeModel(InputStream in, String source, String target, Monitor monitor)
				throws IOException, ModelEvolutionException {
			upgrades++;
			assertEquals(OLD, source);
			assertEquals(NEW, target);
			if (failure != null) {
				throw failure;
			}
			String xmi = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			return new ByteArrayInputStream(
					xmi.replace(OLD, NEW).replace(" title=", " summary=").getBytes(StandardCharsets.UTF_8));
		}

		@Override
		public List<EPackage> getEPackages(String contentType) throws ModelEvolutionException {
			return List.of(EPackage.Registry.INSTANCE.getEPackage(contentType));
		}

		@Override
		public boolean needsUpgrade(String contentType) throws ModelEvolutionException {
			if (OLD.equals(contentType)) {
				return true;
			}
			if (NEW.equals(contentType)) {
				return false;
			}
			if (contentType.startsWith("http://bindery.test/vellum/tracker/")) {
				throw new NewerVersionException(contentType, NEW);
			}
			throw new ModelEvolutionException(contentType + " is not in this evolution");
		}

		@Override
		public int getNumberOfUpgradesNeeded(String source, String target) {
			return 1;
		}

		@Override
		public int getUpgradedFileSize() {
			return 0;
		}

		@Override
		public String getMostRecentContentType() {
			return NEW;
		}

		@Override
		public void setResourceSet(ResourceSet resourceSet) {
		}
	}

	static ServerLauncher.Node server;

	@TempDir
	Path dir;

	EDocumentEngines engines;
	/** A client that knows no upgrader, so it shares and reads 1.0.0 as it is. */
	VellumDocumentEngine writer;
	/** A client with the tracker upgrader. */
	VellumDocumentEngine engine;
	FakeUpgrader upgrader;
	String project;

	@BeforeAll
	static void startServer() throws Exception {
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
		writer = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("writer"),
				XmiUpgrading::new);
		upgrader = new FakeUpgrader();
		XmiUpgrading upgrading = new XmiUpgrading();
		upgrading.register(upgrader);
		engine = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("mine"),
				() -> upgrading);
		engines.register(engine, "vellum");
		project = test.getTestMethod().orElseThrow().getName().replaceAll("[^A-Za-z0-9]", "-").toLowerCase();
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		writer.dispose();
	}

	URI uri(String name) {
		return URI.createURI("vellum://localhost:" + server.repositoryPort() + "/" + name + "/" + name);
	}

	/** Shares a 1.0.0 tracker with an issue per title, as a client without the upgrader would. */
	URI shareOld(String... titles) throws EDocumentException {
		URI uri = uri(project);
		writer.create(uri, tracker("Orders", titles), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		return uri;
	}

	/** @return the content type the server holds for {@code uri}, as the writer reads it now */
	String stored(URI uri) throws EDocumentException {
		EDocument doc = writer.open(uri, Map.of(EDocument.OPTION_READ_ONLY, true,
				EDocument.OPTION_CREDENTIAL_PROVIDER, signedIn().get(EDocument.OPTION_CREDENTIAL_PROVIDER)), null);
		try {
			return doc.getContentType();
		} finally {
			doc.close(UnsavedChanges.DISCARD, null, null);
		}
	}

	static Map<String, Object> withReadOnly(Map<String, Object> options) {
		Map<String, Object> all = new HashMap<>(options);
		all.put(EDocument.OPTION_READ_ONLY, true);
		return all;
	}

	@Test
	void spi05_aCurrentProjectOpensWithoutAsking() throws Exception {
		URI uri = uri(project);
		engine.create(uri, V2.newTracker("Orders", "a"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, signedIn(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty());
		assertFalse(doc.isUpgradeNeeded());
		assertFalse(doc.isReadOnly());
		assertEquals(0, upgrader.upgrades);
		assertNotNull(doc.getHistory(), "ON-06: a current project has history");
	}

	@Test
	void edoc202_anOlderProjectAsksAndCancelFailsOpenKeepingNoCopy() throws Exception {
		URI uri = shareOld("a", "b");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, signedIn(Decision.CANCEL, asked), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals(1, asked.size());
		assertEquals("1.0.0", asked.get(0).getValues().get("from"));
		assertEquals("2.0.0", asked.get(0).getValues().get("to"));
		assertEquals(0, upgrader.upgrades);
		// Nothing was checked out: with checkout on Open off, there is still no local copy.
		EDocumentException none = assertThrows(EDocumentException.class, () -> engine.open(uri,
				Map.of(VellumDocumentEngine.OPTION_CHECKOUT_ON_OPEN, false), null));
		assertEquals(EDocumentError.NO_LOCAL_COPY, none.getError());
	}

	@Test
	void spi05_continueShowsTheUpgradedCopyReadOnlyAndTheServerKeepsTheOldVersion() throws Exception {
		URI uri = shareOld("a", "b");

		EDocument doc = engine.open(uri, signedIn(Decision.CONTINUE, new ArrayList<>()), null);

		assertTrue(doc.isUpgradeNeeded());
		assertTrue(doc.isReadOnly());
		assertEquals(NEW, doc.getContentType());
		assertEquals(List.of("a", "b"), V2.summaries(doc.getRoot()));
		assertFalse(doc.isSaveNeeded());
		assertNull(doc.getHistory(), "ON-06: the upgraded copy's elements aren't the project's");
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(null, null));
		assertEquals(EDocumentError.READ_ONLY, e.getError());
		doc.close(UnsavedChanges.DISCARD, null, null);
		assertEquals(OLD, stored(uri));
	}

	@Test
	void spi05_readOnlyOpensTheUpgradedCopyWithoutAsking() throws Exception {
		URI uri = shareOld("a");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, withReadOnly(signedIn(Decision.CANCEL, asked)), null);

		assertTrue(asked.isEmpty());
		assertTrue(doc.isUpgradeNeeded());
		assertEquals(List.of("a"), V2.summaries(doc.getRoot()));
	}

	@Test
	void spi05_aLocalCopyAtTheOlderVersionOpensUpgradedReadOnly() throws Exception {
		URI uri = uri(project);
		// A copy kept before this client had the upgrader, under the same workspace.
		VellumDocumentEngine before = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP,
				() -> dir.resolve("mine"), XmiUpgrading::new);
		before.create(uri, tracker("Orders", "a"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		before.dispose();

		EDocument doc = engine.open(uri, signedIn(Decision.CONTINUE, new ArrayList<>()), null);

		assertTrue(doc.isUpgradeNeeded());
		assertTrue(doc.isReadOnly());
		assertEquals(List.of("a"), V2.summaries(doc.getRoot()));
	}

	@Test
	void spi05_saveAsStoresTheUpgradedCopyAsANewProjectAtTheCurrentVersion() throws Exception {
		URI uri = shareOld("a");
		EDocument doc = engine.open(uri, signedIn(Decision.CONTINUE, new ArrayList<>()), null);
		URI copy = uri(project + "-v2");

		doc.saveAs(copy, signedIn(), null);

		assertEquals(copy, doc.getURI());
		assertFalse(doc.isUpgradeNeeded());
		assertEquals(NEW, doc.getContentType());
		doc.close(UnsavedChanges.DISCARD, null, null);
		assertEquals(NEW, stored(copy));
		assertEquals(OLD, stored(uri));
	}

	@Test
	void edoc203_aFailedUpgradeFailsOpen() throws Exception {
		URI uri = shareOld("a");
		upgrader.failure = new ModelEvolutionException("step 1 of 1 (rename title) failed");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, signedIn(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_FAILED, e.getError());
		assertEquals("step 1 of 1 (rename title) failed", e.getDiagnostic().getValues().get("detail"));
		upgrader.failure = null; // nothing was left open: the next Open asks and upgrades again
		assertTrue(engine.open(uri, signedIn(Decision.CONTINUE, new ArrayList<>()), null).isUpgradeNeeded());
	}

	@Test
	void edoc204_aNewerVersionFailsOpen() throws Exception {
		URI uri = uri(project);
		writer.create(uri, V3.newTracker("Orders", "a"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, signedIn(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.NEWER_VERSION, e.getError());
		assertEquals("3.0.0", e.getDiagnostic().getValues().get("version"));
	}
}
