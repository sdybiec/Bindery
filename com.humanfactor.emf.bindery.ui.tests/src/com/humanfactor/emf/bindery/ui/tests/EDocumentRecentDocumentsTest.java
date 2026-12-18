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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer.Answer;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentEditorSupport;
import com.humanfactor.emf.bindery.ui.EDocumentEditors;
import com.humanfactor.emf.bindery.ui.EDocumentRecentDocuments;
import com.humanfactor.emf.bindery.ui.EDocumentRecentDocuments.Entry;
import com.humanfactor.emf.bindery.ui.internal.RecentDocumentsMenu;

/** The File menu's recent documents (01-base-spi.md, Recent documents). */
class EDocumentRecentDocumentsTest {

	/** Keeps the saved text in a field. */
	static final class TextStore implements EDocumentRecentDocuments.Store {
		String text;

		@Override
		public String load() {
			return text;
		}

		@Override
		public void save(String saved) {
			text = saved;
		}
	}

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine xmi;
	final TextStore store = new TextStore();
	EDocumentRecentDocuments recent;
	final List<EDocumentException> errors = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		dir = dir.toRealPath();
		EDocumentActionsTest.registerTestModel();
		engines = new EDocumentEngines();
		xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
		recent = new EDocumentRecentDocuments(store);
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	void create(String file) throws EDocumentException {
		xmi.create(uri(file), EDocumentActionsTest.newNote(file), Map.of(), null)
				.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
	}

	List<URI> uris() {
		return recent.getEntries().stream().map(Entry::uri).toList();
	}

	@Test
	void keepsTenMostRecentFirstAcrossSessions() {
		for (int i = 1; i <= 12; i++) {
			recent.add(URI.createURI("vellum:Doc" + i), "Doc " + i);
		}
		recent.add(URI.createURI("vellum:Doc5"), "Doc\t5\nrenamed");
		assertEquals(EDocumentRecentDocuments.MAX_ENTRIES, recent.getEntries().size());
		assertEquals(new Entry(URI.createURI("vellum:Doc5"), "Doc 5 renamed"), recent.getEntries().get(0));
		assertEquals(URI.createURI("vellum:Doc12"), recent.getEntries().get(1).uri());
		assertEquals(URI.createURI("vellum:Doc3"), recent.getEntries().get(9).uri());

		EDocumentRecentDocuments nextSession = new EDocumentRecentDocuments(store);
		assertEquals(recent.getEntries(), nextSession.getEntries());

		nextSession.remove(URI.createURI("vellum:Doc5"));
		assertEquals(9, new EDocumentRecentDocuments(store).getEntries().size());
	}

	@Test
	void menuLabelsAreNumberedOneToNineThenZero() {
		Entry entry = new Entry(URI.createURI("vellum:A"), "Research & Development");
		assertEquals("&1 Research && Development", RecentDocumentsMenu.label(0, entry));
		assertEquals("&9 Research && Development", RecentDocumentsMenu.label(8, entry));
		assertEquals("&0 Research && Development", RecentDocumentsMenu.label(9, entry));
	}

	@Test
	void editorsListTheDocumentsTheyOpenAndSave() throws Exception {
		create("First.xmi");
		create("Second.xmi");
		EDocumentEditorSupport support = new EDocumentEditorSupport(engines, request -> uri("Copy.xmi"),
				document -> Answer.DISCARD, Map.of(), errors::add, () -> false);
		support.setRecentDocuments(recent);
		support.open(new EDocumentEditorInput(uri("First.xmi")));
		assertEquals(List.of(uri("First.xmi")), uris());

		EDocumentEditorSupport other = new EDocumentEditorSupport(engines, request -> null,
				document -> Answer.DISCARD, Map.of(), errors::add, () -> false);
		other.setRecentDocuments(recent);
		other.open(new EDocumentEditorInput(uri("Second.xmi")));
		assertEquals(List.of(uri("Second.xmi"), uri("First.xmi")), uris());

		EDocumentActionsTest.edit(support.getDocument(), "Changed");
		assertTrue(support.save(new NullProgressMonitor()));
		assertEquals(List.of(uri("First.xmi"), uri("Second.xmi")), uris());

		assertTrue(support.saveAs());
		assertEquals(List.of(uri("Copy.xmi"), uri("First.xmi"), uri("Second.xmi")), uris(),
				"Save As... adds the new URI; the old one stays");
		assertEquals("Copy", recent.getEntries().get(0).displayName());
		support.dispose();
		other.dispose();
		assertEquals(List.of(), errors);
	}

	@Test
	void choosingAnEntryOpensItInTheEditorForItsContentType() throws Exception {
		create("Note.xmi");
		recent.add(uri("Note.xmi"), "Note");
		EDocumentEditors editors = new EDocumentEditors();
		editors.register(EDocumentActionsTest.NS_URI, "notes.editor");
		List<String> opened = new ArrayList<>();
		EDocument document = RecentDocumentsMenu.open(recent.getEntries().get(0), engines, Map.of(), editors,
				recent, uri -> false, (doc, editorId) -> opened.add(editorId + " " + doc.getDisplayName()),
				doc -> opened.add("no editor"), errors::add);
		assertNotNull(document);
		assertEquals(List.of("notes.editor Note"), opened);
		assertEquals(List.of(), errors);
	}

	@Test
	void edoc105_anOpenDocumentActivatesItsEditor() throws Exception {
		recent.add(uri("Note.xmi"), "Note");
		List<URI> activated = new ArrayList<>();
		assertNull(RecentDocumentsMenu.open(recent.getEntries().get(0), engines, Map.of(), new EDocumentEditors(),
				recent, uri -> activated.add(uri), (doc, editorId) -> {
					throw new AssertionError("no second editor");
				}, doc -> {
				}, errors::add));
		assertEquals(List.of(uri("Note.xmi")), activated);
	}

	@Test
	void edoc101_aMissingDocumentIsReportedAndLeavesTheList() throws Exception {
		recent.add(uri("Missing.xmi"), "Missing");
		recent.add(URI.createURI("nothing:Doc"), "Doc");
		assertNull(RecentDocumentsMenu.open(recent.getEntries().get(1), engines, Map.of(), new EDocumentEditors(),
				recent, uri -> false, (doc, editorId) -> {
				}, doc -> {
				}, errors::add));
		assertEquals(EDocumentError.NOT_FOUND, errors.get(0).getError());
		assertEquals(List.of(URI.createURI("nothing:Doc")), uris());

		// Other failures, such as no engine for the scheme (EDOC-104), keep the entry.
		RecentDocumentsMenu.open(recent.getEntries().get(0), engines, Map.of(), new EDocumentEditors(), recent,
				uri -> false, (doc, editorId) -> {
				}, doc -> {
				}, errors::add);
		assertEquals(EDocumentError.NO_ENGINE_FOR_SCHEME, errors.get(1).getError());
		assertSame(1, uris().size());
	}
}
