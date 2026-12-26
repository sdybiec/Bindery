/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.migration.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.XMIResource;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.eclipse.emf.emfstore.internal.common.model.Project;
import org.eclipse.emf.emfstore.internal.common.model.impl.NotifiableIdEObjectCollectionImpl;
import org.eclipse.emf.emfstore.internal.common.model.util.ModelUtil;
import org.eclipse.emf.emfstore.internal.server.model.versioning.ChangePackage;
import org.eclipse.emf.emfstore.internal.server.model.versioning.PrimaryVersionSpec;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.AbstractOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.FeatureOperation;
import org.eclipse.emf.emfstore.migration.cambium.CambiumMigrator;
import org.eclipse.emf.emfstore.migration.cambium.CambiumUpgraders;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;

/**
 * Upgrading EMFStore projects with Cambium (02-engines.md, EMFStore engine, Upgrading; SPI-05), against the EMFStore
 * server in this JVM: the server upgrades its projects and their history when run in its migration mode, and
 * the fork's migrator upgrades a client's local copy with its uncommitted changes.
 */
class EmfStoreUpgradingTest {

	private static final NullProgressMonitor MONITOR = new NullProgressMonitor();

	private static TestServer server;
	private static TrackerEvolution tracker;
	private static TrackerEvolution.Version old;
	private static TrackerEvolution.Version current;

	private EmfStoreDocumentEngine engine;
	private Map<String, Object> options;
	private final List<ESLocalProject> otherCopies = new ArrayList<>();
	private final List<EmfStoreDocumentEngine> engines = new ArrayList<>();

	@BeforeAll
	static void startServer() throws Exception {
		tracker = TrackerEvolution.get();
		CambiumUpgraders.getDefault().register(tracker.upgrader());
		server = TestServer.start();
		old = tracker.version(TrackerEvolution.OLD);
		current = tracker.version(TrackerEvolution.NEW);
	}

	@BeforeEach
	void createEngine() {
		engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(java.time.Duration.ZERO);
		options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	@AfterEach
	void disposeEngine() throws Exception {
		engine.dispose();
		engines.forEach(EmfStoreDocumentEngine::dispose);
		for (ESLocalProject copy : otherCopies) {
			copy.delete(MONITOR);
		}
	}

	// --- The server ---

	@Test
	void spi05_theServerUpgradesItsProjectsAndTheirHistoryInMigrationMode() throws Exception {
		EmfStoreDocument document = create("Upgraded on the server", "One", "Two");
		set(document, issue(document, 0), old.title(), "First");
		set(document, issue(document, 1), old.notes(), "Dropped in 2.0.0");
		document.commit(options, null);
		add(document, "Three");
		document.commit(options, null);
		URI uri = document.getURI();
		String projectId = uri.segment(0);
		document.close(EDocument.UnsavedChanges.DISCARD, options, null);
		deleteLocalCopies(projectId);

		server.migrate();

		EmfStoreDocument upgraded = (EmfStoreDocument) engine.checkout(uri, options, null);
		assertEquals(TrackerEvolution.NEW, upgraded.getRoot().eClass().getEPackage().getNsURI());
		assertEquals(List.of("First", "Two", "Three"), current.titlesOf(upgraded.getRoot()));
		assertFalse(upgraded.isReadOnly(), "nothing older is left to upgrade");

		// The upgraded states' checksums match, so Commit and Update go on working.
		set(upgraded, current.issuesOf(upgraded.getRoot()).get(0), current.title(), "Renamed after the upgrade");
		upgraded.commit(options, null);
		ESLocalProject theirs = otherCopy(projectId, null);
		assertEquals(List.of("Renamed after the upgrade", "Two", "Three"),
				current.titlesOf(theirs.getModelElements().get(0)));

		// History: an older version is checked out upgraded too, built from the upgraded first state and operations.
		ESLocalProject first = otherCopy(projectId, 1);
		assertEquals(TrackerEvolution.NEW, first.getModelElements().get(0).eClass().getEPackage().getNsURI());
		assertEquals(List.of("First", "Two"), current.titlesOf(first.getModelElements().get(0)));
	}

	@Test
	void edoc705_aCopyThatWasNotUpgradedCannotCommitToAnUpgradedServer() throws Exception {
		EmfStoreDocument document = create("Left behind", "One");
		// EMFStore keeps no checksum for a project's first version, so the copy is based on the second.
		set(document, issue(document, 0), old.title(), "Committed");
		document.commit(options, null);
		server.migrate();
		set(document, issue(document, 0), old.title(), "Pending");

		EDocumentException e = assertThrows(EDocumentException.class, () -> document.commit(options, null));

		assertEquals(EDocumentError.DIFFERENT_HISTORY, e.getError(), e.getMessage());
		assertEquals("Pending", issue(document, 0).eGet(old.title()));
		assertTrue(document.isCommitNeeded(), "the copy keeps its change");
	}

	// --- A client's local copy ---

	@Test
	void edoc301_aLocalCopyThatCannotBeUpgradedKeepsTheWorkspaceClosed() {
		EDocumentException e = TestServer.openWithBrokenCopy();

		assertEquals(EDocumentError.UNREADABLE, e.getError(), e.getMessage());
		assertTrue(e.getMessage().contains("ps-broken"), e.getMessage());
	}

	@Test
	void spi05_aLocalCopyAndItsUncommittedChangesAreUpgraded() throws Exception {
		CambiumUpgraders upgrading = new CambiumUpgraders();
		upgrading.register(tracker.upgrader());
		EmfStoreDocument document = create("Upgraded locally", "One", "Two");
		// EMFStore keeps no checksum for a project's first version, so the copy is based on the second.
		set(document, issue(document, 0), old.title(), "Committed");
		document.commit(options, null);
		set(document, issue(document, 0), old.title(), "First");
		set(document, issue(document, 1), old.notes(), "Dropped in 2.0.0");
		add(document, "Three");
		document.save(options, null);
		Path stored = copyOf(localCopyFolder(document.getURI().segment(0)));
		Map<String, Object> idsBefore = ids(load(stored.resolve("project.ecp")));

		assertTrue(new CambiumMigrator(upgrading).migrate(stored));

		Resource state = load(stored.resolve("project.ecp"));
		Project project = (Project) state.getContents().get(0);
		EObject board = project.getModelElements().get(0);
		assertEquals(TrackerEvolution.NEW, board.eClass().getEPackage().getNsURI());
		assertEquals(List.of("First", "Two", "Three"), current.titlesOf(board));
		assertEquals(idsBefore.keySet(), ids(state).keySet(), "every element keeps its ID");

		ChangePackage local = (ChangePackage) load(stored.resolve("operations.eoc")).getContents().get(0);
		List<String> features = new ArrayList<>();
		for (Iterator<EObject> all = local.eAllContents(); all.hasNext();) {
			if (all.next() instanceof FeatureOperation operation) {
				features.add(operation.getFeatureName());
			}
		}
		assertTrue(features.contains("name"), features::toString);
		assertFalse(features.contains("title"), features::toString);
		assertFalse(features.contains("notes"), "operations on a dropped feature are removed: " + features);

		Project base = (Project) ((NotifiableIdEObjectCollectionImpl) project).copy();
		for (AbstractOperation operation : local.reverse().getOperations()) {
			operation.apply(base);
		}
		EObject space = load(stored.resolve("projectspace.esp")).getContents().get(0);
		PrimaryVersionSpec baseVersion = (PrimaryVersionSpec) space
				.eGet(space.eClass().getEStructuralFeature("baseVersion"));
		assertEquals(ModelUtil.computeChecksum(base), baseVersion.getProjectStateChecksum(),
				"the base version's checksum is the upgraded base state's");

		assertFalse(new CambiumMigrator(upgrading).migrate(stored), "a second run finds nothing older");
	}

	@Test
	void spi05_withNoUpgradersNothingNeedsMigrating() throws Exception {
		EmfStoreDocument document = create("Nothing to upgrade", "One");
		document.save(options, null);
		Path stored = localCopyFolder(document.getURI().segment(0));
		CambiumMigrator migrator = new CambiumMigrator(new CambiumUpgraders());
		java.util.Set<URI> files = java.util.Set.of(URI.createFileURI(stored.resolve("project.ecp").toString()),
				URI.createFileURI(stored.resolve("operations.eoc").toString()));
		assertEquals(java.util.Set.of(), migrator.canHandle(files), "it handles states and change packages");
		assertEquals(java.util.Set.of(), migrator.needsMigration(files));
	}

	// --- Opening a project the server hasn't upgraded ---

	@Test
	void edoc202_anOlderProjectAsksAndCancelFailsOpenKeepingNoCopy() throws Exception {
		URI uri = shareOld("Declined", "One");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> upgradingEngine().open(uri, asking(Decision.CANCEL, asked), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals(1, asked.size());
		assertEquals("1.0.0", asked.get(0).getValues().get("from"));
		assertEquals("2.0.0", asked.get(0).getValues().get("to"));
		assertFalse(hasLocalCopy(uri.segment(0)), "the copy checked out to look at goes again");
	}

	@Test
	void spi05_continueShowsTheUpgradedCopyReadOnly() throws Exception {
		URI uri = shareOld("Continued", "One", "Two");
		EmfStoreDocumentEngine upgradingEngine = upgradingEngine();

		EDocument doc = upgradingEngine.open(uri, asking(Decision.CONTINUE, new ArrayList<>()), null);

		assertTrue(doc.isUpgradeNeeded());
		assertTrue(doc.isReadOnly());
		assertEquals(TrackerEvolution.NEW, doc.getContentType());
		assertEquals(List.of("One", "Two"), current.titlesOf(doc.getRoot()));
		assertSame(doc.getRoot(), doc.getRootResource().getContents().get(0));
		assertFalse(doc.isSaveNeeded());
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(options, null));
		assertEquals(EDocumentError.READ_ONLY, e.getError());
		doc.close(EDocument.UnsavedChanges.DISCARD, options, null);
		assertFalse(hasLocalCopy(uri.segment(0)), "Close drops the copy checked out to show the upgrade");
	}

	@Test
	void spi05_readOnlyOpensTheUpgradedCopyWithoutAsking() throws Exception {
		URI uri = shareOld("Read-only", "One");
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		Map<String, Object> readOnly = asking(Decision.CANCEL, asked);
		readOnly.put(EDocument.OPTION_READ_ONLY, true);

		EDocument doc = upgradingEngine().open(uri, readOnly, null);

		assertTrue(asked.isEmpty());
		assertTrue(doc.isUpgradeNeeded());
		assertEquals(List.of("One"), current.titlesOf(doc.getRoot()));
	}

	@Test
	void spi05_aLocalCopyAtTheOlderVersionOpensUpgradedAndIsKept() throws Exception {
		EmfStoreDocument document = create("Kept", "One");
		set(document, issue(document, 0), old.title(), "Pending");
		document.save(options, null);
		URI uri = document.getURI();
		document.close(EDocument.UnsavedChanges.DISCARD, options, null);

		EDocument doc = upgradingEngine().open(uri, asking(Decision.CONTINUE, new ArrayList<>()), null);

		assertTrue(doc.isUpgradeNeeded());
		assertEquals(List.of("Pending"), current.titlesOf(doc.getRoot()), "with its pending change");
		doc.close(EDocument.UnsavedChanges.DISCARD, options, null);
		assertTrue(hasLocalCopy(uri.segment(0)), "a local copy kept before stays, with its uncommitted changes");
	}

	@Test
	void spi05_saveAsStoresTheUpgradedCopyAsANewProjectAtTheCurrentVersion() throws Exception {
		URI uri = shareOld("Saved as", "One");
		EmfStoreDocumentEngine upgradingEngine = upgradingEngine();
		EDocument doc = upgradingEngine.open(uri, asking(Decision.CONTINUE, new ArrayList<>()), null);

		doc.saveAs(server.uri().appendSegment("new").appendSegment("Saved as 2.0.0"), options, null);

		assertFalse(doc.isUpgradeNeeded());
		assertFalse(doc.isReadOnly());
		assertEquals(TrackerEvolution.NEW, doc.getContentType());
		assertEquals(List.of("One"), current.titlesOf(doc.getRoot()));
		assertFalse(hasLocalCopy(uri.segment(0)), "the old project's temporary copy goes");
		set(doc, current.issuesOf(doc.getRoot()).get(0), current.title(), "Edited at 2.0.0");
		((EmfStoreDocument) doc).commit(options, null);
		ESLocalProject theirs = otherCopy(doc.getURI().segment(0), null);
		assertEquals(List.of("Edited at 2.0.0"), current.titlesOf(theirs.getModelElements().get(0)));
	}

	// --- Helpers ---

	/** @return an engine whose upgraders know the tracker's evolution, without the shared default's */
	private EmfStoreDocumentEngine upgradingEngine() throws Exception {
		XmiUpgrading upgrading = new XmiUpgrading();
		upgrading.register(tracker.upgrader());
		EmfStoreDocumentEngine upgradingEngine = new EmfStoreDocumentEngine(EDocumentEngines::getDefault,
				() -> upgrading);
		upgradingEngine.setPollInterval(java.time.Duration.ZERO);
		engines.add(upgradingEngine);
		return upgradingEngine;
	}

	/** @return a project shared at the old version, with no local copy left */
	private URI shareOld(String name, String... titles) throws Exception {
		EmfStoreDocument document = create(name, titles);
		URI uri = document.getURI();
		document.close(EDocument.UnsavedChanges.DISCARD, options, null);
		deleteLocalCopies(uri.segment(0));
		return uri;
	}

	private Map<String, Object> asking(Decision decision, List<EDocumentDiagnostic> asked) {
		Map<String, Object> asking = new HashMap<>(options);
		asking.put(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			asked.add(warning);
			return decision;
		});
		return asking;
	}

	private static boolean hasLocalCopy(String projectId) throws Exception {
		for (ESLocalProject local : ESWorkspaceProvider.INSTANCE.getWorkspace().getLocalProjects()) {
			if (local.getRemoteProject() != null
					&& projectId.equals(local.getRemoteProject().getGlobalProjectId().getId())) {
				return true;
			}
		}
		return false;
	}

	private EmfStoreDocument create(String name, String... titles) throws Exception {
		return (EmfStoreDocument) engine.create(server.uri().appendSegment("new").appendSegment(name),
				old.newBoard(name, titles), options, null);
	}

	private EObject issue(EDocument document, int index) {
		return old.issuesOf(document.getRoot()).get(index);
	}

	private static void set(EDocument document, EObject owner, EAttribute feature, Object value) {
		document.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(document.getEditingDomain(), owner, feature, value));
	}

	private static void add(EDocument document, String title) {
		document.getEditingDomain().getCommandStack().execute(AddCommand.create(document.getEditingDomain(),
				document.getRoot(), old.issues(), old.newIssue(title)));
	}

	private static void deleteLocalCopies(String projectId) throws Exception {
		for (ESLocalProject local : new ArrayList<>(ESWorkspaceProvider.INSTANCE.getWorkspace().getLocalProjects())) {
			if (local.getRemoteProject() != null
					&& projectId.equals(local.getRemoteProject().getGlobalProjectId().getId())) {
				local.delete(MONITOR);
			}
		}
	}

	/** @return a local copy of the project at {@code version}, or at the newest if {@code null}, deleted after */
	private ESLocalProject otherCopy(String projectId, Integer version) throws Exception {
		for (ESRemoteProject remote : server.server().getRemoteProjects(server.superUser())) {
			if (projectId.equals(remote.getGlobalProjectId().getId())) {
				ESLocalProject copy = version == null
						? remote.checkout("another user's copy", server.superUser(), MONITOR)
						: remote.checkout("an older version", server.superUser(),
								ESVersionSpec.FACTORY.createPRIMARY(version), MONITOR);
				otherCopies.add(copy);
				return copy;
			}
		}
		throw new AssertionError("No project " + projectId);
	}

	/** @return the {@code ps-*} folder of the local copy of the project */
	private static Path localCopyFolder(String projectId) throws IOException {
		try (Stream<Path> folders = Files.list(TestServer.clientFolder())) {
			for (Path folder : (Iterable<Path>) folders::iterator) {
				Path space = folder.resolve("projectspace.esp");
				if (folder.getFileName().toString().startsWith("ps-") && Files.exists(space)
						&& Files.readString(space).contains(projectId)) {
					return folder;
				}
			}
		}
		throw new AssertionError("No local copy of " + projectId + " in " + TestServer.clientFolder());
	}

	private static Path copyOf(Path folder) throws IOException {
		Path copy = Files.createTempDirectory("bindery-local-copy");
		try (Stream<Path> files = Files.list(folder)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				if (Files.isRegularFile(file)) {
					Files.copy(file, copy.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
		assertNotNull(copy);
		return copy;
	}

	private static Resource load(Path file) throws IOException {
		ResourceSet resourceSet = new ResourceSetImpl();
		Resource resource = resourceSet.createResource(URI.createFileURI(file.toString()));
		resource.load(ModelUtil.getResourceLoadOptions());
		return resource;
	}

	/** @return the IDs of the state's model elements and what they hold, by ID */
	private static Map<String, Object> ids(Resource state) {
		Map<String, Object> ids = new LinkedHashMap<>();
		Project project = (Project) state.getContents().get(0);
		for (Iterator<EObject> all = EcoreUtil.getAllContents(project.getModelElements()); all.hasNext();) {
			EObject element = all.next();
			String id = ((XMIResource) state).getID(element);
			if (id != null) {
				EStructuralFeature first = element.eClass().getEAllAttributes().isEmpty() ? null
						: element.eClass().getEAllAttributes().get(0);
				ids.put(id, first == null ? null : element.eGet(first));
			}
		}
		return ids;
	}
}
