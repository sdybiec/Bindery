/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.ui;

import java.util.List;
import java.util.Map;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.handlers.HandlerUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentEditors;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Purpose;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Request;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/**
 * Checkout (OFF-01, 02-engines.md, EMFStore engine, Checkout and Share): asks for a project on an EMFStore server,
 * checks it out into the local workspace with {@link EmfStoreDocumentEngine#checkout}, and opens an editor on it. A
 * local copy already there is replaced after asking (EDOC-103). The command is placed in no menu; an application that
 * turns off checking out on Open adds it where it wants.
 */
public class EmfStoreCheckoutHandler extends AbstractHandler {

	@Override
	public Object execute(ExecutionEvent event) {
		Shell shell = HandlerUtil.getActiveShell(event);
		IWorkbenchWindow window = HandlerUtil.getActiveWorkbenchWindow(event);
		EmfStoreDocumentEngine engine = engine(EDocumentEngines.getDefault());
		if (engine == null || window == null) {
			return null;
		}
		Map<String, Object> options = Map.of(EDocument.OPTION_WARNING_HANDLER,
				EDocumentDialogs.warningHandler(() -> shell), EDocument.OPTION_CREDENTIAL_PROVIDER,
				EDocumentDialogs.credentialProvider(() -> shell));
		EDocument document;
		try {
			document = checkout(engine, EDocumentDialogs.locationChooser(() -> shell), options);
		} catch (EDocumentException e) {
			EDocumentDialogs.showError(shell, e);
			return null;
		}
		if (document == null) {
			return null;
		}
		String editorId = EDocumentEditors.getDefault().getEditorId(document.getContentType());
		try {
			if (editorId == null) {
				MessageDialog.openInformation(shell, "Checkout",
						"No editor is installed for " + document.getDisplayName() + ".");
				document.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
				return null;
			}
			window.getActivePage().openEditor(new EDocumentEditorInput(document), editorId);
		} catch (PartInitException | EDocumentException e) {
			MessageDialog.openError(shell, "Checkout", e.getMessage());
		}
		return null;
	}

	@Override
	public boolean isEnabled() {
		return engine(EDocumentEngines.getDefault()) != null;
	}

	/**
	 * Asks {@code chooser} for an EMFStore project, as Open From... does but offering only the EMFStore engine, and
	 * checks it out.
	 *
	 * @return the checked-out document, open, or {@code null} if the user cancelled
	 */
	public static EDocument checkout(EmfStoreDocumentEngine engine, EDocumentLocationChooser chooser,
			Map<String, ?> options) throws EDocumentException {
		URI uri = chooser.choose(new Request(Purpose.OPEN_FROM, null, List.of(engine)));
		return uri == null ? null : engine.checkout(uri, options, null);
	}

	/** @return the EMFStore engine registered with {@code engines}, or {@code null} */
	static EmfStoreDocumentEngine engine(EDocumentEngines engines) {
		return engines.findEngine("emfstore").filter(EmfStoreDocumentEngine.class::isInstance)
				.map(EmfStoreDocumentEngine.class::cast).orElse(null);
	}
}
