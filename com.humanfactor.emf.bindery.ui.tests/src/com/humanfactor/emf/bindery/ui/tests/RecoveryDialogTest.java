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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.preferences.DefaultScope;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.emf.common.util.URI;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentRecoveryHandler;
import com.humanfactor.emf.bindery.core.EDocumentRecoveryHandler.Decision;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.internal.RecoveryFolder;
import com.humanfactor.emf.bindery.ui.internal.WorkbenchActions;

/** Edits left by a crash (EDOC-409) in the workbench: the question, and where they are kept. */
class RecoveryDialogTest {

	private static final String TITLE = "Unsaved edits found";

	private final IEclipsePreferences defaults = DefaultScope.INSTANCE.getNode(RecoveryFolder.PREFERENCES);
	private Shell parent;
	private DialogDriver driver;

	@BeforeEach
	void setUp() {
		parent = new Shell(Display.getDefault());
		driver = new DialogDriver(Display.getDefault(), parent);
	}

	@AfterEach
	void tearDown() {
		defaults.remove(RecoveryFolder.KEEP);
		defaults.remove(RecoveryFolder.FOLDER);
		driver.stop();
		parent.dispose();
	}

	private Decision ask() {
		EDocumentDiagnostic question = EDocumentDiagnostic.of(EDocumentError.UNSAVED_EDITS_FOUND)
				.document(URI.createURI("cdo://server/repo/Orders"), "Orders").engine("cdo").value("time", "10:32")
				.build();
		assertEquals("Orders has edits from 10:32 that were never saved.", question.getMessage());
		return EDocumentDialogs.recoveryHandler(() -> parent).handle(question, Instant.now());
	}

	@Test
	void edoc409_restoresDiscardsOrCancels() {
		driver.press(TITLE, "Restore Edits");
		assertEquals(Decision.RESTORE, ask());
		driver.press(TITLE, "Discard Edits");
		assertEquals(Decision.DISCARD, ask());
		driver.press(TITLE, "Cancel");
		assertEquals(Decision.CANCEL, ask());
	}

	@Test
	void edoc409_closingTheDialogCancels() {
		driver.when(TITLE, Shell::close);
		assertEquals(Decision.CANCEL, ask());
	}

	@Test
	void edoc409_theWorkbenchKeepsEditsInTheWorkspace() {
		Map<String, ?> options = WorkbenchActions.options(() -> parent);

		File folder = (File) options.get(EDocument.OPTION_RECOVERY_FOLDER);
		assertTrue(folder.toPath().startsWith(Platform.getLocation().toFile().toPath().resolve(".metadata")),
				folder::toString);
		assertTrue(options.get(EDocumentRecoveryHandler.OPTION_RECOVERY_HANDLER) instanceof EDocumentRecoveryHandler);
	}

	@Test
	void edoc409_aProductCanChooseTheFolderOrNone() {
		File other = new File("other").getAbsoluteFile();
		defaults.put(RecoveryFolder.FOLDER, other.getPath());
		assertEquals(other, WorkbenchActions.options(() -> parent).get(EDocument.OPTION_RECOVERY_FOLDER));

		defaults.putBoolean(RecoveryFolder.KEEP, false);
		assertFalse(WorkbenchActions.options(() -> parent).containsKey(EDocument.OPTION_RECOVERY_FOLDER));
	}

	@Test
	void edoc409_anEditorCanChooseTheFolderOrNone() {
		Map<String, Object> options = new HashMap<>();
		options.put(EDocument.OPTION_RECOVERY_FOLDER, null);

		RecoveryFolder.addTo(options);

		assertEquals(null, options.get(EDocument.OPTION_RECOVERY_FOLDER));
	}
}
