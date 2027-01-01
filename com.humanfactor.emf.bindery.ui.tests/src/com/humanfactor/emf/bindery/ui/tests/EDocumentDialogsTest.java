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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.ILogListener;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Platform;
import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.accessibility.ACC;
import org.eclipse.swt.accessibility.Accessible;
import org.eclipse.swt.accessibility.AccessibleEvent;
import org.eclipse.swt.accessibility.AccessibleListener;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.Tree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer.Answer;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Purpose;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Request;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentLocationDialog;

/**
 * The dialog versions of the prompts (01-base-spi.md, Prompts), driven through their widgets. They need a
 * display: CI runs them under Xvfb on Linux.
 */
class EDocumentDialogsTest {

	@TempDir
	Path dir;
	Display display;
	Shell parent;
	EDocumentEngines engines;
	XmiDocumentEngine xmi;
	DialogDriver driver;

	@BeforeEach
	void setUp() throws java.io.IOException {
		// The tree lists folders by their long names; on Windows the temp folder can be given by its
		// 8.3 short name (C:\Users\RUNNER~1\...), which the tree would never find.
		dir = dir.toRealPath();
		EDocumentActionsTest.registerTestModel();
		display = Display.getDefault();
		parent = new Shell(display);
		driver = new DialogDriver(display, parent);
		engines = new EDocumentEngines();
		xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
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

	EDocumentLocationDialog open(Request request, URI initialSelection) {
		EDocumentLocationDialog dialog = new EDocumentLocationDialog(parent, request);
		dialog.setBlockOnOpen(false);
		if (initialSelection != null) {
			dialog.setInitialSelection(initialSelection);
		}
		dialog.open();
		return dialog;
	}

	/** @return the control of {@code dialog} with the {@link EDocumentLocationDialog#CONTROL_ID} {@code id} */
	static <T extends Control> T control(Composite root, String id, Class<T> type) {
		for (Control child : root.getChildren()) {
			if (id.equals(child.getData(EDocumentLocationDialog.CONTROL_ID))) {
				return type.cast(child);
			}
			if (child instanceof Composite composite) {
				T found = control(composite, id, type);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}

	static Button button(Composite root, String text) {
		for (Control child : root.getChildren()) {
			if (child instanceof Button button && text.equals(button.getText())) {
				return button;
			}
			if (child instanceof Composite composite) {
				Button found = button(composite, text);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}

	static void press(Button button) {
		button.notifyListeners(SWT.Selection, new Event());
	}

	@Test
	void spi01_openChoosesTheSelectedDocument() throws Exception {
		newDocument("Note.xmi");
		EDocumentLocationDialog dialog = open(new Request(Purpose.OPEN, null, List.of(xmi)), uri("Note.xmi"));
		Button open = button(dialog.getShell(), "Open");
		assertNotNull(open, "the button is the action's verb");
		assertTrue(open.isEnabled());
		assertNull(control(dialog.getShell(), EDocumentLocationDialog.NAME_ID, Text.class), "Open asks no name");
		assertNull(control(dialog.getShell(), EDocumentLocationDialog.ENGINE_ID, Combo.class), "one engine");
		press(open);
		assertEquals(uri("Note.xmi"), dialog.getResult());
	}

	@Test
	void openNeedsADocumentNotAFolder() {
		EDocumentLocationDialog dialog = open(new Request(Purpose.OPEN, null, List.of(xmi)),
				URI.createFileURI(dir.toString()));
		assertFalse(button(dialog.getShell(), "Open").isEnabled());
		press(button(dialog.getShell(), IDialogConstants.CANCEL_LABEL));
		assertNull(dialog.getResult());
	}

	@Test
	void spi03_saveAsStartsInTheDocumentsFolderWithItsName() throws Exception {
		EDocument doc = newDocument("Note.xmi");
		EDocumentLocationDialog dialog = open(new Request(Purpose.SAVE_AS, doc, List.of(xmi)), null);
		Text name = control(dialog.getShell(), EDocumentLocationDialog.NAME_ID, Text.class);
		assertEquals("Note.xmi", name.getText());
		Button save = button(dialog.getShell(), "Save");
		assertTrue(save.isEnabled(), "the folder is selected, so the name is enough");

		name.setText("a/b.xmi");
		assertFalse(save.isEnabled(), "a name can't contain a slash");
		name.setText("");
		assertFalse(save.isEnabled());
		name.setText("Copy.xmi");
		press(save);
		assertEquals(uri("Copy.xmi"), dialog.getResult());
	}

	@Test
	void spi09_saveOnWithNoOtherEngineCannotBeChosen() throws Exception {
		EDocument doc = newDocument("Note.xmi");
		EDocumentLocationDialog dialog = open(new Request(Purpose.SAVE_ON, doc, List.of()), null);
		assertFalse(button(dialog.getShell(), "Save").isEnabled());
		assertEquals("No other engine is configured.", dialog.getMessage());
		dialog.close();
	}

	@Test
	void spi10_severalEnginesAreOfferedToChooseFrom() {
		XmiDocumentEngine other = new XmiDocumentEngine(() -> engines);
		EDocumentLocationDialog dialog = open(new Request(Purpose.OPEN_FROM, null, List.of(xmi, other)), null);
		Combo engine = control(dialog.getShell(), EDocumentLocationDialog.ENGINE_ID, Combo.class);
		assertEquals(2, engine.getItemCount());
		dialog.close();
	}

	@Test
	void spi01_screenReadersHearWhatEachControlIs() {
		EDocumentLocationDialog dialog = open(new Request(Purpose.NEW, null, List.of(xmi, new XmiDocumentEngine(() -> engines))), null);
		assertEquals("Engine", accessibleName(control(dialog.getShell(), EDocumentLocationDialog.ENGINE_ID, Combo.class), ACC.CHILDID_SELF));
		Tree tree = control(dialog.getShell(), EDocumentLocationDialog.TREE_ID, Tree.class);
		assertEquals("Documents", accessibleName(tree, ACC.CHILDID_SELF));
		assertNull(accessibleName(tree, 0), "an item has its own text");
		assertEquals("Name", accessibleName(control(dialog.getShell(), EDocumentLocationDialog.NAME_ID, Text.class), ACC.CHILDID_SELF));
		dialog.close();
	}

	@Test
	void spi01_theDialogSpeaksGerman() throws Exception {
		EDocument doc = newDocument("Note.xmi");
		Locale before = Locale.getDefault();
		Locale.setDefault(Locale.GERMANY);
		try {
			EDocumentLocationDialog dialog = open(new Request(Purpose.SAVE_AS, doc, List.of(xmi)), null);
			assertEquals("Speichern unter", dialog.getShell().getText());
			assertEquals("Note hier speichern.", dialog.getMessage());
			assertNotNull(button(dialog.getShell(), "Speichern"));
			assertNotNull(button(dialog.getShell(), "Abbrechen"));
			assertEquals("Dokumente", accessibleName(control(dialog.getShell(), EDocumentLocationDialog.TREE_ID, Tree.class), ACC.CHILDID_SELF));
			control(dialog.getShell(), EDocumentLocationDialog.NAME_ID, Text.class).setText("a/b");
			assertEquals("Ein Name darf keinen Schrägstrich enthalten.", dialog.getMessage());
			dialog.close();
		} finally {
			Locale.setDefault(before);
		}
	}

	@Test
	void theGermanTextsAreCompleteAndFillInTheSameValues() throws Exception {
		Properties english = texts("messages.properties");
		Properties german = texts("messages_de.properties");
		assertEquals(new TreeSet<>(english.keySet()), new TreeSet<>(german.keySet()));
		for (String key : english.stringPropertyNames()) {
			assertEquals(placeholders(english.getProperty(key)), placeholders(german.getProperty(key)), key);
		}
	}

	private static Properties texts(String file) throws java.io.IOException {
		Properties texts = new Properties();
		try (Reader in = new InputStreamReader(EDocumentLocationDialog.class.getResourceAsStream(file), StandardCharsets.UTF_8)) {
			texts.load(in);
		}
		return texts;
	}

	private static List<String> placeholders(String text) {
		return Pattern.compile("\\{\\w+}").matcher(text).results().map(MatchResult::group).sorted().toList();
	}

	/** SWT has no way to ask a control for its name, so this asks the listeners that SWT would. */
	private static String accessibleName(Control control, int child) {
		try {
			Field field = Accessible.class.getDeclaredField("accessibleListeners");
			field.setAccessible(true);
			AccessibleEvent event = new AccessibleEvent(control.getAccessible());
			event.childID = child;
			for (Object listener : List.copyOf((Collection<?>) field.get(control.getAccessible()))) {
				((AccessibleListener) listener).getName(event);
			}
			return event.result;
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("This version of SWT keeps accessible listeners in another way", e);
		}
	}

	@Test
	void close_theQuestionNamesTheDocumentAndAnswersWithVerbs() throws Exception {
		EDocument doc = newDocument("Note.xmi");
		EDocumentCloseConfirmer confirmer = EDocumentDialogs.closeConfirmer(() -> parent);
		String[] question = new String[1];
		driver.when("Close", shell -> {
			question[0] = text(shell);
			press(button(shell, "Discard"));
		});
		assertEquals(Answer.DISCARD, confirmer.confirm(doc));
		assertTrue(question[0].contains("Save changes to Note before closing?"), question[0]);

		driver.when("Close", Shell::close);
		assertEquals(Answer.CANCEL, confirmer.confirm(doc), "closing the dialog cancels");
	}

	@Test
	void edoc801_leavingAFeatureBehindIsAskedWithAVerb() {
		com.humanfactor.emf.bindery.core.EDocumentDiagnostic warning = com.humanfactor.emf.bindery.core.EDocumentDiagnostic
				.of(EDocumentError.FEATURE_NOT_CARRIED).document(URI.createURI("vellum://models.example.com/orders/orders"),
						"orders")
				.value("target", "XMI").value("feature", "version history").build();
		String[] question = new String[1];
		driver.when("Feature not carried", shell -> {
			question[0] = text(shell);
			press(button(shell, "Continue Without It"));
		});

		assertEquals(com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision.CONTINUE,
				EDocumentDialogs.warningHandler(() -> parent).handle(warning));
		assertTrue(question[0].contains("XMI can't keep the version history of orders."), question[0]);
	}

	@Test
	void edoc206_changesThatWerentCarriedSayWhyAndOfferTheCopyReadOnly() {
		com.humanfactor.emf.bindery.core.EDocumentDiagnostic warning = com.humanfactor.emf.bindery.core.EDocumentDiagnostic
				.of(EDocumentError.CHANGES_NOT_CARRIED).document(URI.createURI("vellum://models.example.com/orders/orders"),
						"orders")
				.value("to", "2.0.0").value("detail", "they conflict with changes committed before the upgrade").build();
		String[] question = new String[1];
		driver.when("Changes not carried", shell -> {
			question[0] = text(shell);
			press(button(shell, "Open Read-Only"));
		});

		assertEquals(com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision.CONTINUE,
				EDocumentDialogs.warningHandler(() -> parent).handle(warning));
		assertTrue(question[0].contains("Your uncommitted changes to orders can't move to version 2.0.0 of its metamodel:"
				+ " they conflict with changes committed before the upgrade."), question[0]);
	}

	@Test
	void spi07_errorsShowTheCatalogMessageWithDetailsBelow() {
		EDocumentException failure = assertThrowsReadOnly();
		IStatus status = EDocumentDialogs.status(failure);
		assertEquals(failure.getMessage(), status.getMessage());
		String details = String.join("\n", java.util.Arrays.stream(status.getChildren()).map(IStatus::getMessage).toList());
		assertTrue(details.contains("Document: " + uri("Note.xmi")), details);
		assertTrue(details.contains("Code: EDOC-402"), details);
	}

	@Test
	void spi07_errorsShownAreWrittenToTheErrorLogWithTheirCode() {
		EDocumentException failure = assertThrowsReadOnly();
		List<IStatus> logged = new ArrayList<>();
		ILogListener listener = (status, plugin) -> logged.add(status);
		Platform.addLogListener(listener);
		try {
			driver.press(EDocumentError.READ_ONLY.getCatalogName(), IDialogConstants.OK_LABEL);
			EDocumentDialogs.showError(parent, failure);
		} finally {
			Platform.removeLogListener(listener);
		}
		IStatus status = logged.stream().filter(each -> each.getMessage().startsWith("EDOC-402 ")).findFirst()
				.orElseThrow(() -> new AssertionError("nothing about EDOC-402 in the Error Log: " + logged));
		assertEquals(IStatus.ERROR, status.getSeverity());
		assertEquals("EDOC-402 " + failure.getMessage(), status.getMessage());
		String details = String.join("\n", java.util.Arrays.stream(status.getChildren()).map(IStatus::getMessage).toList());
		assertTrue(details.contains("Document: " + uri("Note.xmi")), details);
	}

	EDocumentException assertThrowsReadOnly() {
		try {
			newDocument("Note.xmi").close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
			xmi.open(uri("Note.xmi"), Map.of(EDocument.OPTION_READ_ONLY, true), null).save(Map.of(), null);
		} catch (EDocumentException e) {
			assertEquals(EDocumentError.READ_ONLY, e.getError());
			return e;
		}
		throw new AssertionError("Save of a read-only document did not fail");
	}

	/** @return the text of every label in {@code root} */
	static String text(Composite root) {
		StringBuilder text = new StringBuilder();
		for (Control child : root.getChildren()) {
			if (child instanceof org.eclipse.swt.widgets.Label label) {
				text.append(label.getText()).append('\n');
			} else if (child instanceof Composite composite) {
				text.append(text(composite));
			}
		}
		return text.toString();
	}
}
