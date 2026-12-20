/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.codegen.editor.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.ILogListener;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.Platform;
import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.edit.ui.action.DeleteAction;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryContentProvider;
import org.eclipse.jface.dialogs.ErrorDialog;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IPageLayout;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.views.properties.IPropertyDescriptor;
import org.eclipse.ui.views.properties.IPropertySource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.codegen.editor.tests.shelf.Section;
import com.humanfactor.emf.bindery.codegen.editor.tests.shelf.Shelf;
import com.humanfactor.emf.bindery.codegen.editor.tests.shelf.ShelfFactory;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.Execution;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentEditorSupport;

/**
 * The editor Bindery generates, in a workbench, on a partitioned document whose engine unloads parts of it to save
 * memory (02-engines.md, Partitioning, Eviction; 01-base-spi.md, Editors): the user browses, selects, edits through
 * the Properties view, deletes, saves and undoes, and sees the same model and gets the same files as without a
 * budget, with no failure.
 */
class GeneratedEditorEvictionTest {

	static final int SECTIONS = 8;

	IWorkbenchPage page;
	IProject project;
	EvictingShelfEditor editor;
	/** Everything logged while the test ran: Bindery's and EMF's editors log what they cannot show. */
	final List<IStatus> logged = new CopyOnWriteArrayList<>();
	final ILogListener logListener = (status, plugin) -> logged.add(status);
	/** Commands that failed on the editor's document, such as EDOC-307 (Element unloaded). */
	final List<String> failures = new CopyOnWriteArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		ErrorDialog.AUTOMATED_MODE = true; // a failure is reported, not left waiting on a dialog
		Platform.addLogListener(logListener);
		page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
		project = ResourcesPlugin.getWorkspace().getRoot().getProject("shelves");
		if (!project.exists()) {
			project.create(null);
		}
		project.open(null);
		EvictingShelfEditor.budget = 2;
		EvictingShelfEditor.undoPartitions = 8;
	}

	@AfterEach
	void tearDown() throws Exception {
		page.closeAllEditors(false);
		drain();
		Platform.removeLogListener(logListener);
		project.delete(true, true, null);
	}

	/** Writes a partitioned shelf of {@value #SECTIONS} sections, one partition each, and opens the editor on it. */
	void open(String file) throws Exception {
		Shelf shelf = ShelfFactory.eINSTANCE.createShelf();
		shelf.setName("Main");
		for (int i = 0; i < SECTIONS; i++) {
			Section section = ShelfFactory.eINSTANCE.createSection();
			section.setName("Section " + i);
			shelf.getSections().add(section);
		}
		shelf.setFavorite(shelf.getSections().get(SECTIONS - 1));
		EDocumentEngines.getDefault().create(uri(file), shelf, Map.of(), null)
				.close(UnsavedChanges.DISCARD, Map.of(), null);
		project.refreshLocal(IResource.DEPTH_INFINITE, null);
		assertTrue(project.getFolder(file + ".partitions").exists(), "the document is partitioned");

		IFile input = project.getFile(file);
		editor = (EvictingShelfEditor) IDE.openEditor(page, input, "com.humanfactor.emf.bindery.codegen.editor.tests.EvictingShelfEditor");
		assertNotNull(editor.getDocument(), "the editor opened the document");
		editor.getDocument().getCommandStack().addExecutionListener(new EDocumentCommandStack.ExecutionListener() {
			@Override
			public void failed(EDocumentCommandStack stack, Execution execution, Command command, Exception failure) {
				failures.add(execution + " " + command.getLabel() + ": " + failure);
			}
		});
		drain();
	}

	URI uri(String file) {
		return URI.createPlatformResourceURI("/shelves/" + file, true);
	}

	Shelf root() {
		return (Shelf) editor.getDocument().getRoot();
	}

	/** Runs what the display has queued, such as the refresh after parts are unloaded, until nothing is left. */
	static void drain() {
		settles();
	}

	/** @return whether the display runs out of work within 1000 events, rather than refreshing for ever */
	static boolean settles() {
		Display display = Display.getCurrent();
		for (int i = 0; i < 1000; i++) {
			if (!display.readAndDispatch()) {
				return true;
			}
		}
		return false;
	}

	static void waitUntil(BooleanSupplier condition) {
		long end = System.currentTimeMillis() + 10_000;
		while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
			if (!Display.getCurrent().readAndDispatch()) {
				Display.getCurrent().sleep();
			}
		}
	}

	/** Expands the tree all the way and reads every item's label, as a user scrolling through it would. */
	List<String> browse() {
		editor.tree().expandAll();
		drain();
		List<String> labels = new ArrayList<>();
		for (TreeItem top : editor.tree().getTree().getItems()) {
			collect(top, labels);
		}
		return labels;
	}

	static void collect(TreeItem item, List<String> labels) {
		labels.add(item.getText());
		for (TreeItem child : item.getItems()) {
			collect(child, labels);
		}
	}

	/**
	 * @return the names of the sections stored on disk, read with no budget, by an engine of its own: the shared
	 *         engines would give the editor's open document (EDOC-105), and closing it would close the editor's
	 */
	List<String> stored(String file) throws Exception {
		EDocument doc = new XmiDocumentEngine().open(uri(file), Map.of(), null);
		try {
			List<String> names = new ArrayList<>();
			for (Section section : ((Shelf) doc.getRoot()).getSections()) {
				names.add(section.getName());
			}
			return names;
		} finally {
			doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		}
	}

	long loadedPartitions() {
		return editor.getDocument().getEditingDomain().getResourceSet().getResources().stream()
				.filter(Resource::isLoaded).filter(r -> r.getURI().toString().contains(".partitions/")).count();
	}

	void assertNoFailures() {
		assertTrue(failures.isEmpty(), "commands failed: " + failures);
		assertTrue(logged.stream().noneMatch(s -> s.getSeverity() == IStatus.ERROR), "logged: " + logged);
		assertTrue(editor.problems().isEmpty(), "the editor shows problems: " + editor.problems());
	}

	@Test
	void fs03_theTreeShowsTheDocumentAndEverySectionWhileItsPartsAreUnloaded() throws Exception {
		open("Browse.shelf");
		assertTrue(editor.support().getDocument() != null);
		List<String> labels = browse();
		for (int i = 0; i < SECTIONS; i++) {
			assertTrue(labels.contains("Section Section " + i), "shows section " + i + ": " + labels);
		}
		assertEquals(1, editor.tree().getTree().getItemCount(),
				"one item at the top, the document, not one per partition: " + labels);
		assertEquals(uri("Browse.shelf").toString(), editor.tree().getTree().getItem(0).getText(),
				"the document is labeled with its own URI, not its root partition's file");
		assertTrue(loadedPartitions() < SECTIONS, "parts were unloaded: " + loadedPartitions() + " loaded");
		editor.tree().collapseAll();
		editor.tree().expandAll(); // shows more sections than the budget keeps
		assertTrue(settles(), "the tree stops refreshing once it has shown them");
		assertEquals(labels, browse(), "browsing again shows the same");
		assertFalse(editor.isDirty(), "browsing changes nothing");
		assertNoFailures();
	}

	@Test
	void fs03_aSelectionKeptWhileTheModelIsBrowsedIsEditedThroughTheProperties() throws Exception {
		open("Properties.shelf");
		page.showView(IPageLayout.ID_PROP_SHEET);
		page.activate(editor);
		browse();
		Section selected = root().getSections().get(2);
		editor.tree().setSelection(new StructuredSelection(selected), true);
		drain();
		// The Properties view makes its property source when the selection changes, from the selection it is given.
		Object shown = ((IStructuredSelection) editor.getSelection()).getFirstElement();
		IPropertySource source = new AdapterFactoryContentProvider(editor.getAdapterFactory()).getPropertySource(shown);
		IPropertyDescriptor name = null;
		for (IPropertyDescriptor descriptor : source.getPropertyDescriptors()) {
			if ("Name".equals(descriptor.getDisplayName())) {
				name = descriptor;
			}
		}
		assertNotNull(name);

		browse(); // the rest of the model is read, and what is not selected or shown unloaded
		// The user then types the new name.
		source.setPropertyValue(name.getId(), "Renamed");
		drain();

		assertEquals("Renamed", root().getSections().get(2).getName());
		assertTrue(editor.isDirty());
		editor.doSave(new NullProgressMonitor());
		drain();
		assertFalse(editor.isDirty());
		assertEquals("Renamed", stored("Properties.shelf").get(2));
		assertNoFailures();
	}

	@Test
	void fs03_aSectionDeletedSavedAndUndoneComesBack() throws Exception {
		open("Delete.shelf");
		browse();
		Section doomed = root().getSections().get(3);
		editor.tree().setSelection(new StructuredSelection(doomed), true);
		drain();
		// What the action is given: the editor's selection.
		DeleteAction delete = new DeleteAction(editor.getEditingDomain(), true);
		delete.selectionChanged((IStructuredSelection) editor.getSelection());
		assertTrue(delete.isEnabled());
		delete.run();
		drain();
		assertEquals(SECTIONS - 1, root().getSections().size());
		editor.doSave(new NullProgressMonitor());
		drain();
		assertFalse(stored("Delete.shelf").contains("Section 3"), "stored without it");

		browse(); // the rest of the model is read, and what is not shown unloaded
		editor.getEditingDomain().getCommandStack().undo();
		drain();
		assertEquals("Section 3", root().getSections().get(3).getName(), "back in the editor");
		assertTrue(browse().contains("Section Section 3"), "and in the tree");
		editor.doSave(new NullProgressMonitor());
		drain();
		assertEquals(SECTIONS, stored("Delete.shelf").size());
		assertEquals("Section 3", stored("Delete.shelf").get(3), "and stored again");
		assertNoFailures();
	}

	@Test
	void fs03_theStatusLineSaysWhenTheOldestChangesCanNoLongerBeUndone() throws Exception {
		EvictingShelfEditor.undoPartitions = 2;
		open("Undo.shelf");
		for (int i = 0; i < 3; i++) {
			editor.tree().setSelection(new StructuredSelection(root().getSections().get(i)), true);
			drain();
			IPropertySource source = new AdapterFactoryContentProvider(editor.getAdapterFactory())
					.getPropertySource(root().getSections().get(i));
			for (IPropertyDescriptor descriptor : source.getPropertyDescriptors()) {
				if ("Name".equals(descriptor.getDisplayName())) {
					source.setPropertyValue(descriptor.getId(), "Changed " + i);
				}
			}
			drain();
		}
		waitUntil(() -> !editor.notices.isEmpty());
		assertTrue(editor.notices.contains(EDocumentEditorSupport.historyShortenedMessage("Undo", 1)),
				"told: " + editor.notices);
		assertNoFailures();
	}
}
