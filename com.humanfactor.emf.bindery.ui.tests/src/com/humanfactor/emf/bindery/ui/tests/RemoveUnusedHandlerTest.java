/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.internal.RemoveUnusedHandler;

/** The Remove Unused Attachments command (FS-04, Removing unused content). */
class RemoveUnusedHandlerTest {

	static final String TITLE = "Remove Unused Attachments";

	@TempDir
	Path dir;
	XmiDocumentEngine xmi;
	Shell parent;
	DialogDriver driver;

	@BeforeEach
	void setUp() {
		EDocumentActionsTest.registerTestModel();
		EDocumentEngines engines = new EDocumentEngines();
		xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
		parent = new Shell(Display.getDefault());
		driver = new DialogDriver(Display.getDefault(), parent);
	}

	@AfterEach
	void tearDown() {
		driver.stop();
		parent.dispose();
	}

	/** A saved note whose attachment folder holds content that no value uses. */
	EDocument noteWithUnusedContent() throws Exception {
		URI uri = URI.createFileURI(dir.resolve("Note.xmi").toString());
		EDocument document = xmi.create(uri, EDocumentActionsTest.newNote("Hello"), Map.of(), null);
		Path folder = Files.createDirectories(dir.resolve("Note.xmi.attachments"));
		Files.writeString(folder.resolve("ab".repeat(32)), "unused content");
		return document;
	}

	@Test
	void fs04_enabledForAnEditorWhoseEngineOffersIt() throws Exception {
		EDocumentEditorsTest.FakeEditor editor = new EDocumentEditorsTest.FakeEditor();
		assertNull(RemoveUnusedHandler.document(editor));
		EDocument document = noteWithUnusedContent();
		editor.setDocument(document);
		assertSame(document, RemoveUnusedHandler.document(editor));
		document.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		assertNull(RemoveUnusedHandler.document(editor), "closed");
	}

	@Test
	void fs04_removesAfterTheUserAgreesAndSaysWhatWasRemoved() throws Exception {
		EDocument document = noteWithUnusedContent();
		driver.press(TITLE, "Cancel");
		assertNull(RemoveUnusedHandler.remove(document, parent));
		assertTrue(Files.exists(dir.resolve("Note.xmi.attachments").resolve("ab".repeat(32))));

		driver.press(TITLE, "Remove");
		assertEquals("Removed 1 unused attachment (14 bytes) from Note.", RemoveUnusedHandler.remove(document, parent));
		assertFalse(Files.exists(dir.resolve("Note.xmi.attachments").resolve("ab".repeat(32))));

		driver.press(TITLE, "Remove");
		assertEquals("Note has no unused attachments.", RemoveUnusedHandler.remove(document, parent));
	}

	@Test
	void fs04_aDocumentWithUnsavedChangesIsSavedFirst() throws Exception {
		EDocument document = noteWithUnusedContent();
		EDocumentActionsTest.edit(document, "Changed");
		driver.press(TITLE, "OK");
		assertNull(RemoveUnusedHandler.remove(document, parent));
		assertTrue(Files.exists(dir.resolve("Note.xmi.attachments").resolve("ab".repeat(32))));
		assertEquals("Save Note first, then remove its unused attachments.", RemoveUnusedHandler.saveFirst(document));
	}

	@Test
	void fs04_sizesReadAsPeopleWriteThem() {
		assertEquals("2.0 KB", RemoveUnusedHandler.size(2048));
		assertEquals("1.5 MB", RemoveUnusedHandler.size(1536L * 1024));
		assertEquals("1 byte", RemoveUnusedHandler.size(1));
	}
}
