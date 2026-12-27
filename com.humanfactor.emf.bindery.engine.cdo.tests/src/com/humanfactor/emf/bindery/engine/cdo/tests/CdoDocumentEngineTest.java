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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/** The CDO engine (02-engines.md, CDO engine) against an in-memory CDO server. */
class CdoDocumentEngineTest {

	@TempDir
	Path dir;

	CdoTestServer server;
	EDocumentEngines engines;
	CdoDocumentEngine engine;
	/** Another client: its own engine, so its own session. */
	CdoDocumentEngine other;

	@BeforeEach
	void setUp() {
		server = new CdoTestServer("repo", "second");
		engines = new EDocumentEngines();
		engine = CdoTestServer.engine(engines);
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		engines.register(new XmiDocumentEngine(() -> engines), "file");
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
		server.close();
	}

	static void set(EDocument doc, EObject object, EStructuralFeature feature, Object value) {
		Command command = SetCommand.create(doc.getEditingDomain(), object, feature, value);
		assertTrue(command.canExecute());
		doc.getEditingDomain().getCommandStack().execute(command);
	}

	static Map<String, Object> answering(Decision decision, List<EDocumentDiagnostic> asked) {
		return Map.of(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			asked.add(warning);
			return decision;
		});
	}

	// --- URIs (SPI-02) ---

	@Test
	void spi02_cdoUrisNameAServerARepositoryAndAPath() {
		assertTrue(engine.canHandle(URI.createURI("cdo://models.example.com/repo/docs/Orders.tracker")));
		assertTrue(engine.canHandle(URI.createURI("cdo://models.example.com:2037/repo/Orders.tracker")));
		assertFalse(engine.canHandle(URI.createURI("cdo:/repo/Orders.tracker")), "a server is needed");
		assertFalse(engine.canHandle(URI.createURI("file:/tmp/Orders.tracker")));
		assertEquals("Orders", engine.getDisplayName(URI.createURI("cdo://h/repo/docs/Orders.tracker")));
	}

	@Test
	void edoc102_theRepositoryItselfIsNotADocument() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.create(server.uri("repo"), Tracker.newTracker("T"), null, null));
		assertEquals(EDocumentError.INVALID_URI, e.getError());
	}

	// --- New, Open, Save, Close (SPI-03, ON-01, ON-09) ---

	@Test
	void spi03_newCommitsAndAnotherClientOpensIt() throws Exception {
		URI uri = server.uri("repo/docs/Orders.tracker");
		EDocument doc = engine.create(uri, Tracker.newTracker("Orders", "One", "Two"), null, null);

		assertEquals(uri, doc.getURI());
		assertEquals(Tracker.NS_URI, doc.getContentType(), "SPI-08");
		assertFalse(doc.isSaveNeeded(), "New commits");
		assertSame(doc, engine.open(uri, null, null), "EDOC-105: the open document");

		EDocument seen = other.open(uri, null, null);
		assertEquals("Orders", seen.getRoot().eGet(Tracker.NAME));
		assertEquals(List.of("One", "Two"), Tracker.titles(seen.getRoot()));
	}

	@Test
	void spi03_newLoadsNoOtherDocumentOfItsFolder() throws Exception {
		engine.create(server.uri("repo/docs/First.tracker"), Tracker.newTracker("First", "One"), null, null);
		EDocument doc = engine.create(server.uri("repo/docs/Second.tracker"), Tracker.newTracker("Second"), null, null);

		ResourceSet shown = doc.getEditingDomain().getResourceSet();
		assertEquals(List.of(doc.getRootResource()), shown.getResources());

		// A reference to the other document still loads it.
		Resource first = CDOUtil.getView(doc.getRoot()).getResource("/docs/First.tracker");
		assertSame(shown, first.getResourceSet());
		assertEquals("First", first.getContents().get(0).eGet(Tracker.NAME));

		set(doc, doc.getRoot(), Tracker.NAME, "Renamed");
		doc.save(null, null);
		assertEquals("Renamed", other.open(doc.getURI(), null, null).getRoot().eGet(Tracker.NAME));
	}

	@Test
	void on09_saveCommitsTheTransaction() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		EDocument doc = engine.create(uri, Tracker.newTracker("Orders", "One"), null, null);
		List<Boolean> heard = new ArrayList<>();
		doc.getCommandStack().addSaveNeededListener((stack, saveNeeded) -> heard.add(saveNeeded));

		set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.TITLE, "Uno");
		assertTrue(doc.isSaveNeeded());
		assertFalse(doc.getSynchronization().hasLocalCopy(), "OFF-01: an online document is no copy");
		assertEquals("One", Tracker.titles(other.open(uri, null, null).getRoot()).get(0), "not yet committed");

		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertEquals(List.of(true, false), heard, "SPI-06: the editor's dirty marker follows");
		CdoDocumentEngine third = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		try {
			assertEquals("Uno", Tracker.titles(third.open(uri, null, null).getRoot()).get(0));
		} finally {
			third.dispose();
		}
	}

	@Test
	void on09_rollbackDiscardsUncommittedChanges() throws Exception {
		CdoDocument doc = (CdoDocument) engine.create(server.uri("repo/Orders.tracker"),
				Tracker.newTracker("Orders", "One"), null, null);
		set(doc, doc.getRoot(), Tracker.NAME, "Changed");

		doc.rollback();

		assertFalse(doc.isSaveNeeded());
		assertFalse(doc.getCommandStack().canUndo());
		assertEquals("Orders", doc.getRoot().eGet(Tracker.NAME));
	}

	@Test
	void closeWithDiscardRollsBackAndCloseWithSaveCommits() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		EDocument doc = engine.create(uri, Tracker.newTracker("Orders"), null, null);
		set(doc, doc.getRoot(), Tracker.NAME, "Discarded");
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertFalse(doc.isOpen());

		EDocument again = engine.open(uri, null, null);
		assertEquals("Orders", again.getRoot().eGet(Tracker.NAME));
		set(again, again.getRoot(), Tracker.NAME, "Saved");
		again.close(EDocument.UnsavedChanges.SAVE, null, null);

		assertEquals("Saved", other.open(uri, null, null).getRoot().eGet(Tracker.NAME));
	}

	@Test
	void spi11_listenersHearSaveCommitAndClose() throws Exception {
		EDocument doc = engine.create(server.uri("repo/Orders.tracker"), Tracker.newTracker("Orders"), null, null);
		List<String> heard = new ArrayList<>();
		doc.addListener(new EDocumentListener() {
			@Override
			public void saved(EDocument document) {
				heard.add("saved");
			}

			@Override
			public void committed(EDocument document) {
				heard.add("committed");
			}

			@Override
			public void closed(EDocument document) {
				heard.add("closed");
			}
		});
		set(doc, doc.getRoot(), Tracker.NAME, "Changed");
		doc.save(null, null);
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertEquals(List.of("saved", "committed", "closed"), heard);
	}

	@Test
	void edoc101_openingWhatIsNotThere() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(server.uri("repo/Missing.tracker"), null, null));
		assertEquals(EDocumentError.NOT_FOUND, e.getError());
	}

	@Test
	void edoc103_newAsksBeforeReplacing() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		engine.create(uri, Tracker.newTracker("First"), null, null).close(EDocument.UnsavedChanges.DISCARD, null, null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.create(uri, Tracker.newTracker("Second"), answering(Decision.CANCEL, asked), null));
		assertEquals(EDocumentError.ALREADY_EXISTS, e.getError());
		assertEquals("First", other.open(uri, null, null).getRoot().eGet(Tracker.NAME));

		EDocument replaced = engine.create(uri, Tracker.newTracker("Second"), answering(Decision.CONTINUE, asked), null);
		assertEquals(2, asked.size());
		assertEquals("Second", replaced.getRoot().eGet(Tracker.NAME));
	}

	@Test
	void spi03_readOnlyOpensAViewThatSaveRefuses() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		engine.create(uri, Tracker.newTracker("Orders"), null, null).close(EDocument.UnsavedChanges.DISCARD, null, null);

		EDocument doc = engine.open(uri, Map.of(EDocument.OPTION_READ_ONLY, true), null);

		assertTrue(doc.isReadOnly());
		assertTrue(doc.getEditingDomain().isReadOnly(doc.getRootResource()));
		assertFalse(SetCommand.create(doc.getEditingDomain(), doc.getRoot(), Tracker.NAME, "X").canExecute());
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(null, null));
		assertEquals(EDocumentError.READ_ONLY, e.getError());
	}

	// --- Save As... and Save On... (SPI-03, SPI-09) ---

	@Test
	void spi03_saveAsCopiesIntoANewResourceAndLeavesTheOriginalAsCommitted() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		URI copyUri = server.uri("repo/copies/Copy.tracker");
		EDocument doc = engine.create(uri, Tracker.newTracker("Orders", "One"), null, null);
		set(doc, doc.getRoot(), Tracker.NAME, "Changed");

		doc.saveAs(copyUri, null, null);

		assertEquals(copyUri, doc.getURI());
		assertFalse(doc.isSaveNeeded());
		assertEquals("Changed", doc.getRoot().eGet(Tracker.NAME));
		assertEquals("Orders", other.open(uri, null, null).getRoot().eGet(Tracker.NAME), "the original as committed");
		assertEquals("Changed", other.open(copyUri, null, null).getRoot().eGet(Tracker.NAME));
		set(doc, doc.getRoot(), Tracker.NAME, "Later");
		doc.save(null, null);
		assertEquals("Orders", engine.open(uri, null, null).getRoot().eGet(Tracker.NAME),
				"edits after Save As... go to the copy");
	}

	@Test
	void spi03_saveAsFromReadOnlyGivesAWritableDocument() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		engine.create(uri, Tracker.newTracker("Orders"), null, null).close(EDocument.UnsavedChanges.DISCARD, null, null);
		EDocument doc = engine.open(uri, Map.of(EDocument.OPTION_READ_ONLY, true), null);

		doc.saveAs(server.uri("repo/Copy.tracker"), null, null);

		assertFalse(doc.isReadOnly());
		set(doc, doc.getRoot(), Tracker.NAME, "Edited");
		doc.save(null, null);
		assertEquals("Edited", other.open(server.uri("repo/Copy.tracker"), null, null).getRoot().eGet(Tracker.NAME));
	}

	@Test
	void edoc102_saveAsToAnotherRepositoryIsSaveOn() throws Exception {
		EDocument doc = engine.create(server.uri("repo/Orders.tracker"), Tracker.newTracker("Orders"), null, null);
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> doc.saveAs(server.uri("second/Orders.tracker"), null, null));
		assertEquals(EDocumentError.INVALID_URI, e.getError());
		assertEquals(server.uri("repo/Orders.tracker"), doc.getURI());
	}

	@Test
	void spi09_saveOnMovesADocumentFromXmiToCdoAndBackWithItsAttachments() throws Exception {
		URI file = URI.createFileURI(dir.resolve("Orders.tracker").toString());
		EDocument xmi = engines.create(file, Tracker.newTracker("Orders", "One"), null, null);
		EDocumentAttachment shot = xmi.getAttachments().create(bytes("pixels"), "image/png", "shot.png");
		set(xmi, Tracker.issues(xmi.getRoot()).get(0), Tracker.SCREENSHOT, shot);
		xmi.save(null, null);

		EDocument cdo = xmi.saveOn(server.uri("repo/Orders.tracker"), null, null);

		assertFalse(xmi.isOpen());
		assertEquals(List.of("One"), Tracker.titles(cdo.getRoot()));
		EDocument seen = other.open(server.uri("repo/Orders.tracker"), null, null);
		EDocumentAttachment value = (EDocumentAttachment) Tracker.issues(seen.getRoot()).get(0).eGet(Tracker.SCREENSHOT);
		assertEquals(shot, value);
		assertEquals("pixels", text(seen.getAttachments().read(value)));

		URI back = URI.createFileURI(dir.resolve("Back.tracker").toString());
		EDocument again = cdo.saveOn(back, java.util.Map.of(EDocument.OPTION_WARNING_HANDLER,
				com.humanfactor.emf.bindery.core.EDocumentWarningHandler.CONTINUE_ALL), null); // EDOC-801: history stays behind
		assertEquals("pixels", text(again.getAttachments().read(shot)));
	}

	// --- Attachments (SH-05) ---

	@Test
	void sh05_saveStoresContentAsABinaryResourceUnderTheHiddenFolder() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		EDocument doc = engine.create(uri, Tracker.newTracker("Orders", "One", "Two"), null, null);
		EDocumentAttachment value = doc.getAttachments().create(bytes("pixels"), null, "shot.png");
		assertEquals("image/png", value.getMediaType());
		assertFalse(doc.isSaveNeeded(), "creating a value does not change the model");
		assertEquals("pixels", text(doc.getAttachments().read(value)), "readable before Save");
		assertTrue(doc.getAttachments().contains(value));

		set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.SCREENSHOT, value);
		set(doc, Tracker.issues(doc.getRoot()).get(1), Tracker.SCREENSHOT, value);
		doc.save(null, null);

		EDocument seen = other.open(uri, null, null);
		EDocumentAttachment read = (EDocumentAttachment) Tracker.issues(seen.getRoot()).get(1).eGet(Tracker.SCREENSHOT);
		assertEquals(value, read);
		assertArrayEquals(bytes("pixels").readAllBytes(), seen.getAttachments().read(read).readAllBytes());
		assertTrue(other.getNamespace().exists(server.uri("repo/Orders.tracker")));
		assertEquals(List.of(uri), other.getNamespace().getChildren(server.uri("repo")),
				"the namespace hides .bindery");
	}

	@Test
	void edoc305_contentThatIsNotThere() throws Exception {
		EDocument doc = engine.create(server.uri("repo/Orders.tracker"), Tracker.newTracker("Orders"), null, null);
		EDocumentAttachment nowhere = new EDocumentAttachment("0".repeat(64), 3, "text/plain", "gone.txt");
		assertFalse(doc.getAttachments().contains(nowhere));
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.getAttachments().read(nowhere));
		assertEquals(EDocumentError.MISSING_ATTACHMENT, e.getError());
	}

	@Test
	void edoc404_saveFailsWhenContentIsNotAtHand() throws Exception {
		EDocument doc = engine.create(server.uri("repo/Orders.tracker"), Tracker.newTracker("Orders", "One"), null,
				null);
		EDocumentAttachment nowhere = new EDocumentAttachment("1".repeat(64), 3, "text/plain", "gone.txt");
		set(doc, Tracker.issues(doc.getRoot()).get(0), Tracker.SCREENSHOT, nowhere);

		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(null, null));

		assertEquals(EDocumentError.ATTACHMENT_NOT_SAVED, e.getError());
		assertTrue(doc.isSaveNeeded(), "the changes stay");
		assertNull(Tracker.issues(other.open(server.uri("repo/Orders.tracker"), null, null).getRoot()).get(0)
				.eGet(Tracker.SCREENSHOT), "nothing was committed");
	}

	// --- Other users (ON-02, ON-03, SH-08) ---

	@Test
	void on03_anotherUsersCommitReachesTheOpenDocument() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		EDocument doc = engine.create(uri, Tracker.newTracker("Orders"), null, null);
		CountDownLatch updated = new CountDownLatch(1);
		doc.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				updated.countDown();
			}
		});

		EDocument theirs = other.open(uri, null, null);
		set(theirs, theirs.getRoot(), Tracker.NAME, "Theirs");
		theirs.save(null, null);

		assertTrue(updated.await(10, TimeUnit.SECONDS), "SPI-11: updated");
		assertEquals("Theirs", doc.getRoot().eGet(Tracker.NAME));
	}

	@Test
	void on02_aConflictingCommitIsRefusedAndKeepsItsChanges() throws Exception {
		URI uri = server.uri("repo/Orders.tracker");
		CdoDocument mine = (CdoDocument) engine.create(uri, Tracker.newTracker("Orders"), null, null);
		EDocument theirs = other.open(uri, null, null);
		CountDownLatch conflict = new CountDownLatch(1);
		mine.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument document) {
				conflict.countDown();
			}
		});
		set(mine, mine.getRoot(), Tracker.NAME, "Mine");
		set(theirs, theirs.getRoot(), Tracker.NAME, "Theirs");
		theirs.save(null, null);
		assertTrue(conflict.await(10, TimeUnit.SECONDS));
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(mine.getRoot()), "SH-08");

		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.save(null, null));

		assertEquals(EDocumentError.COMMIT_REFUSED, e.getError());
		assertNotNull(e.getDiagnostic().getValues().get("user"));
		assertTrue(mine.isSaveNeeded(), "the transaction keeps its changes");
		mine.rollback();
		assertEquals("Theirs", mine.getRoot().eGet(Tracker.NAME), "after Rollback, the committed state");
	}

	@Test
	void sh08_elementStatesFollowTheTransaction() throws Exception {
		CdoDocument doc = (CdoDocument) engine.create(server.uri("repo/Orders.tracker"),
				Tracker.newTracker("Orders", "One"), null, null);
		EObject one = Tracker.issues(doc.getRoot()).get(0);
		assertEquals(EDocumentObjectState.CLEAN, doc.getObjectState(one));

		set(doc, one, Tracker.TITLE, "Uno");
		EObject two = Tracker.newIssue("Two");
		doc.getEditingDomain().getCommandStack()
				.execute(AddCommand.create(doc.getEditingDomain(), doc.getRoot(), Tracker.ISSUES, two));

		assertEquals(EDocumentObjectState.CHANGED, doc.getObjectState(one));
		assertEquals(EDocumentObjectState.NEW, doc.getObjectState(two));
		assertNull(doc.getObjectState(Tracker.newIssue("Elsewhere")), "not in the document");
		doc.save(null, null);
		assertEquals(EDocumentObjectState.CLEAN, doc.getObjectState(two));
	}

	// --- The namespace (SPI-01, SH-04) ---

	@Test
	void spi01_theNamespaceIsTheRepositorysResourceTree() throws Exception {
		engine.create(server.uri("repo/docs/A.tracker"), Tracker.newTracker("A"), null, null);
		engine.create(server.uri("repo/docs/sub/B.tracker"), Tracker.newTracker("B"), null, null);
		other.addRepository(server.uri("second"));

		assertEquals(List.of(server.uri("second")), other.getNamespace().getRoots());
		assertEquals(List.of(server.uri("repo")), engine.getNamespace().getRoots(), "repositories it opened");
		assertEquals(List.of(server.uri("repo/docs")), engine.getNamespace().getChildren(server.uri("repo")));
		assertEquals(List.of(server.uri("repo/docs/A.tracker"), server.uri("repo/docs/sub")),
				engine.getNamespace().getChildren(server.uri("repo/docs")));
		assertTrue(engine.getNamespace().isContainer(server.uri("repo/docs/sub")));
		assertFalse(engine.getNamespace().isContainer(server.uri("repo/docs/A.tracker")));
		assertTrue(engine.getNamespace().exists(server.uri("repo/docs/sub/B.tracker")));
		assertFalse(engine.getNamespace().exists(server.uri("repo/docs/C.tracker")));
	}

	// --- Reaching the server (SH-07, ON-08) ---

	@Test
	void edoc601_aServerThatIsNotThere() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(URI.createURI("cdo://nowhere/repo/Orders.tracker"), null, null));
		assertEquals(EDocumentError.SERVER_UNREACHABLE, e.getError());
		assertEquals("nowhere", e.getDiagnostic().getValues().get("server"));
	}

	@Test
	void sh07_signInAsksTheCredentialProviderAndReportsWhatTheServerSaid() throws Exception {
		try (CdoTestServer secured = new CdoTestServer(Map.of("alice", "secret"), "repo")) {
			URI uri = secured.uri("repo/Orders.tracker");
			EDocumentException none = assertThrows(EDocumentException.class,
					() -> engine.create(uri, Tracker.newTracker("Orders"), null, null));
			assertEquals(EDocumentError.SIGN_IN_NEEDED, none.getError(), "no provider");

			List<String> events = new ArrayList<>();
			List<String> passwords = new ArrayList<>(List.of("wrong", "secret"));
			EDocumentCredentialProvider provider = new EDocumentCredentialProvider() {
				@Override
				public Credentials ask(Request request) {
					events.add("ask " + request.engineId() + " " + request.server() + " " + request.reason().getError());
					return new Credentials("alice", passwords.remove(0).toCharArray());
				}

				@Override
				public void accepted(Request request, Credentials credentials) {
					events.add("accepted " + credentials.getUserName());
				}

				@Override
				public void rejected(Request request, Credentials credentials) {
					events.add("rejected " + credentials.getUserName());
				}
			};
			Map<String, Object> options = new HashMap<>();
			options.put(EDocument.OPTION_CREDENTIAL_PROVIDER, provider);

			EDocument doc = engine.create(uri, Tracker.newTracker("Orders"), options, null);

			assertTrue(doc.isOpen());
			String ask = "ask cdo " + secured.name + " " + EDocumentError.SIGN_IN_NEEDED;
			assertEquals(List.of(ask, "rejected alice", ask, "accepted alice"), events);
		}
	}

	@Test
	void sh07_cancellingTheSignInFailsWithEdoc501() {
		try (CdoTestServer secured = new CdoTestServer(Map.of("alice", "secret"), "repo")) {
			Map<String, Object> options = Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
					(EDocumentCredentialProvider) request -> null);
			EDocumentException e = assertThrows(EDocumentException.class,
					() -> engine.open(secured.uri("repo/Orders.tracker"), options, null));
			assertEquals(EDocumentError.SIGN_IN_NEEDED, e.getError());
		}
	}

	static InputStream bytes(String text) {
		return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
	}

	static String text(InputStream in) throws Exception {
		try (in) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
