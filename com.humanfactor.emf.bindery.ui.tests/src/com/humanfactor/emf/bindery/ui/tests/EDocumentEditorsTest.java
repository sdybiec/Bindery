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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentActions;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentEditors;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer.Answer;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.internal.OpenFromHandler;
import com.humanfactor.emf.bindery.ui.internal.SaveOnHandler;

/**
 * The editor contract (01-base-spi.md, Editors) and the logic of the Save On... and Open From... commands
 * (SPI-09, SPI-10), without a workbench; and the warning dialog (03-errors.md, Answering warnings).
 */
class EDocumentEditorsTest {

	static final String EDITOR_ID = "com.humanfactor.emf.bindery.ui.tests.notesEditor";

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine xmi;
	URI answer;
	EDocumentActions actions;
	Shell parent;
	DialogDriver driver;

	/** An editor that only holds its document. */
	static final class FakeEditor implements EDocumentEditor {
		EDocument document;

		@Override
		public EDocument getDocument() {
			return document;
		}

		@Override
		public void setDocument(EDocument document) {
			this.document = document;
		}
	}

	@BeforeEach
	void setUp() {
		EDocumentActionsTest.registerTestModel();
		engines = new EDocumentEngines();
		xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
		actions = new EDocumentActions(engines, xmi, request -> answer, document -> Answer.CANCEL, Map.of());
		parent = new Shell(Display.getDefault());
		driver = new DialogDriver(Display.getDefault(), parent);
	}

	@AfterEach
	void tearDown() {
		driver.stop();
		parent.dispose();
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	EDocument newDocument(String file) throws EDocumentException {
		return xmi.create(uri(file), EDocumentActionsTest.newNote("Hello"), Map.of(), null);
	}

	@Test
	void spi09_saveOnSwitchesTheEditorToTheNewDocument() throws Exception {
		FakeEditor editor = new FakeEditor();
		EDocument original = newDocument("Note.xmi");
		editor.setDocument(original);

		answer = null;
		assertNull(SaveOnHandler.saveOn(editor, actions));
		assertSame(original, editor.getDocument(), "cancelled: the editor keeps its document");

		answer = uri("Moved.xmi");
		EDocument created = SaveOnHandler.saveOn(editor, actions);
		assertSame(created, editor.getDocument());
		assertEquals(uri("Moved.xmi"), editor.getDocument().getURI());
		assertFalse(original.isOpen());
	}

	@Test
	void spi10_openFromOpensTheEditorRegisteredForTheContentType() throws Exception {
		newDocument("Note.xmi").close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		EDocumentEditors editors = new EDocumentEditors();
		editors.register(EDocumentActionsTest.NS_URI, EDITOR_ID);
		List<String> opened = new ArrayList<>();
		answer = uri("Note.xmi");

		EDocument document = OpenFromHandler.openFrom(actions, editors,
				(doc, editorId) -> opened.add(editorId + " " + doc.getURI()), doc -> opened.add("no editor"));
		assertEquals(List.of(EDITOR_ID + " " + uri("Note.xmi")), opened);
		assertTrue(document.isOpen());
	}

	@Test
	void spi10_openFromWithNoEditorClosesTheDocumentAgain() throws Exception {
		newDocument("Note.xmi").close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		List<EDocument> withoutEditor = new ArrayList<>();
		answer = uri("Note.xmi");

		assertNull(OpenFromHandler.openFrom(actions, new EDocumentEditors(),
				(doc, editorId) -> { throw new AssertionError("no editor is registered"); }, withoutEditor::add));
		assertEquals(1, withoutEditor.size());
		assertFalse(withoutEditor.get(0).isOpen());
	}

	@Test
	void theExtensionPointNamesTheEditor() {
		assertEquals(EDITOR_ID, EDocumentEditors.getDefault().getEditorId(EDocumentActionsTest.NS_URI));
		assertNull(EDocumentEditors.getDefault().getEditorId("http://bindery.test/unknown/1.0.0"));
	}

	@Test
	void editorInputsAreEqualByUri() throws Exception {
		EDocument document = newDocument("Note.xmi");
		EDocumentEditorInput open = new EDocumentEditorInput(document);
		EDocumentEditorInput byUri = new EDocumentEditorInput(uri("Note.xmi"));
		assertEquals(open, byUri);
		assertEquals(open.hashCode(), byUri.hashCode());
		assertNotEquals(open, new EDocumentEditorInput(uri("Other.xmi")));
		assertEquals("Note", open.getName());
		assertEquals("Note", byUri.getName());
		assertSame(document, open.getAdapter(EDocument.class));
		assertNull(byUri.getAdapter(EDocument.class));
		assertTrue(open.exists());
	}

	@Test
	void edoc103_theWarningDialogReplacesOrCancels() throws Exception {
		newDocument("Taken.xmi");
		EDocumentWarningHandler handler = EDocumentDialogs.warningHandler(() -> parent);
		List<String> buttons = new ArrayList<>();

		String title = EDocumentError.ALREADY_EXISTS.getCatalogName();
		driver.when(title, shell -> {
			collect(shell, buttons);
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Cancel"));
		});
		EDocumentException e = assertThrows(EDocumentException.class, () -> xmi.create(uri("Taken.xmi"),
				EDocumentActionsTest.newNote("New"), Map.of(EDocument.OPTION_WARNING_HANDLER, handler), null));
		assertEquals(EDocumentError.ALREADY_EXISTS, e.getError());
		assertTrue(buttons.contains("Replace"), "the button that goes on is named for the action: " + buttons);

		driver.press(title, "Replace");
		EDocument replaced = xmi.create(uri("Taken.xmi"), EDocumentActionsTest.newNote("New"),
				Map.of(EDocument.OPTION_WARNING_HANDLER, handler), null);
		assertEquals("New", replaced.getRoot().eGet(EDocumentActionsTest.text));
	}

	@Test
	void theWarningHandlerAsksOnTheDisplayThreadFromAnyThread() throws Exception {
		EDocumentWarningHandler handler = EDocumentDialogs.warningHandler(() -> parent);
		Display display = Display.getDefault();
		Decision[] decision = new Decision[1];
		Thread worker = new Thread(() -> {
			try {
				decision[0] = handler.handle(com.humanfactor.emf.bindery.core.EDocumentDiagnostic
						.of(EDocumentError.ALREADY_EXISTS).document(uri("Note.xmi")).build());
			} finally {
				display.wake(); // the display thread may be asleep when the worker ends
			}
		});
		driver.press(EDocumentError.ALREADY_EXISTS.getCatalogName(), "Replace");
		worker.start();
		long deadline = System.currentTimeMillis() + DialogDriver.TIMEOUT_MILLIS;
		while (worker.isAlive() && System.currentTimeMillis() < deadline) {
			if (!display.readAndDispatch()) {
				// A wake() that lands between isAlive() and sleep() is lost on some platforms: never sleep
				// longer than a moment.
				display.timerExec(50, () -> {
				});
				display.sleep();
			}
		}
		worker.join(DialogDriver.TIMEOUT_MILLIS);
		assertEquals(Decision.CONTINUE, decision[0]);
	}

	static void collect(org.eclipse.swt.widgets.Composite root, List<String> buttons) {
		for (org.eclipse.swt.widgets.Control child : root.getChildren()) {
			if (child instanceof org.eclipse.swt.widgets.Button button) {
				buttons.add(button.getText());
			} else if (child instanceof org.eclipse.swt.widgets.Composite composite) {
				collect(composite, buttons);
			}
		}
	}
}
