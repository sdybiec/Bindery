/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.bindery.engine.vellum.ui;
package com.humanfactor.bindery.engine.vellum.ui;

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

import com.humanfactor.bindery.core.EDocument;
import com.humanfactor.bindery.core.EDocumentEngines;
import com.humanfactor.bindery.core.EDocumentException;
import com.humanfactor.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.bindery.ui.EDocumentEditorInput;
import com.humanfactor.bindery.ui.EDocumentEditors;
import com.humanfactor.bindery.ui.EDocumentLocationChooser;
import com.humanfactor.bindery.ui.EDocumentLocationChooser.Purpose;
import com.humanfactor.bindery.ui.EDocumentLocationChooser.Request;
import com.humanfactor.bindery.ui.dialogs.EDocumentDialogs;

/**
 * Checkout (OFF-01, 02-engines.md, Vellum engine, Checkout and Share): asks for a model on a Vellum server, checks it
 * out into the local workspace with {@link VellumDocumentEngine#checkout}, and opens an editor on it. The command is
 * placed in no menu; an application that turns off checking out on Open adds it where it wants.
 */
public class VellumCheckoutHandler extends AbstractHandler {

	@Override
	public Object execute(ExecutionEvent event) {
		Shell shell = HandlerUtil.getActiveShell(event);
		IWorkbenchWindow window = HandlerUtil.getActiveWorkbenchWindow(event);
		VellumDocumentEngine engine = engine(EDocumentEngines.getDefault());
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
	 * Asks {@code chooser} for a Vellum model, as Open From... does but offering only the Vellum engine, and checks
	 * it out.
	 *
	 * @return the checked-out document, open, or {@code null} if the user cancelled
	 */
	public static EDocument checkout(VellumDocumentEngine engine, EDocumentLocationChooser chooser,
			Map<String, ?> options) throws EDocumentException {
		URI uri = chooser.choose(new Request(Purpose.OPEN_FROM, null, List.of(engine)));
		return uri == null ? null : engine.checkout(uri, options, null);
	}

	/** @return the Vellum engine registered with {@code engines}, or {@code null} */
	static VellumDocumentEngine engine(EDocumentEngines engines) {
		return engines.findEngine("vellum").filter(VellumDocumentEngine.class::isInstance)
				.map(VellumDocumentEngine.class::cast).orElse(null);
	}
}
