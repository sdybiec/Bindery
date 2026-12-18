/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.internal;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.handlers.HandlerUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.ui.EDocumentActions;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/**
 * Save On... (SPI-09) for the active {@link EDocumentEditor}: saves its document where the user chooses on
 * another engine, and the editor goes on with the new document.
 */
public class SaveOnHandler extends AbstractHandler {

	@Override
	public Object execute(ExecutionEvent event) {
		IEditorPart part = HandlerUtil.getActiveEditor(event);
		EDocumentEditor editor = part == null ? null : Adapters.adapt(part, EDocumentEditor.class);
		Shell shell = HandlerUtil.getActiveShell(event);
		if (editor == null) {
			return null;
		}
		EDocumentActions actions = WorkbenchActions.create(EDocumentEngines.getDefault(), () -> shell);
		if (actions == null) {
			MessageDialog.openInformation(shell, "Save On", "No persistence engine is configured.");
			return null;
		}
		try {
			saveOn(editor, actions);
		} catch (EDocumentException e) {
			EDocumentDialogs.showError(shell, e);
		}
		return null;
	}

	/**
	 * Saves {@code editor}'s document on another engine and switches the editor to the new document.
	 *
	 * @return the new document, or {@code null} if the user cancelled
	 */
	public static EDocument saveOn(EDocumentEditor editor, EDocumentActions actions) throws EDocumentException {
		EDocument created = actions.saveOn(editor.getDocument(), null);
		if (created != null) {
			editor.setDocument(created);
		}
		return created;
	}
}
