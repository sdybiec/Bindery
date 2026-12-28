/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.showcase.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.eclipse.emf.common.ui.viewer.IViewerProvider;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.examples.library.Library;
import com.humanfactor.emf.bindery.examples.library.LibraryFactory;
import com.humanfactor.emf.bindery.examples.library.LibraryPackage;
import com.humanfactor.emf.bindery.examples.showcase.DemoServer;
import com.humanfactor.emf.bindery.examples.showcase.ShowcasePlugin;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentEditors;
import com.humanfactor.emf.bindery.ui.internal.EDocumentHistoryPage;
import com.humanfactor.emf.bindery.ui.internal.EDocumentHistoryView;

/** The Document History view (ON-06) in the workbench, with a document on each demo server. */
class DocumentHistoryViewTest {

	private IWorkbenchPage page;
	private EDocumentHistoryView view;

	@BeforeAll
	static void startServers() throws Exception {
		List<Exception> failures = ShowcasePlugin.servers().startAll();
		assertTrue(failures.isEmpty(), () -> failures.toString());
	}

	@AfterAll
	static void stopServers() {
		ShowcasePlugin.servers().stopAll();
	}

	@BeforeEach
	void showView() throws Exception {
		page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
		view = (EDocumentHistoryView) page.showView(EDocumentHistoryView.ID);
	}

	@AfterEach
	void closeEditors() {
		page.closeAllEditors(false);
		page.hideView(view);
	}

	@Test
	void on06_aPastVersionOpensOnVellum() throws Exception {
		aPastVersionOpens(DemoServer.VELLUM);
	}

	@Test
	void on06_aPastVersionOpensOnEmfStore() throws Exception {
		aPastVersionOpens(DemoServer.EMFSTORE);
	}

	@Test
	void on06_aPastVersionOpensOnCdo() throws Exception {
		aPastVersionOpens(DemoServer.CDO);
	}

	@Test
	void on06_aFileHasNoHistory() throws Exception {
		Path file = Files.createTempDirectory("history").resolve("Shelf.xmi");
		EDocument document = EDocumentEngines.getDefault().create(URI.createFileURI(file.toString()), library("Shelf"),
				Map.of(), new BasicMonitor());
		open(document);
		waitUntil(() -> history().getDocument() == document, "the view follows the editor");
		assertEquals(document.getDisplayName() + " has no history.", history().getMessage());
	}

	private void aPastVersionOpens(DemoServer server) throws Exception {
		EDocument document = EDocumentEngines.getDefault().create(server.newDocument("history-" + System.nanoTime()),
				library("Before"), ShowcaseTest.signedIn(), new BasicMonitor());
		IEditorPart editor = open(document);
		waitUntil(() -> listed(document), "the versions are listed");
		int before = tree().getItemCount();
		assertTrue(before > 0, "New made a version");

		assertEquals(List.of("Library Before"), shownIn(editor), "the editor shows the document, and nothing of the engine's");

		rename(document, "After");
		document.save(Map.of(), new BasicMonitor());
		document.getSynchronization().commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Rename the library"),
				new BasicMonitor());
		waitUntil(() -> listed(document) && tree().getItemCount() == before + 1, "the commit is listed");
		// The demo CDO server asks for no sign-in, so its commits name no user.
		assertEquals(server == DemoServer.CDO ? "" : DemoServer.USER, tree().getItem(0).getText(1));

		// Expanding the version lists the library, which it changed.
		Object newest = tree().getItem(0).getData();
		history().getViewer().setExpandedState(newest, true);
		Event event = new Event();
		event.item = tree().getItem(0);
		tree().notifyListeners(SWT.Expand, event);
		waitUntil(() -> tree().getItem(0).getItemCount() == 1
				&& tree().getItem(0).getItem(0).getText().contains("After"), "the changed library is listed");

		// The version before it opens beside the document, read-only.
		history().getViewer().setSelection(new StructuredSelection(tree().getItem(1).getData()));
		history().openSelectedVersion();
		IEditorPart past = page.getActiveEditor();
		focus(past);
		assertNotSame(editor, past);
		EDocument then = ((EDocumentEditor) past).getDocument();
		assertNotSame(document, then);
		assertTrue(then.isReadOnly());
		assertEquals("Before", ((Library) then.getRoot()).getName());
		assertEquals("After", ((Library) document.getRoot()).getName());
		assertEquals(List.of("Library Before"), shownIn(past));
		assertTrue(past.getTitle().startsWith(document.getDisplayName() + " ("), past.getTitle());
		events();
		assertSame(document, history().getDocument(), "the view stays on the document");
		page.activate(view);
		history().openSelectedVersion();
		assertSame(past, page.getActiveEditor(), "the version is already open");
		assertEquals(2, page.getEditorReferences().length);

		// Save On... keeps that state as a file of its own, also while something is selected in the editor.
		((IViewerProvider) past).getViewer().setSelection(new StructuredSelection(then.getRoot()));
		events();
		URI file = URI.createFileURI(Files.createTempDirectory("history").resolve("Before.xmi").toString());
		EDocument kept = then.saveOn(file, ShowcaseTest.signedIn(), new BasicMonitor());
		((EDocumentEditor) past).setDocument(kept);
		assertEquals("Before", ((Library) kept.getRoot()).getName());
		assertFalse(kept.isReadOnly());
		assertEquals(List.of("Library Before"), shownIn(past));
		waitUntil(() -> history().getDocument() == kept, "the view follows the editor to the file");

		page.activate(editor);
		waitUntil(() -> listed(document), "and back to the document");
		page.closeAllEditors(false);
		waitUntil(() -> history().getDocument() == null, "nothing is open");
		assertEquals("Open a document to see its history.", history().getMessage());
		assertFalse(document.isOpen());
	}

	/** @return the labels of what the editor's tree shows under its resources */
	private static List<String> shownIn(IEditorPart editor) {
		TreeViewer viewer = (TreeViewer) ((IViewerProvider) editor).getViewer();
		viewer.expandToLevel(2);
		return Arrays.stream(viewer.getTree().getItems()).flatMap(resource -> Arrays.stream(resource.getItems()))
				.map(TreeItem::getText).toList();
	}

	/**
	 * A generated editor has no current viewer until its tree has had the focus. Without a window manager, as in CI,
	 * nothing gives the focus back to the workbench when another window that had it closes.
	 */
	private void focus(IEditorPart editor) throws InterruptedException {
		editor.getSite().getShell().forceActive();
		waitUntil(() -> {
			if (((IViewerProvider) editor).getViewer() == null) {
				editor.setFocus();
			}
			return ((IViewerProvider) editor).getViewer() != null;
		}, "the editor has a current viewer");
	}

	private boolean listed(EDocument document) {
		return history().getDocument() == document && history().getMessage() == null;
	}

	private static Library library(String name) {
		Library library = LibraryFactory.eINSTANCE.createLibrary();
		library.setName(name);
		return library;
	}

	private static void rename(EDocument document, String name) {
		document.getEditingDomain().getCommandStack().execute(SetCommand.create(document.getEditingDomain(),
				document.getRoot(), LibraryPackage.Literals.LIBRARY__NAME, name));
	}

	private IEditorPart open(EDocument document) throws Exception {
		IEditorPart editor = page.openEditor(new EDocumentEditorInput(document),
				EDocumentEditors.getDefault().getEditorId(document.getContentType()));
		assertNotNull(editor);
		focus(editor);
		return editor;
	}

	private EDocumentHistoryPage history() {
		return view.getHistoryPage();
	}

	private Tree tree() {
		return history().getViewer().getTree();
	}

	private void events() {
		while (view.getSite().getShell().getDisplay().readAndDispatch()) {
			// let the workbench and the view go on
		}
	}

	private void waitUntil(BooleanSupplier condition, String what) throws InterruptedException {
		Supplier<String> state = () -> what + "; the view says " + history().getMessage() + " with "
				+ tree().getItemCount() + " rows";
		long end = System.currentTimeMillis() + 30_000;
		events();
		while (!condition.getAsBoolean()) {
			assertTrue(System.currentTimeMillis() < end, state);
			Thread.sleep(20);
			events();
		}
	}
}
