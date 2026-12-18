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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.BasicDiagnostic;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Diagnostic;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.util.EcoreUtil;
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
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiPartitioning;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.IModelUpgrader;
import com.humanfactor.emf.upgrade.MigrationCancelledException;
import com.humanfactor.emf.upgrade.ModelEvolutionException;
import com.humanfactor.emf.upgrade.ModelValidationException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * Cambium upgrades on Open in the XMI engine (SPI-05, EDOC-202, EDOC-203), as 02-engines.md, Upgrading,
 * describes them. A fake upgrader stands in for Cambium: version 2.0.0 of the note metamodel renamed the
 * attribute {@code body} to {@code text}, and only 2.0.0 is installed.
 */
class XmiUpgradingTest {

	static final String OLD = "http://bindery.test/note/1.0.0";
	static final String NEW = "http://bindery.test/note/2.0.0";
	static EClass note;
	static EAttribute text;
	static EReference see;

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine engine;
	FakeUpgrader upgrader;
	FakeUpgrader bookUpgrader;

	static final String BOOK_OLD = "http://bindery.test/book/1.0.0";
	static final String BOOK_NEW = "http://bindery.test/book/2.0.0";
	static BookModel oldBook;
	static BookModel newBook;

	/**
	 * A partitionable model, in two versions that are both installed so the old one can be written: a Book
	 * whose pages are partition boundaries, and a Page with {@code body} (1.0.0) or {@code text} (2.0.0).
	 */
	record BookModel(EClass book, EClass page, EReference pages, EAttribute pageText) {

		static BookModel register(String nsUri, String textName) {
			EcoreFactory f = EcoreFactory.eINSTANCE;
			EPackage pkg = f.createEPackage();
			pkg.setName("book");
			pkg.setNsPrefix("book");
			pkg.setNsURI(nsUri);
			EClass book = f.createEClass();
			book.setName("Book");
			EClass page = f.createEClass();
			page.setName("Page");
			EAttribute pageText = f.createEAttribute();
			pageText.setName(textName);
			pageText.setEType(EcorePackage.Literals.ESTRING);
			page.getEStructuralFeatures().add(pageText);
			EReference pages = f.createEReference();
			pages.setName("pages");
			pages.setEType(page);
			pages.setContainment(true);
			pages.setResolveProxies(true);
			pages.setUpperBound(-1);
			book.getEStructuralFeatures().add(pages);
			pkg.getEClassifiers().add(book);
			pkg.getEClassifiers().add(page);
			EPackage.Registry.INSTANCE.put(nsUri, pkg);
			return new BookModel(book, page, pages, pageText);
		}

		@SuppressWarnings("unchecked")
		List<EObject> pagesOf(EObject book) {
			return (List<EObject>) book.eGet(pages);
		}

		EObject newBook(String... texts) {
			EObject root = EcoreUtil.create(book);
			for (String text : texts) {
				EObject p = EcoreUtil.create(page);
				p.eSet(pageText, text);
				pagesOf(root).add(p);
			}
			return root;
		}
	}

	/** Upgrades 1.0.0 notes to 2.0.0 by rewriting the XMI text, as Cambium would for a rename. */
	static final class FakeUpgrader implements IModelUpgrader {
		final String oldNs;
		final String newNs;
		int upgrades;
		/** Thrown by the next upgrade instead of upgrading, if set. */
		ModelEvolutionException failure;
		Monitor monitor;
		/** The URI the last upgrade was given, under which Cambium reads the document's references. */
		org.eclipse.emf.common.util.URI uri;

		FakeUpgrader(String oldNs, String newNs) {
			this.oldNs = oldNs;
			this.newNs = newNs;
		}

		@Override
		public InputStream upgradeModel(InputStream in, org.eclipse.emf.common.util.URI uri, String source,
				String target, Monitor monitor) throws IOException, ModelEvolutionException {
			this.uri = uri;
			return upgradeModel(in, source, target, monitor);
		}

		@Override
		public List<EPackage> getEPackages(String contentType) throws ModelEvolutionException {
			needsUpgrade(contentType);
			EPackage ePackage = EPackage.Registry.INSTANCE.getEPackage(contentType);
			if (ePackage == null) {
				throw new ModelEvolutionException(contentType + " has no packages here");
			}
			return List.of(ePackage);
		}

		@Override
		public InputStream upgradeModel(InputStream in, String source, String target, Monitor monitor)
				throws IOException, ModelEvolutionException {
			upgrades++;
			this.monitor = monitor;
			assertEquals(oldNs, source);
			assertEquals(newNs, target);
			if (failure != null) {
				throw failure;
			}
			String xmi = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			return new ByteArrayInputStream(
					xmi.replace(oldNs, newNs).replace(" body=", " text=").getBytes(StandardCharsets.UTF_8));
		}

		@Override
		public boolean needsUpgrade(String contentType) throws ModelEvolutionException {
			if (oldNs.equals(contentType)) {
				return true;
			}
			if (newNs.equals(contentType)) {
				return false;
			}
			String prefix = newNs.substring(0, newNs.lastIndexOf('/') + 1);
			if (contentType.startsWith(prefix)) {
				// As Cambium 1.1 does for a version above the newest it knows (EDOC-204).
				throw new NewerVersionException(contentType, newNs);
			}
			throw new ModelEvolutionException(contentType + " is not in this evolution");
		}

		@Override
		public int getNumberOfUpgradesNeeded(String source, String target) {
			return 1;
		}

		@Override
		public int getUpgradedFileSize() {
			return 0;
		}

		@Override
		public String getMostRecentContentType() {
			return newNs;
		}

		@Override
		public void setResourceSet(ResourceSet resourceSet) {
		}
	}

	@BeforeAll
	static void registerCurrentVersion() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName("note");
		pkg.setNsPrefix("note");
		pkg.setNsURI(NEW);
		note = f.createEClass();
		note.setName("Note");
		text = f.createEAttribute();
		text.setName("text");
		text.setEType(EcorePackage.Literals.ESTRING);
		note.getEStructuralFeatures().add(text);
		see = f.createEReference();
		see.setName("see");
		see.setEType(note);
		note.getEStructuralFeatures().add(see);
		pkg.getEClassifiers().add(note);
		EPackage.Registry.INSTANCE.put(NEW, pkg);
		oldBook = BookModel.register(BOOK_OLD, "body");
		newBook = BookModel.register(BOOK_NEW, "text");
	}

	@BeforeEach
	void setUp() {
		engines = new EDocumentEngines();
		upgrader = new FakeUpgrader(OLD, NEW);
		bookUpgrader = new FakeUpgrader(BOOK_OLD, BOOK_NEW);
		XmiUpgrading upgrading = new XmiUpgrading();
		upgrading.register(upgrader);
		upgrading.register(bookUpgrader);
		XmiPartitioning partitioning = new XmiPartitioning();
		partitioning.register(BOOK_OLD, oldBook.pages);
		partitioning.register(BOOK_NEW, newBook.pages);
		engine = new XmiDocumentEngine(() -> engines, () -> partitioning, () -> upgrading);
		engines.register(engine, "file", "platform");
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	/** Writes a note by hand, in the version {@code nsUri} names. */
	URI writeNote(String file, String nsUri, String attribute, String value, String seeHref) throws IOException {
		String reference = seeHref == null ? "" : "\n  <see href=\"" + seeHref + "\"/>";
		String xmi = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
				+ "<note:Note xmi:version=\"2.0\" xmlns:xmi=\"http://www.omg.org/XMI\" xmlns:note=\"" + nsUri
				+ "\" " + attribute + "=\"" + value + "\"" + (seeHref == null ? "/>\n" : ">" + reference + "\n</note:Note>\n");
		Files.writeString(dir.resolve(file), xmi);
		return uri(file);
	}

	String read(String file) throws IOException {
		return Files.readString(dir.resolve(file));
	}

	static Map<String, Object> answering(Decision decision, List<EDocumentDiagnostic> asked) {
		return Map.of(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			asked.add(warning);
			return decision;
		});
	}

	@Test
	void spi05_currentDocumentOpensWithoutAsking() throws Exception {
		URI uri = writeNote("Current.xmi", NEW, "text", "Hello", null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, answering(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty());
		assertEquals(0, upgrader.upgrades);
		assertFalse(doc.isSaveNeeded());
		assertFalse(doc.isUpgradeNeeded());
		assertEquals("Hello", doc.getRoot().eGet(text));
	}

	@Test
	void edoc202_oldDocumentAsksAndCancelFailsOpen() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		String before = read("Old.xmi");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CANCEL, asked), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals(1, asked.size());
		assertEquals("1.0.0", asked.get(0).getValues().get("from"));
		assertEquals("2.0.0", asked.get(0).getValues().get("to"));
		assertEquals(0, upgrader.upgrades, "Cambium runs only after the user agrees");
		assertEquals(before, read("Old.xmi"));
		// Cancelled, so not open: a later Open asks again.
		assertThrows(EDocumentException.class, () -> engine.open(uri, null, null));
	}

	@Test
	void edoc202_continueUpgradesInMemoryAndSaveWritesTheNewVersion() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		String before = read("Old.xmi");
		Monitor monitor = new BasicMonitor();

		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), monitor);

		assertEquals(1, upgrader.upgrades);
		assertSame(monitor, upgrader.monitor, "Cambium reports progress to Open's monitor");
		assertEquals(uri, upgrader.uri, "Cambium reads the document under its own URI, keeping its references");
		assertEquals(NEW, doc.getContentType());
		assertEquals("Hello", doc.getRoot().eGet(text));
		assertTrue(doc.isSaveNeeded(), "an upgraded document needs a save");
		assertTrue(doc.getCommandStack().isSaveNeeded(), "the command stack says so too (SPI-06)");
		assertTrue(doc.isUpgradeNeeded(), "the stored document is still at the old version");
		assertEquals(before, read("Old.xmi"), "Open does not write the upgraded file");
		List<Boolean> heard = new ArrayList<>();
		doc.getCommandStack().addSaveNeededListener((stack, saveNeeded) -> heard.add(saveNeeded));

		doc.save(null, null);
		assertEquals(List.of(false), heard);

		assertFalse(doc.isSaveNeeded());
		assertFalse(doc.isUpgradeNeeded(), "Save wrote the new version");
		assertTrue(read("Old.xmi").contains(NEW), read("Old.xmi"));
		assertTrue(read("Old.xmi").contains("text=\"Hello\""), read("Old.xmi"));
	}

	@Test
	void edoc202_closeWithSaveWritesTheUpgrade() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null);

		doc.close(EDocument.UnsavedChanges.SAVE, null, null);

		assertTrue(read("Old.xmi").contains(NEW), read("Old.xmi"));
	}

	@Test
	void spi05_referencedOldDocumentIsUpgradedInMemoryReadOnlyAndNeverSaved() throws Exception {
		writeNote("Other.xmi", OLD, "body", "Elsewhere", null);
		String other = read("Other.xmi");
		URI uri = writeNote("Main.xmi", NEW, "text", "Main", "Other.xmi#/");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, answering(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty(), "only the document itself is asked about");
		EObject target = (EObject) doc.getRoot().eGet(see);
		assertFalse(target.eIsProxy());
		assertEquals("Elsewhere", target.eGet(text));
		Resource otherResource = target.eResource();
		assertTrue(doc.getEditingDomain().isReadOnly(otherResource));
		assertFalse(doc.getEditingDomain().isReadOnly(doc.getRootResource()));
		assertFalse(doc.isSaveNeeded(), "the document itself was not upgraded");

		doc.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(doc.getEditingDomain(), doc.getRoot(), text, "Changed"));
		otherResource.setModified(true);
		doc.save(null, null);

		assertTrue(read("Main.xmi").contains("Changed"));
		assertEquals(other, read("Other.xmi"), "a referenced document is never written");
	}

	@Test
	void edoc203_failedUpgradeFailsOpen() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		upgrader.failure = new ModelEvolutionException("renaming body to text failed");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_FAILED, e.getError());
		assertEquals("1.0.0", e.getDiagnostic().getValues().get("from"));
		assertEquals("2.0.0", e.getDiagnostic().getValues().get("to"));
		assertTrue(String.valueOf(e.getDiagnostic().getValues().get("detail")).contains("renaming body"));
		assertTrue(e.getDiagnostic().getMessage().contains("renaming body to text failed"), e.getDiagnostic().getMessage());
	}

	@Test
	void edoc203_namesTheStepThatFailed() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		upgrader.failure = new ModelEvolutionException("a page has no number").inStep("1.0.0", "2.0.0",
				"com.example.NoteMigrator");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_FAILED, e.getError());
		assertEquals("a page has no number (step 1.0.0 -> 2.0.0, com.example.NoteMigrator)",
				e.getDiagnostic().getValues().get("detail"));
	}

	@Test
	void edoc203_aFailedValidationCountsTheProblems() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		BasicDiagnostic problems = new BasicDiagnostic();
		problems.add(new BasicDiagnostic(Diagnostic.ERROR, "test", 0, "one", null));
		problems.add(new BasicDiagnostic(Diagnostic.ERROR, "test", 0, "two", null));
		upgrader.failure = new ModelValidationException("invalid", problems);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_FAILED, e.getError());
		assertEquals("the upgraded model has 2 validation problems", e.getDiagnostic().getValues().get("detail"));
	}

	@Test
	void edoc202_cancellingTheUpgradesProgressDeclinesIt() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		upgrader.failure = new MigrationCancelledException("cancelled");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
	}

	@Test
	void edoc204_aNewerVersionThanCambiumKnows() throws Exception {
		URI uri = writeNote("Newer.xmi", "http://bindery.test/note/3.0.0", "text", "Hello", null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, asked), null));

		assertEquals(EDocumentError.NEWER_VERSION, e.getError());
		assertEquals("3.0.0", e.getDiagnostic().getValues().get("version"));
		assertTrue(asked.isEmpty());
	}

	@Test
	void edoc202_openReadOnlyAfterCancelUpgradesWithoutAskingAndNeverWrites() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		String before = read("Old.xmi");
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		Map<String, Object> readOnly = new HashMap<>(answering(Decision.CANCEL, asked));
		readOnly.put(EDocument.OPTION_READ_ONLY, Boolean.TRUE);

		EDocument doc = engine.open(uri, readOnly, null);

		assertTrue(asked.isEmpty(), "read-only is the answer to EDOC-202, so it is not asked again");
		assertTrue(doc.isReadOnly());
		assertEquals(NEW, doc.getContentType());
		assertEquals("Hello", doc.getRoot().eGet(text));
		assertFalse(doc.isSaveNeeded());
		assertTrue(doc.getEditingDomain().isReadOnly(doc.getRootResource()));
		assertFalse(SetCommand.create(doc.getEditingDomain(), doc.getRoot(), text, "Changed").canExecute());
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(null, null));
		assertEquals(EDocumentError.READ_ONLY, e.getError());
		assertTrue(doc.isUpgradeNeeded(), "Save cannot write a read-only document, so the upgrade stays unsaved");
		doc.close(EDocument.UnsavedChanges.SAVE, null, null);
		assertEquals(before, read("Old.xmi"));
	}

	@Test
	void spi03_saveAsFromReadOnlyWritesAWritableNewDocument() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		String before = read("Old.xmi");
		EDocument doc = engine.open(uri, Map.of(EDocument.OPTION_READ_ONLY, Boolean.TRUE), null);
		assertTrue(doc.isUpgradeNeeded());

		doc.saveAs(uri("Copy.xmi"), null, null);

		assertFalse(doc.isReadOnly());
		assertFalse(doc.isUpgradeNeeded(), "the new document is at the new version");
		assertEquals(uri("Copy.xmi"), doc.getURI());
		assertTrue(read("Copy.xmi").contains(NEW), read("Copy.xmi"));
		assertEquals(before, read("Old.xmi"));
		doc.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(doc.getEditingDomain(), doc.getRoot(), text, "Changed"));
		doc.save(null, null);
		assertTrue(read("Copy.xmi").contains("Changed"));
	}

	/** Writes a partitioned book at 1.0.0 and closes it. */
	URI writeOldBook(String file, String... texts) throws Exception {
		URI uri = uri(file);
		engine.create(uri, oldBook.newBook(texts), null, null).close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertTrue(Files.isDirectory(dir.resolve(file + ".partitions")));
		return uri;
	}

	/** @return the text of every file under {@code folder} */
	String contentsOf(String folder) throws IOException {
		StringBuilder all = new StringBuilder();
		try (var files = Files.walk(dir.resolve(folder))) {
			for (Path file : files.filter(Files::isRegularFile).toList()) {
				all.append(Files.readString(file));
			}
		}
		return all.toString();
	}

	@Test
	void spi05_aPartitionedDocumentIsUpgradedWholeAndPartitionedAgainOnSave() throws Exception {
		URI uri = writeOldBook("Old.book", "One", "Two", "Three");
		String oldPartitions = contentsOf("Old.book.partitions");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, asked), null);

		assertEquals(1, asked.size());
		assertEquals(EDocumentError.UPGRADE_NEEDED, asked.get(0).getError());
		assertEquals(1, bookUpgrader.upgrades);
		assertEquals(uri("Old.book.partitions").appendSegment("upgrade.xmi"), bookUpgrader.uri,
				"upgraded as a sibling of the new folder, so relative references to other documents still resolve");
		assertEquals(BOOK_NEW, doc.getContentType());
		assertEquals(List.of("One", "Two", "Three"),
				newBook.pagesOf(doc.getRoot()).stream().map(p -> p.eGet(newBook.pageText())).toList());
		assertTrue(doc.isSaveNeeded());
		assertTrue(doc.isUpgradeNeeded());
		assertTrue(read("Old.book").contains(BOOK_OLD), "Open writes nothing");
		assertEquals(oldPartitions, contentsOf("Old.book.partitions"));
		assertFalse(Files.exists(dir.resolve("Old.book.partitions.upgrading")));

		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertFalse(doc.isUpgradeNeeded());
		assertTrue(read("Old.book").contains(BOOK_NEW), read("Old.book"));
		assertTrue(read("Old.book").contains("partitions=\"Old.book.partitions\""), read("Old.book"));
		assertTrue(contentsOf("Old.book.partitions").contains(BOOK_NEW));
		assertFalse(contentsOf("Old.book.partitions").contains(BOOK_OLD));
		assertEquals(oldPartitions, contentsOf("Old.book.partitions.1.0.0"), "the old version is kept as a backup");
		assertFalse(Files.exists(dir.resolve("Old.book.partitions.upgrading")));
		assertEquals(List.of(uri), engine.getNamespace().getChildren(URI.createFileURI(dir.toString())),
				"the namespace hides partition folders and backups");

		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		List<EDocumentDiagnostic> again = new ArrayList<>();
		EDocument reopened = engine.open(uri, answering(Decision.CANCEL, again), null);
		assertTrue(again.isEmpty());
		assertFalse(reopened.isSaveNeeded());
		assertEquals(List.of("One", "Two", "Three"),
				newBook.pagesOf(reopened.getRoot()).stream().map(p -> p.eGet(newBook.pageText())).toList());
	}

	@Test
	void spi05_closingAnUpgradedPartitionedDocumentWithoutSavingLeavesItAsItWas() throws Exception {
		URI uri = writeOldBook("Old.book", "One", "Two");
		String descriptor = read("Old.book");
		String oldPartitions = contentsOf("Old.book.partitions");

		engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null)
				.close(EDocument.UnsavedChanges.DISCARD, null, null);

		assertEquals(descriptor, read("Old.book"));
		assertEquals(oldPartitions, contentsOf("Old.book.partitions"));
		assertFalse(Files.exists(dir.resolve("Old.book.partitions.upgrading")));
		assertFalse(Files.exists(dir.resolve("Old.book.partitions.1.0.0")));
	}

	@Test
	void spi05_saveAsOfAnUpgradedPartitionedDocumentLeavesTheOriginal() throws Exception {
		URI uri = writeOldBook("Old.book", "One", "Two");
		String descriptor = read("Old.book");
		String oldPartitions = contentsOf("Old.book.partitions");
		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null);

		doc.saveAs(uri("New.book"), null, null);

		assertEquals(descriptor, read("Old.book"));
		assertEquals(oldPartitions, contentsOf("Old.book.partitions"));
		assertTrue(read("New.book").contains(BOOK_NEW));
		assertTrue(contentsOf("New.book.partitions").contains(BOOK_NEW));
		assertFalse(doc.isSaveNeeded());
	}

	@Test
	void edoc202_aPartitionedDocumentCancelledLeavesItAsItWas() throws Exception {
		URI uri = writeOldBook("Old.book", "One");
		String descriptor = read("Old.book");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CANCEL, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals(0, bookUpgrader.upgrades);
		assertEquals(descriptor, read("Old.book"));
	}
}
