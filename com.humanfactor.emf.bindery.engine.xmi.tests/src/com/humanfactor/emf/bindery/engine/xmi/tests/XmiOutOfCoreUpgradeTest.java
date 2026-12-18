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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.XMLResource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiPartitioning;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.emodel.upgrade.copier.MigrationLocality.Locality;

/**
 * Upgrading partitioned documents with a real Cambium evolution (FS-03, SPI-05), as 02-engines.md,
 * Partitioning, describes it: out-of-core, one partition at a time, when Cambium's driver accepts every step,
 * and the whole model in memory otherwise.
 */
class XmiOutOfCoreUpgradeTest {

	static ShelfEvolution shelf;
	static ShelfEvolution album;
	static ShelfEvolution.Version oldShelf;
	static ShelfEvolution.Version newShelf;
	static ShelfEvolution.Version oldAlbum;
	static ShelfEvolution.Version newAlbum;
	static ShelfEvolution desk;
	static ShelfEvolution tray;
	static ShelfEvolution.Version oldDesk;
	static ShelfEvolution.Version newDesk;
	static ShelfEvolution.Version oldTray;
	static ShelfEvolution.Version newTray;

	/** A document that refers to one object in another document: a pointer, of a metamodel nobody upgrades. */
	static final String POINTER = "http://bindery.test/pointer";
	static EClass pointer;
	static EReference target;

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine engine;
	XmiUpgrading upgrading;

	@BeforeAll
	static void buildEvolution() throws Exception {
		shelf = ShelfEvolution.shelf();
		album = ShelfEvolution.album();
		oldShelf = shelf.version(ShelfEvolution.SHELF_OLD);
		newShelf = shelf.version(ShelfEvolution.SHELF_NEW);
		oldAlbum = album.version(ShelfEvolution.ALBUM_OLD);
		newAlbum = album.version(ShelfEvolution.ALBUM_NEW);
		desk = ShelfEvolution.desk();
		tray = ShelfEvolution.tray();
		oldDesk = desk.version(ShelfEvolution.DESK_OLD);
		newDesk = desk.version(ShelfEvolution.DESK_NEW);
		oldTray = tray.version(ShelfEvolution.TRAY_OLD);
		newTray = tray.version(ShelfEvolution.TRAY_NEW);
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName("pointer");
		pkg.setNsPrefix("pointer");
		pkg.setNsURI(POINTER);
		pointer = f.createEClass();
		pointer.setName("Pointer");
		target = f.createEReference();
		target.setName("target");
		target.setEType(EcorePackage.Literals.EOBJECT);
		pointer.getEStructuralFeatures().add(target);
		pkg.getEClassifiers().add(pointer);
		EPackage.Registry.INSTANCE.put(POINTER, pkg);
	}

	@BeforeEach
	void setUp() {
		engines = new EDocumentEngines();
		upgrading = new XmiUpgrading();
		upgrading.register(shelf.upgrader());
		upgrading.register(album.upgrader());
		upgrading.register(desk.upgrader());
		upgrading.register(tray.upgrader());
		XmiPartitioning partitioning = new XmiPartitioning();
		for (ShelfEvolution.Version version : List.of(oldShelf, newShelf, oldAlbum, newAlbum, oldDesk, newDesk,
				oldTray, newTray)) {
			partitioning.register(version.nsUri(), version.items());
		}
		engine = new XmiDocumentEngine(() -> engines, () -> partitioning, () -> upgrading);
		engines.register(engine, "file", "platform");
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	URI writeOld(String file, ShelfEvolution.Version version, String... titles) throws Exception {
		URI uri = uri(file);
		engine.create(uri, version.newContainer(titles), null, null).close(EDocument.UnsavedChanges.DISCARD, null,
				null);
		assertTrue(Files.isDirectory(dir.resolve(file + ".partitions")));
		return uri;
	}

	String read(String file) throws IOException {
		return Files.readString(dir.resolve(file));
	}

	/** @return the text of every file under {@code folder} */
	String contentsOf(String folder) throws IOException {
		StringBuilder all = new StringBuilder();
		try (var files = Files.walk(dir.resolve(folder))) {
			for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
				all.append(Files.readString(file));
			}
		}
		return all.toString();
	}

	/**
	 * Writes {@code file}, a desk (or tray) of two drawers, A and B, each a partition: A holds Plan, which belongs
	 * to A, and Memo, which belongs to B; B holds Note, which belongs to B.
	 */
	URI writeDesk(String file, ShelfEvolution.Version version) throws Exception {
		EObject root = version.newContainer("A", "B");
		EObject a = version.itemsOf(root).get(0);
		EObject b = version.itemsOf(root).get(1);
		papersOf(a).add(paper(version, "Plan", a));
		papersOf(a).add(paper(version, "Memo", b));
		papersOf(b).add(paper(version, "Note", b));
		URI uri = uri(file);
		engine.create(uri, root, null, null).close(EDocument.UnsavedChanges.DISCARD, null, null);
		return uri;
	}

	static EObject paper(ShelfEvolution.Version version, String title, EObject drawer) {
		EObject paper = EcoreUtil.create((EClass) version.item().getEPackage().getEClassifier("Paper"));
		paper.eSet(paper.eClass().getEStructuralFeature("title"), title);
		paper.eSet(paper.eClass().getEStructuralFeature("belongsTo"), drawer);
		return paper;
	}

	@SuppressWarnings("unchecked")
	static List<EObject> papersOf(EObject drawer) {
		return (List<EObject>) drawer.eGet(drawer.eClass().getEStructuralFeature("papers"));
	}

	/** @return the titles of the papers in each drawer of {@code root}, drawer by drawer */
	static List<List<Object>> papersIn(ShelfEvolution.Version version, EObject root) {
		return version.itemsOf(root).stream().map(drawer -> papersOf(drawer).stream()
				.map(paper -> paper.eGet(paper.eClass().getEStructuralFeature("title"))).sorted().toList())
				.toList();
	}

	/**
	 * Writes {@code file}, a pointer to the item titled {@code title} in the partitions of {@code document}, as
	 * EMF writes a reference into another document: the partition's file, relative, and the item's ID.
	 */
	URI writePointer(String file, String document, String title) throws IOException {
		ResourceSet resourceSet = new ResourceSetImpl();
		resourceSet.getResourceFactoryRegistry().getExtensionToFactoryMap().put(Resource.Factory.Registry.DEFAULT_EXTENSION,
				new XMIResourceFactoryImpl());
		EObject item = null;
		try (var files = Files.walk(dir.resolve(document + ".partitions"))) {
			for (Path partition : files.filter(path -> path.toString().endsWith(".xmi")).sorted().toList()) {
				Resource resource = resourceSet.getResource(URI.createFileURI(partition.toString()), true);
				for (var objects = resource.getAllContents(); item == null && objects.hasNext();) {
					EObject object = objects.next();
					EStructuralFeature feature = object.eClass().getEStructuralFeature("title");
					if (feature != null && title.equals(object.eGet(feature))) {
						item = object;
					}
				}
			}
		}
		assertNotNull(item, title);
		assertNotNull(((XMLResource) item.eResource()).getID(item), "Tessera gives every object an ID");
		Resource resource = resourceSet.createResource(uri(file));
		EObject root = EcoreUtil.create(pointer);
		root.eSet(target, item);
		resource.getContents().add(root);
		resource.save(null);
		assertTrue(read(file).contains(document + ".partitions/"), read(file));
		return uri(file);
	}

	/** @return the pointer's target, resolved, after Open of the pointer has asked nothing */
	EObject openPointer(URI uri) throws Exception {
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocument doc = engine.open(uri, XmiUpgradingTest.answering(Decision.CANCEL, asked), null);
		assertTrue(asked.isEmpty(), "unresolved references would ask (EDOC-303)");
		return (EObject) doc.getRoot().eGet(target);
	}

	EDocument openContinuing(URI uri, List<EDocumentDiagnostic> asked) throws Exception {
		return engine.open(uri, XmiUpgradingTest.answering(Decision.CONTINUE, asked), null);
	}

	@Test
	void spi05_aStepDeclaredL0UpgradesOutOfCoreAndSaveKeepsThePartitions() throws Exception {
		URI uri = writeOld("Old.shelf", oldShelf, "One", "Two", "Three");
		String descriptor = read("Old.shelf");
		String oldPartitions = contentsOf("Old.shelf.partitions");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = openContinuing(uri, asked);

		assertEquals(1, asked.size());
		assertEquals(EDocumentError.UPGRADE_NEEDED, asked.get(0).getError());
		assertEquals(ShelfEvolution.SHELF_NEW, doc.getContentType());
		assertEquals(List.of("One", "Two", "Three"), newShelf.titlesOf(doc.getRoot()));
		assertTrue(doc.isSaveNeeded());
		assertTrue(doc.isUpgradeNeeded(), "the upgrade folder is not the document until Save");
		assertEquals(descriptor, read("Old.shelf"), "Open leaves the document as it was");
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions"));
		assertTrue(contentsOf("Old.shelf.partitions.upgrading").contains(ShelfEvolution.SHELF_NEW),
				"the partitions were upgraded on disk, one at a time, in the upgrade folder");
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading.work")));

		EObject first = newShelf.itemsOf(doc.getRoot()).get(0);
		doc.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(doc.getEditingDomain(), first, newShelf.title(), "Uno"));
		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertFalse(doc.isUpgradeNeeded());
		assertTrue(read("Old.shelf").contains(ShelfEvolution.SHELF_NEW), read("Old.shelf"));
		assertTrue(read("Old.shelf").contains("partitions=\"Old.shelf.partitions\""), read("Old.shelf"));
		assertTrue(contentsOf("Old.shelf.partitions").contains(ShelfEvolution.SHELF_NEW));
		assertFalse(contentsOf("Old.shelf.partitions").contains(ShelfEvolution.SHELF_OLD));
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions.1.0.0"), "the old version is kept as a backup");
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading")));
		assertEquals(List.of(uri), engine.getNamespace().getChildren(URI.createFileURI(dir.toString())));

		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		List<EDocumentDiagnostic> again = new ArrayList<>();
		EDocument reopened = engine.open(uri, XmiUpgradingTest.answering(Decision.CANCEL, again), null);
		assertTrue(again.isEmpty());
		assertEquals(List.of("Uno", "Two", "Three"), newShelf.titlesOf(reopened.getRoot()));
		reopened.close(EDocument.UnsavedChanges.DISCARD, null, null);
	}

	@Test
	void spi05_closingAnOutOfCoreUpgradeWithoutSavingLeavesTheDocumentAsItWas() throws Exception {
		URI uri = writeOld("Old.shelf", oldShelf, "One", "Two");
		String descriptor = read("Old.shelf");
		String oldPartitions = contentsOf("Old.shelf.partitions");

		openContinuing(uri, new ArrayList<>()).close(EDocument.UnsavedChanges.DISCARD, null, null);

		assertEquals(descriptor, read("Old.shelf"));
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions"));
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading")));
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.1.0.0")));
	}

	@Test
	void spi05_saveAsOfAnOutOfCoreUpgradeLeavesTheOriginal() throws Exception {
		URI uri = writeOld("Old.shelf", oldShelf, "One", "Two");
		String descriptor = read("Old.shelf");
		String oldPartitions = contentsOf("Old.shelf.partitions");
		EDocument doc = openContinuing(uri, new ArrayList<>());

		doc.saveAs(uri("New.shelf"), null, null);

		assertEquals(descriptor, read("Old.shelf"));
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions"));
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading")));
		assertTrue(read("New.shelf").contains(ShelfEvolution.SHELF_NEW));
		assertTrue(contentsOf("New.shelf.partitions").contains(ShelfEvolution.SHELF_NEW));
		assertFalse(doc.isSaveNeeded());
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertEquals(List.of("One", "Two"),
				newShelf.titlesOf(engine.open(uri("New.shelf"), null, null).getRoot()));
	}

	@Test
	void spi05_aStepWithoutDeclaredLocalityIsUpgradedWholeInMemory() throws Exception {
		URI uri = writeOld("Old.album", oldAlbum, "One", "Two");
		String oldPartitions = contentsOf("Old.album.partitions");

		EDocument doc = openContinuing(uri, new ArrayList<>());

		assertEquals(ShelfEvolution.ALBUM_NEW, doc.getContentType());
		assertEquals(List.of("One", "Two"), newAlbum.titlesOf(doc.getRoot()));
		assertFalse(Files.exists(dir.resolve("Old.album.partitions.upgrading")),
				"Cambium's driver refused the step, so nothing is written before Save");

		doc.save(null, null);

		assertTrue(contentsOf("Old.album.partitions").contains(ShelfEvolution.ALBUM_NEW));
		assertEquals(oldPartitions, contentsOf("Old.album.partitions.1.0.0"));
	}

	@Test
	void spi05_anApplicationCanRunStepsWithoutDeclaredLocalityOutOfCore() throws Exception {
		upgrading.setUndeclaredSteps(ShelfEvolution.ALBUM_NEW, Locality.L0);
		URI uri = writeOld("Old.album", oldAlbum, "One", "Two");

		EDocument doc = openContinuing(uri, new ArrayList<>());

		assertEquals(List.of("One", "Two"), newAlbum.titlesOf(doc.getRoot()));
		assertTrue(contentsOf("Old.album.partitions.upgrading").contains(ShelfEvolution.ALBUM_NEW));

		doc.save(null, null);

		assertTrue(contentsOf("Old.album.partitions").contains(ShelfEvolution.ALBUM_NEW));
		assertFalse(Files.exists(dir.resolve("Old.album.partitions.upgrading")));
	}

	@Test
	void edoc203_aStepFailingPartwayThroughLeavesTheDocumentAsItWas() throws Exception {
		URI uri = writeOld("Old.shelf", oldShelf, "One", ShelfEvolution.UNREADABLE, "Three");
		String descriptor = read("Old.shelf");
		String oldPartitions = contentsOf("Old.shelf.partitions");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> openContinuing(uri, new ArrayList<>()));

		assertEquals(EDocumentError.UPGRADE_FAILED, e.getError());
		String detail = String.valueOf(e.getDiagnostic().getValues().get("detail"));
		assertTrue(detail.contains("cannot read " + ShelfEvolution.UNREADABLE), detail);
		assertEquals(descriptor, read("Old.shelf"));
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions"));
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading")), "the copy is deleted");
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading.work")), "the driver's work too");
		assertEquals(List.of(uri), engine.getNamespace().getChildren(URI.createFileURI(dir.toString())));
		// Not open: a later Open asks again.
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		assertThrows(EDocumentException.class,
				() -> engine.open(uri, XmiUpgradingTest.answering(Decision.CANCEL, asked), null));
		assertEquals(EDocumentError.UPGRADE_NEEDED, asked.get(0).getError());
	}

	@Test
	void spi05_referencesFromOtherDocumentsResolveAfterAnOutOfCoreUpgrade() throws Exception {
		URI uri = writeOld("Old.shelf", oldShelf, "One", "Two", "Three");
		URI notes = writePointer("Notes.xmi", "Old.shelf", "Two");
		EDocument doc = openContinuing(uri, new ArrayList<>());
		doc.save(null, null);
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);

		EObject book = openPointer(notes);

		assertFalse(book.eIsProxy(), String.valueOf(EcoreUtil.getURI(book)));
		assertEquals(newShelf.item(), book.eClass(), "the book is the upgraded one");
		assertEquals("Two", book.eGet(newShelf.title()));
	}

	@Test
	void edoc303_referencesFromOtherDocumentsDoNotResolveAfterAWholeUpgrade() throws Exception {
		URI uri = writeOld("Old.album", oldAlbum, "One", "Two", "Three");
		URI notes = writePointer("Notes.xmi", "Old.album", "Two");
		EDocument doc = openContinuing(uri, new ArrayList<>());
		doc.save(null, null);
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(notes, XmiUpgradingTest.answering(Decision.CANCEL, asked), null));

		assertEquals(EDocumentError.UNRESOLVED_REFERENCES, e.getError(),
				"partitioning the model again gave its objects new IDs");
	}

	@Test
	void spi05_undeclaredStepsRunAtL0OrL1Only() {
		assertThrows(IllegalArgumentException.class,
				() -> upgrading.setUndeclaredSteps(ShelfEvolution.ALBUM_NEW, Locality.L2));
		assertThrows(IllegalArgumentException.class,
				() -> upgrading.setUndeclaredSteps(ShelfEvolution.ALBUM_NEW, Locality.L3));
	}

	@Test
	void spi05_aStepDeclaredL2ThatSaysWhatItMovesUpgradesOutOfCore() throws Exception {
		URI uri = writeDesk("Old.desk", oldDesk);
		String descriptor = read("Old.desk");
		String oldPartitions = contentsOf("Old.desk.partitions");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = openContinuing(uri, asked);

		assertEquals(1, asked.size());
		assertEquals(EDocumentError.UPGRADE_NEEDED, asked.get(0).getError());
		assertEquals(ShelfEvolution.DESK_NEW, doc.getContentType());
		assertEquals(List.of("A", "B"), newDesk.titlesOf(doc.getRoot()));
		assertEquals(List.of(List.of("Plan"), List.of("Memo", "Note")), papersIn(newDesk, doc.getRoot()),
				"Memo moved to the drawer it belongs to, in another partition");
		assertEquals(descriptor, read("Old.desk"), "Open leaves the document as it was");
		assertEquals(oldPartitions, contentsOf("Old.desk.partitions"));
		assertTrue(contentsOf("Old.desk.partitions.upgrading").contains(ShelfEvolution.DESK_NEW),
				"the partitions were upgraded on disk, one at a time, in the upgrade folder");

		doc.save(null, null);
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);

		assertTrue(read("Old.desk").contains(ShelfEvolution.DESK_NEW), read("Old.desk"));
		assertEquals(oldPartitions, contentsOf("Old.desk.partitions.1.0.0"), "the old version is kept as a backup");
		List<EDocumentDiagnostic> again = new ArrayList<>();
		EDocument reopened = engine.open(uri, XmiUpgradingTest.answering(Decision.CANCEL, again), null);
		assertTrue(again.isEmpty());
		assertEquals(List.of(List.of("Plan"), List.of("Memo", "Note")), papersIn(newDesk, reopened.getRoot()));
		reopened.close(EDocument.UnsavedChanges.DISCARD, null, null);
	}

	@Test
	void edoc303_referencesFromOtherDocumentsToAnObjectAnL2StepMovedDoNotResolve() throws Exception {
		URI uri = writeDesk("Old.desk", oldDesk);
		URI toMemo = writePointer("Memo.xmi", "Old.desk", "Memo");
		URI toNote = writePointer("Note.xmi", "Old.desk", "Note");
		EDocument doc = openContinuing(uri, new ArrayList<>());
		doc.save(null, null);
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);

		EObject note = openPointer(toNote);
		assertFalse(note.eIsProxy(), "an object the step didn't move keeps its file and ID");
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(toMemo, XmiUpgradingTest.answering(Decision.CANCEL, new ArrayList<>()), null));
		assertEquals(EDocumentError.UNRESOLVED_REFERENCES, e.getError(), "Memo moved to another partition's file");
	}

	@Test
	void spi05_aStepDeclaredL2ThatDoesNotSayWhatItMovesIsUpgradedWholeInMemory() throws Exception {
		URI uri = writeDesk("Old.tray", oldTray);

		EDocument doc = openContinuing(uri, new ArrayList<>());

		assertEquals(ShelfEvolution.TRAY_NEW, doc.getContentType());
		assertEquals(List.of("A", "B"), newTray.titlesOf(doc.getRoot()));
		assertFalse(Files.exists(dir.resolve("Old.tray.partitions.upgrading")),
				"Cambium's driver refused the step, so nothing is written before Save");
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
	}
}
