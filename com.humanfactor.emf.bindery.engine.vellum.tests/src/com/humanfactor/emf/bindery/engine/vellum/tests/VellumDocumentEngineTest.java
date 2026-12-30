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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.repository.launch.ServerLauncher;

/**
 * The Vellum engine (02-engines.md, Vellum engine) against a Vellum server started in process, which asks for
 * a sign-in. Each test uses its own projects; "another user" is a second engine with its own local workspace.
 */
class VellumDocumentEngineTest {

	static final String NS_URI = "http://bindery.test/vellum/tracker/1.0.0";
	static final EPackage PACKAGE;
	static final EClass TRACKER;
	static final EClass ISSUE;
	static final EAttribute NAME;
	static final EReference ISSUES;
	static final EAttribute TITLE;
	static final EAttribute SCREENSHOT;

	static {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		PACKAGE = f.createEPackage();
		PACKAGE.setName("tracker");
		PACKAGE.setNsPrefix("tracker");
		PACKAGE.setNsURI(NS_URI);
		TRACKER = f.createEClass();
		TRACKER.setName("Tracker");
		ISSUE = f.createEClass();
		ISSUE.setName("Issue");
		PACKAGE.getEClassifiers().addAll(List.of(TRACKER, ISSUE));
		NAME = attribute("name");
		TRACKER.getEStructuralFeatures().add(NAME);
		ISSUES = f.createEReference();
		ISSUES.setName("issues");
		ISSUES.setEType(ISSUE);
		ISSUES.setContainment(true);
		ISSUES.setUpperBound(-1);
		TRACKER.getEStructuralFeatures().add(ISSUES);
		TITLE = attribute("title");
		SCREENSHOT = EcoreFactory.eINSTANCE.createEAttribute();
		SCREENSHOT.setName("screenshot");
		SCREENSHOT.setEType(BinderyTypes.ATTACHMENT);
		ISSUE.getEStructuralFeatures().addAll(List.of(TITLE, SCREENSHOT));
		EPackage.Registry.INSTANCE.put(NS_URI, PACKAGE);
	}

	static ServerLauncher.Node server;

	@TempDir
	Path dir;

	EDocumentEngines engines;
	VellumDocumentEngine engine;
	/** Another user: its own engine and local workspace. */
	VellumDocumentEngine other;
	String project;

	@BeforeAll
	static void startServer() throws Exception {
		// With a blob store, so attachment content can be stored (SH-05); Vellum routes /blobs only then.
		ServerLauncher.Config.Tuning none = ServerLauncher.Config.Tuning.none();
		ServerLauncher.Config.Tuning withBlobs = new ServerLauncher.Config.Tuning(none.rateLimitMax(),
				none.rateLimitWindowMillis(), none.admissionMaxConcurrent(), none.logLevel(), none.tracingSampleRate(),
				none.httpProvider(), none.requestTimeoutMillis(), none.eventsEnabled(), none.presenceEnabled(),
				none.presenceRelay(), none.speculationEnabled(), none.allowedOrigins(), none.uiDir(),
				java.nio.file.Files.createTempDirectory("vellum-blobs").toString(), none.region(), none.tenantRegions(),
				none.projectTenants(), none.operations());
		server = ServerLauncher.launch(new ServerLauncher.Config(0, 0, -1, null, null, null, Map.of("admin", "admin", "stranger", "stranger"),
				Set.of("admin"), ServerLauncher.Config.Auth.memory(), null, null, 5, 4, null, null, null, null, null,
				null, 10, withBlobs));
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
		engine = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("mine"));
		other = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("theirs"));
		engines.register(engine, "vellum");
		engines.register(new XmiDocumentEngine(() -> engines), "file");
		project = test.getTestMethod().orElseThrow().getName().replaceAll("[^A-Za-z0-9]", "-").toLowerCase();
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
	}

	// --- Helpers ---

	static java.io.InputStream bytes(String text) {
		return new java.io.ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	static String text(java.io.InputStream in) throws java.io.IOException {
		try (in) {
			return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		}
	}

	static EAttribute attribute(String name) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(EcorePackage.Literals.ESTRING);
		return attribute;
	}

	static EObject tracker(String name, String... titles) {
		EObject tracker = EcoreUtil.create(TRACKER);
		tracker.eSet(NAME, name);
		for (String title : titles) {
			tracker.eGet(ISSUES);
			issues(tracker).add(issue(title));
		}
		return tracker;
	}

	static EObject issue(String title) {
		EObject issue = EcoreUtil.create(ISSUE);
		issue.eSet(TITLE, title);
		return issue;
	}

	@SuppressWarnings("unchecked")
	static List<EObject> issues(EObject tracker) {
		return (List<EObject>) tracker.eGet(ISSUES);
	}

	static List<String> titles(EDocument document) {
		return issues(document.getRoot()).stream().map(issue -> (String) issue.eGet(TITLE)).toList();
	}

	static String name(EDocument document) {
		return (String) document.getRoot().eGet(NAME);
	}

	static void set(EDocument document, EObject object, EStructuralFeature feature, Object value) {
		execute(document, SetCommand.create(document.getEditingDomain(), object, feature, value));
	}

	static void add(EDocument document, EObject issue) {
		execute(document, AddCommand.create(document.getEditingDomain(), document.getRoot(), ISSUES, issue));
	}

	static void execute(EDocument document, Command command) {
		assertTrue(command.canExecute());
		document.getEditingDomain().getCommandStack().execute(command);
	}

	/** Signs in as admin, counting what the provider was told. */
	static final class Admin implements EDocumentCredentialProvider {
		final List<String> answers;
		final AtomicInteger asked = new AtomicInteger();
		final AtomicInteger accepted = new AtomicInteger();
		final AtomicInteger rejected = new AtomicInteger();

		Admin(String... passwords) {
			this.answers = new ArrayList<>(List.of(passwords));
		}

		@Override
		public Credentials ask(Request request) {
			asked.incrementAndGet();
			return answers.isEmpty() ? null : new Credentials("admin", answers.remove(0).toCharArray());
		}

		@Override
		public void accepted(Request request, Credentials credentials) {
			accepted.incrementAndGet();
		}

		@Override
		public void rejected(Request request, Credentials credentials) {
			rejected.incrementAndGet();
		}
	}

	static Map<String, Object> signedIn() {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, new Admin("admin", "admin", "admin"));
	}

	static Map<String, Object> signedIn(Decision decision, List<EDocumentDiagnostic> asked) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, new Admin("admin", "admin", "admin"),
				EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
					asked.add(warning);
					return decision;
				});
	}

	static String host() {
		return "localhost:" + server.repositoryPort();
	}

	URI uri(String project) {
		return URI.createURI("vellum://" + host() + "/" + project + "/" + project);
	}

	URI uri() {
		return uri(project);
	}

	static EDocumentError error(EDocumentException e) {
		return e.getError();
	}

	// --- URIs (SPI-02) ---

	@Test
	void spi02_acceptsServersAndProjectDocuments() {
		assertTrue(engine.canHandle(URI.createURI("vellum://models.example.com")));
		assertTrue(engine.canHandle(URI.createURI("vellum://models.example.com/orders/orders")));
		assertFalse(engine.canHandle(URI.createURI("vellum://models.example.com/orders")));
		assertFalse(engine.canHandle(URI.createURI("cdo://models.example.com/orders/orders")));
		assertEquals("orders", engine.getDisplayName(URI.createURI("vellum://models.example.com/orders/orders")));
	}

	@Test
	void spi02_aModelSegmentOtherThanTheProjectIsNotFound() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(URI.createURI("vellum://" + host() + "/orders/billing"), signedIn(), null));
		assertEquals(EDocumentError.NOT_FOUND, error(e));
		EDocumentException server = assertThrows(EDocumentException.class,
				() -> engine.open(URI.createURI("vellum://" + host()), signedIn(), null));
		assertEquals(EDocumentError.INVALID_URI, error(server));
	}

	// --- New and Open (SPI-03) ---

	@Test
	void spi03_newSharesAProjectAnotherUserOpens() throws Exception {
		EObject root = tracker("Orders", "One", "Two");
		EDocument created = engine.create(uri(), root, signedIn(), null);

		assertFalse(created.isSaveNeeded());
		assertEquals(NS_URI, created.getContentType());
		assertEquals(List.of("One", "Two"), titles(created));
		EDocument seen = other.open(uri(), signedIn(), null);
		assertEquals("Orders", name(seen));
		assertEquals(List.of("One", "Two"), titles(seen));
	}

	/** A factory that supplies its own command stack, and a domain using it, recording both (SPI-06). */
	static final class StackSupplyingFactory implements EDocumentEditingDomainFactory {
		final List<EDocumentCommandStack> stacks = new ArrayList<>();
		final List<EDocumentStackOperation> operations = new ArrayList<>();

		@Override
		public EDocumentCommandStack createCommandStack(EDocumentStackOperation operation) {
			EDocumentCommandStack stack = new BasicEDocumentCommandStack(operation);
			stacks.add(stack);
			operations.add(operation);
			return stack;
		}

		@Override
		public AdapterFactoryEditingDomain createEditingDomain(Parts parts) {
			return new AdapterFactoryEditingDomain(parts.adapterFactory(), parts.commandStack(), parts.resourceSet());
		}
	}

	private static Map<String, Object> signedInWith(EDocumentEditingDomainFactory factory) {
		Map<String, Object> options = new HashMap<>(signedIn());
		options.put(EDocument.OPTION_EDITING_DOMAIN_FACTORY, factory);
		return options;
	}

	@Test
	@SuppressWarnings("unchecked")
	void spi06_newAndOpenUseACommandStackTheFactorySupplies() throws Exception {
		StackSupplyingFactory mine = new StackSupplyingFactory();
		EDocument created = engine.create(uri(), tracker("Orders", "One"), signedInWith(mine), null);
		assertEquals(1, mine.stacks.size());
		assertSame(mine.stacks.get(0), created.getCommandStack());
		assertSame(created.getCommandStack(), created.getEditingDomain().getCommandStack());
		assertEquals(List.of(EDocumentStackOperation.NONE), mine.operations, "a Vellum model has no partitions");

		StackSupplyingFactory theirs = new StackSupplyingFactory();
		EDocument seen = other.open(uri(), signedInWith(theirs), null);
		assertEquals(1, theirs.stacks.size());
		assertSame(theirs.stacks.get(0), seen.getCommandStack());

		EObject issue = ((List<EObject>) created.getRoot().eGet(ISSUES)).get(0);
		created.getCommandStack().execute(SetCommand.create(created.getEditingDomain(), issue, TITLE, "Uno"));
		assertTrue(created.isSaveNeeded(), "the supplied stack reports its changes");
	}

	@Test
	void spi06_aFactoryThatSuppliesNoStackGetsTheEnginesOwn() throws Exception {
		EDocumentEditingDomainFactory plain = parts -> new AdapterFactoryEditingDomain(parts.adapterFactory(),
				parts.commandStack(), parts.resourceSet());
		EDocument created = engine.create(uri(), tracker("Orders"), signedInWith(plain), null);
		assertSame(created.getCommandStack(), created.getEditingDomain().getCommandStack());
	}

	@Test
	void spi03_openReturnsTheOpenDocument() throws Exception {
		EDocument created = engine.create(uri(), tracker("Orders"), signedIn(), null);
		assertSame(created, engine.open(uri(), signedIn(), null));
	}

	@Test
	void spi03_openingAMissingProjectIsNotFound() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri("no-such-project"), signedIn(), null));
		assertEquals(EDocumentError.NOT_FOUND, error(e));
	}

	@Test
	void spi03_newOverAnExistingProjectAsksAndReplacesIt() throws Exception {
		other.create(uri(), tracker("Old", "Old issue"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException cancelled = assertThrows(EDocumentException.class,
				() -> engine.create(uri(), tracker("New"), signedIn(Decision.CANCEL, asked), null));
		assertEquals(EDocumentError.ALREADY_EXISTS, error(cancelled));

		EDocument replaced = engine.create(uri(), tracker("New", "New issue"), signedIn(Decision.CONTINUE, asked), null);
		assertEquals(2, asked.size());
		assertEquals(EDocumentError.ALREADY_EXISTS, asked.get(1).getError());
		assertEquals(List.of("New issue"), titles(replaced));
		EDocument seen = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("third"))
				.open(uri(), signedIn(), null);
		assertEquals("New", name(seen));
		assertEquals(List.of("New issue"), titles(seen));
	}

	@Test
	void spi05_aProjectWhoseMetamodelIsNotInstalledFailsWithEdoc201() throws Exception {
		EPackage unknown = EcoreUtil.copy(PACKAGE);
		unknown.setNsURI("http://bindery.test/vellum/unknown/1.0.0");
		EObject root = EcoreUtil.create((EClass) unknown.getEClassifier("Tracker"));
		engine.create(uri(), root, signedIn(), null);

		EDocumentException e = assertThrows(EDocumentException.class, () -> other.open(uri(), signedIn(), null));
		assertEquals(EDocumentError.UNKNOWN_CONTENT_TYPE, error(e));
		assertEquals("http://bindery.test/vellum/unknown/1.0.0", e.getDiagnostic().getValues().get("nsUri"));
	}

	// --- Save, Close and the local copy (02-engines.md, Vellum engine, Actions) ---

	@Test
	void off01_saveKeepsChangesLocallyAndCommitsNothing() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		List<String> heard = new ArrayList<>();
		document.addListener(new EDocumentListener() {
			@Override
			public void saved(EDocument d) {
				heard.add("saved");
			}
		});
		set(document, document.getRoot(), NAME, "Orders, saved");
		assertTrue(document.isSaveNeeded());

		document.save(null, null);

		assertFalse(document.isSaveNeeded());
		assertEquals(List.of("saved"), heard);
		assertEquals("Orders", name(other.open(uri(), signedIn(), null)), "nothing was committed");
	}

	@Test
	void off01_savedChangesStayPendingAfterCloseAndReopen() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Saved, not committed"));
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);

		EDocument again = engine.open(uri(), signedIn(), null);

		assertEquals(List.of("One", "Saved, not committed"), titles(again));
		assertFalse(again.isSaveNeeded());
		assertTrue(((VellumDocument) again).isCommitNeeded(), "Pending commit (04-icons.md)");
		((VellumDocument) again).commit(null, null);
		assertFalse(((VellumDocument) again).isCommitNeeded());
		EDocument seen = other.open(uri(), signedIn(), null);
		assertEquals(List.of("One", "Saved, not committed"), titles(seen));
	}

	// --- Attachments (SH-05) ---

	@Test
	void sh05_committedContentReachesAnotherUser() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders"), signedIn(), null);
		EDocumentAttachment shot = document.getAttachments().create(bytes("pixels"), "image/png", "shot.png");
		assertEquals("pixels", text(document.getAttachments().read(shot)), "readable before Save");
		EObject issue = issue("With a screenshot");
		issue.eSet(SCREENSHOT, shot);
		add(document, issue);

		((VellumDocument) document).commit(null, null);

		EDocument seen = other.open(uri(), signedIn(), null);
		EDocumentAttachment value = (EDocumentAttachment) issues(seen.getRoot()).get(0).eGet(SCREENSHOT);
		assertEquals(shot, value);
		assertTrue(seen.getAttachments().contains(value));
		assertEquals("pixels", text(seen.getAttachments().read(value)), "fetched from the server");
	}

	@Test
	void sh05_savedContentWaitsLocallyThroughAnOfflineSaveUntilCommit() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders"), signedIn(), null);
		document.close(UnsavedChanges.DISCARD, null, null);
		int dead = freePort();
		VellumDocumentEngine offline = new VellumDocumentEngine(() -> engines,
				name -> VellumDocumentEngine.HTTP.connect("localhost:" + dead), () -> dir.resolve("mine"));
		EDocumentAttachment shot;
		try {
			EDocument again = offline.open(uri(), signedIn(), null);
			shot = again.getAttachments().create(bytes("offline pixels"), "image/png", "shot.png");
			EObject issue = issue("Saved offline");
			issue.eSet(SCREENSHOT, shot);
			add(again, issue);
			again.save(null, null);
			again.close(UnsavedChanges.DISCARD, null, null);
		} finally {
			offline.dispose();
		}

		EDocument online = engine.open(uri(), signedIn(), null);
		assertEquals("offline pixels", text(online.getAttachments().read(shot)), "kept in the local workspace");
		((VellumDocument) online).commit(null, null);
		EDocument seen = other.open(uri(), signedIn(), null);
		assertEquals("offline pixels", text(seen.getAttachments().read(shot)));
	}

	@Test
	void sh05_contentTheServerRefusesAsTooLargeIsEdoc404NamingTheAttachment() throws Exception {
		// A server of its own, whose blob limit is 16 bytes; the shared one keeps Vellum's 256 MiB.
		com.humanfactor.emf.repository.security.SessionManager sessions = new com.humanfactor.emf.repository.security.SessionManager(
				new com.humanfactor.emf.repository.security.InMemoryAuthenticationStrategy().addUser("admin", "admin"));
		com.humanfactor.emf.repository.transport.http.server.RepositoryHttpServer small = new com.humanfactor.emf.repository.transport.http.server.RepositoryHttpServer(
				new com.humanfactor.emf.repository.server.SecuredRepositoryService(
						new com.humanfactor.emf.repository.server.RepositoryService(
								new com.humanfactor.emf.repository.server.persistence.InMemoryPersistenceProvider()),
						sessions, new com.humanfactor.emf.repository.security.AclAuthorizationStrategy()),
				sessions, 0).withBlobStore(new com.humanfactor.emf.repository.blob.InMemoryBlobStore())
				.maxBlobBytes(16).start();
		VellumDocumentEngine capped = new VellumDocumentEngine(() -> engines,
				name -> VellumDocumentEngine.HTTP.connect("localhost:" + small.port()), () -> dir.resolve("capped"));
		try {
			EDocument document = capped.create(uri(), tracker("Orders"), signedIn(), null);
			String big = "pixels ".repeat(600);
			EDocumentAttachment shot = document.getAttachments().create(bytes(big), "image/png", "shot.png");
			EObject issue = issue("With a large screenshot");
			issue.eSet(SCREENSHOT, shot);
			add(document, issue);
			document.save(null, null);

			EDocumentException e = assertThrows(EDocumentException.class,
					() -> ((VellumDocument) document).commit(null, null));
			assertEquals(EDocumentError.ATTACHMENT_NOT_SAVED, e.getError());
			assertEquals("shot.png", e.getDiagnostic().getValues().get("name"));
			assertEquals(big, text(document.getAttachments().read(shot)), "still kept in the local workspace");
		} finally {
			capped.dispose();
			small.stop();
		}
	}

	@Test
	void fs04_removeUnusedRemovesTheNodesOfUnusedContentAsAChangeToCommit() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders"), signedIn(), null);
		EDocumentAttachment shot = document.getAttachments().create(bytes("pixels"), "image/png", "shot.png");
		EDocumentAttachment log = document.getAttachments().create(bytes("a log"), "text/plain", "crash.log");
		EObject first = issue("With a screenshot");
		first.eSet(SCREENSHOT, shot);
		add(document, first);
		EObject second = issue("With a log");
		second.eSet(SCREENSHOT, log);
		add(document, second);
		((VellumDocument) document).commit(null, null);
		set(document, issues(document.getRoot()).get(0), SCREENSHOT, SetCommand.UNSET_VALUE);
		assertThrows(IllegalStateException.class, () -> document.getAttachments().removeUnused(), "unsaved");
		document.save(null, null);
		assertTrue(document.getAttachments().canRemoveUnused());

		assertEquals(new EDocumentAttachments.Removed(1, "pixels".length()), document.getAttachments().removeUnused());

		assertFalse(document.getEditingDomain().getCommandStack().canUndo());
		assertFalse(document.isSaveNeeded());
		assertTrue(((VellumDocument) document).isCommitNeeded(), "the removal is a change the next Commit sends");
		assertEquals("a log", text(document.getAttachments().read(log)));
		document.close(UnsavedChanges.DISCARD, null, null);
		EDocument reopened = engine.open(uri(), signedIn(), null);
		assertEquals(new EDocumentAttachments.Removed(0, 0), reopened.getAttachments().removeUnused(),
				"the local copy kept the removal");
		((VellumDocument) reopened).commit(null, null);
		assertFalse(((VellumDocument) reopened).isCommitNeeded());
	}

	@Test
	void sh05_contentNotAtHandFailsSaveWithEdoc404() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders"), signedIn(), null);
		EDocumentAttachment nowhere = new EDocumentAttachment("1".repeat(64), 3, "text/plain", "gone.txt");
		EObject issue = issue("Points nowhere");
		issue.eSet(SCREENSHOT, nowhere);
		add(document, issue);

		EDocumentException e = assertThrows(EDocumentException.class, () -> document.save(null, null));

		assertEquals(EDocumentError.ATTACHMENT_NOT_SAVED, error(e));
		assertFalse(document.getAttachments().contains(nowhere));
		EDocumentException read = assertThrows(EDocumentException.class,
				() -> document.getAttachments().read(nowhere));
		assertEquals(EDocumentError.MISSING_ATTACHMENT, error(read));
	}

	@Test
	void spi09_saveOnCarriesAttachmentsFromXmiToVellum() throws Exception {
		URI file = URI.createFileURI(dir.resolve("Orders.tracker").toString());
		EDocument xmi = engines.create(file, tracker("Orders"), null, null);
		EDocumentAttachment shot = xmi.getAttachments().create(bytes("from a file"), "image/png", "shot.png");
		EObject issue = issue("Moved");
		issue.eSet(SCREENSHOT, shot);
		add(xmi, issue);
		xmi.save(null, null);

		EDocument moved = xmi.saveOn(uri(), signedIn(), null);

		assertEquals("from a file", text(moved.getAttachments().read(shot)));
		EDocument seen = other.open(uri(), signedIn(), null);
		assertEquals("from a file", text(seen.getAttachments().read(shot)), "New committed the content");
	}

	// --- Element state (SH-08) ---

	@Test
	void sh08_pendingOperationsMarkElementsNewAndChangedUntilCommit() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One", "Two"), signedIn(), null);
		EObject one = issues(document.getRoot()).get(0);
		EObject two = issues(document.getRoot()).get(1);
		assertEquals(EDocumentObjectState.CLEAN, document.getObjectState(document.getRoot()), "New commits the root");
		assertEquals(EDocumentObjectState.CLEAN, document.getObjectState(one));

		EObject added = issue("Three");
		add(document, added);
		set(document, two, TITLE, "Two, changed");

		assertEquals(EDocumentObjectState.NEW, document.getObjectState(added));
		assertEquals(EDocumentObjectState.CHANGED, document.getObjectState(two));
		assertEquals(EDocumentObjectState.CLEAN, document.getObjectState(one));
		set(document, added, TITLE, "Three, changed");
		assertEquals(EDocumentObjectState.NEW, document.getObjectState(added), "a new element stays new");
		assertNull(document.getObjectState(issue("Elsewhere")), "an element outside the document has no state");

		document.save(null, null);
		assertEquals(EDocumentObjectState.CHANGED, document.getObjectState(two), "saved changes are still pending");

		((VellumDocument) document).commit(null, null);
		assertEquals(EDocumentObjectState.CLEAN, document.getObjectState(added));
		assertEquals(EDocumentObjectState.CLEAN, document.getObjectState(two));
	}

	@Test
	void sh08_savedChangesStayMarkedAfterReopen() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		set(document, issues(document.getRoot()).get(0), TITLE, "One, saved");
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);

		EDocument again = engine.open(uri(), signedIn(), null);

		assertEquals(EDocumentObjectState.CHANGED, again.getObjectState(issues(again.getRoot()).get(0)));
		again.close(UnsavedChanges.DISCARD, null, null);
		assertNull(again.getObjectState(again.getRoot()), "a closed document reports no state");
	}

	@Test
	void off01_closeWithDiscardReopensTheLastSave() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		set(document, document.getRoot(), NAME, "Saved");
		document.save(null, null);
		set(document, document.getRoot(), NAME, "Discarded");

		document.close(UnsavedChanges.DISCARD, null, null);

		assertFalse(document.isOpen());
		assertEquals("Saved", name(engine.open(uri(), signedIn(), null)));
	}

	@Test
	void off01_closeWithSaveKeepsTheChanges() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders"), signedIn(), null);
		set(document, document.getRoot(), NAME, "Kept on close");

		document.close(UnsavedChanges.SAVE, null, null);

		assertEquals("Kept on close", name(engine.open(uri(), signedIn(), null)));
	}

	@Test
	void off01_withoutTheServerTheLocalCopyOpensAndCommitFailsWithEdoc601() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Offline"));
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);
		// The same workspace, but the server can't be reached at the address the document names.
		int dead = freePort();
		VellumDocumentEngine offline = new VellumDocumentEngine(() -> engines,
				name -> VellumDocumentEngine.HTTP.connect("localhost:" + dead), () -> dir.resolve("mine"));
		try {
			EDocument again = offline.open(uri(), signedIn(), null);

			assertEquals(List.of("One", "Offline"), titles(again));
			add(again, issue("Also offline"));
			again.save(null, null);
			EDocumentException e = assertThrows(EDocumentException.class,
					() -> ((VellumDocument) again).commit(null, null));
			assertEquals(EDocumentError.SERVER_UNREACHABLE, error(e));
			again.close(UnsavedChanges.DISCARD, null, null);
		} finally {
			offline.dispose();
		}

		// Back online: the changes saved offline are still pending, and Commit sends them.
		EDocument online = engine.open(uri(), signedIn(), null);
		assertEquals(List.of("One", "Offline", "Also offline"), titles(online));
		((VellumDocument) online).commit(null, null);
		assertEquals(List.of("One", "Offline", "Also offline"), titles(other.open(uri(), signedIn(), null)));
	}

	@Test
	void off01_readOnlyRefusesSave() throws Exception {
		engine.create(uri(), tracker("Orders"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		Map<String, Object> options = Map.of(EDocument.OPTION_READ_ONLY, true, EDocument.OPTION_CREDENTIAL_PROVIDER,
				new Admin("admin"));
		EDocument readOnly = other.open(uri(), options, null);

		assertTrue(readOnly.isReadOnly());
		EDocumentException e = assertThrows(EDocumentException.class, () -> readOnly.save(null, null));
		assertEquals(EDocumentError.READ_ONLY, error(e));
	}

	// --- Commit, Update and Sync (OFF-01, OFF-02) ---

	@Test
	void off01_commitThenUpdateBringsTheChangeToAnotherUser() throws Exception {
		EDocument mine = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		EDocument theirs = other.open(uri(), signedIn(), null);
		List<String> heard = new ArrayList<>();
		mine.addListener(new EDocumentListener() {
			@Override
			public void committed(EDocument d) {
				heard.add("committed");
			}
		});
		theirs.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument d) {
				heard.add("updated");
			}
		});
		add(mine, issue("Two"));

		((VellumDocument) mine).commit(null, null);
		((VellumDocument) theirs).update(null, null);

		assertEquals(List.of("committed", "updated"), heard);
		assertEquals(List.of("One", "Two"), titles(theirs));
		assertFalse(mine.isSaveNeeded(), "Commit saves");
		assertFalse(theirs.isSaveNeeded(), "Update saves the local copy");
	}

	@Test
	void on06_sh07_optionsWithOnlyACommentSignInAsTheDocumentDoes() throws Exception {
		VellumDocument document = (VellumDocument) engine.create(uri(), tracker("Orders"),
				with(signedIn(), VellumDocumentEngine.OPTION_SHARE_ON_NEW, false), null); // which hasn't signed in yet
		document.share(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Shared"), null);
		assertTrue(document.isShared());
	}

	@Test
	void on06_commitAndSyncRecordTheCommitComment() throws Exception {
		VellumDocument mine = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(mine, issue("Two"));
		mine.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Added Two"), null);
		add(mine, issue("Three"));
		mine.sync(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Added Three"), null);
		add(mine, issue("Four"));
		mine.commit(null, null);

		List<String> messages = serverMessages();
		assertEquals(List.of("Added Two", "Added Three", "Committed by Bindery"),
				messages.subList(messages.size() - 3, messages.size()), "the server's history, oldest first");
	}

	/** @return the log messages of the project's versions on the server, oldest first */
	List<String> serverMessages() {
		com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient client = new com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient(
				java.net.URI.create("http://" + host()), java.net.http.HttpClient.newHttpClient());
		client.login("admin", "admin");
		return client.history(project, com.humanfactor.emf.repository.version.Branch.DEFAULT).stream()
				.map(com.humanfactor.emf.repository.transport.VersionSummary::message).toList();
	}

	@Test
	void off01_aCommitBehindTheServerFailsWithEdoc703AndSyncMergesIt() throws Exception {
		EDocument mine = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		EDocument theirs = other.open(uri(), signedIn(), null);
		add(theirs, issue("Theirs"));
		((VellumDocument) theirs).commit(null, null);
		set(mine, mine.getRoot(), NAME, "Renamed by me");

		EDocumentException e = assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).commit(null, null));
		assertEquals(EDocumentError.OUT_OF_DATE, error(e));

		((VellumDocument) mine).sync(null, null);
		((VellumDocument) theirs).update(null, null);
		assertEquals("Renamed by me", name(theirs));
		assertEquals(List.of("One", "Theirs"), titles(mine));
	}

	@Test
	void off02_conflictingChangesFailUpdateWithEdoc702AndLeaveTheCopy() throws Exception {
		EDocument mine = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		EDocument theirs = other.open(uri(), signedIn(), null);
		set(theirs, theirs.getRoot(), NAME, "Theirs");
		((VellumDocument) theirs).commit(null, null);
		set(mine, mine.getRoot(), NAME, "Mine");
		mine.save(null, null);

		EDocumentException e = assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));

		assertEquals(EDocumentError.MERGE_NEEDED, error(e));
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		assertEquals("Mine", name(mine));
	}

	// --- Conflicts (SH-09) ---

	@Test
	void sh09_anUpdateConflictListsBothValuesAndMarksTheElement() throws Exception {
		EDocument mine = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		EDocument theirs = other.open(uri(), signedIn(), null);
		set(theirs, theirs.getRoot(), NAME, "Theirs");
		((VellumDocument) theirs).commit(null, null);
		set(mine, mine.getRoot(), NAME, "Mine");
		assertEquals(List.of(), mine.getConflicts().getConflicts(), "nothing known before an Update");
		assertFalse(((VellumDocument) mine).hasConflicts());

		assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));
		assertTrue(((VellumDocument) mine).hasConflicts(), "Conflict (04-icons.md)");

		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size(), conflicts::toString);
		EDocumentConflict conflict = conflicts.get(0);
		assertSame(mine.getRoot(), conflict.element());
		assertFalse(conflict.deleted());
		assertEquals(List.of(new EDocumentConflict.FeatureConflict(NAME, "Mine", "Theirs")), conflict.features());
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(mine.getRoot()));
		assertEquals(EDocumentObjectState.CLEAN, mine.getObjectState(issues(mine.getRoot()).get(0)));
		assertEquals("Mine", name(mine), "listing conflicts changes nothing");
	}

	@Test
	void sh09_keepingTheirsTakesTheirValueThenCommits() throws Exception {
		EDocument mine = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		EDocument theirs = other.open(uri(), signedIn(), null);
		set(theirs, theirs.getRoot(), NAME, "Theirs");
		((VellumDocument) theirs).commit(null, null);
		set(mine, mine.getRoot(), NAME, "Mine");
		add(mine, issue("Mine too"));
		assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));
		List<String> heard = new ArrayList<>();
		mine.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				heard.add("updated");
			}
		});

		mine.getConflicts().resolve(Map.of(mine.getRoot(), EDocumentConflict.Resolution.KEEP_THEIRS), null);

		assertEquals("Theirs", name(mine));
		assertEquals(List.of("One", "Mine too"), titles(mine), "my change in no conflict is kept");
		assertEquals(List.of(), mine.getConflicts().getConflicts());
		assertFalse(((VellumDocument) mine).hasConflicts());
		assertEquals(EDocumentObjectState.CHANGED, mine.getObjectState(mine.getRoot()),
				"no longer in conflict; the issue I added is still a change to it");
		assertEquals(List.of("updated"), heard);
		assertFalse(mine.getEditingDomain().getCommandStack().canUndo(), "resolving empties the command stack");
		assertFalse(mine.isSaveNeeded(), "resolving keeps the local copy");
		((VellumDocument) mine).commit(null, null);
		((VellumDocument) theirs).update(null, null);
		assertEquals("Theirs", name(theirs));
		assertEquals(List.of("One", "Mine too"), titles(theirs));
	}

	@Test
	void sh09_keepingMineByDefaultPutsMineOnTopOfTheirOtherChanges() throws Exception {
		EDocument mine = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		EDocument theirs = other.open(uri(), signedIn(), null);
		set(theirs, theirs.getRoot(), NAME, "Theirs");
		add(theirs, issue("Theirs too"));
		((VellumDocument) theirs).commit(null, null);
		set(mine, mine.getRoot(), NAME, "Mine");
		assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));

		mine.getConflicts().resolve(Map.of(), null);

		assertEquals("Mine", name(mine));
		assertEquals(List.of("One", "Theirs too"), titles(mine));
		assertEquals(EDocumentObjectState.CHANGED, mine.getObjectState(mine.getRoot()), "mine waits for Commit");
		((VellumDocument) mine).commit(null, null);
		((VellumDocument) theirs).update(null, null);
		assertEquals("Mine", name(theirs));
	}

	@Test
	void sh09_anElementAnotherUserDeletedCanOnlyGo() throws Exception {
		EDocument mine = engine.create(uri(), tracker("Orders", "One", "Two"), signedIn(), null);
		EDocument theirs = other.open(uri(), signedIn(), null);
		execute(theirs, org.eclipse.emf.edit.command.RemoveCommand.create(theirs.getEditingDomain(), theirs.getRoot(),
				ISSUES, issues(theirs.getRoot()).get(0)));
		((VellumDocument) theirs).commit(null, null);
		EObject one = issues(mine.getRoot()).get(0);
		set(mine, one, TITLE, "One, retitled");
		assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));

		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size(), conflicts::toString);
		assertSame(one, conflicts.get(0).element());
		assertTrue(conflicts.get(0).deleted());
		assertThrows(IllegalArgumentException.class, () -> mine.getConflicts()
				.resolve(Map.of(one, EDocumentConflict.Resolution.KEEP_MINE), null));

		mine.getConflicts().resolve(Map.of(), null);

		assertEquals(List.of("Two"), titles(mine));
	}

	@Test
	void sh09_anElementDeletedWhileTheConflictsWereDecidedComesBackWithMine() throws Exception {
		EDocument mine = engine.create(uri(), tracker("Orders", "One", "Two"), signedIn(), null);
		EDocument theirs = other.open(uri(), signedIn(), null);
		set(theirs, theirs.getRoot(), NAME, "Theirs");
		((VellumDocument) theirs).commit(null, null);
		set(mine, mine.getRoot(), NAME, "Mine");
		set(mine, issues(mine.getRoot()).get(0), TITLE, "One, retitled");
		assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));
		assertEquals(1, mine.getConflicts().getConflicts().size(), "the issue is in no conflict yet");
		execute(theirs, org.eclipse.emf.edit.command.RemoveCommand.create(theirs.getEditingDomain(), theirs.getRoot(),
				ISSUES, issues(theirs.getRoot()).get(0)));
		((VellumDocument) theirs).commit(null, null);

		mine.getConflicts().resolve(Map.of(mine.getRoot(), EDocumentConflict.Resolution.KEEP_THEIRS), null);

		assertEquals("Theirs", name(mine));
		assertEquals(List.of("One, retitled", "Two"), titles(mine));
		((VellumDocument) mine).commit(null, null);
		((VellumDocument) theirs).update(null, null);
		assertEquals(List.of("One, retitled", "Two"), titles(theirs));
	}

	// --- Save As... and Save On... (SPI-03, SPI-09) ---

	@Test
	void spi03_saveAsSharesACopyAsANewProject() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Unsaved"));
		URI copy = uri(project + "-copy");

		document.saveAs(copy, signedIn(), null);

		assertEquals(copy, document.getURI());
		assertFalse(document.isSaveNeeded());
		assertEquals(List.of("One", "Unsaved"), titles(document));
		assertEquals(List.of("One", "Unsaved"), titles(other.open(copy, signedIn(), null)));
		assertEquals(List.of("One"), titles(other.open(uri(), signedIn(), null)), "the original is unchanged");
		add(document, issue("After"));
		((VellumDocument) document).commit(null, null);
		assertEquals(List.of("One", "Unsaved", "After"), titles(
				new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("third"))
						.open(copy, signedIn(), null)));
	}

	@Test
	void spi09_saveOnMovesADocumentToXmiAndBack() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		URI file = URI.createFileURI(dir.resolve("Orders.tracker").toString());

		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocument xmi = document.saveOn(file, Map.of(EDocument.OPTION_WARNING_HANDLER,
				(EDocumentWarningHandler) warning -> {
					asked.add(warning);
					return Decision.CONTINUE;
				}), null);

		assertEquals(1, asked.size(), "EDOC-801: the version history stays behind");
		assertEquals(EDocumentError.FEATURE_NOT_CARRIED, asked.get(0).getError());
		assertEquals("XMI can't keep the version history of " + project + ".", asked.get(0).getMessage());
		assertFalse(document.isOpen());
		assertEquals(List.of("One"), titles(xmi));
		EDocument back = xmi.saveOn(uri(project + "-back"), signedIn(), null);
		assertEquals(List.of("One"), titles(back));
		assertEquals(List.of("One"), titles(other.open(uri(project + "-back"), signedIn(), null)));
	}

	@Test
	void edoc801_saveOnThatWouldLeaveTheHistoryBehindIsCancelled() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		set(document, document.getRoot(), NAME, "Unsaved");
		URI file = URI.createFileURI(dir.resolve("Orders.tracker").toString());

		EDocumentException e = assertThrows(EDocumentException.class, () -> document.saveOn(file, null, null));

		assertEquals(EDocumentError.FEATURE_NOT_CARRIED, error(e));
		assertEquals("version history", e.getDiagnostic().getValues().get("feature"));
		assertTrue(document.isOpen(), "the original stays open, unchanged");
		assertEquals("Unsaved", name(document));
		assertFalse(java.nio.file.Files.exists(dir.resolve("Orders.tracker")), "nothing was copied");
	}

	@Test
	void edoc801_aDocumentNeverSharedHasNoHistoryToLeaveBehind() throws Exception {
		Map<String, Object> local = new HashMap<>(signedIn());
		local.put(VellumDocumentEngine.OPTION_SHARE_ON_NEW, false);
		EDocument document = engine.create(uri(), tracker("Orders", "One"), local, null);
		assertTrue(document.getFeatures().isEmpty());

		EDocument xmi = document.saveOn(URI.createFileURI(dir.resolve("Orders.tracker").toString()), null, null);

		assertEquals(List.of("One"), titles(xmi));
	}

	// --- Sign-in (OFF-04, SH-07) and the namespace (SPI-01) ---

	@Test
	void sh07_aRefusedPasswordIsAskedAgain() throws Exception {
		Admin admin = new Admin("wrong", "admin");
		engine.create(uri(), tracker("Orders"), Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, admin), null);

		assertEquals(2, admin.asked.get());
		assertEquals(1, admin.rejected.get());
		assertEquals(1, admin.accepted.get());
	}

	@Test
	void sh07_noSignInFailsWithEdoc501() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.create(uri(), tracker("Orders"), Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
						new Admin("wrong", "wrong", "wrong")), null));
		assertEquals(EDocumentError.SIGN_IN_NEEDED, error(e));
	}

	@Test
	void spi01_theNamespaceListsTheServersProjects() throws Exception {
		engine.create(uri(), tracker("Orders"), signedIn(), null);
		URI root = URI.createURI("vellum://" + host());

		assertTrue(engine.getNamespace().getRoots().contains(root));
		assertTrue(engine.getNamespace().isContainer(root));
		assertTrue(engine.getNamespace().getChildren(root).contains(uri()));
		assertTrue(engine.getNamespace().exists(uri()));
		assertFalse(engine.getNamespace().exists(uri("no-such-project")));
	}

	// --- Checkout and Share (OFF-01) ---

	static Map<String, Object> with(Map<String, Object> options, String key, Object value) {
		Map<String, Object> all = new java.util.HashMap<>(options);
		all.put(key, value);
		return all;
	}

	@Test
	void off01_withCheckoutOnOpenOffOpenWithoutALocalCopyFailsWithEdoc108() throws Exception {
		engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		other.setCheckoutOnOpen(false);

		EDocumentException e = assertThrows(EDocumentException.class, () -> other.open(uri(), signedIn(), null));
		assertEquals(EDocumentError.NO_LOCAL_COPY, error(e));
		assertEquals(host(), e.getDiagnostic().getValues().get("server"));

		// The option overrides the engine's setting for one call.
		assertEquals(List.of("One"),
				titles(other.open(uri(), with(signedIn(), VellumDocumentEngine.OPTION_CHECKOUT_ON_OPEN, true), null)));
	}

	@Test
	void off01_checkoutChecksOutAndLaterOpensResumeTheLocalCopy() throws Exception {
		engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		other.setCheckoutOnOpen(false);

		EDocument checkedOut = other.checkout(uri(), signedIn(), null);
		assertEquals(List.of("One"), titles(checkedOut));
		add(checkedOut, issue("Mine"));
		checkedOut.save(null, null);
		assertThrows(IllegalStateException.class, () -> other.checkout(uri(), signedIn(), null), "open");
		checkedOut.close(UnsavedChanges.DISCARD, null, null);

		assertEquals(List.of("One", "Mine"), titles(other.open(uri(), signedIn(), null)), "the local copy");
	}

	@Test
	void off01_checkoutOverALocalCopyAsksAndReplacesIt() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Saved, not committed"));
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);

		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.checkout(uri(), signedIn(Decision.CANCEL, asked), null));
		assertEquals(EDocumentError.ALREADY_EXISTS, error(e));
		assertEquals(List.of(EDocumentError.ALREADY_EXISTS), asked.stream().map(EDocumentDiagnostic::getError).toList());

		EDocument fresh = engine.checkout(uri(), signedIn(Decision.CONTINUE, asked), null);
		assertEquals(List.of("One"), titles(fresh), "the server's version replaced the local copy");
		assertFalse(((VellumDocument) fresh).isCommitNeeded());
	}

	@Test
	void off01_withShareOnNewOffNewStaysLocalUntilShare() throws Exception {
		engine.setShareOnNew(false);
		VellumDocument document = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);

		assertFalse(document.isShared());
		assertFalse(engine.getNamespace().exists(uri()), "nothing on the server");
		EDocumentException commit = assertThrows(EDocumentException.class, () -> document.commit(null, null));
		assertEquals(EDocumentError.NOT_SHARED, error(commit));
		assertEquals(host(), commit.getDiagnostic().getValues().get("server"));
		assertEquals(EDocumentError.NOT_SHARED,
				error(assertThrows(EDocumentException.class, () -> document.update(null, null))));
		assertEquals(EDocumentError.NOT_SHARED,
				error(assertThrows(EDocumentException.class, () -> document.sync(null, null))));

		add(document, issue("Two"));
		List<String> events = new ArrayList<>();
		document.addListener(new EDocumentListener() {
			@Override
			public void committed(EDocument d) {
				events.add("committed");
			}
		});
		document.share(signedIn(), null);

		assertTrue(document.isShared());
		assertFalse(document.isSaveNeeded());
		assertFalse(document.isCommitNeeded());
		assertEquals(List.of("committed"), events);
		assertEquals(List.of("One", "Two"), titles(other.open(uri(), signedIn(), null)));
		// Shared now: Commit sends the next change.
		add(document, issue("Three"));
		document.commit(signedIn(), null);
		EDocument seen = other.open(uri(), signedIn(), null);
		((VellumDocument) seen).update(signedIn(), null);
		assertEquals(List.of("One", "Two", "Three"), titles(seen));
	}

	@Test
	void off01_aLocalDocumentSavesAndReopensWithoutTheServer() throws Exception {
		int dead = freePort();
		VellumDocumentEngine offline = new VellumDocumentEngine(() -> engines,
				name -> VellumDocumentEngine.HTTP.connect("localhost:" + dead), () -> dir.resolve("mine"));
		try {
			Map<String, Object> local = Map.of(VellumDocumentEngine.OPTION_SHARE_ON_NEW, false);
			EDocument document = offline.create(uri(), tracker("Orders", "One"), local, null);
			add(document, issue("Two"));
			document.save(null, null);
			document.close(UnsavedChanges.DISCARD, null, null);

			EDocument again = offline.open(uri(), Map.of(), null);
			assertEquals(List.of("One", "Two"), titles(again));
			assertFalse(((VellumDocument) again).isShared());
			again.close(UnsavedChanges.DISCARD, null, null);
		} finally {
			offline.dispose();
		}

		// Online, the same local copy shares.
		VellumDocument online = (VellumDocument) engine.open(uri(), signedIn(), null);
		online.share(signedIn(), null);
		assertEquals(List.of("One", "Two"), titles(other.open(uri(), signedIn(), null)));
	}

	@Test
	void off01_newLocalOverALocalCopyAsks() throws Exception {
		Map<String, Object> local = Map.of(VellumDocumentEngine.OPTION_SHARE_ON_NEW, false);
		engine.create(uri(), tracker("Orders"), local, null).close(UnsavedChanges.DISCARD, null, null);

		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocumentException e = assertThrows(EDocumentException.class, () -> engine.create(uri(), tracker("Again"),
				with(signedIn(Decision.CANCEL, asked), VellumDocumentEngine.OPTION_SHARE_ON_NEW, false), null));
		assertEquals(EDocumentError.ALREADY_EXISTS, error(e));
		assertEquals("Orders", name(engine.open(uri(), Map.of(), null)), "the copy is unchanged");
	}

	@Test
	void off01_sharingOntoAnExistingProjectAsksAndReplacesItsContent() throws Exception {
		engine.create(uri(), tracker("Theirs", "Old"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		VellumDocument document = (VellumDocument) other.create(uri(), tracker("Mine", "New"),
				Map.of(VellumDocumentEngine.OPTION_SHARE_ON_NEW, false), null);

		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> document.share(signedIn(Decision.CANCEL, asked), null));
		assertEquals(EDocumentError.ALREADY_EXISTS, error(e));
		assertFalse(document.isShared(), "still local");

		document.share(signedIn(Decision.CONTINUE, asked), null);
		assertTrue(document.isShared());
		assertSame(document, other.open(uri(), signedIn(), null), "the same document object");
		assertEquals(List.of("New"), titles(document));
		EDocument seen = engine.open(uri(), signedIn(), null);
		((VellumDocument) seen).update(signedIn(), null);
		assertEquals("Mine", name(seen));
		assertEquals(List.of("New"), titles(seen));
	}

	// --- Server failures (03-errors.md, Sign-in and access, Network) ---

	/** Signs in as {@code user}, whose password is the same. */
	static Map<String, Object> signedInAs(String user) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, new EDocumentCredentialProvider() {
			@Override
			public Credentials ask(Request request) {
				return new Credentials(user, user.toCharArray());
			}
		});
	}

	@Test
	void edoc502_aUserWhoMayOnlyReadIsDeniedCommit() throws Exception {
		engine.create(uri(), tracker("Orders", "One"), signedIn(), null).close(UnsavedChanges.SAVE, null, null);
		var admin = VellumDocumentEngine.HTTP.connect(host());
		admin.login("admin", "admin");
		admin.grantRole(project, "stranger", com.humanfactor.emf.repository.security.Role.READER);
		VellumDocument reader = (VellumDocument) other.open(uri(), signedInAs("stranger"), null);
		add(reader, issue("Not allowed"));
		reader.save(null, null);

		EDocumentException e = assertThrows(EDocumentException.class, () -> reader.commit(null, null));

		assertEquals(EDocumentError.ACCESS_DENIED, error(e));
		assertEquals("write", e.getDiagnostic().getValues().get("permission"));
		assertTrue(reader.isCommitNeeded(), "the change stays in the local copy");
	}

	@Test
	void edoc603_aServerThatNeverAnswersTimesOut() throws Exception {
		try (java.net.ServerSocket silent = new java.net.ServerSocket(0)) {
			// Accepts connections and never answers them.
			List<java.net.Socket> held = new java.util.concurrent.CopyOnWriteArrayList<>();
			Thread acceptor = new Thread(() -> {
				try {
					while (true) {
						held.add(silent.accept());
					}
				} catch (java.io.IOException closed) {
					// The test is over.
				}
			});
			acceptor.setDaemon(true);
			acceptor.start();
			VellumDocumentEngine patient = new VellumDocumentEngine(() -> engines,
					name -> new com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient(
							java.net.URI.create("http://localhost:" + silent.getLocalPort()),
							java.net.http.HttpClient.newHttpClient()).withRequestTimeout(java.time.Duration.ofSeconds(1)),
					() -> dir.resolve("patient"));
			try {
				EDocumentException e = assertThrows(EDocumentException.class,
						() -> patient.open(uri(), signedIn(), null));

				assertEquals(EDocumentError.TIMED_OUT, error(e));
				assertEquals(host(), e.getDiagnostic().getValues().get("server"));
			} finally {
				patient.dispose();
				for (java.net.Socket socket : held) {
					socket.close();
				}
			}
		}
	}

	@Test
	void edoc705_aLocalCopyOpenedOfflineIsRefusedByAServerWithAnotherHistory() throws Exception {
		int port = freePort();
		VellumDocumentEngine.Connector moved = name -> VellumDocumentEngine.HTTP.connect("localhost:" + port);
		engine.create(uri(), tracker("Orders", "One"), signedIn(), null).close(UnsavedChanges.SAVE, null, null);
		// The copy is opened while nothing answers at the server's address, so its history can't be checked yet.
		VellumDocumentEngine mine = new VellumDocumentEngine(() -> engines, moved, () -> dir.resolve("mine"));
		try {
			VellumDocument kept = (VellumDocument) mine.open(uri(), signedIn(), null);
			assertEquals("Orders", name(kept));
			// Then a server comes back at that address that isn't the one the copy came from, as after restoring
			// a different backup.
			try (ServerLauncher.Node replacement = ServerLauncher.launch(new ServerLauncher.Config(port, 0, -1, null,
					null, null, Map.of("admin", "admin"), Set.of("admin"), ServerLauncher.Config.Auth.memory(), null,
					null, 5, 4, null, null, null, null, null, null, 10, ServerLauncher.Config.Tuning.none()))) {

				assertEquals(EDocumentError.NOT_FOUND,
						error(assertThrows(EDocumentException.class, () -> kept.update(null, null))),
						"it holds no such project yet (EDOC-101)");
				VellumDocumentEngine another = new VellumDocumentEngine(() -> engines, moved,
						() -> dir.resolve("another"));
				try {
					another.create(uri(), tracker("Another", "Two"), signedIn(), null);
				} finally {
					another.dispose();
				}

				EDocumentException e = assertThrows(EDocumentException.class, () -> kept.update(null, null));

				assertEquals(EDocumentError.DIFFERENT_HISTORY, error(e));
				assertEquals("Orders", name(kept), "nothing was applied to the copy");
			}
		} finally {
			mine.dispose();
		}
	}

	/** Deletes the project on the server and shares another at its address, as another tool could. */
	private void replaceProjectOnServer() throws Exception {
		var client = new com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient(
				java.net.URI.create("http://" + host()), java.net.http.HttpClient.newHttpClient());
		client.login("admin", "admin");
		client.deleteProject(project, project);
		other.create(uri(), tracker("Another", "Two"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
	}

	@Test
	void edoc705_openKeepsSavedChangesWhenTheServerHoldsAnotherHistory() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Saved"));
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);
		replaceProjectOnServer();
		Map<String, String> before = localFiles();

		for (Map<String, Object> options : List.of(signedIn(), readOnly())) {
			EDocumentException e = assertThrows(EDocumentException.class, () -> engine.open(uri(), options, null));

			assertEquals(EDocumentError.DIFFERENT_HISTORY, error(e));
			assertEquals(host(), e.getDiagnostic().getValues().get("server"));
			assertTrue(engines.getOpen(uri()).isEmpty());
			assertEquals(before, localFiles(), "the local copy is as it was");
		}

		// Without the server the copy still opens, so its changes can be saved elsewhere.
		int dead = freePort();
		VellumDocumentEngine offline = new VellumDocumentEngine(() -> engines,
				name -> VellumDocumentEngine.HTTP.connect("localhost:" + dead), () -> dir.resolve("mine"));
		try {
			assertEquals(List.of("One", "Saved"), titles(offline.open(uri(), signedIn(), null)));
		} finally {
			offline.dispose();
		}

		// Checkout is the way on: it replaces the copy after asking (EDOC-103).
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocument replaced = engine.checkout(uri(), signedIn(Decision.CONTINUE, asked), null);
		assertEquals(List.of(EDocumentError.ALREADY_EXISTS), asked.stream().map(EDocumentDiagnostic::getError).toList());
		assertEquals("Another", name(replaced));
	}

	@Test
	void edoc705_aCopyWithNothingToLoseIsReplacedByWhatTheServerHolds() throws Exception {
		engine.create(uri(), tracker("Orders", "One"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		replaceProjectOnServer();

		assertEquals("Another", name(engine.open(uri(), signedIn(), null)));
	}

	@Test
	void edoc301_openKeepsSavedChangesWhenTheLocalCopyCannotBeRead() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Saved"));
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);
		Path copy;
		try (var files = java.nio.file.Files.walk(dir.resolve("mine"))) {
			copy = files.filter(file -> file.endsWith("model.xmi")).findFirst().orElseThrow();
		}
		java.nio.file.Files.writeString(copy, "not XMI");
		Map<String, String> before = localFiles();

		EDocumentException e = assertThrows(EDocumentException.class, () -> engine.open(uri(), signedIn(), null));

		assertEquals(EDocumentError.UNREADABLE, error(e));
		assertEquals(before, localFiles(), "the saved changes are still there");
	}

	private void deleteProjectOnServer() throws Exception {
		var client = new com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient(
				java.net.URI.create("http://" + host()), java.net.http.HttpClient.newHttpClient());
		client.login("admin", "admin");
		client.deleteProject(project, project);
	}

	@Test
	void edoc101_anOpenDocumentWhoseProjectWasDeletedKeepsItsChanges() throws Exception {
		VellumDocument document = (VellumDocument) engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Mine"));
		deleteProjectOnServer();

		assertEquals(EDocumentError.NOT_FOUND,
				error(assertThrows(EDocumentException.class, () -> document.update(signedIn(), null))));
		assertEquals(EDocumentError.NOT_FOUND,
				error(assertThrows(EDocumentException.class, () -> document.commit(signedIn(), null))));
		assertEquals(EDocumentError.NOT_FOUND,
				error(assertThrows(EDocumentException.class, () -> document.sync(signedIn(), null))));
		assertEquals(List.of("One", "Mine"), titles(document));
		assertTrue(document.isCommitNeeded());

		URI copy = URI.createFileURI(dir.resolve("rescued.tracker").toString());
		EDocument rescued = document.saveOn(copy, signedIn(Decision.CONTINUE, new ArrayList<>()), null);
		assertEquals(List.of("One", "Mine"), titles(rescued), "Save On... keeps the work");
	}

	@Test
	void off01_aCopyWithSavedChangesOpensWhenItsProjectWasDeleted() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Saved"));
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);
		deleteProjectOnServer();
		Map<String, String> before = localFiles();

		EDocument viewed = engine.open(uri(), readOnly(), null);
		assertEquals(List.of("One", "Saved"), titles(viewed));
		viewed.close(UnsavedChanges.DISCARD, null, null);
		assertEquals(before, localFiles(), "opening changes nothing");

		VellumDocument again = (VellumDocument) engine.open(uri(), signedIn(), null);
		assertEquals(List.of("One", "Saved"), titles(again));
		assertTrue(again.isCommitNeeded());
		for (org.junit.jupiter.api.function.Executable action : List.<org.junit.jupiter.api.function.Executable>of(
				() -> again.commit(signedIn(), null), () -> again.update(signedIn(), null),
				() -> again.sync(signedIn(), null))) {
			assertEquals(EDocumentError.NOT_FOUND, error(assertThrows(EDocumentException.class, action)));
		}
		assertFalse(engine.getNamespace().exists(uri()), "nothing was sent");

		add(again, issue("More"));
		again.save(null, null);
		again.close(UnsavedChanges.DISCARD, null, null);
		EDocument third = engine.open(uri(), signedIn(), null);
		assertEquals(List.of("One", "Saved", "More"), titles(third), "Save still keeps the work");
		URI copy = URI.createFileURI(dir.resolve("rescued.tracker").toString());
		EDocument rescued = third.saveOn(copy, signedIn(Decision.CONTINUE, new ArrayList<>()), null);
		assertEquals(List.of("One", "Saved", "More"), titles(rescued));
	}

	@Test
	void edoc101_openOfADeletedProjectWithNothingToLoseFails() throws Exception {
		engine.create(uri(), tracker("Orders", "One"), signedIn(), null).close(UnsavedChanges.DISCARD, null, null);
		deleteProjectOnServer();
		Map<String, String> before = localFiles();

		EDocumentException e = assertThrows(EDocumentException.class, () -> engine.open(uri(), signedIn(), null));

		assertEquals(EDocumentError.NOT_FOUND, error(e));
		assertEquals(before, localFiles());
	}

	@Test
	void edoc301_anUnreadableCopyOfADeletedProjectFailsAndStays() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Saved"));
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);
		deleteProjectOnServer();
		try (var files = java.nio.file.Files.walk(dir.resolve("mine"))) {
			java.nio.file.Files.writeString(
					files.filter(file -> file.endsWith("model.xmi")).findFirst().orElseThrow(), "not XMI");
		}
		Map<String, String> before = localFiles();

		assertEquals(EDocumentError.UNREADABLE,
				error(assertThrows(EDocumentException.class, () -> engine.open(uri(), signedIn(), null))));
		assertEquals(before, localFiles());
	}

	@Test
	void edoc103_newAsksBeforeReplacingALocalCopyWithSavedChanges() throws Exception {
		EDocument document = engine.create(uri(), tracker("Orders", "One"), signedIn(), null);
		add(document, issue("Saved"));
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);
		deleteProjectOnServer();
		Map<String, String> before = localFiles();

		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.create(uri(), tracker("New"), signedIn(Decision.CANCEL, asked), null));

		assertEquals(EDocumentError.ALREADY_EXISTS, error(e));
		assertEquals(1, asked.size());
		assertEquals(before, localFiles());
		assertFalse(engine.getNamespace().exists(uri()), "nothing was shared");

		assertEquals("New", name(engine.create(uri(), tracker("New"), signedIn(Decision.CONTINUE, asked), null)));
	}

	private static Map<String, Object> readOnly() {
		Map<String, Object> options = new HashMap<>(signedIn());
		options.put(EDocument.OPTION_READ_ONLY, true);
		return options;
	}

	/** Every file of this user's local workspace and its content. */
	private Map<String, String> localFiles() throws Exception {
		Map<String, String> content = new java.util.TreeMap<>();
		try (var files = java.nio.file.Files.walk(dir.resolve("mine"))) {
			for (Path file : (Iterable<Path>) files.filter(java.nio.file.Files::isRegularFile)::iterator) {
				content.put(file.toString(), java.util.HexFormat.of().formatHex(java.nio.file.Files.readAllBytes(file)));
			}
		}
		return content;
	}

	static int freePort() throws Exception {
		try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}
}
