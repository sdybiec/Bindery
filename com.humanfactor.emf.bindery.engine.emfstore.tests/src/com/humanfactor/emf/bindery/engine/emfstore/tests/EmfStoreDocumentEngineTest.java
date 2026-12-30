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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.notify.Adapter;
import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.callbacks.ESCommitCallback;
import org.eclipse.emf.emfstore.client.callbacks.ESUpdateCallback;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.eclipse.emf.emfstore.internal.client.model.ModelPackage;
import org.eclipse.emf.emfstore.internal.client.model.Usersession;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESUsersessionImpl;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/**
 * The EMFStore engine's core (02-engines.md, EMFStore engine): URIs and the namespace, NOSSC on the local copy,
 * Checkout, Share, Commit, Update and Sync against an EMFStore server in this JVM, element state, polling and
 * sign-in. Another user's changes are made through EMFStore's own client, on a second local copy of the project.
 */
class EmfStoreDocumentEngineTest {

	private static final NullProgressMonitor MONITOR = new NullProgressMonitor();

	private static TestServer server;

	private EmfStoreDocumentEngine engine;
	private Map<String, Object> options;
	private final List<ESLocalProject> otherCopies = new ArrayList<>();

	@BeforeAll
	static void startServer() throws Exception {
		server = TestServer.start();
	}

	@BeforeEach
	void createEngine() {
		engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(Duration.ZERO);
		options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
				TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	@AfterEach
	void disposeEngine() throws Exception {
		engine.dispose();
		for (ESLocalProject copy : otherCopies) {
			copy.delete(MONITOR);
		}
	}

	// --- URIs and the namespace ---

	@Test
	void newSharesTheProjectAndNamesItByItsGlobalId() throws Exception {
		EmfStoreDocument document = create("Library");
		URI uri = document.getURI();
		assertEquals("emfstore", uri.scheme());
		assertEquals("localhost:" + server.port(), uri.authority());
		assertEquals(2, uri.segmentCount(), uri.toString());
		assertEquals("Library", uri.lastSegment(), "the document is named after its project");
		assertTrue(document.isShared());
		assertEquals("Library", document.getDisplayName());
		assertEquals("Library", engine.getDisplayName(uri));
		assertEquals(EcorePackage.eNS_URI, document.getContentType());

		assertTrue(engine.getNamespace().getRoots().contains(server.uri()));
		assertTrue(engine.getNamespace().isContainer(server.uri()));
		URI project = uri.trimSegments(1);
		assertTrue(engine.getNamespace().getChildren(server.uri()).contains(project));
		assertTrue(engine.getNamespace().isContainer(project));
		assertEquals(List.of(uri), engine.getNamespace().getChildren(project));
		assertFalse(engine.getNamespace().isContainer(uri));
		assertTrue(engine.getNamespace().exists(project));
		assertTrue(engine.getNamespace().exists(uri));
		assertFalse(engine.getNamespace().exists(server.uri().appendSegment("_noSuchProject")));
	}

	@Test
	void theRootResourceShowsTheRootUnderTheDocumentsUri() throws Exception {
		EmfStoreDocument document = create("Root");
		assertEquals(document.getURI(), document.getRootResource().getURI());
		assertEquals(List.of(document.getRoot()), document.getRootResource().getContents());
		assertSame(document.getEditingDomain(), AdapterFactoryEditingDomain.getEditingDomainFor(book(document)));
	}

	@Test
	void acceptsOnlyItsOwnAddresses() {
		URI base = server.uri();
		assertTrue(engine.canHandle(base));
		assertTrue(engine.canHandle(base.appendSegment("_id")));
		assertTrue(engine.canHandle(base.appendSegment("new").appendSegment("A name")));
		assertTrue(engine.canHandle(base.appendSegment("local").appendSegment("_id")));
		assertTrue(engine.canHandle(base.appendSegment("_id").appendSegment("sales").appendSegment("Orders")));
		assertFalse(engine.canHandle(base.appendSegment("_id").appendSegment("sales").appendSegment("")));
		assertFalse(engine.canHandle(URI.createURI("vellum://localhost/a/a")));
		assertFalse(engine.canHandle(URI.createURI("emfstore:///_id")));

		EDocumentException created = assertThrows(EDocumentException.class,
				() -> engine.create(base.appendSegment("_id"), library("Book"), options, null));
		assertEquals(EDocumentError.INVALID_URI, created.getError());
		EDocumentException opened = assertThrows(EDocumentException.class,
				() -> engine.open(base.appendSegment("new").appendSegment("x"), options, null));
		assertEquals(EDocumentError.INVALID_URI, opened.getError());
	}

	// --- NOSSC on the local copy ---

	@Test
	void saveKeepsChangesLocallyAndDiscardRevertsToTheLastSave() throws Exception {
		EmfStoreDocument document = create("Saving");
		URI uri = document.getURI();
		assertFalse(document.isSaveNeeded());

		rename(document, "Volume");
		assertTrue(document.isSaveNeeded());
		document.save(null, null);
		assertFalse(document.isSaveNeeded());
		assertTrue(document.isCommitNeeded());

		rename(document, "Draft");
		document.close(UnsavedChanges.DISCARD, null, null);

		EmfStoreDocument reopened = (EmfStoreDocument) engine.open(uri, options, null);
		assertEquals("Volume", book(reopened).getName());
		assertFalse(reopened.isSaveNeeded());
		assertTrue(reopened.isCommitNeeded(), "saved changes stay pending until Commit");
		assertEquals(EDocumentObjectState.CHANGED, reopened.getObjectState(book(reopened)));
	}

	@Test
	void edoc801_aSharedProjectHoldsItsVersionHistory() throws Exception {
		EmfStoreDocument document = create("History");
		assertEquals(java.util.Set.of(com.humanfactor.emf.bindery.core.EDocumentFeature.VERSION_HISTORY),
				document.getFeatures());
		document.close(UnsavedChanges.DISCARD, null, null);
		assertTrue(document.getFeatures().isEmpty(), "a closed document holds nothing");
	}

	@Test
	void openReturnsTheOpenDocument() throws Exception {
		EmfStoreDocument document = create("Twice");
		assertSame(document, engine.open(document.getURI(), options, null));
	}

	@Test
	void aReadOnlyDocumentRefusesSave() throws Exception {
		EmfStoreDocument document = create("Read only");
		URI uri = document.getURI();
		document.close(UnsavedChanges.SAVE, null, null);
		Map<String, Object> readOnly = new HashMap<>(options);
		readOnly.put(EDocument.OPTION_READ_ONLY, true);
		EDocument opened = engine.open(uri, readOnly, null);
		assertTrue(opened.isReadOnly());
		assertEquals(EDocumentError.READ_ONLY,
				assertThrows(EDocumentException.class, () -> opened.save(null, null)).getError());
	}

	// --- Element state ---

	@Test
	void elementStatesComeFromPendingOperations() throws Exception {
		EmfStoreDocument document = create("States");
		EClass book = book(document);
		assertEquals(EDocumentObjectState.CLEAN, document.getObjectState(book));

		rename(document, "Volume");
		assertEquals(EDocumentObjectState.CHANGED, document.getObjectState(book));
		EClass author = EcoreFactory.eINSTANCE.createEClass();
		document.getEditingDomain().getCommandStack().execute(org.eclipse.emf.edit.command.AddCommand.create(
				document.getEditingDomain(), document.getRoot(), EcorePackage.Literals.EPACKAGE__ECLASSIFIERS, author));
		assertEquals(EDocumentObjectState.NEW, document.getObjectState(author));

		document.commit(options, null);
		assertEquals(EDocumentObjectState.CLEAN, document.getObjectState(book));
		assertEquals(EDocumentObjectState.CLEAN, document.getObjectState(author));
		assertFalse(document.isCommitNeeded());
		assertNotNull(document.getObjectState(author));
		assertEquals(null, document.getObjectState(EcoreFactory.eINSTANCE.createEClass()));
	}

	// --- Commit, Update, Sync ---

	@Test
	void commitAndUpdateExchangeChangesWithAnotherUser() throws Exception {
		EmfStoreDocument document = create("Exchange");
		ESLocalProject theirs = otherCopy(document);

		rename(document, "Volume");
		List<String> heard = listen(document);
		document.commit(options, null);
		assertEquals(List.of("committed"), heard);
		assertFalse(document.isCommitNeeded());
		theirs.update(ESVersionSpec.FACTORY.createHEAD(), ESUpdateCallback.NOCALLBACK, MONITOR);
		assertEquals("Volume", onlyClass(theirs).getName());

		renameTheirs(theirs, "Tome");
		heard.clear();
		document.update(options, null);
		assertEquals(List.of("updating", "updated"), heard);
		assertEquals("Tome", book(document).getName());
		assertFalse(document.isSaveNeeded());
	}

	@Test
	void commitFromACopyBehindTheServerFailsWithOutOfDate() throws Exception {
		EmfStoreDocument document = create("Behind");
		ESLocalProject theirs = otherCopy(document);
		renameTheirs(theirs, "Tome");

		addClass(document, "Author");
		EDocumentException e = assertThrows(EDocumentException.class, () -> document.commit(options, null));
		assertEquals(EDocumentError.OUT_OF_DATE, e.getError());
		assertTrue(document.isOutOfDate());
		assertTrue(document.isCommitNeeded(), "the changes stay pending");

		document.sync(options, null);
		assertFalse(document.isOutOfDate());
		assertFalse(document.isCommitNeeded());
		assertEquals("Tome", book(document).getName());
		theirs.update(ESVersionSpec.FACTORY.createHEAD(), ESUpdateCallback.NOCALLBACK, MONITOR);
		assertEquals(2, ((EPackage) theirs.getModelElements().get(0)).getEClassifiers().size());
	}

	@Test
	void anUpdateThatConflictsLeavesTheCopyUntouched() throws Exception {
		EmfStoreDocument document = create("Conflict");
		ESLocalProject theirs = otherCopy(document);
		renameTheirs(theirs, "Tome");
		rename(document, "Volume");
		List<String> heard = listen(document);

		EDocumentException e = assertThrows(EDocumentException.class, () -> document.update(options, null));
		assertEquals(EDocumentError.MERGE_NEEDED, e.getError());
		assertTrue(document.hasConflicts());
		assertEquals("Volume", book(document).getName());
		assertTrue(document.isCommitNeeded());
		assertEquals(List.of(), heard, "nothing came in, so listeners hear neither updating nor updated (SPI-11)");

		EDocumentException synced = assertThrows(EDocumentException.class, () -> document.sync(options, null));
		assertEquals(EDocumentError.MERGE_NEEDED, synced.getError());
		assertEquals(List.of(), heard, "nor does a Sync that conflicts");
	}

	@Test
	void theServerAnnouncesAnotherUsersCommit() throws Exception {
		engine.setPollInterval(Duration.ofHours(1));
		EmfStoreDocument document = create("Announced");
		ESLocalProject theirs = otherCopy(document);
		BlockingQueue<EDocument> heard = new LinkedBlockingQueue<>();
		document.addListener(new EDocumentListener() {
			@Override
			public void serverChanged(EDocument d) {
				heard.add(d);
			}
		});
		renameTheirs(theirs, "Tome");

		assertSame(document, heard.poll(30, TimeUnit.SECONDS), "serverChanged was not heard");
		assertTrue(document.isOutOfDate());
		assertEquals("Book", book(document).getName(), "an announcement never updates");
		document.update(options, null);
		assertFalse(document.isOutOfDate());

		rename(document, "Mine");
		document.commit(options, null);
		assertNull(heard.poll(1, TimeUnit.SECONDS), "neither the update nor the own commit is news");
		assertFalse(document.isOutOfDate());

		document.close(UnsavedChanges.DISCARD, options, null);
		theirs.update(ESVersionSpec.FACTORY.createHEAD(), ESUpdateCallback.NOCALLBACK, MONITOR);
		renameTheirs(theirs, "Volume");
		assertNull(heard.poll(1, TimeUnit.SECONDS), "a closed document hears nothing");
	}

	@Test
	void pollingFindsAnotherUsersCommit() throws Exception {
		EmfStoreDocument document = create("Polling");
		ESLocalProject theirs = otherCopy(document);
		CountDownLatch changed = new CountDownLatch(1);
		document.addListener(new EDocumentListener() {
			@Override
			public void serverChanged(EDocument d) {
				changed.countDown();
			}
		});
		engine.setPollInterval(Duration.ofMillis(200));
		renameTheirs(theirs, "Tome");

		assertTrue(changed.await(30, TimeUnit.SECONDS), "serverChanged was not heard");
		assertTrue(document.isOutOfDate());
		assertEquals("Book", book(document).getName(), "polling never updates");
		engine.setPollInterval(Duration.ZERO);
		document.update(options, null);
		assertFalse(document.isOutOfDate());
		assertEquals("Tome", book(document).getName());
	}

	@Test
	void pollingRecoversAfterTheServerForgetsTheSession() throws Exception {
		EmfStoreDocument document = create("Forgotten session");
		ESLocalProject theirs = otherCopy(document);
		CountDownLatch changed = new CountDownLatch(1);
		document.addListener(new EDocumentListener() {
			@Override
			public void serverChanged(EDocument d) {
				changed.countDown();
			}
		});
		renameTheirs(theirs, "Tome");
		assertTrue(server.forgetSessions() > 0, "the server had no session to forget");
		engine.setPollInterval(Duration.ofMillis(200));

		assertTrue(changed.await(30, TimeUnit.SECONDS), "serverChanged was not heard");
		assertTrue(document.isOutOfDate());
	}

	/**
	 * EMFStore 1.9 signed in before every call, and a sign-in could take the session ID out of the server's answer to
	 * another one. The client was then signed out, and polling skipped its documents until their next action.
	 */
	@Test
	void callsDontSignInAgainWhileTheSessionIsValid() throws Exception {
		ESLocalProject project = otherCopy(create("One sign-in"));
		assertTrue(project.isUpdated());
		AtomicInteger signIns = new AtomicInteger();
		Usersession session = ((ESUsersessionImpl) project.getUsersession()).toInternalAPI();
		Adapter counter = new AdapterImpl() {
			@Override
			public void notifyChanged(Notification notification) {
				if (notification.getFeature() == ModelPackage.Literals.USERSESSION__SESSION_ID) {
					signIns.incrementAndGet();
				}
			}
		};
		session.eAdapters().add(counter);
		try {
			for (int i = 0; i < 5; i++) {
				assertTrue(project.isUpdated());
			}
		} finally {
			session.eAdapters().remove(counter);
		}
		assertEquals(0, signIns.get(), "sign-ins during calls with a valid session");
	}

	// --- Checkout and Share ---

	@Test
	void withoutSharingOnNewTheDocumentStaysLocalUntilShared() throws Exception {
		Map<String, Object> local = new HashMap<>(options);
		local.put(EmfStoreDocumentEngine.OPTION_SHARE_ON_NEW, false);
		EmfStoreDocument document = (EmfStoreDocument) engine.create(newUri("Local"), library("Book"), local, null);
		URI localUri = document.getURI();
		assertEquals("local", localUri.segment(0));
		assertFalse(document.isShared());
		assertTrue(document.getFeatures().isEmpty(), "EDOC-801: no history yet for Save On... to leave behind");
		assertEquals(EDocumentError.NOT_SHARED,
				assertThrows(EDocumentException.class, () -> document.commit(options, null)).getError());
		assertEquals(EDocumentError.NOT_SHARED,
				assertThrows(EDocumentException.class, () -> document.update(options, null)).getError());

		document.close(UnsavedChanges.SAVE, null, null);
		EmfStoreDocument reopened = (EmfStoreDocument) engine.open(localUri, options, null);
		List<String> heard = listen(reopened);
		reopened.share(options, null);
		assertTrue(reopened.isShared());
		assertNotEquals(localUri, reopened.getURI());
		assertEquals(2, reopened.getURI().segmentCount());
		assertTrue(heard.contains("committed"));
		assertSame(reopened, engine.open(reopened.getURI(), options, null));
		assertTrue(engine.getNamespace().getChildren(server.uri()).contains(reopened.getURI().trimSegments(1)));
	}

	@Test
	void withoutCheckingOutOnOpenAProjectWithNoLocalCopyNeedsCheckout() throws Exception {
		ESLocalProject theirs = EmfStoreDocumentEngineTest.shareDirectly("Elsewhere");
		URI uri = server.uri().appendSegment(theirs.getGlobalProjectId().getId());
		theirs.delete(MONITOR); // no local copy is left

		Map<String, Object> noCheckout = new HashMap<>(options);
		noCheckout.put(EmfStoreDocumentEngine.OPTION_CHECKOUT_ON_OPEN, false);
		EDocumentException e = assertThrows(EDocumentException.class, () -> engine.open(uri, noCheckout, null));
		assertEquals(EDocumentError.NO_LOCAL_COPY, e.getError());

		EDocument checkedOut = engine.checkout(uri, options, null);
		assertEquals(uri.appendSegment("Elsewhere"), checkedOut.getURI(), "the project's address opens its only document");
		assertEquals("Book", ((EClass) ((EPackage) checkedOut.getRoot()).getEClassifiers().get(0)).getName());
		checkedOut.close(UnsavedChanges.SAVE, null, null);

		EDocumentException replace = assertThrows(EDocumentException.class, () -> engine.checkout(uri, options, null));
		assertEquals(EDocumentError.ALREADY_EXISTS, replace.getError());
		Map<String, Object> replacing = new HashMap<>(options);
		replacing.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
		assertEquals(uri.appendSegment("Elsewhere"), engine.checkout(uri, replacing, null).getURI());
	}

	@Test
	void openChecksOutAProjectWithNoLocalCopy() throws Exception {
		ESLocalProject theirs = EmfStoreDocumentEngineTest.shareDirectly("Checked out on Open");
		URI uri = server.uri().appendSegment(theirs.getGlobalProjectId().getId());
		theirs.delete(MONITOR);
		EDocument opened = engine.open(uri, options, null);
		assertEquals("Checked out on Open", opened.getDisplayName());
		assertEquals(EDocumentError.NOT_FOUND, assertThrows(EDocumentException.class,
				() -> engine.open(server.uri().appendSegment("_noSuchProject"), options, null)).getError());
	}

	@Test
	void saveAsSharesACopyAsANewProject() throws Exception {
		EmfStoreDocument document = create("Original");
		URI original = document.getURI();
		rename(document, "Unsaved");
		document.saveAs(newUri("Copy"), options, null);
		assertNotEquals(original, document.getURI());
		assertEquals("Copy", document.getDisplayName());
		assertEquals("Unsaved", book(document).getName());
		assertFalse(document.isSaveNeeded());

		EDocument reopened = engine.open(original, options, null);
		assertEquals("Book", ((EClass) ((EPackage) reopened.getRoot()).getEClassifiers().get(0)).getName(),
				"the original keeps its last save");
		assertEquals(EDocumentError.INVALID_URI, assertThrows(EDocumentException.class,
				() -> document.saveAs(URI.createURI("emfstore://elsewhere/new/Copy"), options, null)).getError());
	}

	// --- Sign-in ---

	@Test
	void signInAsksAgainAfterAWrongPasswordAndFailsWithoutAProvider() throws Exception {
		EmfStoreDocumentEngine fresh = new EmfStoreDocumentEngine();
		fresh.setPollInterval(Duration.ZERO);
		try {
			EDocumentException e = assertThrows(EDocumentException.class,
					() -> fresh.create(newUri("No provider"), library("Book"), Map.of(), null));
			assertEquals(EDocumentError.SIGN_IN_NEEDED, e.getError());

			List<String> asked = new ArrayList<>();
			EDocumentCredentialProvider provider = new EDocumentCredentialProvider() {
				@Override
				public Credentials ask(Request request) {
					asked.add(request.engineId() + " " + request.server() + " " + request.userName());
					String password = asked.size() == 1 ? "wrong" : TestServer.SUPER_PASSWORD;
					return new Credentials(TestServer.SUPER_USER, password.toCharArray());
				}
			};
			EDocument document = fresh.create(newUri("Signed in"), library("Book"),
					Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, provider), null);
			assertTrue(((EmfStoreDocument) document).isShared());
			assertEquals(2, asked.size());
			assertTrue(asked.get(0).startsWith("emfstore localhost:" + server.port()));
		} finally {
			fresh.dispose();
		}
	}

	@Test
	void sh07_anEndedSessionSignsInAgainWithoutAsking() throws Exception {
		EmfStoreDocumentEngine fresh = new EmfStoreDocumentEngine();
		fresh.setPollInterval(Duration.ZERO);
		try {
			AtomicInteger asked = new AtomicInteger();
			EDocumentCredentialProvider provider = request -> {
				asked.incrementAndGet();
				return new EDocumentCredentialProvider.Credentials(TestServer.SUPER_USER,
						TestServer.SUPER_PASSWORD.toCharArray());
			};
			EmfStoreDocument document = (EmfStoreDocument) fresh.create(newUri("Long day"), library("Book"),
					Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, provider), null);
			assertTrue(server.forgetSessions() > 0);
			document.update(null, null);
			assertTrue(server.forgetSessions() > 0);
			assertEquals(1, document.getHistory().getCommits(null).size());
			assertTrue(server.forgetSessions() > 0);
			assertTrue(fresh.getNamespace().exists(document.getURI()));
			assertEquals(1, asked.get());
		} finally {
			fresh.dispose();
		}
	}

	@Test
	void addServerRefusesSomethingThatIsntACertificate() {
		assertThrows(IllegalArgumentException.class,
				() -> engine.addServer("localhost", server.port(), new ByteArrayInputStream("nonsense".getBytes())));
	}

	// --- Helpers ---

	private URI newUri(String name) {
		return server.uri().appendSegment("new").appendSegment(name);
	}

	private EmfStoreDocument create(String name) throws EDocumentException {
		return (EmfStoreDocument) engine.create(newUri(name), library("Book"), options, null);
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

	private static EClass onlyClass(ESLocalProject project) {
		return (EClass) ((EPackage) project.getModelElements().get(0)).getEClassifiers().get(0);
	}

	private static void rename(EDocument document, String name) {
		document.getEditingDomain().getCommandStack().execute(SetCommand.create(document.getEditingDomain(),
				book(document), EcorePackage.Literals.ENAMED_ELEMENT__NAME, name));
	}

	private static void addClass(EDocument document, String name) {
		EClass added = EcoreFactory.eINSTANCE.createEClass();
		added.setName(name);
		document.getEditingDomain().getCommandStack().execute(org.eclipse.emf.edit.command.AddCommand.create(
				document.getEditingDomain(), document.getRoot(), EcorePackage.Literals.EPACKAGE__ECLASSIFIERS, added));
	}

	/** Another user's change: renames the class in their copy and commits it. */
	private static void renameTheirs(ESLocalProject theirs, String name) throws Exception {
		RunESCommand.run(() -> {
			onlyClass(theirs).setName(name);
			return null;
		});
		theirs.commit("Renamed by another user", ESCommitCallback.NOCALLBACK, MONITOR);
	}

	/** @return a second local copy of the document's project, deleted after the test */
	private ESLocalProject otherCopy(EDocument document) throws Exception {
		String projectId = document.getURI().segment(0);
		for (ESRemoteProject remote : server.server().getRemoteProjects(server.superUser())) {
			if (projectId.equals(remote.getGlobalProjectId().getId())) {
				ESLocalProject copy = remote.checkout("another user's copy", server.superUser(), MONITOR);
				otherCopies.add(copy);
				return copy;
			}
		}
		throw new AssertionError("No project " + projectId);
	}

	/** @return a project shared through EMFStore's client, not the engine */
	private static ESLocalProject shareDirectly(String name) throws Exception {
		ESLocalProject project = org.eclipse.emf.emfstore.client.ESWorkspaceProvider.INSTANCE.getWorkspace()
				.createLocalProject(name);
		RunESCommand.run(() -> {
			project.getModelElements().add(library("Book"));
			return null;
		});
		project.shareProject(server.superUser(), MONITOR);
		return project;
	}

	private static List<String> listen(EDocument document) {
		List<String> heard = new ArrayList<>();
		document.addListener(new EDocumentListener() {
			@Override
			public void saved(EDocument d) {
				heard.add("saved");
			}

			@Override
			public void updating(EDocument d) {
				heard.add("updating");
			}

			@Override
			public void updated(EDocument d) {
				heard.add("updated");
			}

			@Override
			public void committed(EDocument d) {
				heard.add("committed");
			}
		});
		return heard;
	}
}
