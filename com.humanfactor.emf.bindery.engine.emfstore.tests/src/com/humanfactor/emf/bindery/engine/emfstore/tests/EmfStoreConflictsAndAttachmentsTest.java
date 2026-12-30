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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.EList;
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
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.callbacks.ESCommitCallback;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/**
 * The EMFStore engine's conflict resolution (SH-09) and attachments (SH-05), 02-engines.md, EMFStore engine, against
 * the EMFStore server in this JVM. Another user's changes are made through EMFStore's own client, on a second
 * local copy of the project.
 */
class EmfStoreConflictsAndAttachmentsTest {

	private static final NullProgressMonitor MONITOR = new NullProgressMonitor();
	private static final String NS_URI = "http://bindery.humanfactor.com/test/emfstore/tracker";
	private static final EPackage PACKAGE;
	private static final EClass TRACKER;
	private static final EClass ISSUE;
	private static final EAttribute NAME;
	private static final EReference ISSUES;
	private static final EAttribute TITLE;
	private static final EAttribute SCREENSHOT;
	private static final EReference BLOCKER;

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
		NAME = attribute("name", EcorePackage.Literals.ESTRING);
		ISSUES = f.createEReference();
		ISSUES.setName("issues");
		ISSUES.setEType(ISSUE);
		ISSUES.setContainment(true);
		ISSUES.setUpperBound(-1);
		TRACKER.getEStructuralFeatures().addAll(List.of(NAME, ISSUES));
		TITLE = attribute("title", EcorePackage.Literals.ESTRING);
		SCREENSHOT = attribute("screenshot", BinderyTypes.ATTACHMENT);
		BLOCKER = f.createEReference();
		BLOCKER.setName("blocker");
		BLOCKER.setEType(ISSUE);
		ISSUE.getEStructuralFeatures().addAll(List.of(TITLE, SCREENSHOT, BLOCKER));
		EPackage.Registry.INSTANCE.put(NS_URI, PACKAGE);
	}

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
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	@AfterEach
	void disposeEngine() throws Exception {
		engine.dispose();
		for (ESLocalProject copy : otherCopies) {
			copy.delete(MONITOR);
		}
	}

	// --- Conflicts (SH-09) ---

	@Test
	void sh09_anUpdateConflictListsBothValuesAndMarksTheElement() throws Exception {
		EmfStoreDocument mine = create("Listed", "One");
		ESLocalProject theirs = otherCopy(mine);
		commitTheirs(theirs, () -> issue(theirs, 0).eSet(TITLE, "Theirs"));
		set(mine, issue(mine, 0), TITLE, "Mine");
		assertEquals(List.of(), mine.getConflicts().getConflicts(), "nothing known before an Update");

		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.update(options, null));
		assertEquals(EDocumentError.MERGE_NEEDED, e.getError());
		assertTrue(mine.hasConflicts(), "Conflict (04-icons.md)");

		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size(), conflicts::toString);
		EDocumentConflict conflict = conflicts.get(0);
		assertSame(issue(mine, 0), conflict.element());
		assertFalse(conflict.deleted());
		assertEquals(List.of(new EDocumentConflict.FeatureConflict(TITLE, "Mine", "Theirs")), conflict.features());
		assertEquals(java.util.Set.of(), conflict.linked());
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(issue(mine, 0)));
		assertEquals("Mine", issue(mine, 0).eGet(TITLE), "listing conflicts changes nothing");
	}

	@Test
	void sh09_theirReferenceIsMyElementOrOneOnlyTheServerHas() throws Exception {
		EmfStoreDocument mine = create("References", "One", "Two", "Three");
		ESLocalProject theirs = otherCopy(mine);
		commitTheirs(theirs, () -> {
			issue(theirs, 0).eSet(BLOCKER, issue(theirs, 2));
			EObject added = EcoreUtil.create(ISSUE);
			added.eSet(TITLE, "Added by them");
			@SuppressWarnings("unchecked")
			List<EObject> issues = (List<EObject>) theirs.getModelElements().get(0).eGet(ISSUES);
			issues.add(added);
			issue(theirs, 1).eSet(BLOCKER, added);
		});
		set(mine, issue(mine, 0), BLOCKER, issue(mine, 1));
		set(mine, issue(mine, 1), BLOCKER, issue(mine, 0));
		assertThrows(EDocumentException.class, () -> mine.update(options, null));

		Map<EObject, EDocumentConflict> conflicts = new HashMap<>();
		mine.getConflicts().getConflicts().forEach(conflict -> conflicts.put(conflict.element(), conflict));
		assertEquals(List.of(new EDocumentConflict.FeatureConflict(BLOCKER, issue(mine, 1), issue(mine, 2))),
				conflicts.get(issue(mine, 0)).features());
		EObject added = (EObject) conflicts.get(issue(mine, 1)).features().get(0).theirs();
		assertEquals("Added by them", added.eGet(TITLE));
	}

	@Test
	void sh09_keepingMineKeepsMyValueOnTopOfTheirChanges() throws Exception {
		EmfStoreDocument mine = create("Mine wins", "One");
		ESLocalProject theirs = otherCopy(mine);
		commitTheirs(theirs, () -> {
			issue(theirs, 0).eSet(TITLE, "Theirs");
			theirs.getModelElements().get(0).eSet(NAME, "Renamed by them");
		});
		set(mine, issue(mine, 0), TITLE, "Mine");
		assertThrows(EDocumentException.class, () -> mine.update(options, null));
		List<String> heard = listen(mine);

		mine.getConflicts().resolve(Map.of(), null);

		assertEquals("Mine", issue(mine, 0).eGet(TITLE), "my value wins where both changed a feature");
		assertEquals("Renamed by them", mine.getRoot().eGet(NAME), "their change in no conflict is taken");
		assertFalse(mine.hasConflicts());
		assertEquals(List.of(), mine.getConflicts().getConflicts());
		assertTrue(heard.contains("updated"), heard::toString);
		assertFalse(mine.getEditingDomain().getCommandStack().canUndo(), "resolving empties the command stack");
		assertFalse(mine.isSaveNeeded(), "resolving keeps the local copy");
		assertTrue(mine.isCommitNeeded(), "my kept change is pending");

		mine.commit(options, null);
		theirs.update(MONITOR);
		assertEquals("Mine", issue(theirs, 0).eGet(TITLE));
	}

	@Test
	void sh09_keepingTheirsDropsMyChangeAndKeepsMyOthers() throws Exception {
		EmfStoreDocument mine = create("Theirs win", "One");
		ESLocalProject theirs = otherCopy(mine);
		commitTheirs(theirs, () -> issue(theirs, 0).eSet(TITLE, "Theirs"));
		set(mine, issue(mine, 0), TITLE, "Mine");
		add(mine, "Mine too");
		assertThrows(EDocumentException.class, () -> mine.update(options, null));

		mine.getConflicts().resolve(Map.of(issue(mine, 0), EDocumentConflict.Resolution.KEEP_THEIRS), null);

		assertEquals("Theirs", issue(mine, 0).eGet(TITLE));
		assertEquals(List.of("Theirs", "Mine too"), titles(mine.getRoot()), "my change in no conflict is kept");
		assertFalse(mine.hasConflicts());
		assertEquals(EDocumentObjectState.CLEAN, mine.getObjectState(issue(mine, 0)));
		mine.commit(options, null);
		theirs.update(MONITOR);
		assertEquals(List.of("Theirs", "Mine too"), titles(theirs.getModelElements().get(0)));
	}

	@Test
	void sh09_anElementTheyDeletedCanOnlyBeKeptAsTheirs() throws Exception {
		EmfStoreDocument mine = create("Deleted", "One");
		ESLocalProject theirs = otherCopy(mine);
		commitTheirs(theirs, () -> EcoreUtil.delete(issue(theirs, 0)));
		set(mine, issue(mine, 0), TITLE, "Mine");
		assertThrows(EDocumentException.class, () -> mine.update(options, null));

		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size(), conflicts::toString);
		assertTrue(conflicts.get(0).deleted());
		EObject issue = issue(mine, 0);
		assertThrows(IllegalArgumentException.class, () -> mine.getConflicts()
				.resolve(Map.of(issue, EDocumentConflict.Resolution.KEEP_MINE), null));

		mine.getConflicts().resolve(Map.of(), null);
		assertEquals(List.of(), titles(mine.getRoot()), "it stays deleted");
		assertFalse(mine.hasConflicts());
	}

	// --- Attachments (SH-05) ---

	@Test
	void sh05_attachmentContentTravelsThroughTheServer() throws Exception {
		EmfStoreDocument document = create("Screens", "One");
		byte[] png = "not really a png".getBytes(StandardCharsets.UTF_8);
		EDocumentAttachment value = document.getAttachments().create(new ByteArrayInputStream(png), "image/png",
				"screen.png");
		assertTrue(document.getAttachments().contains(value), "held for the next Save");
		set(document, issue(document, 0), SCREENSHOT, value);
		document.save(null, null);
		assertArrayEquals(png, read(document, value), "kept in the local copy");
		document.commit(options, null);
		URI uri = document.getURI();
		document.close(UnsavedChanges.SAVE, null, null);

		// A fresh checkout has no local content: reading downloads it from the server.
		Map<String, Object> replacing = new HashMap<>(options);
		replacing.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
		EDocument checkedOut = engine.checkout(uri, replacing, null);
		EDocumentAttachment stored = (EDocumentAttachment) issue(checkedOut, 0).eGet(SCREENSHOT);
		assertEquals(value, stored);
		assertTrue(checkedOut.getAttachments().contains(stored));
		assertArrayEquals(png, read(checkedOut, stored));
	}

	@Test
	void sh05_saveFailsWithEdoc404WhenContentIsntAtHand() throws Exception {
		EmfStoreDocument document = create("Missing", "One");
		EDocumentAttachment elsewhere = EDocumentAttachment.parse(
				"sha256:" + "ab".repeat(32) + ";size=3;type=image/png;name=elsewhere.png");
		set(document, issue(document, 0), SCREENSHOT, elsewhere);
		EDocumentException e = assertThrows(EDocumentException.class, () -> document.save(null, null));
		assertEquals(EDocumentError.ATTACHMENT_NOT_SAVED, e.getError());
		assertTrue(document.isSaveNeeded(), "nothing was saved");
		assertEquals(EDocumentError.MISSING_ATTACHMENT,
				assertThrows(EDocumentException.class, () -> document.getAttachments().read(elsewhere)).getError());
	}

	// --- Closing with unsaved changes (02-engines.md) ---

	@Test
	void closeWithSaveKeepsTheChangesInTheLocalCopy() throws Exception {
		EmfStoreDocument document = create("Close with Save", "One");
		set(document, document.getRoot(), NAME, "Kept on close");
		URI uri = document.getURI();

		document.close(UnsavedChanges.SAVE, null, null);

		assertFalse(document.isOpen());
		EmfStoreDocument reopened = (EmfStoreDocument) engine.open(uri, options, null);
		assertEquals("Kept on close", reopened.getRoot().eGet(NAME));
		assertFalse(reopened.isSaveNeeded());
		assertTrue(reopened.isCommitNeeded(), "Close with Save doesn't commit to the server");
	}

	@Test
	void closeWithSaveThatFailsKeepsTheDocumentOpenWithItsChanges() throws Exception {
		EmfStoreDocument document = create("Close fails", "One");
		EDocumentAttachment elsewhere = EDocumentAttachment.parse(
				"sha256:" + "cd".repeat(32) + ";size=3;type=image/png;name=elsewhere.png");
		set(document, issue(document, 0), SCREENSHOT, elsewhere);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> document.close(UnsavedChanges.SAVE, null, null));

		assertEquals(EDocumentError.ATTACHMENT_NOT_SAVED, e.getError());
		assertTrue(document.isOpen(), "Close is cancelled");
		assertTrue(document.isSaveNeeded(), "the document keeps its changes");
		assertEquals(elsewhere, issue(document, 0).eGet(SCREENSHOT));
		document.close(UnsavedChanges.DISCARD, null, null);
	}

	@Test
	void sh05_saveAsCarriesTheContentToTheNewProject() throws Exception {
		EmfStoreDocument document = create("Before Save As", "One");
		byte[] text = "kept across Save As".getBytes(StandardCharsets.UTF_8);
		EDocumentAttachment value = document.getAttachments().create(new ByteArrayInputStream(text), "text/plain",
				"notes.txt");
		set(document, issue(document, 0), SCREENSHOT, value);
		document.saveAs(server.uri().appendSegment("new").appendSegment("After Save As"), options, null);
		assertArrayEquals(text, read(document, value));

		URI uri = document.getURI();
		document.close(UnsavedChanges.SAVE, null, null);
		Map<String, Object> replacing = new HashMap<>(options);
		replacing.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
		EDocument checkedOut = engine.checkout(uri, replacing, null);
		assertArrayEquals(text, read(checkedOut, value), "uploaded when the new project was shared");
	}

	@Test
	void sh05_aReadOnlyDocumentRefusesNewContentAndDiscardDropsIt() throws Exception {
		EmfStoreDocument document = create("Read-only content", "One");
		URI uri = document.getURI();
		EDocumentAttachment dropped = document.getAttachments()
				.create(new ByteArrayInputStream("dropped".getBytes(StandardCharsets.UTF_8)), "text/plain", "d.txt");
		document.close(UnsavedChanges.DISCARD, null, null);

		Map<String, Object> readOnly = new HashMap<>(options);
		readOnly.put(EDocument.OPTION_READ_ONLY, true);
		EDocument reopened = engine.open(uri, readOnly, null);
		assertFalse(reopened.getAttachments().contains(dropped), "Discard drops content created since the Save");
		EDocumentException e = assertThrows(EDocumentException.class, () -> reopened.getAttachments()
				.create(new ByteArrayInputStream(new byte[] { 1 }), "application/octet-stream", "b.bin"));
		assertEquals(EDocumentError.READ_ONLY, e.getError());
		assertNull(issue(reopened, 0).eGet(SCREENSHOT));
	}

	// --- Helpers ---

	private static EAttribute attribute(String name, org.eclipse.emf.ecore.EClassifier type) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(type);
		return attribute;
	}

	private static EObject tracker(String name, String... titles) {
		EObject tracker = EcoreUtil.create(TRACKER);
		tracker.eSet(NAME, name);
		for (String title : titles) {
			EObject issue = EcoreUtil.create(ISSUE);
			issue.eSet(TITLE, title);
			issues(tracker).add(issue);
		}
		return tracker;
	}

	@SuppressWarnings("unchecked")
	private static EList<EObject> issues(EObject tracker) {
		return (EList<EObject>) tracker.eGet(ISSUES);
	}

	private static List<Object> titles(EObject tracker) {
		List<Object> titles = new ArrayList<>();
		for (EObject issue : issues(tracker)) {
			titles.add(issue.eGet(TITLE));
		}
		return titles;
	}

	private static EObject issue(EDocument document, int index) {
		return issues(document.getRoot()).get(index);
	}

	private static EObject issue(ESLocalProject project, int index) {
		return issues(project.getModelElements().get(0)).get(index);
	}

	private EmfStoreDocument create(String name, String... titles) throws EDocumentException {
		return (EmfStoreDocument) engine.create(server.uri().appendSegment("new").appendSegment(name),
				tracker(name, titles), options, null);
	}

	private static void set(EDocument document, EObject owner, EStructuralFeature feature, Object value) {
		document.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(document.getEditingDomain(), owner, feature, value));
	}

	private static void add(EDocument document, String title) {
		EObject issue = EcoreUtil.create(ISSUE);
		issue.eSet(TITLE, title);
		document.getEditingDomain().getCommandStack()
				.execute(AddCommand.create(document.getEditingDomain(), document.getRoot(), ISSUES, issue));
	}

	private static byte[] read(EDocument document, EDocumentAttachment value) throws Exception {
		try (InputStream in = document.getAttachments().read(value)) {
			return in.readAllBytes();
		}
	}

	/** Another user's change, made on their copy and committed. */
	private static void commitTheirs(ESLocalProject theirs, Runnable change) throws Exception {
		RunESCommand.run(() -> {
			change.run();
			return null;
		});
		theirs.commit("Changed by another user", ESCommitCallback.NOCALLBACK, MONITOR);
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

	private static List<String> listen(EDocument document) {
		List<String> heard = new ArrayList<>();
		document.addListener(new EDocumentListener() {
			@Override
			public void updating(EDocument d) {
				heard.add("updating");
			}

			@Override
			public void updated(EDocument d) {
				heard.add("updated");
			}
		});
		return heard;
	}
}
