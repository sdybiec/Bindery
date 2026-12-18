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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.ui.URIEditorInput;
import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.eclipse.ui.ISaveablePart2;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer.Answer;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentEditorSupport;

/** The document side of a generated editor (01-base-spi.md, Editors; 02-engines.md, Closing with unsaved changes). */
class EDocumentEditorSupportTest {

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine xmi;
	URI answer;
	Answer confirmation = Answer.CANCEL;
	boolean closing;
	final List<EDocumentException> errors = new ArrayList<>();
	int dirtyChanges;
	int commands;
	EDocumentEditorSupport support;

	@BeforeEach
	void setUp() throws Exception {
		dir = dir.toRealPath();
		EDocumentActionsTest.registerTestModel();
		engines = new EDocumentEngines();
		xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
		support = new EDocumentEditorSupport(engines, request -> answer, document -> confirmation, Map.of(),
				errors::add, () -> closing);
		support.setListeners(event -> commands++, () -> dirtyChanges++);
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	EDocument create(String file, String value) throws EDocumentException {
		EDocument doc = xmi.create(uri(file), EDocumentActionsTest.newNote(value), Map.of(), null);
		doc.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		return doc;
	}

	@Test
	void spi03_opensTheDocumentAnInputNames() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = support.open(new EDocumentEditorInput(uri("Note.xmi")));
		assertNotNull(doc);
		assertSame(doc, support.getDocument());
		assertEquals("Hello", doc.getRoot().eGet(EDocumentActionsTest.text));

		EDocumentEditorSupport files = new EDocumentEditorSupport(engines, request -> null, d -> Answer.CANCEL,
				Map.of(), errors::add, () -> false);
		assertEquals(uri("Note.xmi"), EDocumentEditorSupport.getURI(new URIEditorInput(uri("Note.xmi"))));
		files.dispose();
	}

	@Test
	void spi10_takesTheDocumentOpenFromOpened() throws Exception {
		create("Note.xmi", "Hello");
		EDocument open = xmi.open(uri("Note.xmi"), Map.of(), null);
		assertSame(open, support.open(new EDocumentEditorInput(open)));
	}

	@Test
	void edoc101_aDocumentThatCanNotOpenIsReported() {
		assertNull(support.open(new EDocumentEditorInput(uri("Missing.xmi"))));
		assertEquals(EDocumentError.NOT_FOUND, errors.get(0).getError());
	}

	@Test
	void spi06_theEditorHearsTheDocumentsCommandsAndDirtyState() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = support.open(new EDocumentEditorInput(uri("Note.xmi")));
		assertFalse(support.isDirty());
		EDocumentActionsTest.edit(doc, "Changed");
		assertTrue(support.isDirty());
		assertEquals(1, commands);
		assertTrue(dirtyChanges > 0, "the dirty marker is told");

		assertTrue(support.save(new NullProgressMonitor()));
		assertFalse(support.isDirty());
	}

	@Test
	void edoc402_aFailedSaveIsReportedAndCancelsClose() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = xmi.open(uri("Note.xmi"), Map.of(EDocument.OPTION_READ_ONLY, true), null);
		support.open(new EDocumentEditorInput(doc));
		NullProgressMonitor monitor = new NullProgressMonitor();
		assertFalse(support.save(monitor));
		assertTrue(monitor.isCanceled(), "the workbench keeps the editor open");
		assertEquals(EDocumentError.READ_ONLY, errors.get(0).getError());
	}

	@Test
	void closeAsksSaveDiscardOrCancel() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = support.open(new EDocumentEditorInput(uri("Note.xmi")));
		assertEquals(ISaveablePart2.NO, support.promptToSaveOnClose(), "nothing to ask about");

		EDocumentActionsTest.edit(doc, "Changed");
		confirmation = Answer.SAVE;
		assertEquals(ISaveablePart2.YES, support.promptToSaveOnClose());
		confirmation = Answer.DISCARD;
		assertEquals(ISaveablePart2.NO, support.promptToSaveOnClose());
		confirmation = Answer.CANCEL;
		assertEquals(ISaveablePart2.CANCEL, support.promptToSaveOnClose());
	}

	@Test
	void shutdownLeavesThePromptToTheWorkbenchsOneList() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = support.open(new EDocumentEditorInput(uri("Note.xmi")));
		EDocumentActionsTest.edit(doc, "Changed");
		closing = true;
		confirmation = Answer.SAVE;
		assertEquals(ISaveablePart2.DEFAULT, support.promptToSaveOnClose());
	}

	@Test
	void spi03_saveAsTakesTheChosenUri() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = support.open(new EDocumentEditorInput(uri("Note.xmi")));
		answer = null;
		assertFalse(support.saveAs(), "cancelled");
		answer = uri("Copy.xmi");
		assertTrue(support.saveAs());
		assertEquals(uri("Copy.xmi"), doc.getURI());
	}

	@Test
	void reopenDiscardsChangesAndMovesTheListeners() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = support.open(new EDocumentEditorInput(uri("Note.xmi")));
		EDocumentActionsTest.edit(doc, "Changed");

		EDocument reopened = support.reopen();
		assertNotSame(doc, reopened);
		assertFalse(doc.isOpen());
		assertSame(reopened, support.getDocument());
		assertEquals("Hello", reopened.getRoot().eGet(EDocumentActionsTest.text));

		commands = 0;
		EDocumentActionsTest.edit(reopened, "Again");
		assertEquals(1, commands);
	}

	@Test
	void spi09_theEditorGoesOnWithTheSavedOnDocument() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = support.open(new EDocumentEditorInput(uri("Note.xmi")));
		EDocument target = doc.saveOn(uri("Moved.xmi"), Map.of(), null);
		support.setDocument(target);
		assertSame(target, support.getDocument());
		commands = 0;
		EDocumentActionsTest.edit(target, "Changed");
		assertEquals(1, commands);
	}

	@Test
	void disposeClosesTheDocument() throws Exception {
		create("Note.xmi", "Hello");
		EDocument doc = support.open(new EDocumentEditorInput(uri("Note.xmi")));
		EDocumentActionsTest.edit(doc, "Changed");
		support.dispose();
		assertFalse(doc.isOpen());
		assertNull(support.getDocument());
		assertTrue(errors.isEmpty());
	}
}
