/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi.tests;

import static com.humanfactor.emf.bindery.engine.xmi.tests.XmiPartitioningTest.sectionName;
import static com.humanfactor.emf.bindery.engine.xmi.tests.XmiPartitioningTest.sections;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.command.AbstractCommand;
import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.InternalEList;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.edit.provider.ReflectiveItemProviderAdapterFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.AdapterFactoryProvider;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.Execution;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentUnloading;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/** Eviction of a partitioned document's partitions (FS-03, Eviction), as 02-engines.md, Partitioning, describes it. */
class XmiEvictionTest {

	static final int SECTIONS = 8;

	/** The partitioning tests' model and engines, whose helpers these tests use. */
	final XmiPartitioningTest shelves = new XmiPartitioningTest();
	/** Another engine on the same files, which reads what is on disk rather than the open document. */
	final XmiPartitioningTest disk = new XmiPartitioningTest();
	XmiDocumentEngine engine;

	@BeforeAll
	static void registerTestModel() {
		XmiPartitioningTest.registerTestModel();
	}

	@BeforeEach
	void setUp(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
		shelves.dir = dir;
		shelves.setUp();
		disk.dir = dir;
		disk.setUp();
		engine = shelves.engine;
		engine.create(uri(), shelves.newShelf("Main", SECTIONS), Map.of(), null)
				.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	URI uri() {
		return shelves.uri("Orders.shelf");
	}

	EDocument open(Integer budget, Integer undoPartitions) throws EDocumentException {
		Map<String, Object> options = new HashMap<>();
		if (budget != null) {
			options.put(XmiDocumentEngine.OPTION_EVICTION_BUDGET, budget);
		}
		if (undoPartitions != null) {
			options.put(XmiDocumentEngine.OPTION_UNDO_PARTITIONS, undoPartitions);
		}
		return engine.open(uri(), options, null);
	}

	/** Reads every section's name, as a tree showing them would. */
	static List<String> browse(EDocument doc) {
		List<String> names = new ArrayList<>();
		for (EObject section : sections(doc.getRoot())) {
			names.add((String) section.eGet(sectionName));
		}
		return names;
	}

	/** @return how many of the document's partitions are in memory now */
	static long loadedPartitions(EDocument doc) {
		return doc.getEditingDomain().getResourceSet().getResources().stream()
				.filter(Resource::isLoaded)
				.filter(r -> r.getURI().toString().contains(".partitions/"))
				.count();
	}

	String nameOnDisk(int index) throws EDocumentException {
		EDocument doc = disk.engine.open(uri(), Map.of(), null);
		try {
			return (String) sections(doc.getRoot()).get(index).eGet(sectionName);
		} finally {
			doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		}
	}

	@Test
	void fs03_withoutABudgetEveryPartitionReadStaysInMemory() throws Exception {
		EDocument doc = open(null, null);
		browse(doc);
		assertEquals(SECTIONS + 1, loadedPartitions(doc), "the root and every section");
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void fs03_aBudgetUnloadsPartitionsAsTheModelIsBrowsed() throws Exception {
		EDocument doc = open(3, null);
		List<String> names = browse(doc);
		assertEquals("Section 7", names.get(7));
		assertTrue(loadedPartitions(doc) <= 3, "within the budget: " + loadedPartitions(doc));
		assertTrue(((InternalEList<?>) sections(doc.getRoot())).basicList().stream()
				.anyMatch(s -> ((EObject) s).eIsProxy()), "some sections were unloaded");
		assertEquals(names, browse(doc), "an unloaded section reads the same when it loads again");
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	/** The view-facing side (Editors): a document with a budget answers as one whose parts may be unloaded. */
	@Test
	void fs03_aDocumentWithABudgetSaysItUnloads() throws Exception {
		EDocument withBudget = open(3, null);
		assertTrue(((EDocumentUnloading) withBudget).isUnloading());
		withBudget.close(UnsavedChanges.DISCARD, Map.of(), null);
		EDocument without = open(null, null);
		assertFalse(((EDocumentUnloading) without).isUnloading());
		without.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	/** What a view shows is unloaded last: a section reported as shown stays loaded while the rest is browsed. */
	@Test
	void fs03_aSectionShownStaysLoadedWhileTheModelIsBrowsed() throws Exception {
		EDocument doc = open(4, null);
		EObject first = sections(doc.getRoot()).get(0);
		first.eGet(sectionName);
		((EDocumentUnloading) doc).show(List.of(first));
		browse(doc);
		assertFalse(first.eIsProxy(), "the shown section was not unloaded");
		assertTrue(((InternalEList<?>) sections(doc.getRoot())).basicList().stream()
				.anyMatch(s -> ((EObject) s).eIsProxy()), "other sections were");
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	/** A view hears once after parts are unloaded, on its executor, and no more once it stops listening. */
	@Test
	void fs03_aViewHearsAfterPartsAreUnloaded() throws Exception {
		EDocument doc = open(3, null);
		List<Runnable> posted = new ArrayList<>();
		int[] refreshed = { 0 };
		AutoCloseable listening = ((EDocumentUnloading) doc).onUnloaded(posted::add, () -> refreshed[0]++);
		browse(doc);
		assertFalse(posted.isEmpty(), "a refresh was posted");
		posted.forEach(Runnable::run);
		assertEquals(1, refreshed[0], "once, however many partitions went");

		listening.close();
		posted.clear();
		browse(doc);
		assertTrue(posted.isEmpty(), "nothing after it stopped listening");
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void fs03_unsavedChangesStayInMemoryUntilSave() throws Exception {
		EDocument doc = open(3, null);
		EObject first = sections(doc.getRoot()).get(0);
		doc.getCommandStack().execute(SetCommand.create(doc.getEditingDomain(), first, sectionName, "Renamed"));
		browse(doc);
		assertFalse(first.eIsProxy(), "a partition with unsaved changes is not unloaded");
		assertEquals("Section 0", nameOnDisk(0), "and nothing was written before Save");

		doc.save(Map.of(), null);
		assertEquals("Renamed", nameOnDisk(0));
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void fs03_closeWithDiscardLeavesTheFilesAsTheyWere() throws Exception {
		byte[] before = Files.readAllBytes(shelves.partitionFiles("Orders.shelf").get(1));
		EDocument doc = open(3, null);
		for (int i = 0; i < SECTIONS; i++) {
			EObject section = sections(doc.getRoot()).get(i);
			doc.getCommandStack().execute(SetCommand.create(doc.getEditingDomain(), section, sectionName, "Changed"));
		}
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		assertEquals("Section 3", nameOnDisk(3));
		assertArrayEquals(before, Files.readAllBytes(shelves.partitionFiles("Orders.shelf").get(1)));
	}

	@Test
	void fs03_aCommandOnAnUnloadedElementActsOnItsLiveObject() throws Exception {
		EDocument doc = open(3, null);
		EObject kept = sections(doc.getRoot()).get(0);
		browse(doc);
		assertTrue(kept.eIsProxy(), "the kept section was unloaded, as an editor's selection can be");

		doc.getCommandStack().execute(SetCommand.create(doc.getEditingDomain(), kept, sectionName, "Renamed"));
		assertEquals("Renamed", sections(doc.getRoot()).get(0).eGet(sectionName));
		doc.save(Map.of(), null);
		assertEquals("Renamed", nameOnDisk(0));
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void edoc307_aChangeToAnUnloadedElementIsReportedAndChangesNothing() throws Exception {
		EDocument doc = open(3, null);
		EObject kept = sections(doc.getRoot()).get(0);
		browse(doc);
		assertTrue(kept.eIsProxy());
		List<String> heard = new ArrayList<>();
		List<Exception> failures = new ArrayList<>();
		doc.getCommandStack().addExecutionListener(new EDocumentCommandStack.ExecutionListener() {
			@Override
			public void failed(EDocumentCommandStack stack, Execution execution, Command command, Exception failure) {
				heard.add("failed");
				failures.add(failure);
			}

			@Override
			public void ended(EDocumentCommandStack stack, Execution execution, Command command) {
				heard.add("ended");
			}
		});

		// Built past the editing domain, so the command keeps the unloaded copy.
		doc.getCommandStack().execute(new SetCommand(doc.getEditingDomain(), kept, sectionName, "Lost"));

		assertEquals(List.of("failed", "ended"), heard);
		EDocumentException failure = assertInstanceOf(EDocumentException.class, failures.get(0));
		assertEquals(EDocumentError.ELEMENT_UNLOADED, failure.getError());
		assertFalse(doc.getCommandStack().canUndo(), "the failed command is not in the history");
		assertEquals("Section 0", sections(doc.getRoot()).get(0).eGet(sectionName));
		doc.save(Map.of(), null);
		assertEquals("Section 0", nameOnDisk(0));
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	/**
	 * EDOC-307 names the element the change was written to, which Tessera reports, by its label as the editor shows
	 * it: not whichever element the failing command says it acted on.
	 */
	@Test
	void edoc307_namesTheUnloadedElementTheChangeWasWrittenTo() throws Exception {
		AdapterFactoryProvider labels = ReflectiveItemProviderAdapterFactory::new;
		EDocument doc = engine.open(uri(),
				Map.of(XmiDocumentEngine.OPTION_EVICTION_BUDGET, 3, EDocument.OPTION_ADAPTER_FACTORY_PROVIDER, labels),
				null);
		EObject root = doc.getRoot();
		EObject kept = sections(root).get(0);
		browse(doc);
		assertTrue(kept.eIsProxy());
		List<Exception> failures = new ArrayList<>();
		doc.getCommandStack().addExecutionListener(new EDocumentCommandStack.ExecutionListener() {
			@Override
			public void failed(EDocumentCommandStack stack, Execution execution, Command command, Exception failure) {
				failures.add(failure);
			}
		});

		// A command that says it acts on the root, and writes the unloaded section.
		doc.getCommandStack().execute(new AbstractCommand("Rename") {
			@Override
			protected boolean prepare() {
				return true;
			}

			@Override
			public void execute() {
				kept.eSet(sectionName, "Lost");
			}

			@Override
			public void redo() {
				execute();
			}

			@Override
			public Collection<?> getAffectedObjects() {
				return List.of(root);
			}
		});

		EDocumentException failure = assertInstanceOf(EDocumentException.class, failures.get(0));
		assertEquals(EDocumentError.ELEMENT_UNLOADED, failure.getError());
		String element = String.valueOf(failure.getDiagnostic().getValues().get("element"));
		assertTrue(element.contains("Section 0"), element);
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void fs03_undoWorksAfterSaveAndUnloading() throws Exception {
		EDocument doc = open(3, null);
		doc.getCommandStack().execute(
				SetCommand.create(doc.getEditingDomain(), sections(doc.getRoot()).get(0), sectionName, "Renamed"));
		doc.save(Map.of(), null);
		browse(doc);

		doc.getCommandStack().undo();
		assertEquals("Section 0", sections(doc.getRoot()).get(0).eGet(sectionName));
		doc.getCommandStack().redo();
		doc.getCommandStack().undo();
		doc.save(Map.of(), null);
		assertEquals("Section 0", nameOnDisk(0));
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void fs03_theHistoryIsShortenedToKeepItsPartitionsWithinTheLimit() throws Exception {
		EDocument doc = open(4, 1);
		List<Integer> shortened = new ArrayList<>();
		doc.getCommandStack().addExecutionListener(new EDocumentCommandStack.ExecutionListener() {
			@Override
			public void historyShortened(EDocumentCommandStack stack, int count) {
				shortened.add(count);
			}
		});
		doc.getCommandStack().execute(
				SetCommand.create(doc.getEditingDomain(), sections(doc.getRoot()).get(0), sectionName, "First"));
		doc.getCommandStack().execute(
				SetCommand.create(doc.getEditingDomain(), sections(doc.getRoot()).get(1), sectionName, "Second"));

		assertEquals(List.of(1), shortened, "the first command left the history");
		doc.getCommandStack().undo();
		assertFalse(doc.getCommandStack().canUndo());
		assertEquals("First", sections(doc.getRoot()).get(0).eGet(sectionName), "its change stays");
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void edoc403_aPartitionLoadedAgainAfterSaveSavesWithoutAConflict() throws Exception {
		EDocument doc = open(3, null);
		doc.getCommandStack().execute(
				SetCommand.create(doc.getEditingDomain(), sections(doc.getRoot()).get(0), sectionName, "Once"));
		doc.save(Map.of(), null);
		browse(doc);
		doc.getCommandStack().execute(
				SetCommand.create(doc.getEditingDomain(), sections(doc.getRoot()).get(0), sectionName, "Twice"));
		doc.save(Map.of(), null);
		assertEquals("Twice", nameOnDisk(0));
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void fs03_theOptionsAreChecked() {
		assertThrows(IllegalArgumentException.class, () -> open(-1, null));
		assertThrows(IllegalArgumentException.class, () -> open(3, 0));
	}
}
