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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiPartitioning;

/** Tessera partitioning in the XMI engine (FS-03), as 02-engines.md, Partitioning, describes it. */
class XmiPartitioningTest {

	static final String NS_URI = "http://bindery.test/shelf/1.0.0";
	static final String DESCRIPTOR_NS = "http://www.humanfactor.com/bindery/partitioned/1.0.0";
	static EClass shelf;
	static EClass section;
	static EAttribute shelfName;
	static EAttribute sectionName;
	static EReference sections;
	static EReference favorite;

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine engine;
	/** The same engine without boundaries, which writes the same content type as one XMI file. */
	XmiDocumentEngine plainEngine;

	@BeforeAll
	static void registerTestModel() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName("shelf");
		pkg.setNsPrefix("shelf");
		pkg.setNsURI(NS_URI);
		shelf = f.createEClass();
		shelf.setName("Shelf");
		section = f.createEClass();
		section.setName("Section");
		shelfName = attribute(shelf, "name");
		sectionName = attribute(section, "name");
		sections = f.createEReference();
		sections.setName("sections");
		sections.setEType(section);
		sections.setContainment(true);
		sections.setResolveProxies(true); // as containmentProxies="true" generates
		sections.setUpperBound(-1);
		shelf.getEStructuralFeatures().add(sections);
		favorite = f.createEReference();
		favorite.setName("favorite");
		favorite.setEType(section);
		shelf.getEStructuralFeatures().add(favorite);
		pkg.getEClassifiers().add(shelf);
		pkg.getEClassifiers().add(section);
		EPackage.Registry.INSTANCE.put(NS_URI, pkg);
	}

	static EAttribute attribute(EClass owner, String name) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(EcorePackage.Literals.ESTRING);
		owner.getEStructuralFeatures().add(attribute);
		return attribute;
	}

	@BeforeEach
	void setUp() {
		engines = new EDocumentEngines();
		XmiPartitioning partitioning = new XmiPartitioning();
		partitioning.register(NS_URI, sections);
		engine = new XmiDocumentEngine(() -> engines, () -> partitioning);
		engines.register(engine, "file", "platform");
		XmiPartitioning none = new XmiPartitioning();
		plainEngine = new XmiDocumentEngine(() -> engines, () -> none);
	}

	EObject newShelf(String name, int sectionCount) {
		EObject root = EcoreUtil.create(shelf);
		root.eSet(shelfName, name);
		for (int i = 0; i < sectionCount; i++) {
			sections(root).add(newSection("Section " + i));
		}
		root.eSet(favorite, sections(root).get(sectionCount - 1));
		return root;
	}

	EObject newSection(String name) {
		EObject s = EcoreUtil.create(section);
		s.eSet(sectionName, name);
		return s;
	}

	@SuppressWarnings("unchecked")
	static EList<EObject> sections(EObject root) {
		return (EList<EObject>) root.eGet(sections);
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	/** @return the partition files of the document {@code file} */
	List<Path> partitionFiles(String file) throws IOException {
		Path partitions = dir.resolve(file + ".partitions").resolve("partitions");
		if (!Files.isDirectory(partitions)) {
			return List.of();
		}
		try (Stream<Path> files = Files.list(partitions)) {
			return files.filter(p -> p.toString().endsWith(".xmi")).sorted().toList();
		}
	}

	Map<String, Object> answering(Decision decision, List<EDocumentDiagnostic> asked) {
		return Map.of(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			asked.add(warning);
			return decision;
		});
	}

	void execute(EDocument doc, org.eclipse.emf.common.command.Command command) {
		doc.getEditingDomain().getCommandStack().execute(command);
	}

	void renameSection(EDocument doc, int index, String value) {
		execute(doc, new SetCommand(doc.getEditingDomain(), sections(doc.getRoot()).get(index), sectionName, value));
	}

	@Test
	void fs03_newWritesDescriptorAndOnePartitionPerBoundary() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 3), Map.of(), null);

		String descriptor = Files.readString(dir.resolve("Orders.shelf"));
		assertTrue(descriptor.contains(DESCRIPTOR_NS), descriptor);
		assertTrue(descriptor.contains("contentType=\"" + NS_URI + "\""), descriptor);
		assertTrue(descriptor.contains("partitions=\"Orders.shelf.partitions\""), descriptor);
		assertEquals(4, partitionFiles("Orders.shelf").size(), "the root partition and one per section");
		assertFalse(doc.isSaveNeeded());
		assertEquals(NS_URI, doc.getContentType());
		assertEquals("Orders", doc.getDisplayName());
		assertNotSame(doc.getRootResource().getURI(), doc.getURI());
	}

	@Test
	void spi06_fs03_thePartitionedCommandStackTellsListenersToo() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 3), Map.of(), null);
		List<Boolean> heard = new ArrayList<>();
		doc.getCommandStack().addSaveNeededListener((stack, saveNeeded) -> heard.add(saveNeeded));

		doc.getCommandStack().execute(
				SetCommand.create(doc.getEditingDomain(), sections(doc.getRoot()).get(1), sectionName, "Renamed"));
		doc.save(Map.of(), null);
		assertEquals(List.of(true, false), heard);
	}

	@Test
	void spi06_fs03_aSuppliedStackRunsEachCommandInThePartitionOperation() throws Exception {
		List<String> ran = new ArrayList<>();
		EDocumentEditingDomainFactory factory = new EDocumentEditingDomainFactory() {
			@Override
			public EDocumentCommandStack createCommandStack(EDocumentStackOperation operation) {
				assertNotSame(EDocumentStackOperation.NONE, operation, "a partitioned document has an operation");
				return new BasicEDocumentCommandStack(action -> operation.run(() -> {
					ran.add("in operation");
					action.run();
				}));
			}

			@Override
			public AdapterFactoryEditingDomain createEditingDomain(Parts parts) {
				return new AdapterFactoryEditingDomain(parts.adapterFactory(), parts.commandStack(),
						parts.resourceSet());
			}
		};
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 3),
				Map.of(EDocument.OPTION_EDITING_DOMAIN_FACTORY, factory), null);
		doc.getCommandStack().execute(
				SetCommand.create(doc.getEditingDomain(), sections(doc.getRoot()).get(1), sectionName, "Renamed"));
		doc.getCommandStack().undo();
		doc.getCommandStack().redo();
		assertEquals(List.of("in operation", "in operation", "in operation"), ran);
		assertTrue(doc.isSaveNeeded());
		doc.save(Map.of(), null);
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		EDocument reopened = engine.open(uri("Orders.shelf"), Map.of(), null);
		assertEquals("Renamed", sections(reopened.getRoot()).get(1).eGet(sectionName));
		reopened.close(UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void fs03_openReadsTheDescriptorAndNavigatesAcrossPartitions() throws Exception {
		engine.create(uri("Orders.shelf"), newShelf("Main", 3), Map.of(), null)
				.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument doc = engine.open(uri("Orders.shelf"), Map.of(), null);
		assertEquals("Main", doc.getRoot().eGet(shelfName));
		assertEquals("Section 1", sections(doc.getRoot()).get(1).eGet(sectionName));
		EObject fav = (EObject) doc.getRoot().eGet(favorite);
		assertFalse(fav.eIsProxy());
		assertEquals("Section 2", fav.eGet(sectionName));
	}

	@Test
	void fs03_openRecognizesADescriptorByItsContentNotItsName() throws Exception {
		engine.create(uri("Orders.data"), newShelf("Main", 2), Map.of(), null)
				.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument doc = engine.open(uri("Orders.data"), Map.of(), null);
		assertEquals("Section 0", sections(doc.getRoot()).get(0).eGet(sectionName));
	}

	@Test
	void fs03_openAndSaveKeepAPlainFilePlain() throws Exception {
		plainEngine.create(uri("Plain.shelf"), newShelf("Main", 2), Map.of(), null)
				.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument doc = engine.open(uri("Plain.shelf"), Map.of(), null);
		renameSection(doc, 0, "Renamed");
		doc.save(Map.of(), null);

		assertFalse(Files.exists(dir.resolve("Plain.shelf.partitions")));
		String file = Files.readString(dir.resolve("Plain.shelf"));
		assertTrue(file.contains("Renamed") && !file.contains(DESCRIPTOR_NS), file);
	}

	@Test
	void fs03_saveAsPartitionsAPlainFileAndLeavesItAsItWas() throws Exception {
		plainEngine.create(uri("Plain.shelf"), newShelf("Main", 2), Map.of(), null)
				.close(UnsavedChanges.DISCARD, Map.of(), null);
		byte[] before = Files.readAllBytes(dir.resolve("Plain.shelf"));

		EDocument doc = engine.open(uri("Plain.shelf"), Map.of(), null);
		renameSection(doc, 1, "Renamed");
		doc.saveAs(uri("Split.shelf"), Map.of(), null);

		assertEquals(uri("Split.shelf"), doc.getURI());
		assertArrayEquals(before, Files.readAllBytes(dir.resolve("Plain.shelf")));
		assertEquals(3, partitionFiles("Split.shelf").size());
		assertFalse(doc.isSaveNeeded());

		renameSection(doc, 0, "After Save As");
		doc.save(Map.of(), null);
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument split = engine.open(uri("Split.shelf"), Map.of(), null);
		assertEquals("After Save As", sections(split.getRoot()).get(0).eGet(sectionName));
		assertEquals("Renamed", sections(split.getRoot()).get(1).eGet(sectionName));
	}

	@Test
	void fs03_saveWritesChangesToTheirPartition() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 3), Map.of(), null);
		renameSection(doc, 2, "Renamed");
		assertTrue(doc.isSaveNeeded());
		doc.save(Map.of(), null);
		assertFalse(doc.isSaveNeeded());
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument reopened = engine.open(uri("Orders.shelf"), Map.of(), null);
		assertEquals("Renamed", sections(reopened.getRoot()).get(2).eGet(sectionName));
	}

	@Test
	void fs03_commandsRunInOperationsSoANewSectionBecomesAPartition() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 2), Map.of(), null);
		execute(doc, AddCommand.create(doc.getEditingDomain(), doc.getRoot(), sections, newSection("Added")));
		doc.save(Map.of(), null);
		assertEquals(4, partitionFiles("Orders.shelf").size());

		doc.getEditingDomain().getCommandStack().undo();
		assertEquals(2, sections(doc.getRoot()).size());
		doc.getEditingDomain().getCommandStack().redo();
		doc.save(Map.of(), null);
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument reopened = engine.open(uri("Orders.shelf"), Map.of(), null);
		assertEquals("Added", sections(reopened.getRoot()).get(2).eGet(sectionName));
	}

	@Test
	void fs03_saveAsCopiesThePartitionsAndLeavesTheOriginalAsItWas() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 3), Map.of(), null);
		renameSection(doc, 1, "Unsaved");
		doc.saveAs(uri("Copy.shelf"), Map.of(), null);
		assertEquals(uri("Copy.shelf"), doc.getURI());
		assertFalse(doc.isSaveNeeded());

		renameSection(doc, 0, "Later");
		doc.save(Map.of(), null);
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument original = engine.open(uri("Orders.shelf"), Map.of(), null);
		assertEquals("Section 0", sections(original.getRoot()).get(0).eGet(sectionName));
		assertEquals("Section 1", sections(original.getRoot()).get(1).eGet(sectionName));
		EDocument copy = engine.open(uri("Copy.shelf"), Map.of(), null);
		assertEquals("Later", sections(copy.getRoot()).get(0).eGet(sectionName));
		assertEquals("Unsaved", sections(copy.getRoot()).get(1).eGet(sectionName));
	}

	@Test
	void fs03_saveOnToAnXmiUriPartitions() throws Exception {
		EDocument doc = plainEngine.create(uri("Plain.shelf"), newShelf("Main", 2), Map.of(), null);
		EDocument target = doc.saveOn(uri("Target.shelf"), Map.of(), null);

		assertEquals(3, partitionFiles("Target.shelf").size());
		assertEquals("Section 1", sections(target.getRoot()).get(1).eGet(sectionName));
	}

	static final Map<String, Object> ONE_FILE = Map.of(XmiDocumentEngine.OPTION_PARTITIONED, Boolean.FALSE);

	@Test
	void fs03_saveAsToOneFileKeepsTheObjectsAndLeavesTheOriginal() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 3), Map.of(), null);
		EObject root = doc.getRoot();
		EObject second = sections(root).get(1);
		renameSection(doc, 1, "Unsaved");
		doc.saveAs(uri("Single.shelf"), ONE_FILE, null);

		assertEquals(uri("Single.shelf"), doc.getURI());
		assertFalse(doc.isSaveNeeded());
		assertTrue(root == doc.getRoot() && second == sections(doc.getRoot()).get(1), "the same objects");
		assertFalse(Files.exists(dir.resolve("Single.shelf.partitions")));
		String file = Files.readString(dir.resolve("Single.shelf"));
		assertTrue(file.contains("Unsaved") && file.contains("Section 2") && !file.contains(DESCRIPTOR_NS), file);

		// Editing goes on in the one file, with the command history kept.
		renameSection(doc, 0, "Later");
		doc.getEditingDomain().getCommandStack().undo();
		doc.getEditingDomain().getCommandStack().undo();
		assertEquals("Section 1", second.eGet(sectionName));
		doc.getEditingDomain().getCommandStack().redo();
		execute(doc, AddCommand.create(doc.getEditingDomain(), doc.getRoot(), sections, newSection("Added")));
		doc.save(Map.of(), null);
		assertFalse(Files.exists(dir.resolve("Single.shelf.partitions")));
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument single = engine.open(uri("Single.shelf"), Map.of(), null);
		assertEquals(List.of("Section 0", "Unsaved", "Section 2", "Added"),
				sections(single.getRoot()).stream().map(o -> o.eGet(sectionName)).toList());
		assertEquals("Section 2", ((EObject) single.getRoot().eGet(favorite)).eGet(sectionName));
		EDocument original = engine.open(uri("Orders.shelf"), Map.of(), null);
		assertEquals("Section 1", sections(original.getRoot()).get(1).eGet(sectionName));
	}

	@Test
	void fs03_aDocumentSavedToOneFileCanBePartitionedAgain() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 2), Map.of(), null);
		doc.saveAs(uri("Single.shelf"), ONE_FILE, null);
		doc.saveAs(uri("Again.shelf"), Map.of(), null);
		assertEquals(3, partitionFiles("Again.shelf").size());
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		assertEquals("Section 1", sections(engine.open(uri("Again.shelf"), Map.of(), null).getRoot()).get(1)
				.eGet(sectionName));
	}

	@Test
	void fs03_newAndSaveOnWriteOneFileWhenAsked() throws Exception {
		EDocument doc = engine.create(uri("Single.shelf"), newShelf("Main", 2), ONE_FILE, null);
		assertFalse(Files.exists(dir.resolve("Single.shelf.partitions")));
		assertFalse(Files.readString(dir.resolve("Single.shelf")).contains(DESCRIPTOR_NS));

		EDocument target = doc.saveOn(uri("Target.shelf"), ONE_FILE, null);
		assertFalse(Files.exists(dir.resolve("Target.shelf.partitions")));
		assertEquals("Section 1", sections(target.getRoot()).get(1).eGet(sectionName));
	}

	@Test
	void fs03_closeReleasesTheModel() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 2), Map.of(), null);
		renameSection(doc, 0, "Discarded");
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		assertFalse(doc.isOpen());

		EDocument reopened = engine.open(uri("Orders.shelf"), Map.of(), null);
		assertNotSame(doc, reopened);
		assertEquals("Section 0", sections(reopened.getRoot()).get(0).eGet(sectionName));
	}

	@Test
	void fs03_theNamespaceListsTheDescriptorNotThePartitionFolder() throws Exception {
		engine.create(uri("Orders.shelf"), newShelf("Main", 2), Map.of(), null);
		List<URI> children = engine.getNamespace().getChildren(URI.createFileURI(dir.toString()));
		assertEquals(List.of(uri("Orders.shelf")), children);
	}

	@Test
	void edoc103_newAsksBeforeReplacingAPartitionFolder() throws Exception {
		Files.createDirectories(dir.resolve("Orders.shelf.partitions"));
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.create(uri("Orders.shelf"), newShelf("Main", 2), answering(Decision.CANCEL, asked), null));
		assertEquals(EDocumentError.ALREADY_EXISTS, e.getError());
		assertEquals(1, asked.size());

		engine.create(uri("Orders.shelf"), newShelf("Main", 2), answering(Decision.CONTINUE, asked), null);
		assertEquals(3, partitionFiles("Orders.shelf").size());
	}

	@Test
	void edoc304_openReportsAMissingRootPartition() throws Exception {
		engine.create(uri("Orders.shelf"), newShelf("Main", 2), Map.of(), null)
				.close(UnsavedChanges.DISCARD, Map.of(), null);
		for (Path partition : partitionFiles("Orders.shelf")) {
			Files.delete(partition);
		}

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri("Orders.shelf"), Map.of(), null));
		assertEquals(EDocumentError.MISSING_PARTITION, e.getError());
		assertTrue(e.getDiagnostic().getMessage().contains("Orders"), e.getDiagnostic().getMessage());
	}

	@Test
	void edoc403_saveAsksWhenAPartitionChangedOnDisk() throws Exception {
		EDocument doc = engine.create(uri("Orders.shelf"), newShelf("Main", 2), Map.of(), null);
		renameSection(doc, 0, "Mine");
		for (Path partition : partitionFiles("Orders.shelf")) {
			Files.setLastModifiedTime(partition,
					FileTime.fromMillis(Files.getLastModifiedTime(partition).toMillis() + 10_000));
		}

		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> doc.save(answering(Decision.CANCEL, asked), null));
		assertEquals(EDocumentError.CHANGED_ELSEWHERE, e.getError());
		assertTrue(doc.isSaveNeeded());

		doc.save(answering(Decision.CONTINUE, asked), null);
		assertEquals(2, asked.size());
		assertFalse(doc.isSaveNeeded());
	}
}
