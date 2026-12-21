/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.ui;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.expressions.IEvaluationContext;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.ISources;
import org.eclipse.ui.handlers.HandlerUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/**
 * Commit and Rollback (ON-09) for the active {@link EDocumentEditor}'s document, enabled while it is an open CDO
 * document that can be saved in place.
 */
public abstract class CdoCommandHandler extends AbstractHandler {

	/**
	 * Commit: the same as Save online (02-engines.md, CDO engine); offline, it also sends changes saved in the local
	 * copy and not yet committed (OFF-01), so it runs whenever {@link CdoDocument#isCommitNeeded()}.
	 */
	public static final class Commit extends CdoCommandHandler {
		@Override
		void run(CdoDocument document, Shell shell) throws EDocumentException {
			if (document.isCommitNeeded()) {
				document.commit(null, null);
			}
		}
	}

	/** Rollback: discards every uncommitted change, after the user agrees. */
	public static final class Rollback extends CdoCommandHandler {
		@Override
		void run(CdoDocument document, Shell shell) {
			if (document.isSaveNeeded() && confirm(shell, document).open() == 0) {
				document.rollback();
			}
		}

		/** The question before Rollback (03-errors.md, Message voice): buttons named as verbs. */
		static MessageDialog confirm(Shell shell, EDocument document) {
			return new MessageDialog(shell, "Rollback", null, question(document), MessageDialog.QUESTION, 0,
					"Roll Back", "Cancel");
		}

		public static String question(EDocument document) {
			return "Discard the uncommitted changes to " + document.getDisplayName() + "?";
		}
	}

	abstract void run(CdoDocument document, Shell shell) throws EDocumentException;

	@Override
	public Object execute(ExecutionEvent event) {
		CdoDocument document = document(HandlerUtil.getActiveEditor(event));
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

	/** @return the open, writable CDO document {@code editor} shows, or {@code null} */
	public static CdoDocument document(Object editor) {
		EDocumentEditor documentEditor = editor == null ? null : Adapters.adapt(editor, EDocumentEditor.class);
		EDocument document = documentEditor == null ? null : documentEditor.getDocument();
		return document instanceof CdoDocument cdo && cdo.isOpen() && !cdo.isReadOnly() ? cdo : null;
	}
}
