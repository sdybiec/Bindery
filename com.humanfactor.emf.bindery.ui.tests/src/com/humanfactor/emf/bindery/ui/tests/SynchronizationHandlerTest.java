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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Platform;
import org.eclipse.emf.common.util.URI;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.ui.internal.SynchronizationHandler;
import com.humanfactor.emf.bindery.ui.tests.EDocumentImagesTest.Synced;

/** The Commit, Update and Sync commands every engine with a server shares (OFF-01). */
class SynchronizationHandlerTest {

	static final String BUNDLE = "com.humanfactor.emf.bindery.ui";
	static final List<String> COMMANDS = List.of("commit", "update", "sync");

	final SynchronizationHandler commit = new SynchronizationHandler.Commit();
	final SynchronizationHandler update = new SynchronizationHandler.Update();
	final SynchronizationHandler sync = new SynchronizationHandler.Sync();
	final Synced synced = new Synced();
	final EDocumentEditorsTest.FakeEditor editor = new EDocumentEditorsTest.FakeEditor();
	Shell shell;

	@BeforeEach
	void setUp() {
		shell = new Shell(Display.getDefault());
		editor.setDocument(synced.document);
	}

	@AfterEach
	void tearDown() {
		shell.dispose();
	}

	@Test
	void off01_theCommandsHaveHandlersIconsAndPlacesInTheMenuAndToolbar() throws Exception {
		Map<String, Class<?>> handlers = Map.of("commit", SynchronizationHandler.Commit.class, "update",
				SynchronizationHandler.Update.class, "sync", SynchronizationHandler.Sync.class);
		for (String name : COMMANDS) {
			String id = BUNDLE + "." + name;
			assertNotNull(element("org.eclipse.ui.commands", "id", id), id);
			assertSame(handlers.get(name), element("org.eclipse.ui.handlers", "commandId", id)
					.createExecutableExtension("class").getClass());
			assertEquals("icons/" + name + ".png",
					element("org.eclipse.ui.commandImages", "commandId", id).getAttribute("icon"));
		}
	}

	private static IConfigurationElement element(String point, String attribute, String id) {
		return Arrays.stream(Platform.getExtensionRegistry().getConfigurationElementsFor(point))
				.filter(e -> id.equals(e.getAttribute(attribute))).findFirst().orElse(null);
	}

	@Test
	void off01_allThreeApplyToAWritableDocumentWithALocalCopy() {
		for (SynchronizationHandler handler : List.of(commit, update, sync)) {
			assertSame(synced.document, handler.document(editor));
			synced.readOnly = true;
			assertNull(handler.document(editor), "read-only");
			synced.readOnly = false;
			synced.open = false;
			assertNull(handler.document(editor), "closed");
			synced.open = true;
			assertNull(handler.document(null));
			assertNull(handler.document("not an editor"));
			assertNull(handler.document(new EDocumentEditorsTest.FakeEditor()), "no document");
		}
	}

	@Test
	void on09_onlyCommitAppliesToADocumentWithoutALocalCopy() {
		synced.localCopy = false;
		assertSame(synced.document, commit.document(editor));
		assertNull(update.document(editor));
		assertNull(sync.document(editor));
	}

	@Test
	void off01_noneApplyWhereTheEngineHasNoServer() {
		EDocument local = (EDocument) java.lang.reflect.Proxy.newProxyInstance(EDocument.class.getClassLoader(),
				new Class<?>[] { EDocument.class }, (proxy, method, args) -> method.getReturnType() == boolean.class
						? (Object) "isOpen".equals(method.getName())
						: null);
		editor.setDocument(local);
		for (SynchronizationHandler handler : List.of(commit, update, sync)) {
			assertNull(handler.document(editor));
		}
	}

	@Test
	void off01_commitDoesNothingWithNothingToSaveOrSend() throws Exception {
		commit.run(synced.document, shell);
		assertEquals(List.of(), synced.ran);
		synced.states.add("isCommitNeeded");
		run(commit, "Commit", "", "Commit");
		assertEquals(List.of("commit"), synced.ran, "saved changes the server hasn't received");
		synced.states.clear();
		synced.saveNeeded = true;
		run(commit, "Commit", "", "Commit");
		assertEquals(List.of("commit", "commit"), synced.ran, "unsaved changes");
	}

	@Test
	void off01_updateAndSyncRunTheirActionAndPassFailuresOn() throws Exception {
		update.run(synced.document, shell);
		sync.run(synced.document, shell);
		assertEquals(List.of("update", "sync"), synced.ran);

		synced.failure = EDocumentDiagnostic.of(EDocumentError.MERGE_NEEDED).document(URI.createURI("synced:Orders"), "Orders")
				.toException();
		assertSame(synced.failure, assertThrows(EDocumentException.class, () -> update.run(synced.document, shell)));
		assertSame(synced.failure, assertThrows(EDocumentException.class, () -> sync.run(synced.document, shell)));
	}

	@Test
	void on06_commitAndSyncRecordTheCommentTheUserGives() throws Exception {
		synced.states.add("isCommitNeeded");
		run(commit, "Commit", " Added the order ", "Commit");
		run(sync, "Sync", "Renamed it", "Sync");
		run(commit, "Commit", " ", "Commit");
		assertEquals(List.of("commit", "sync", "commit"), synced.ran);
		assertEquals(Arrays.asList("Added the order", "Renamed it", null), synced.comments,
				"without a comment, the document's own default applies");
	}

	@Test
	void on06_cancelCommitsNothing() throws Exception {
		synced.states.add("isCommitNeeded");
		run(commit, "Commit", "Not yet", "Cancel");
		run(sync, "Sync", "Not yet", "Cancel");
		assertEquals(List.of(), synced.ran);
	}

	@Test
	void on06_theCommentOfAFailedCommitIsOfferedAgain() throws Exception {
		synced.states.add("isCommitNeeded");
		synced.failure = EDocumentDiagnostic.of(EDocumentError.MERGE_NEEDED).document(URI.createURI("synced:Orders"), "Orders")
				.toException();
		assertThrows(EDocumentException.class, () -> run(commit, "Commit", "Added the order", "Commit"));
		synced.failure = null;
		run(sync, "Sync", null, "Sync");
		assertEquals(List.of("Added the order", "Added the order"), synced.comments);

		run(commit, "Commit", null, "Commit");
		assertNull(synced.comments.get(2), "a comment that was used isn't offered again");
	}

	/** Runs the command and answers its dialog: types {@code comment}, unless null, and presses {@code button}. */
	private void run(SynchronizationHandler command, String title, String comment, String button)
			throws EDocumentException {
		DialogDriver driver = new DialogDriver(shell.getDisplay(), shell);
		driver.when(title, dialog -> {
			if (comment != null) {
				text(dialog).setText(comment);
			}
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(dialog, button));
		});
		try {
			command.run(synced.document, shell);
		} finally {
			driver.stop();
		}
	}

	private static Text text(Composite parent) {
		for (Control child : parent.getChildren()) {
			Text found = child instanceof Text text ? text : child instanceof Composite composite ? text(composite) : null;
			if (found != null) {
				return found;
			}
		}
		return null;
	}
}
