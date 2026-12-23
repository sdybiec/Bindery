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

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.expressions.IEvaluationContext;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.ISources;
import org.eclipse.ui.handlers.HandlerUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentWaitMonitor;

/**
 * Commit, Update and Sync (OFF-01) for the active {@link EDocumentEditor}'s document, enabled while it is an open
 * EMFStore document that can be saved in place (02-engines.md, EMFStore engine, Commands). A failure, such as
 * EDOC-702 when an Update conflicts, EDOC-703 when a Commit finds the copy behind the server, or EDOC-706 when the
 * document was never shared, shows the error dialog (SPI-07).
 */
public abstract class EmfStoreCommandHandler extends AbstractHandler {

	/** Commit: saves, then sends the pending changes to the server as a new version. */
	public static final class Commit extends EmfStoreCommandHandler {
		@Override
		void run(EmfStoreDocument document, Shell shell) throws EDocumentException {
			if (document.isSaveNeeded() || document.isCommitNeeded()) {
				document.commit(null, null);
			}
		}
	}

	/** Update: brings in the server's newer versions. */
	public static final class Update extends EmfStoreCommandHandler {
		@Override
		void run(EmfStoreDocument document, Shell shell) throws EDocumentException {
			document.update(null, null);
		}
	}

	/** Sync: Update, then Commit. While another user is syncing, a dialog says so and offers Cancel. */
	public static final class Sync extends EmfStoreCommandHandler {
		@Override
		void run(EmfStoreDocument document, Shell shell) throws EDocumentException {
			try (EDocumentWaitMonitor monitor = new EDocumentWaitMonitor(shell,
					"Waiting for another user to finish syncing...")) {
				try {
					document.sync(null, monitor);
				} catch (EDocumentException e) {
					if (!monitor.wasCanceled()) {
						throw e;
					}
				}
			}
		}
	}

	/**
	 * Share: publishes a document New made without sharing to its server (02-engines.md, EMFStore engine, Checkout and
	 * Share). Enabled only for such a document. The command is placed in no menu; an application that turns off
	 * sharing on New adds it where it wants.
	 */
	public static final class Share extends EmfStoreCommandHandler {
		@Override
		void run(EmfStoreDocument document, Shell shell) throws EDocumentException {
			document.share(null, null);
		}

		@Override
		boolean applies(EmfStoreDocument document) {
			return !document.isShared();
		}
	}

	abstract void run(EmfStoreDocument document, Shell shell) throws EDocumentException;

	/** @return whether the command applies to {@code document}, an open, writable EMFStore document */
	boolean applies(EmfStoreDocument document) {
		return true;
	}

	@Override
	public Object execute(ExecutionEvent event) {
		EmfStoreDocument document = document(HandlerUtil.getActiveEditor(event));
		Shell shell = HandlerUtil.getActiveShell(event);
		if (document != null) {
			try {
				run(document, shell);
			} catch (EDocumentException e) {
				EDocumentDialogs.showError(shell, e, document);
			}
		}
		return null;
	}

	@Override
	public void setEnabled(Object evaluationContext) {
		Object editor = evaluationContext instanceof IEvaluationContext context
				? context.getVariable(ISources.ACTIVE_EDITOR_NAME)
				: null;
		EmfStoreDocument document = document(editor);
		setBaseEnabled(document != null && applies(document));
	}

	/** @return the open, writable EMFStore document {@code editor} shows, or {@code null} */
	public static EmfStoreDocument document(Object editor) {
		EDocumentEditor documentEditor = editor == null ? null : Adapters.adapt(editor, EDocumentEditor.class);
		EDocument document = documentEditor == null ? null : documentEditor.getDocument();
		return document instanceof EmfStoreDocument emfStore && emfStore.isOpen() && !emfStore.isReadOnly() ? emfStore
				: null;
	}
}
