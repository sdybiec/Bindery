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

import java.lang.ref.WeakReference;
import java.util.Map;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.expressions.IEvaluationContext;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.jface.window.Window;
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
 * place, Update and Sync while it also has a local copy: an online CDO document has nothing to update. Commit and Sync
 * ask for a comment (ON-06) when there is something to commit. A failure, such
 * as EDOC-702 when an Update conflicts or EDOC-703 when a Commit finds the copy behind the server, shows the error
 * dialog (SPI-07).
 */
public abstract class SynchronizationHandler extends AbstractHandler {

	/** Commit: saves, then sends the document's changes to the server; does nothing when there are none. */
	public static final class Commit extends SynchronizationHandler {
		@Override
		public void run(EDocument document, Shell shell) throws EDocumentException {
			EDocumentSynchronization synchronization = document.getSynchronization();
			if (hasChanges(document)) {
				withComment(document, shell, "Commit", options -> {
					synchronization.commit(options, null);
					return true;
				});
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
			if (hasChanges(document)) {
				withComment(document, shell, "Sync", options -> sync(document, shell, options));
			} else {
				sync(document, shell, null);
			}
		}

		/** @return whether it wasn't canceled */
		private static boolean sync(EDocument document, Shell shell, Map<String, ?> options)
				throws EDocumentException {
			try (EDocumentWaitMonitor monitor = new EDocumentWaitMonitor(shell,
					"Waiting for another user to finish syncing...")) {
				try {
					document.getSynchronization().sync(options, monitor);
					return true;
				} catch (EDocumentException e) {
					if (!monitor.wasCanceled()) {
						throw e;
					}
					return false;
				}
			}
		}
	}

	/** The part of a Commit or Sync that comes after the comment. */
	@FunctionalInterface
	private interface Committing {
		/** @return whether it ran to its end, rather than being canceled */
		boolean run(Map<String, ?> options) throws EDocumentException;
	}

	/** The comment of the last Commit or Sync that failed or was canceled, for the same document's next one. */
	private static String unusedComment = "";
	private static WeakReference<EDocument> unusedCommentDocument = new WeakReference<>(null);

	private static boolean hasChanges(EDocument document) {
		return document.isSaveNeeded() || document.getSynchronization().isCommitNeeded();
	}

	/**
	 * Asks for a comment and runs {@code committing} with it, or does nothing if the user cancels. An empty comment
	 * passes no options, so the document's own default applies. When the action fails, as it does on a conflict, the
	 * comment is offered again next time.
	 */
	private static void withComment(EDocument document, Shell shell, String action, Committing committing)
			throws EDocumentException {
		CommitCommentDialog dialog = new CommitCommentDialog(shell, action, document.getDisplayName(),
				unusedCommentDocument.get() == document ? unusedComment : "");
		if (dialog.open() != Window.OK) {
			return;
		}
		String comment = dialog.getComment();
		unusedComment = comment;
		unusedCommentDocument = new WeakReference<>(document);
		if (committing.run(comment.isEmpty() ? null : Map.of(EDocument.OPTION_COMMIT_COMMENT, comment))) {
			unusedCommentDocument = new WeakReference<>(null);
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
