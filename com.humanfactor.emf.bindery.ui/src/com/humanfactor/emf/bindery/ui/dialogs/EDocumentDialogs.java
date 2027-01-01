/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.dialogs;

import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.MultiStatus;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.dialogs.ErrorDialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler;
import com.humanfactor.emf.bindery.core.EDocumentRecoveryHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer.Answer;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser;
import com.humanfactor.emf.bindery.ui.EDocumentSignIn;

/**
 * The dialog versions of the prompts {@link com.humanfactor.emf.bindery.ui.EDocumentActions} uses (01-base-spi.md,
 * Prompts), and the error message the actions' failures are shown in. Wording follows the Message voice
 * rules of 03-errors.md.
 */
public final class EDocumentDialogs {

	/** The Close question's buttons, in order: verbs, never Yes or No (Message voice, rule 5). */
	static final String[] CLOSE_BUTTONS = { "Save", "Discard", "Cancel" };

	/**
	 * The verb of the button that continues past each warning (Message voice, rule 5), from the catalog's
	 * recovery; other warnings continue with Continue.
	 */
	static final Map<EDocumentError, String> CONTINUE_VERBS = Map.of(
			EDocumentError.ALREADY_EXISTS, "Replace",
			EDocumentError.UPGRADE_NEEDED, "Upgrade",
			EDocumentError.CHANGES_NOT_CARRIED, "Open Read-Only",
			EDocumentError.UNRESOLVED_REFERENCES, "Open Anyway",
			EDocumentError.CHANGED_ELSEWHERE, "Overwrite",
			EDocumentError.FEATURE_NOT_CARRIED, "Continue Without It",
			EDocumentError.LINKED_DOCUMENTS, LinkedDocumentsDialog.LEAVE_OUT);

	private EDocumentDialogs() {
	}

	/**
	 * @return a warning handler (03-errors.md, Answering warnings) that shows the warning's message with a
	 *         button named for going on, such as Replace for EDOC-103, and Cancel. It may be called from any
	 *         thread: it asks on the display's thread.
	 */
	public static EDocumentWarningHandler warningHandler(Supplier<Shell> shell) {
		return warning -> {
			Decision[] decision = { Decision.CANCEL };
			Display display = Display.getDefault();
			Runnable ask = () -> decision[0] = warningDialog(shell.get(), warning).open() == 0 ? Decision.CONTINUE
					: Decision.CANCEL;
			if (Display.getCurrent() == display) {
				ask.run();
			} else {
				display.syncExec(ask);
			}
			return decision[0];
		};
	}

	/**
	 * @return a link handler (DIR-05, EDOC-804) that lists the linked documents, with the buttons Add Documents, where
	 *         the engine can, Save Without Links and Cancel. It may be called from any thread: it asks on the display's
	 *         thread.
	 */
	public static EDocumentLinkHandler linkHandler(Supplier<Shell> shell) {
		return (question, documents) -> {
			EDocumentLinkHandler.Decision[] decision = { EDocumentLinkHandler.Decision.CANCEL };
			Display display = Display.getDefault();
			Runnable ask = () -> decision[0] = new LinkedDocumentsDialog(shell.get(), question, documents).ask();
			if (Display.getCurrent() == display) {
				ask.run();
			} else {
				display.syncExec(ask);
			}
			return decision[0];
		};
	}

	/**
	 * @return a recovery handler (EDOC-408) that asks with the buttons Restore Edits, Discard Edits and Cancel. It may
	 *         be called from any thread: it asks on the display's thread.
	 */
	public static EDocumentRecoveryHandler recoveryHandler(Supplier<Shell> shell) {
		return (question, time) -> {
			int[] pressed = { -1 };
			Display display = Display.getDefault();
			Runnable ask = () -> pressed[0] = new MessageDialog(shell.get(), question.getError().getCatalogName(), null,
					question.getMessage() + " Restore them as unsaved changes, or discard them for good?",
					MessageDialog.QUESTION, 0, "Restore Edits", "Discard Edits", "Cancel").open();
			if (Display.getCurrent() == display) {
				ask.run();
			} else {
				display.syncExec(ask);
			}
			return switch (pressed[0]) {
			case 0 -> EDocumentRecoveryHandler.Decision.RESTORE;
			case 1 -> EDocumentRecoveryHandler.Decision.DISCARD;
			default -> EDocumentRecoveryHandler.Decision.CANCEL;
			};
		};
	}

	static MessageDialog warningDialog(Shell shell, EDocumentDiagnostic warning) {
		String verb = CONTINUE_VERBS.getOrDefault(warning.getError(), "Continue");
		return new MessageDialog(shell, warning.getError().getCatalogName(), null, warning.getMessage(),
				MessageDialog.WARNING, 0, verb, "Cancel");
	}

	/**
	 * @return a sign-in prompt (SH-07) that asks in an {@link EDocumentSignInDialog}. It may be called from any
	 *         thread: it asks on the display's thread.
	 */
	public static EDocumentSignIn.Prompt signIn(Supplier<Shell> shell) {
		return request -> {
			EDocumentSignIn.Answer[] answer = { null };
			Display display = Display.getDefault();
			Runnable ask = () -> {
				EDocumentSignInDialog dialog = new EDocumentSignInDialog(shell.get(), request);
				dialog.open();
				answer[0] = dialog.getAnswer();
			};
			if (Display.getCurrent() == display) {
				ask.run();
			} else {
				display.syncExec(ask);
			}
			return answer[0];
		};
	}

	/**
	 * @return the workbench's credential provider (SH-07): remembered passwords from Eclipse secure storage,
	 *         else the sign-in dialog
	 */
	public static EDocumentSignIn credentialProvider(Supplier<Shell> shell) {
		return new EDocumentSignIn(signIn(shell), EDocumentSignIn.PasswordStore.secureStorage());
	}

	/** @return a chooser that asks in an {@link EDocumentLocationDialog} over the shell {@code shell} gives */
	public static EDocumentLocationChooser locationChooser(Supplier<Shell> shell) {
		return request -> {
			EDocumentLocationDialog dialog = new EDocumentLocationDialog(shell.get(), request);
			dialog.open();
			return dialog.getResult();
		};
	}

	/**
	 * @return a confirmer that asks "Save changes to Orders before closing?" with Save, Discard and Cancel
	 *         (03-errors.md, Examples); closing the dialog cancels
	 */
	public static EDocumentCloseConfirmer closeConfirmer(Supplier<Shell> shell) {
		return document -> {
			MessageDialog dialog = closeDialog(shell.get(), document);
			return switch (dialog.open()) {
			case 0 -> Answer.SAVE;
			case 1 -> Answer.DISCARD;
			default -> Answer.CANCEL;
			};
		};
	}

	static MessageDialog closeDialog(Shell shell, EDocument document) {
		return new MessageDialog(shell, "Close", null,
				"Save changes to " + document.getDisplayName() + " before closing?", MessageDialog.QUESTION, 0,
				CLOSE_BUTTONS);
	}

	/**
	 * Shows an action's failure (SPI-07): the catalog message, which names the document by its display name,
	 * with the full URI, the code and the cause under Details (Message voice, rules 2 and 4).
	 */
	public static void showError(Shell shell, EDocumentException failure) {
		log(failure);
		ErrorDialog.openError(shell, failure.getError().getCatalogName(), null, status(failure));
	}

	/**
	 * Shows an action's failure on {@code document} (SPI-07), as {@link #showError(Shell, EDocumentException)}
	 * does; when the document lists conflicts (SH-09) or elements that share a key (SH-10) that caused it, the dialog
	 * offers Resolve..., which calls {@link #resolve}, and Cancel, which leaves them for later.
	 *
	 * @param document the document the action failed on, or null
	 */
	public static void showError(Shell shell, EDocumentException failure, EDocument document) {
		if (!offersResolve(failure, document)) {
			showError(shell, failure);
			return;
		}
		log(failure);
		ResolveErrorDialog dialog = new ResolveErrorDialog(shell, failure);
		if (dialog.open() == ResolveErrorDialog.RESOLVE_ID) {
			resolve(shell, document);
		}
	}

	/**
	 * Lets the user resolve what {@code document} lists: its conflicts (SH-09), with {@link EDocumentConflictDialog},
	 * then the elements that share a key (SH-10), with {@link EDocumentKeyConflictDialog}. Resolving conflicts merges
	 * another user's changes in, which can bring about duplicates, so those are asked about second. Cancel in the first
	 * dialog ends it.
	 */
	public static void resolve(Shell shell, EDocument document) {
		EDocumentConflicts conflicts = document.getConflicts();
		if (conflicts == null || !conflicts.getConflicts().isEmpty()
				&& new EDocumentConflictDialog(shell, document).open() != Window.OK) {
			return;
		}
		if (!conflicts.getKeyConflicts().isEmpty()) {
			new EDocumentKeyConflictDialog(shell, document).open();
		}
	}

	/**
	 * Writes {@code failure} to the Error Log (03-errors.md, Logging), as the error dialogs do before they open: its
	 * code and message, with the details {@link #status} gives, so an operator has a record of it once the dialog is
	 * gone.
	 */
	public static void log(EDocumentException failure) {
		IStatus status = status(failure);
		MultiStatus logged = new MultiStatus(status.getPlugin(), status.getCode(),
				failure.getError().getCode() + " " + failure.getMessage(), null);
		logged.addAll(status);
		Platform.getLog(EDocumentDialogs.class).log(logged);
	}

	/** @return whether the error dialog for {@code failure} offers Resolve... (SH-09, SH-10) */
	public static boolean offersResolve(EDocumentException failure, EDocument document) {
		EDocumentError error = failure.getError();
		EDocumentConflicts conflicts = document == null || !document.isOpen() ? null : document.getConflicts();
		if (conflicts == null) {
			return false;
		}
		boolean elements = error == EDocumentError.MERGE_NEEDED || error == EDocumentError.COMMIT_REFUSED;
		boolean keys = error == EDocumentError.MERGE_NEEDED || error == EDocumentError.DUPLICATE_KEY;
		return elements && !conflicts.getConflicts().isEmpty() || keys && !conflicts.getKeyConflicts().isEmpty();
	}

	/** The error dialog with Resolve... and Cancel in place of OK (03-errors.md, Message voice, rule 5). */
	static final class ResolveErrorDialog extends ErrorDialog {
		static final int RESOLVE_ID = IDialogConstants.CLIENT_ID + 1;

		ResolveErrorDialog(Shell shell, EDocumentException failure) {
			super(shell, failure.getError().getCatalogName(), null, status(failure), IStatus.OK | IStatus.INFO
					| IStatus.WARNING | IStatus.ERROR);
		}

		@Override
		protected void createButtonsForButtonBar(Composite parent) {
			createButton(parent, RESOLVE_ID, "Resolve...", true);
			createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
			createDetailsButton(parent);
		}

		@Override
		protected void buttonPressed(int id) {
			if (id == RESOLVE_ID) {
				setReturnCode(RESOLVE_ID);
				close();
			} else {
				super.buttonPressed(id);
			}
		}
	}

	/** @return the failure as a status: the message, then the details {@link #showError} shows */
	public static IStatus status(EDocumentException failure) {
		EDocumentDiagnostic diagnostic = failure.getDiagnostic();
		String plugin = EDocumentDiagnostic.SOURCE;
		MultiStatus status = new MultiStatus(plugin, failure.getError().getNumber(), failure.getMessage(), null);
		if (diagnostic.getURI() != null) {
			status.add(Status.error("Document: " + diagnostic.getURI()));
		}
		status.add(Status.error("Code: " + failure.getError().getCode()));
		if (diagnostic.getRecovery() != null && !diagnostic.getRecovery().isBlank()) {
			status.add(Status.error("Recovery: " + diagnostic.getRecovery()));
		}
		Throwable cause = diagnostic.getException() != null ? diagnostic.getException() : failure.getCause();
		if (cause != null) {
			status.add(new Status(IStatus.ERROR, plugin, String.valueOf(cause), cause));
		}
		return status;
	}
}
