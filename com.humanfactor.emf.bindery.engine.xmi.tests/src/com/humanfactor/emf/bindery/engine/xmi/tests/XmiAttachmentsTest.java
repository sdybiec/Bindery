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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiPartitioning;

/** Attachments in the XMI engine (FS-04), as 02-engines.md, Attachments, describes them. */
class XmiAttachmentsTest {

	static final String NS_URI = "http://bindery.test/tracker/1.0.0";
	static final byte[] PNG = "not really a PNG".getBytes(StandardCharsets.UTF_8);
	static final byte[] LOG = "a log file".getBytes(StandardCharsets.UTF_8);
	static EClass tracker;
	static EClass issue;
	static EReference issues;
	static EAttribute title;
	static EAttribute screenshot;
	static EAttribute files;

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine engine;
	/** An engine whose trackers are partitioned, one partition per issue (FS-03). */
	XmiDocumentEngine partitionedEngine;

	@BeforeAll
	static void registerTestModel() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName("tracker");
		pkg.setNsPrefix("tracker");
		pkg.setNsURI(NS_URI);
		tracker = f.createEClass();
		tracker.setName("Tracker");
		issue = f.createEClass();
		issue.setName("Issue");
		issues = f.createEReference();
		issues.setName("issues");
		issues.setEType(issue);
		issues.setContainment(true);
		issues.setResolveProxies(true);
		issues.setUpperBound(-1);
		tracker.getEStructuralFeatures().add(issues);
		title = f.createEAttribute();
		title.setName("title");
		title.setEType(EcorePackage.Literals.ESTRING);
		issue.getEStructuralFeatures().add(title);
		screenshot = f.createEAttribute();
		screenshot.setName("screenshot");
		screenshot.setEType(BinderyTypes.ATTACHMENT);
		issue.getEStructuralFeatures().add(screenshot);
		files = f.createEAttribute();
		files.setName("files");
		files.setEType(BinderyTypes.ATTACHMENT);
		files.setUpperBound(-1);
		files.setUnique(false);
		issue.getEStructuralFeatures().add(files);
		pkg.getEClassifiers().add(tracker);
		pkg.getEClassifiers().add(issue);
		EPackage.Registry.INSTANCE.put(NS_URI, pkg);
	}

	@BeforeEach
	void setUp() {
		engines = new EDocumentEngines();
		XmiPartitioning none = new XmiPartitioning();
		engine = new XmiDocumentEngine(() -> engines, () -> none);
		engines.register(engine, "file", "platform");
		XmiPartitioning partitioning = new XmiPartitioning();
		partitioning.register(NS_URI, issues);
		partitionedEngine = new XmiDocumentEngine(() -> new EDocumentEngines(), () -> partitioning);
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	static EObject newTracker(String... titles) {
		EObject root = EcoreUtil.create(tracker);
		for (String t : titles) {
			EObject i = EcoreUtil.create(issue);
			i.eSet(title, t);
			issues(root).add(i);
		}
		return root;
	}

	@SuppressWarnings("unchecked")
	static EList<EObject> issues(EObject root) {
		return (EList<EObject>) root.eGet(issues);
	}

	static EObject firstIssue(EDocument doc) {
		return issues(doc.getRoot()).get(0);
	}

	static void set(EDocument doc, EObject owner, EAttribute attribute, Object value) {
		doc.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(doc.getEditingDomain(), owner, attribute, value));
	}

	static EDocumentAttachment create(EDocument doc, byte[] content, String name) throws EDocumentException {
		return doc.getAttachments().create(new ByteArrayInputStream(content), null, name);
	}

	static byte[] read(EDocument doc, EDocumentAttachment value) throws Exception {
		try (InputStream in = doc.getAttachments().read(value)) {
			return in.readAllBytes();
		}
	}

	Path folder(String document) {
		return dir.resolve(document + ".attachments");
	}

	List<String> folderFiles(String document) throws IOException {
		if (!Files.isDirectory(folder(document))) {
			return List.of();
		}
		try (Stream<Path> list = Files.list(folder(document))) {
			return list.map(p -> p.getFileName().toString()).sorted().toList();
		}
	}

	EDocument newDocumentWithScreenshot(String file) throws Exception {
		EDocument doc = engine.create(uri(file), newTracker("Crash"), Map.of(), null);
		EDocumentAttachment value = create(doc, PNG, "crash.png");
		set(doc, firstIssue(doc), screenshot, value);
		doc.save(Map.of(), null);
		return doc;
	}

	@Test
	void fs04_createHoldsContentWithoutChangingTheModel() throws Exception {
		EDocument doc = engine.create(uri("Bugs.tracker"), newTracker("Crash"), Map.of(), null);
		EDocumentAttachment value = create(doc, PNG, "crash.png");

		assertEquals("image/png", value.getMediaType());
		assertEquals(PNG.length, value.getSize());
		assertEquals("crash.png", value.getName());
		assertFalse(doc.isSaveNeeded());
		assertTrue(doc.getAttachments().contains(value));
		assertArrayEquals(PNG, read(doc, value));
		assertFalse(Files.exists(folder("Bugs.tracker")), "nothing is written before Save");
	}

	@Test
	void fs04_saveWritesTheContentBeforeTheModelAndAReference() throws Exception {
		EDocument doc = engine.create(uri("Bugs.tracker"), newTracker("Crash"), Map.of(), null);
		EDocumentAttachment value = create(doc, PNG, "crash.png");
		set(doc, firstIssue(doc), screenshot, value);
		assertTrue(doc.isSaveNeeded());
		doc.save(Map.of(), null);

		assertEquals(List.of(value.getDigest()), folderFiles("Bugs.tracker"));
		assertArrayEquals(PNG, Files.readAllBytes(folder("Bugs.tracker").resolve(value.getDigest())));
		String xmi = Files.readString(dir.resolve("Bugs.tracker"));
		assertTrue(xmi.contains("screenshot=\"" + value + "\""), xmi);
		assertFalse(doc.isSaveNeeded());
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument reopened = engine.open(uri("Bugs.tracker"), Map.of(), null);
		assertEquals(value, firstIssue(reopened).eGet(screenshot));
		assertArrayEquals(PNG, read(reopened, value));
	}

	@Test
	void fs04_sameContentIsStoredOnce() throws Exception {
		EDocument doc = engine.create(uri("Bugs.tracker"), newTracker("Crash", "Hang"), Map.of(), null);
		EDocumentAttachment first = create(doc, PNG, "crash.png");
		EDocumentAttachment second = create(doc, PNG, "hang.png");
		set(doc, issues(doc.getRoot()).get(0), screenshot, first);
		set(doc, issues(doc.getRoot()).get(1), screenshot, second);
		set(doc, issues(doc.getRoot()).get(1), files, List.of(first, create(doc, LOG, "hang.log")));
		doc.save(Map.of(), null);

		assertEquals(first.getDigest(), second.getDigest());
		assertEquals(2, folderFiles("Bugs.tracker").size());
	}

	@Test
	void fs04_saveDeletesNothing() throws Exception {
		EDocument doc = newDocumentWithScreenshot("Bugs.tracker");
		EDocumentAttachment value = (EDocumentAttachment) firstIssue(doc).eGet(screenshot);
		set(doc, firstIssue(doc), screenshot, SetCommand.UNSET_VALUE);
		doc.save(Map.of(), null);

		assertFalse(Files.readString(dir.resolve("Bugs.tracker")).contains("screenshot"));
		assertEquals(List.of(value.getDigest()), folderFiles("Bugs.tracker"));
		doc.getEditingDomain().getCommandStack().undo();
		assertEquals(value, firstIssue(doc).eGet(screenshot));
	}

	@Test
	void fs04_openReadsNothingFromTheFolder() throws Exception {
		newDocumentWithScreenshot("Bugs.tracker").close(UnsavedChanges.DISCARD, Map.of(), null);
		Path content = Files.list(folder("Bugs.tracker")).findFirst().orElseThrow();
		Files.delete(content);

		EDocument reopened = engine.open(uri("Bugs.tracker"), Map.of(), null);
		EDocumentAttachment value = (EDocumentAttachment) firstIssue(reopened).eGet(screenshot);
		assertFalse(reopened.getAttachments().contains(value));
		EDocumentException e = assertThrows(EDocumentException.class, () -> reopened.getAttachments().read(value));
		assertEquals(EDocumentError.MISSING_ATTACHMENT, e.getDiagnostic().getError());
		assertTrue(e.getMessage().contains("crash.png"), e.getMessage());
	}

	@Test
	void edoc305_contentOfAnotherSizeIsMissing() throws Exception {
		EDocument doc = newDocumentWithScreenshot("Bugs.tracker");
		EDocumentAttachment value = (EDocumentAttachment) firstIssue(doc).eGet(screenshot);
		Files.write(folder("Bugs.tracker").resolve(value.getDigest()), LOG);

		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.getAttachments().read(value));
		assertEquals(EDocumentError.MISSING_ATTACHMENT, e.getDiagnostic().getError());
	}

	@Test
	void edoc402_createOnAReadOnlyDocument() throws Exception {
		newDocumentWithScreenshot("Bugs.tracker").close(UnsavedChanges.DISCARD, Map.of(), null);
		EDocument doc = engine.open(uri("Bugs.tracker"), Map.of(EDocument.OPTION_READ_ONLY, true), null);

		EDocumentException e = assertThrows(EDocumentException.class, () -> create(doc, LOG, "a.log"));
		assertEquals(EDocumentError.READ_ONLY, e.getDiagnostic().getError());
		EDocumentAttachment value = (EDocumentAttachment) firstIssue(doc).eGet(screenshot);
		assertArrayEquals(PNG, read(doc, value), "reading still works");
	}

	@Test
	void edoc404_saveFailsForContentTheDocumentDoesNotHave() throws Exception {
		EDocument doc = engine.create(uri("Bugs.tracker"), newTracker("Crash"), Map.of(), null);
		String before = Files.readString(dir.resolve("Bugs.tracker"));
		// A value copied from somewhere else, whose content this document was never given.
		EDocumentAttachment stranger = new EDocumentAttachment("ab".repeat(32), 3, "text/plain", "elsewhere.txt");
		set(doc, firstIssue(doc), screenshot, stranger);

		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(Map.of(), null));
		assertEquals(EDocumentError.ATTACHMENT_NOT_SAVED, e.getDiagnostic().getError());
		assertTrue(e.getMessage().contains("elsewhere.txt"), e.getMessage());
		assertEquals(before, Files.readString(dir.resolve("Bugs.tracker")), "the model is not saved");
		assertTrue(doc.isSaveNeeded());
	}

	@Test
	void edoc404_saveFailsWhenContentCannotBeWrittenAndLeavesTheModel() throws Exception {
		EDocument doc = engine.create(uri("Bugs.tracker"), newTracker("Crash"), Map.of(), null);
		String before = Files.readString(dir.resolve("Bugs.tracker"));
		Files.writeString(folder("Bugs.tracker"), "a file where the folder should be");
		set(doc, firstIssue(doc), screenshot, create(doc, PNG, "crash.png"));

		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(Map.of(), null));
		assertEquals(EDocumentError.ATTACHMENT_NOT_SAVED, e.getDiagnostic().getError());
		assertEquals(before, Files.readString(dir.resolve("Bugs.tracker")));

		// Once the folder can be written, the next Save stores the content it still holds.
		Files.delete(folder("Bugs.tracker"));
		doc.save(Map.of(), null);
		assertEquals(1, folderFiles("Bugs.tracker").size());
	}

	@Test
	void fs04_saveAsCopiesTheFolderAndLeavesTheOriginal() throws Exception {
		EDocument doc = newDocumentWithScreenshot("Bugs.tracker");
		EDocumentAttachment log = create(doc, LOG, "crash.log");
		set(doc, firstIssue(doc), files, List.of(log));
		doc.saveAs(uri("Copy.tracker"), Map.of(), null);

		assertEquals(1, folderFiles("Bugs.tracker").size(), "the original's folder is as it was");
		assertEquals(2, folderFiles("Copy.tracker").size());
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		EDocument copy = engine.open(uri("Copy.tracker"), Map.of(), null);
		assertArrayEquals(LOG, read(copy, log));
		assertArrayEquals(PNG, read(copy, (EDocumentAttachment) firstIssue(copy).eGet(screenshot)));
	}

	@Test
	void spi09_saveOnCarriesTheContent() throws Exception {
		EDocument doc = newDocumentWithScreenshot("Bugs.tracker");
		EDocumentAttachment pending = create(doc, LOG, "crash.log");
		set(doc, firstIssue(doc), files, List.of(pending));

		EDocument target = doc.saveOn(uri("Moved.tracker"), Map.of(), null);
		assertEquals(2, folderFiles("Moved.tracker").size());
		assertArrayEquals(LOG, read(target, pending));
		assertEquals(1, folderFiles("Bugs.tracker").size(), "the original is unchanged");
	}

	@Test
	void fs04_inlineExportWritesDataUrisThatBecomeReferencesOnSave() throws Exception {
		EDocument doc = newDocumentWithScreenshot("Bugs.tracker");
		EDocumentAttachment value = (EDocumentAttachment) firstIssue(doc).eGet(screenshot);
		EDocument exported = doc.saveOn(uri("Export.xmi"),
				Map.of(XmiDocumentEngine.OPTION_INLINE_ATTACHMENTS, true), null);

		String xmi = Files.readString(dir.resolve("Export.xmi"));
		assertTrue(xmi.contains("screenshot=\"data:image/png;name=crash.png;base64,"), xmi);
		assertFalse(Files.exists(folder("Export.xmi")), "the file is self-contained");
		assertArrayEquals(PNG, read(exported, value));
		exported.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument reopened = engine.open(uri("Export.xmi"), Map.of(), null);
		EDocumentAttachment read = (EDocumentAttachment) firstIssue(reopened).eGet(screenshot);
		assertEquals(value, read);
		assertTrue(reopened.getAttachments().contains(read));
		assertArrayEquals(PNG, read(reopened, read));
		reopened.save(Map.of(), null);
		assertTrue(Files.readString(dir.resolve("Export.xmi")).contains("screenshot=\"" + value + "\""));
		assertEquals(List.of(value.getDigest()), folderFiles("Export.xmi"));
	}

	@Test
	void fs04_inlineSaveAsKeepsTheContentReadable() throws Exception {
		EDocument doc = newDocumentWithScreenshot("Bugs.tracker");
		EDocumentAttachment value = (EDocumentAttachment) firstIssue(doc).eGet(screenshot);
		doc.saveAs(uri("Export.xmi"), Map.of(XmiDocumentEngine.OPTION_INLINE_ATTACHMENTS, true), null);

		assertTrue(Files.readString(dir.resolve("Export.xmi")).contains("data:image/png"));
		assertFalse(Files.exists(folder("Export.xmi")));
		assertArrayEquals(PNG, read(doc, value));
		doc.save(Map.of(), null);
		assertEquals(List.of(value.getDigest()), folderFiles("Export.xmi"));
	}

	@Test
	void spi01_theNamespaceHidesTheFolder() throws Exception {
		newDocumentWithScreenshot("Bugs.tracker");
		List<URI> children = engine.getNamespace().getChildren(URI.createFileURI(dir.toString()));
		assertEquals(List.of(uri("Bugs.tracker")), children);
	}

	@Test
	void fs03_partitionedDocumentsKeepContentBesideThePartitionFolder() throws Exception {
		EDocument doc = partitionedEngine.create(uri("Big.tracker"), newTracker("Crash", "Hang"), Map.of(), null);
		assertTrue(Files.isDirectory(dir.resolve("Big.tracker.partitions")));
		EDocumentAttachment value = create(doc, PNG, "crash.png");
		set(doc, firstIssue(doc), screenshot, value);
		doc.save(Map.of(), null);
		assertEquals(List.of(value.getDigest()), folderFiles("Big.tracker"));
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);

		EDocument reopened = partitionedEngine.open(uri("Big.tracker"), Map.of(), null);
		assertArrayEquals(PNG, read(reopened, (EDocumentAttachment) firstIssue(reopened).eGet(screenshot)));
		reopened.saveAs(uri("Small.tracker"), Map.of(XmiDocumentEngine.OPTION_PARTITIONED, false), null);
		assertEquals(List.of(value.getDigest()), folderFiles("Small.tracker"));
	}

	@Test
	void fs04_dataValuesInAPartitionBecomeReferencesOnTheNextSave() throws Exception {
		EDocument doc = partitionedEngine.create(uri("Big.tracker"), newTracker("Crash", "Hang"), Map.of(), null);
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		// Another tool wrote a value in the data: form into the first issue's partition.
		Path partition;
		try (Stream<Path> all = Files.walk(dir.resolve("Big.tracker.partitions"))) {
			partition = all.filter(p -> {
				try {
					return Files.isRegularFile(p) && Files.readString(p).contains("title=\"Crash\"");
				} catch (IOException e) {
					return false;
				}
			}).findFirst().orElseThrow();
		}
		String data = new EDocumentAttachment("00".repeat(32), 1, "text/plain", null).toDataUri(LOG)
				.replace("data:text/plain;", "data:text/plain;name=crash.log;");
		Files.writeString(partition, Files.readString(partition).replace("title=\"Crash\"",
				"title=\"Crash\" screenshot=\"" + data + "\""));

		EDocument reopened = partitionedEngine.open(uri("Big.tracker"), Map.of(), null);
		EDocumentAttachment value = (EDocumentAttachment) firstIssue(reopened).eGet(screenshot);
		assertArrayEquals(LOG, read(reopened, value));
		assertFalse(reopened.isSaveNeeded());
		reopened.save(Map.of(), null);

		assertEquals(List.of(value.getDigest()), folderFiles("Big.tracker"));
		assertTrue(Files.readString(partition).contains("screenshot=\"" + value + "\""), Files.readString(partition));
	}
}
