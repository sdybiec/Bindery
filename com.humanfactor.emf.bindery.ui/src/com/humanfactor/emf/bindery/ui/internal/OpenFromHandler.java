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
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.handlers.HandlerUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.ui.EDocumentActions;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentEditors;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/**
 * Open From... (SPI-10): opens the document the user chooses on any configured engine, in the editor
 * registered for its content type (01-base-spi.md, Editors).
 */
public class OpenFromHandler extends AbstractHandler {

	/** Opens an editor on a document. */
	@FunctionalInterface
	public interface EditorOpener {
		void open(EDocument document, String editorId) throws PartInitException;
	}

	@Override
	public Object execute(ExecutionEvent event) {
		Shell shell = HandlerUtil.getActiveShell(event);
		IWorkbenchWindow window = HandlerUtil.getActiveWorkbenchWindow(event);
		EDocumentActions actions = WorkbenchActions.create(EDocumentEngines.getDefault(), () -> shell);
		if (actions == null || window == null) {
			MessageDialog.openInformation(shell, "Open From", "No persistence engine is configured.");
			return null;
		}
		IWorkbenchPage page = window.getActivePage();
		try {
			openFrom(actions, EDocumentEditors.getDefault(),
					(document, editorId) -> page.openEditor(new EDocumentEditorInput(document), editorId),
					document -> MessageDialog.openInformation(shell, "Open From",
							"No editor is installed for " + document.getDisplayName() + "."));
		} catch (EDocumentException e) {
			EDocumentDialogs.showError(shell, e);
		} catch (PartInitException e) {
			MessageDialog.openError(shell, "Open From", e.getMessage());
		}
		return null;
	}

	/**
	 * Opens the document the user chooses, then an editor on it. If no editor is registered for its content
	 * type, the document closes again and {@code noEditor} is told.
	 *
	 * @return the open document, or {@code null} if the user cancelled or no editor could show it
	 */
	public static EDocument openFrom(EDocumentActions actions, EDocumentEditors editors, EditorOpener opener,
			java.util.function.Consumer<EDocument> noEditor) throws EDocumentException, PartInitException {
		EDocument document = actions.openFrom(null);
		if (document == null) {
			return null;
		}
		return showInEditor(document, editors, opener, noEditor);
	}

	/**
	 * Opens the editor registered for {@code document}'s content type on it. If there is none, the document
	 * closes again and {@code noEditor} is told.
	 *
	 * @return the document, or {@code null} if no editor could show it
	 */
	public static EDocument showInEditor(EDocument document, EDocumentEditors editors, EditorOpener opener,
			java.util.function.Consumer<EDocument> noEditor) throws EDocumentException, PartInitException {
		String editorId = editors.getEditorId(document.getContentType());
		if (editorId == null) {
			document.close(EDocument.UnsavedChanges.DISCARD, java.util.Map.of(), null);
			noEditor.accept(document);
			return null;
		}
		opener.open(document, editorId);
		return document;
	}
}
