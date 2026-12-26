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
import org.eclipse.core.expressions.IEvaluationContext;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.ISources;
import org.eclipse.ui.handlers.HandlerUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentWaitMonitor;

/**
 * Commit, Update and Sync (OFF-01) for the active {@link EDocumentEditor}'s document, on any engine with a server,
 * through {@link EDocument#getSynchronization()}. Commit is enabled while the document is open and can be saved in
 * place, Update and Sync while it also has a local copy: an online CDO document has nothing to update. A failure, such
 * as EDOC-702 when an Update conflicts or EDOC-703 when a Commit finds the copy behind the server, shows the error
 * dialog (SPI-07).
 */
public abstract class SynchronizationHandler extends AbstractHandler {

	/** Commit: saves, then sends the document's changes to the server; does nothing when there are none. */
	public static final class Commit extends SynchronizationHandler {
		@Override
		public void run(EDocument document, Shell shell) throws EDocumentException {
			EDocumentSynchronization synchronization = document.getSynchronization();
			if (document.isSaveNeeded() || synchronization.isCommitNeeded()) {
				synchronization.commit(null, null);
			}
		}

		@Override
		boolean applies(EDocumentSynchronization synchronization) {
			return true;
		}
	}

	/** Update: brings in the server's newer changes. */
	public static final class Update extends SynchronizationHandler {
		@Override
		public void run(EDocument document, Shell shell) throws EDocumentException {
			document.getSynchronization().update(null, null);
		}
	}

	/** Sync: Update, then Commit. While other users are in the way, a dialog says so and offers Cancel. */
	public static final class Sync extends SynchronizationHandler {
		@Override
		public void run(EDocument document, Shell shell) throws EDocumentException {
			try (EDocumentWaitMonitor monitor = new EDocumentWaitMonitor(shell,
					"Waiting for another user to finish syncing...")) {
				try {
					document.getSynchronization().sync(null, monitor);
				} catch (EDocumentException e) {
					if (!monitor.wasCanceled()) {
						throw e;
					}
				}
			}
		}
	}

	/** Runs the action on {@code document}, one {@link #document(Object)} returned. */
	public abstract void run(EDocument document, Shell shell) throws EDocumentException;

	/** @return whether the command applies to an open, writable document with this synchronization */
	boolean applies(EDocumentSynchronization synchronization) {
		return synchronization.hasLocalCopy();
	}

	@Override
	public Object execute(ExecutionEvent event) {
		EDocument document = document(HandlerUtil.getActiveEditor(event));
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
		setBaseEnabled(document(editor) != null);
	}

	/** @return the open, writable document {@code editor} shows, if the command applies to it, or {@code null} */
	public EDocument document(Object editor) {
		EDocumentEditor documentEditor = editor == null ? null : Adapters.adapt(editor, EDocumentEditor.class);
		EDocument document = documentEditor == null ? null : documentEditor.getDocument();
		if (document == null || !document.isOpen() || document.isReadOnly()) {
			return null;
		}
		EDocumentSynchronization synchronization = document.getSynchronization();
		return synchronization != null && applies(synchronization) ? document : null;
	}
}
