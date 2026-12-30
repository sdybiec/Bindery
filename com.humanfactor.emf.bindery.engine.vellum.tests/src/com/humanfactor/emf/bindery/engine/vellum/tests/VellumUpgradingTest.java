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

import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.TITLE;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.issues;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.set;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.signedIn;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.titles;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.repository.admin.health.MaintenanceMode;
import com.humanfactor.emf.repository.blob.InMemoryBlobStore;
import com.humanfactor.emf.repository.change.ChangePackage;
import com.humanfactor.emf.repository.change.LogMessage;
import com.humanfactor.emf.repository.launch.ServerLauncher;
import com.humanfactor.emf.repository.migration.AttributeRenameMigration;
import com.humanfactor.emf.repository.migration.MigrationService;
import com.humanfactor.emf.repository.migration.MigrationStrategy;
import com.humanfactor.emf.repository.model.Project;
import com.humanfactor.emf.repository.security.AclAuthorizationStrategy;
import com.humanfactor.emf.repository.security.InMemoryAuthenticationStrategy;
import com.humanfactor.emf.repository.security.SessionManager;
import com.humanfactor.emf.repository.server.RepositoryService;
import com.humanfactor.emf.repository.server.SecuredRepositoryService;
import com.humanfactor.emf.repository.server.VersioningEngine;
import com.humanfactor.emf.repository.server.persistence.InMemoryPersistenceProvider;
import com.humanfactor.emf.repository.transport.http.server.RepositoryHttpServer;
import com.humanfactor.emf.repository.version.VersionId;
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
		List<EObject> issuesOf(EObject root) {
			return (List<EObject>) root.eGet(issues);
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
		/** Whether it is an older application's, which knows only 1.0.0. */
		boolean older;
		/** Whether 2.0.0 has no place for a title, and gives every issue the same summary. */
		boolean forgetsTitles;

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
			if (forgetsTitles) {
				xmi = xmi.replaceAll(" title=\"[^\"]*\"", " title=\"new\"");
			}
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
				return !older;
			}
			if (!older && NEW.equals(contentType)) {
				return false;
			}
			if (contentType.startsWith("http://bindery.test/vellum/tracker/")) {
				throw new NewerVersionException(contentType, getMostRecentContentType());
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
			return older ? OLD : NEW;
		}

		@Override
		public void setResourceSet(ResourceSet resourceSet) {
		}
	}

	/**
	 * The server-side migration from 1.0.0 to 2.0.0 an operator runs (Vellum's {@code migrate}): renames each issue's
	 * {@code title} to {@code summary} and records 2.0.0 as the project's metamodel, as a
	 * {@code CambiumMigrationStrategy} would.
	 */
	static final class ToV2 implements MigrationStrategy {
		@Override
		public Project migrate(Project state) {
			return new AttributeRenameMigration("title", "summary").migrate(state);
		}

		@Override
		public Optional<String> targetMetamodelId() {
			return Optional.of(NEW);
		}
	}

	/** {@link ToV2} for a 2.0.0 that has no place for a title: every issue's summary is "new". */
	static final class ToV2ForgettingTitles implements MigrationStrategy {
		@Override
		public Project migrate(Project state) {
			Project upgraded = new ToV2().migrate(state);
			for (var id : upgraded.elementIds()) {
				if (upgraded.elementForReading(id).getAttribute("summary") != null) {
					upgraded.element(id).setAttribute("summary", "new");
				}
			}
			return upgraded;
		}

		@Override
		public Optional<String> targetMetamodelId() {
			return Optional.of(NEW);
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
		server.admin().withMigration("tracker-2", new ToV2()).withMigration("tracker-2-forgetting",
				new ToV2ForgettingTitles());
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

	// --- History of a migrated project (ON-06, SPI-05) ---

	/** Migrates {@code uri}'s project on the server from 1.0.0 to 2.0.0, as an operator would. */
	static void migrate(URI uri) {
		migrate(uri, "tracker-2");
	}

	static void migrate(URI uri, String migration) {
		String project = uri.segment(0);
		var operator = server.sessions().login(new com.humanfactor.emf.repository.security.Credentials("admin", "admin"))
				.id();
		server.admin().migrate(operator, project, "trunk", migration);
	}

	/**
	 * A project with four versions: the writer shares a 1.0.0 tracker with an issue "a" ("Created by Bindery") and
	 * retitles it "b" ("Retitled"); an operator migrates the project to 2.0.0 ("migrate tracker-2"); then this client,
	 * at 2.0.0, changes its summary to "c" ("Summarized").
	 *
	 * @return this client's document, open on the migrated project
	 */
	EDocument migratedWithHistory() throws Exception {
		URI uri = uri(project);
		EDocument old = writer.create(uri, tracker("Orders", "a"), signedIn(), null);
		set(old, issues(old.getRoot()).get(0), TITLE, "b");
		((VellumDocument) old).commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Retitled"), null);
		old.close(UnsavedChanges.DISCARD, null, null);
		migrate(uri);
		EDocument doc = engine.open(uri, signedIn(Decision.CANCEL, new ArrayList<>()), null);
		assertFalse(doc.isUpgradeNeeded(), "the project is at 2.0.0 now");
		set(doc, V2.issuesOf(doc.getRoot()).get(0), V2.summary(), "c");
		((VellumDocument) doc).commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Summarized"), null);
		return doc;
	}

	@Test
	void edoc202_aBranchStillAtTheOlderVersionOpensUpgradedButTheDocumentDoesNotSwitchToIt() throws Exception {
		URI uri = uri(project);
		EDocument old = writer.create(uri, tracker("Orders", "a"), signedIn(), null);
		old.getBranches().createBranch("draft", null, null);
		old.getBranches().switchTo("draft", null);
		set(old, issues(old.getRoot()).get(0), TITLE, "drafted");
		((VellumDocument) old).commit(null, null);
		old.close(UnsavedChanges.DISCARD, null, null);
		migrate(uri); // trunk only
		EDocument doc = engine.open(uri, signedIn(Decision.CONTINUE, new ArrayList<>()), null);
		assertFalse(doc.isReadOnly());

		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.getBranches().switchTo("draft", null));
		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals("trunk", doc.getBranches().getBranch());
		assertEquals(NEW, doc.getContentType());
		e = assertThrows(EDocumentException.class, () -> doc.getBranches().merge("draft", null));
		assertEquals(EDocumentError.UNREADABLE, e.getError());
		assertEquals(List.of("a"), V2.summaries(doc.getRoot()));
		doc.close(UnsavedChanges.DISCARD, null, null);

		Map<String, Object> onDraft = new HashMap<>(signedIn(Decision.CONTINUE, new ArrayList<>()));
		onDraft.put(EDocument.OPTION_BRANCH, "draft");
		EDocument draft = engine.open(uri, onDraft, null);
		assertTrue(draft.isUpgradeNeeded(), "SPI-05: shown upgraded, read-only");
		assertTrue(draft.isReadOnly());
		assertEquals(List.of("drafted"), V2.summaries(draft.getRoot()));
	}

	static EDocumentCommit commented(EDocumentHistory history, String comment) throws EDocumentException {
		return history.getCommits(null).stream().filter(c -> c.comment().equals(comment)).findFirst().orElseThrow();
	}

	@Test
	void on06_spi05_aVersionFromBeforeAMigrationOpensUpgradedReadOnlyWithoutAsking() throws Exception {
		EDocument doc = migratedWithHistory();
		EDocumentHistory history = doc.getHistory();
		assertEquals(List.of("Summarized", "migrate tracker-2", "Retitled", "Created by Bindery"),
				history.getCommits(null).stream().map(EDocumentCommit::comment).toList());
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument past = history.open(commented(history, "Retitled"), signedIn(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty(), "EDOC-202: a past version opens read-only, so it doesn't ask");
		assertEquals(1, upgrader.upgrades);
		assertTrue(past.isReadOnly());
		assertTrue(past.isUpgradeNeeded(), "SPI-05: the version is stored at 1.0.0 and shown upgraded");
		assertEquals(NEW, past.getContentType());
		assertEquals("Orders", past.getRoot().eGet(V2.name()));
		assertEquals(List.of("b"), V2.summaries(past.getRoot()), "the version as it was, upgraded");
		assertEquals(List.of("c"), V2.summaries(doc.getRoot()), "the document is as it is now");
		EDocumentException e = assertThrows(EDocumentException.class, () -> past.save(null, null));
		assertEquals(EDocumentError.READ_ONLY, e.getError());
		// Elements pair by Vellum element ID, which the upgraded copy keeps.
		EObject then = V2.issuesOf(past.getRoot()).get(0);
		EObject now = V2.issuesOf(doc.getRoot()).get(0);
		assertSame(now, history.getCounterpart(then, doc));
		assertSame(then, history.getCounterpart(now, past));
		assertSame(past.getRoot(), history.getCounterpart(doc.getRoot(), past));
		// Its history stops at it.
		assertEquals(List.of("Retitled", "Created by Bindery"),
				past.getHistory().getCommits(null).stream().map(EDocumentCommit::comment).toList());
		past.close(UnsavedChanges.DISCARD, null, null);
	}

	@Test
	void on06_spi05_versionsFromTheMigrationOnOpenWithoutUpgrading() throws Exception {
		EDocument doc = migratedWithHistory();
		EDocumentHistory history = doc.getHistory();

		EDocument migrated = history.open(commented(history, "migrate tracker-2"), null, null);

		assertEquals(0, upgrader.upgrades);
		assertFalse(migrated.isUpgradeNeeded());
		assertTrue(migrated.isReadOnly());
		assertEquals(NEW, migrated.getContentType());
		assertEquals(List.of("b"), V2.summaries(migrated.getRoot()));
		EObject issue = V2.issuesOf(migrated.getRoot()).get(0);
		assertSame(V2.issuesOf(doc.getRoot()).get(0), history.getCounterpart(issue, doc));
	}

	@Test
	void edoc203_aFailedUpgradeFailsOpeningAVersionFromBeforeAMigration() throws Exception {
		EDocument doc = migratedWithHistory();
		EDocumentHistory history = doc.getHistory();
		EDocumentCommit retitled = commented(history, "Retitled");
		upgrader.failure = new ModelEvolutionException("step 1 of 1 (rename title) failed");

		EDocumentException e = assertThrows(EDocumentException.class, () -> history.open(retitled, null, null));

		assertEquals(EDocumentError.UPGRADE_FAILED, e.getError());
		assertEquals("step 1 of 1 (rename title) failed", e.getDiagnostic().getValues().get("detail"));
		upgrader.failure = null;
		assertEquals(List.of("b"), V2.summaries(history.open(retitled, null, null).getRoot()));
	}

	@Test
	void on06_withoutAnUpgraderAVersionFromBeforeAMigrationOpensAsStored() throws Exception {
		EDocument doc = migratedWithHistory();
		doc.close(UnsavedChanges.DISCARD, null, null);
		// A client with no upgrader for the tracker, but with both versions of its metamodel installed.
		VellumDocumentEngine plain = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP,
				() -> dir.resolve("plain"), XmiUpgrading::new);
		try {
			EDocument now = plain.open(uri(project), signedIn(), null);
			EDocumentHistory history = now.getHistory();

			EDocument past = history.open(commented(history, "Retitled"), null, null);

			assertFalse(past.isUpgradeNeeded());
			assertEquals(OLD, past.getContentType(), "read under the metamodel the server recorded for it");
			assertEquals(List.of("b"), titles(past));
			assertSame(V2.issuesOf(now.getRoot()).get(0), history.getCounterpart(issues(past.getRoot()).get(0), now));
		} finally {
			plain.dispose();
		}
	}

	// --- Replicas (REP-01, REP-04, REP-05) ---

	private static EDocumentReplica replica(VellumDocumentEngine of, URI uri, Map<String, Object> more) throws Exception {
		Map<String, Object> options = new HashMap<>(signedIn());
		options.put(EDocumentReplicas.OPTION_UPDATE_DELAY, Duration.ofMillis(50));
		options.putAll(more);
		return of.getReplicas().open(uri, options, null, null);
	}

	private static List<String> summaries(EDocumentReplica replica) {
		return replica.read(model -> V2.summaries(model.getRoot()));
	}

	private static List<String> oldTitles(EDocumentReplica replica) {
		return replica.read(model -> issues(model.getRoot()).stream()
				.map(issue -> (String) issue.eGet(VellumDocumentEngineTest.TITLE)).toList());
	}

	private static EDocumentException awaitProblem(EDocumentReplica replica) throws Exception {
		long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
		while (replica.getProblem() == null) {
			assertTrue(System.nanoTime() < deadline, "the replica has no problem");
			Thread.sleep(50);
		}
		return replica.getProblem();
	}

	@Test
	void edoc202_aReplicaOfAnOlderProjectIsNotUpgraded() throws Exception {
		URI uri = shareOld("a");

		EDocumentException e = assertThrows(EDocumentException.class, () -> replica(engine, uri, Map.of()));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError(), e.getMessage());
		assertEquals("1.0.0", e.getDiagnostic().getValues().get("from"));
		assertEquals("2.0.0", e.getDiagnostic().getValues().get("to"));
	}

	@Test
	void rep01_aReplicaOfTheApplicationsOwnVersion() throws Exception {
		URI uri = uri(project);
		engine.create(uri, V2.newTracker("Orders", "a"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);

		assertEquals(List.of("a"), summaries(replica(engine, uri, Map.of())));
	}

	@Test
	void edoc204_aReplicaOfANewerProject() throws Exception {
		URI uri = uri(project);
		writer.create(uri, V3.newTracker("Orders", "a"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);

		EDocumentException e = assertThrows(EDocumentException.class, () -> replica(engine, uri, Map.of()));
		assertEquals(EDocumentError.NEWER_VERSION, e.getError(), e.getMessage());
		assertEquals("3.0.0", e.getDiagnostic().getValues().get("version"));

		Object installed = EPackage.Registry.INSTANCE.remove(NEWER);
		try {
			e = assertThrows(EDocumentException.class, () -> replica(writer, uri, Map.of()));
			assertEquals(EDocumentError.UNKNOWN_CONTENT_TYPE, e.getError(), e.getMessage());
			assertEquals(NEWER, e.getDiagnostic().getValues().get("nsUri"));
		} finally {
			EPackage.Registry.INSTANCE.put(NEWER, installed);
		}
	}

	@Test
	void edoc204_aRunningReplicaKeepsItsVersionWhenTheProjectIsUpgraded() throws Exception {
		URI uri = shareOld("a", "b");
		upgrader.older = true;
		Map<String, Object> saved = Map.of(EDocumentReplicas.OPTION_FOLDER, dir.resolve("replica").toFile());
		EDocumentReplica replica = replica(engine, uri, saved);
		EDocumentReplica withoutUpgraders = replica(writer, uri, Map.of());

		migrate(uri);
		assertThrows(EDocumentException.class, () -> replica.refresh(null));

		EDocumentException problem = awaitProblem(replica);
		assertEquals(EDocumentError.NEWER_VERSION, problem.getError(), problem.getMessage());
		assertEquals("2.0.0", problem.getDiagnostic().getValues().get("version"));
		assertEquals(List.of("a", "b"), oldTitles(replica));
		assertEquals(EDocumentError.NEWER_VERSION,
				assertThrows(EDocumentException.class, () -> replica(engine, uri, Map.of())).getError());
		// it has 2.0.0 installed, but its readers have seen 1.0.0
		assertThrows(EDocumentException.class, () -> withoutUpgraders.refresh(null));
		problem = awaitProblem(withoutUpgraders);
		assertEquals(EDocumentError.UNKNOWN_CONTENT_TYPE, problem.getError(), problem.getMessage());
		assertEquals(NEW, problem.getDiagnostic().getValues().get("nsUri"));
		assertEquals(List.of("a", "b"), oldTitles(withoutUpgraders));

		// the updated application, with the folder saved under the older version
		replica.close();
		upgrader.older = false;
		EDocumentReplica upgraded = replica(engine, uri, saved);
		assertEquals(List.of("a", "b"), summaries(upgraded));
		assertEquals(replica.<List<String>, RuntimeException>read(model -> issues(model.getRoot()).stream().map(model::getID).toList()),
				upgraded.<List<String>, RuntimeException>read(model -> V2.issuesOf(model.getRoot()).stream().map(model::getID).toList()),
				"elements keep their IDs");
	}

	@Test
	void rep05_aFolderOfAnotherVersionDoesNotReplaceTheServer() throws Exception {
		URI uri = shareOld("a");
		Map<String, Object> saved = Map.of(EDocumentReplicas.OPTION_FOLDER, dir.resolve("replica").toFile());
		replica(writer, uri, saved).close();
		VellumDocumentEngine cutOff = new VellumDocumentEngine(() -> engines,
				name -> VellumDocumentEngine.HTTP.connect("localhost:1"), () -> dir.resolve("cut-off"), () -> {
					XmiUpgrading upgrading = new XmiUpgrading();
					upgrading.register(upgrader);
					return upgrading;
				});

		EDocumentException e = assertThrows(EDocumentException.class, () -> replica(cutOff, uri, saved));

		assertEquals(EDocumentError.SERVER_UNREACHABLE, e.getError(), e.getMessage());
	}

	/** A server of its own, whose store a test can make forget which metamodel each version was stored under. */
	static final class ForgetfulServer implements AutoCloseable {

		final InMemoryPersistenceProvider store = new InMemoryPersistenceProvider();
		final VersioningEngine versions;
		final RepositoryHttpServer http;

		/** @param snapshotInterval how many versions apart the server stores one whole */
		ForgetfulServer(int snapshotInterval) throws Exception {
			versions = new VersioningEngine(store, snapshotInterval);
			SessionManager sessions = new SessionManager(
					new InMemoryAuthenticationStrategy().addUser("admin", "admin"));
			http = new RepositoryHttpServer(
					new SecuredRepositoryService(new RepositoryService(versions), sessions, new AclAuthorizationStrategy()), sessions, 0)
							.withBlobStore(new InMemoryBlobStore()).start();
		}

		URI uri(String name) {
			return URI.createURI("vellum://localhost:" + http.port() + "/" + name + "/" + name);
		}

		/** Migrates the project from 1.0.0 to 2.0.0, as an operator would. */
		void migrate(String project) {
			MaintenanceMode maintenance = new MaintenanceMode();
			maintenance.enter(project);
			new MigrationService(versions, maintenance).migrate(project, "trunk", new ToV2(),
					new LogMessage("admin", Instant.now(), "Migrated"));
		}

		/** Leaves the project as a server older than Vellum 1.3.0 left it: no version says its metamodel. */
		void forget(String project) {
			for (String id : store.versionMetamodels(project).keySet()) {
				store.setVersionMetamodel(project, VersionId.of(id), null);
			}
			assertTrue(store.versionMetamodels(project).isEmpty());
		}

		@Override
		public void close() throws Exception {
			http.stop();
		}
	}

	@Test
	void edoc301_aVersionWithNoRecordedMetamodelIsntOpenedAcrossAMigration() throws Exception {
		try (ForgetfulServer old = new ForgetfulServer(100)) {
			URI uri = old.uri(project);
			EDocument before = writer.create(uri, tracker("Orders", "a"), signedIn(), null);
			set(before, issues(before.getRoot()).get(0), TITLE, "b");
			((VellumDocument) before).commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Retitled"), null);
			old.forget(project);

			// Nothing was migrated yet, so the document's metamodel is the right one.
			EDocumentHistory earlier = before.getHistory();
			assertEquals(List.of("a"),
					titles(earlier.open(commented(earlier, "Created by Bindery"), signedIn(), null)));
			before.close(UnsavedChanges.DISCARD, null, null);

			old.migrate(project);
			EDocument doc = engine.open(uri, signedIn(Decision.CANCEL, new ArrayList<>()), null);
			set(doc, V2.issuesOf(doc.getRoot()).get(0), V2.summary(), "c");
			((VellumDocument) doc).commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Summarized"), null);
			EDocumentHistory history = doc.getHistory();
			EDocument recorded = history.open(commented(history, "Retitled"), null, null);
			assertEquals(List.of("b"), V2.summaries(recorded.getRoot()), "recorded, so it opens upgraded");
			old.forget(project);

			for (String comment : List.of("Retitled", "Created by Bindery")) {
				EDocumentCommit commit = commented(history, comment);
				EDocumentException e = assertThrows(EDocumentException.class, () -> history.open(commit, null, null));
				assertEquals(EDocumentError.UNREADABLE, e.getError());
				assertTrue(e.getMessage().contains("the server didn't record"), e.getMessage());
			}
			// From the migration on, the document's metamodel is the right one.
			assertEquals(List.of("b"),
					V2.summaries(history.open(commented(history, "Migrated"), null, null).getRoot()));
			assertEquals(List.of("c"),
					V2.summaries(history.open(commented(history, "Summarized"), null, null).getRoot()));
			// Between two versions from before it nothing was migrated either.
			EDocumentHistory past = recorded.getHistory();
			assertNotNull(past.open(commented(past, "Created by Bindery"), null, null).getRoot());
		}
	}

	@Test
	void on06_aVersionStoredWholeOrWithoutOperationsIsntTakenForAMigration() throws Exception {
		for (int snapshotInterval : new int[] { 1, 100 }) {
			try (ForgetfulServer old = new ForgetfulServer(snapshotInterval)) {
				URI uri = old.uri(project + snapshotInterval);
				EDocument doc = writer.create(uri, tracker("Orders", "a"), signedIn(), null);
				if (snapshotInterval == 1) {
					set(doc, issues(doc.getRoot()).get(0), TITLE, "b");
					((VellumDocument) doc).commit(null, null); // stored whole
				} else {
					LogMessage empty = new LogMessage("admin", Instant.now(), "Empty");
					old.versions.commit(uri.segment(0), new ChangePackage(List.of(), empty), empty);
					((VellumDocument) doc).update(null, null);
				}
				old.forget(uri.segment(0));
				EDocumentHistory history = doc.getHistory();
				assertEquals(2, history.getCommits(null).size());

				EDocument first = history.open(commented(history, "Created by Bindery"), null, null);

				assertEquals(List.of("a"), titles(first));
			}
		}
	}

	// --- A local copy from before the server was upgraded (SPI-05) ---

	/** An application at 1.0.0, without the upgrader, using this client's workspace folder: this client before its update. */
	VellumDocumentEngine myOldApplication() {
		return new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("mine"),
				XmiUpgrading::new);
	}

	@Test
	void spi05_aCopyWithNothingUncommittedIsCheckedOutAgainAfterTheServerIsUpgraded() throws Exception {
		URI uri = uri(project);
		VellumDocumentEngine before = myOldApplication();
		before.create(uri, tracker("Orders", "a"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		before.dispose();
		migrate(uri);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, signedIn(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty(), "the project is at 2.0.0, so there is nothing to upgrade and nothing to ask");
		assertFalse(doc.isUpgradeNeeded());
		assertFalse(doc.isReadOnly());
		assertEquals(NEW, doc.getContentType());
		assertEquals(List.of("a"), V2.summaries(doc.getRoot()));
		set(doc, V2.issuesOf(doc.getRoot()).get(0), V2.summary(), "b");
		((VellumDocument) doc).commit(null, null);
		doc.close(UnsavedChanges.DISCARD, null, null);
		// The copy was replaced: it opens at 2.0.0 from now on.
		EDocument again = engine.open(uri, signedIn(Decision.CANCEL, asked), null);
		assertFalse(again.isReadOnly());
		assertEquals(List.of("b"), V2.summaries(again.getRoot()));
	}

	/** Shares "a" and "b", then saves, uncommitted, "mine" as the first issue's title in this client's local copy. */
	URI savedBeforeTheUpgrade() throws Exception {
		URI uri = uri(project);
		VellumDocumentEngine before = myOldApplication();
		EDocument mine = before.create(uri, tracker("Orders", "a", "b"), signedIn(), null);
		set(mine, issues(mine.getRoot()).get(0), TITLE, "mine");
		mine.save(null, null);
		mine.close(UnsavedChanges.DISCARD, null, null);
		before.dispose();
		return uri;
	}

	/** Commits {@code title} as issue {@code index}'s title, as another user before the upgrade. */
	void anotherUserCommits(URI uri, int index, String title) throws Exception {
		EDocument theirs = writer.open(uri, signedIn(), null);
		set(theirs, issues(theirs.getRoot()).get(index), TITLE, title);
		((VellumDocument) theirs).commit(null, null);
		theirs.close(UnsavedChanges.DISCARD, null, null);
	}

	@Test
	void spi05_uncommittedChangesAreCarriedAcrossTheServersUpgrade() throws Exception {
		URI uri = savedBeforeTheUpgrade();
		anotherUserCommits(uri, 1, "theirs");
		migrate(uri);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, signedIn(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty(), "nothing is lost, so there is nothing to ask");
		assertFalse(doc.isReadOnly());
		assertFalse(doc.isUpgradeNeeded());
		assertEquals(NEW, doc.getContentType());
		assertEquals(List.of("mine", "theirs"), V2.summaries(doc.getRoot()));
		assertTrue(((VellumDocument) doc).isCommitNeeded(), "carried, not committed");
		doc.close(UnsavedChanges.DISCARD, null, null);

		// The local copy is the carried one now: it opens without upgrading again, and commits.
		int upgrades = upgrader.upgrades;
		doc = engine.open(uri, signedIn(Decision.CANCEL, asked), null);
		assertEquals(upgrades, upgrader.upgrades);
		assertEquals(List.of("mine", "theirs"), V2.summaries(doc.getRoot()));
		((VellumDocument) doc).commit(null, null);
		VellumDocumentEngine colleague = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP,
				() -> dir.resolve("colleague"), XmiUpgrading::new);
		try {
			assertEquals(List.of("mine", "theirs"),
					V2.summaries(colleague.open(uri, signedIn(), null).getRoot()));
		} finally {
			colleague.dispose();
		}
	}

	/**
	 * Cancels, then opens twice, since neither may change the copy, and checks what EDOC-206 says about why the changes
	 * weren't carried.
	 */
	void opensTheKeptCopyReadOnly(URI uri, String why, String... summaries) throws Exception {
		EDocumentException cancelled = assertThrows(EDocumentException.class,
				() -> engine.open(uri, signedIn(Decision.CANCEL, new ArrayList<>()), null));
		assertEquals(EDocumentError.CHANGES_NOT_CARRIED, cancelled.getError());
		for (int time = 1; time <= 2; time++) {
			List<EDocumentDiagnostic> asked = new ArrayList<>();
			EDocument doc = engine.open(uri, signedIn(Decision.CONTINUE, asked), null);
			assertTrue(doc.isReadOnly());
			assertEquals(List.of(summaries), V2.summaries(doc.getRoot()));
			assertEquals(1, asked.size());
			assertEquals(EDocumentError.CHANGES_NOT_CARRIED, asked.get(0).getError());
			assertEquals("Your uncommitted changes to " + engine.getDisplayName(uri)
					+ " can't move to version 2.0.0 of its metamodel: " + why + ".", asked.get(0).getMessage());
			assertNotNull(asked.get(0).getException(), "Vellum's own reason, for Details");
			doc.close(UnsavedChanges.DISCARD, null, null);
		}
	}

	@Test
	void edoc206_changesThatConflictWithCommitsBeforeTheUpgradeAreKeptReadOnly() throws Exception {
		URI uri = savedBeforeTheUpgrade();
		anotherUserCommits(uri, 0, "theirs");
		migrate(uri);

		opensTheKeptCopyReadOnly(uri, "they conflict with changes committed before the upgrade", "mine", "b");
	}

	@Test
	void edoc206_changesTheNewVersionHasNoPlaceForAreKeptReadOnly() throws Exception {
		URI uri = savedBeforeTheUpgrade();
		upgrader.forgetsTitles = true;
		migrate(uri, "tracker-2-forgetting");

		opensTheKeptCopyReadOnly(uri, "it has no place for your changes to 1 element", "new", "new");
	}

	@Test
	void edoc206_changesAreKeptReadOnlyWhenThisApplicationsUpgradeIsNotTheServers() throws Exception {
		URI uri = savedBeforeTheUpgrade();
		migrate(uri, "tracker-2-forgetting");

		opensTheKeptCopyReadOnly(uri, "this application's upgrade differs from the server's", "mine", "b");
	}

	@Test
	void edoc202_cancellingWhileChangesAreCarriedFailsOpenAndKeepsThem() throws Exception {
		URI uri = savedBeforeTheUpgrade();
		migrate(uri);
		upgrader.failure = new com.humanfactor.emf.upgrade.MigrationCancelledException("cancelled");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, signedIn(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		upgrader.failure = null;
		assertEquals(List.of("mine", "b"),
				V2.summaries(engine.open(uri, signedIn(Decision.CANCEL, new ArrayList<>()), null).getRoot()));
	}

	// --- While and after an operator upgrades, for a document that is open ---

	@Test
	void edoc604_aProjectClosedForMaintenanceRefusesCommitAndSyncAndKeepsTheChanges() throws Exception {
		URI uri = shareOld("a");
		EDocument doc = writer.open(uri, signedIn(), null);
		set(doc, issues(doc.getRoot()).get(0), TITLE, "mine");
		var operator = server.sessions().login(new com.humanfactor.emf.repository.security.Credentials("admin", "admin"))
				.id();
		server.admin().enterMaintenance(operator, uri.segment(0), "Upgrading (about an hour). Back at 5 pm.");
		try {
			for (org.junit.jupiter.api.function.Executable send : List.<org.junit.jupiter.api.function.Executable>of(
					() -> ((VellumDocument) doc).commit(null, null), () -> ((VellumDocument) doc).sync(null, null))) {
				EDocumentException e = assertThrows(EDocumentException.class, send);
				assertEquals(EDocumentError.IN_MAINTENANCE, e.getError());
				assertTrue(e.getMessage().endsWith(" right now: Upgrading (about an hour). Back at 5 pm."),
						e.getMessage());
				assertTrue(((VellumDocument) doc).isCommitNeeded());
			}
		} finally {
			server.admin().exitMaintenance(operator, uri.segment(0));
		}
		server.admin().enterMaintenance(operator, uri.segment(0), "");
		EDocumentException unexplained = assertThrows(EDocumentException.class,
				() -> ((VellumDocument) doc).commit(null, null));
		server.admin().exitMaintenance(operator, uri.segment(0));
		assertTrue(unexplained.getMessage().endsWith(" right now: the project is closed for maintenance."),
				unexplained.getMessage());
		((VellumDocument) doc).commit(null, null);
		assertFalse(((VellumDocument) doc).isCommitNeeded());
	}

	@Test
	void edoc301_updateOfADocumentOpenAcrossTheUpgradeSaysToOpenItAgain() throws Exception {
		URI uri = shareOld("a");
		EDocument doc = writer.open(uri, signedIn(), null);
		migrate(uri);

		EDocumentException e = assertThrows(EDocumentException.class, () -> ((VellumDocument) doc).update(null, null));

		assertEquals(EDocumentError.UNREADABLE, e.getError());
		assertTrue(e.getMessage().contains("open it again"), e.getMessage());
		assertEquals(List.of("a"), titles(doc));
	}
}
