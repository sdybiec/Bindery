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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentActions;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer.Answer;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Purpose;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Request;

/** The generated editor's document actions (01-base-spi.md, Edit and editor code generation; Prompts). */
class EDocumentActionsTest {

	static final String NS_URI = "http://bindery.test/notes/1.0.0";
	static EClass note;
	static EAttribute text;

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine xmi;
	/** What the chooser answers next; {@code null} cancels. */
	URI answer;
	final List<Request> requests = new ArrayList<>();
	/** What the confirmer answers. */
	Answer confirmation = Answer.CANCEL;
	final List<EDocument> confirmed = new ArrayList<>();
	EDocumentActions actions;

	@BeforeAll
	static void registerTestModel() {
		if (note != null) {
			return;
		}
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName("notes");
		pkg.setNsPrefix("notes");
		pkg.setNsURI(NS_URI);
		note = f.createEClass();
		note.setName("Note");
		text = f.createEAttribute();
		text.setName("text");
		text.setEType(EcorePackage.Literals.ESTRING);
		note.getEStructuralFeatures().add(text);
		pkg.getEClassifiers().add(note);
		EPackage.Registry.INSTANCE.put(NS_URI, pkg);
	}

	@BeforeEach
	void setUp() {
		engines = new EDocumentEngines();
		xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
		actions = new EDocumentActions(engines, xmi, request -> {
			requests.add(request);
			return answer;
		}, document -> {
			confirmed.add(document);
			return confirmation;
		}, Map.of());
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	static EObject newNote(String value) {
		EObject root = EcoreUtil.create(note);
		root.eSet(text, value);
		return root;
	}

	static void edit(EDocument doc, String value) {
		doc.getCommandStack().execute(SetCommand.create(doc.getEditingDomain(), doc.getRoot(), text, value));
	}

	EDocument newDocument(String file, String value) throws EDocumentException {
		answer = uri(file);
		return actions.newDocument(newNote(value), null);
	}

	@Test
	void spi03_newCreatesWhereTheChooserSays() throws Exception {
		EDocument doc = newDocument("Note.xmi", "Hello");
		assertEquals(uri("Note.xmi"), doc.getURI());
		assertTrue(Files.exists(dir.resolve("Note.xmi")));
		assertEquals(Purpose.NEW, requests.get(0).purpose());
		assertNull(requests.get(0).document());
		assertEquals(List.of(xmi), requests.get(0).engines());
	}

	@Test
	void cancellingTheChooserDoesNothing() throws Exception {
		answer = null;
		assertNull(actions.newDocument(newNote("Hello"), null));
		assertNull(actions.open(null));
		assertNull(actions.openFrom(null));
		try (var files = Files.list(dir)) {
			assertEquals(0, files.count());
		}

		EDocument doc = newDocument("Note.xmi", "Hello");
		answer = null;
		assertFalse(actions.saveAs(doc, null));
		assertNull(actions.saveOn(doc, null));
		assertEquals(uri("Note.xmi"), doc.getURI());
		assertTrue(doc.isOpen());
	}

	@Test
	void spi03_spi10_openAndOpenFrom() throws Exception {
		newDocument("Note.xmi", "Hello").close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		answer = uri("Note.xmi");
		EDocument opened = actions.open(null);
		assertEquals("Hello", opened.getRoot().eGet(text));
		assertSame(opened, actions.openFrom(null), "the open document (EDOC-105)");
		assertEquals(Purpose.OPEN, requests.get(1).purpose());
		assertEquals(Purpose.OPEN_FROM, requests.get(2).purpose());
		assertEquals(List.of(xmi), requests.get(2).engines(), "every configured engine");
	}

	@Test
	void spi03_saveAndSaveAs() throws Exception {
		EDocument doc = newDocument("Note.xmi", "Hello");
		edit(doc, "Edited");
		actions.save(doc, null);
		assertFalse(doc.isSaveNeeded());
		assertTrue(Files.readString(dir.resolve("Note.xmi")).contains("Edited"));

		answer = uri("Copy.xmi");
		assertTrue(actions.saveAs(doc, null));
		assertEquals(uri("Copy.xmi"), doc.getURI());
		Request request = requests.get(1);
		assertEquals(Purpose.SAVE_AS, request.purpose());
		assertSame(doc, request.document());
		assertEquals(List.of(xmi), request.engines(), "the document's own engine");
	}

	@Test
	void spi09_saveOnOffersTheOtherEnginesAndTheEditorGoesOnWithTheNewDocument() throws Exception {
		EDocument doc = newDocument("Note.xmi", "Hello");
		edit(doc, "Unsaved");
		answer = uri("Moved.xmi");
		EDocument moved = actions.saveOn(doc, null);

		assertNotNull(moved);
		assertEquals("Unsaved", moved.getRoot().eGet(text));
		assertFalse(doc.isOpen(), "the original closes");
		assertEquals(Purpose.SAVE_ON, requests.get(1).purpose());
		assertEquals(List.of(), requests.get(1).engines(), "XMI is the only engine, and the document's own");
	}

	@Test
	void close_withoutChangesDoesNotAsk() throws Exception {
		EDocument doc = newDocument("Note.xmi", "Hello");
		assertTrue(actions.close(doc, null));
		assertFalse(doc.isOpen());
		assertTrue(confirmed.isEmpty());
	}

	@Test
	void close_cancelKeepsTheDocumentOpenWithItsChanges() throws Exception {
		EDocument doc = newDocument("Note.xmi", "Hello");
		edit(doc, "Edited");
		confirmation = Answer.CANCEL;
		assertFalse(actions.close(doc, null));
		assertTrue(doc.isOpen());
		assertTrue(doc.isSaveNeeded());
		assertEquals(List.of(doc), confirmed);
	}

	@Test
	void close_saveWritesAndDiscardDoesNot() throws Exception {
		EDocument saved = newDocument("Saved.xmi", "Hello");
		edit(saved, "Edited");
		confirmation = Answer.SAVE;
		assertTrue(actions.close(saved, null));
		assertTrue(Files.readString(dir.resolve("Saved.xmi")).contains("Edited"));

		EDocument discarded = newDocument("Discarded.xmi", "Hello");
		edit(discarded, "Edited");
		confirmation = Answer.DISCARD;
		assertTrue(actions.close(discarded, null));
		assertFalse(discarded.isOpen());
		assertFalse(Files.readString(dir.resolve("Discarded.xmi")).contains("Edited"));
	}

	@Test
	void edoc402_failuresReachTheEditor() throws Exception {
		newDocument("Note.xmi", "Hello").close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		EDocument readOnly = xmi.open(uri("Note.xmi"), Map.of(EDocument.OPTION_READ_ONLY, true), null);
		EDocumentException e = assertThrows(EDocumentException.class, () -> actions.save(readOnly, null));
		assertEquals(EDocumentError.READ_ONLY, e.getError());
	}
}
