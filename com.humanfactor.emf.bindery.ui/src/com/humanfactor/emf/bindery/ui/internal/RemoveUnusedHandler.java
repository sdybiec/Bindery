package com.humanfactor.emf.bindery.ui.internal;

import java.util.Locale;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.expressions.IEvaluationContext;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.ISources;
import org.eclipse.ui.handlers.HandlerUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/**
 * Remove Unused Attachments (FS-04, Removing unused content) for the active {@link EDocumentEditor}: after the
 * user agrees, deletes the attachment content that no element of its document uses, which also clears its undo
 * history, and reports what was removed on the status line.
 */
public class RemoveUnusedHandler extends AbstractHandler {

	@Override
	public Object execute(ExecutionEvent event) {
		IEditorPart part = HandlerUtil.getActiveEditor(event);
		EDocument document = document(part);
		Shell shell = HandlerUtil.getActiveShell(event);
		String status = document == null ? null : remove(document, shell);
		if (status != null) {
			part.getEditorSite().getActionBars().getStatusLineManager().setMessage(status);
		}
		return null;
	}

	/**
	 * Asks the user, then removes {@code document}'s unused attachment content; a document with unsaved changes
	 * is saved first by the user, and a failure is shown in the error dialog.
	 *
	 * @return the status line text that says what was removed, or {@code null} if nothing was done
	 */
	public static String remove(EDocument document, Shell shell) {
		if (document.isSaveNeeded()) {
			MessageDialog.openInformation(shell, "Remove Unused Attachments", saveFirst(document));
			return null;
		}
		if (confirm(shell, document).open() != 0) {
			return null;
		}
		try {
			return result(document, document.getAttachments().removeUnused());
		} catch (EDocumentException e) {
			EDocumentDialogs.showError(shell, e, document);
			return null;
		}
	}

	@Override
	public void setEnabled(Object evaluationContext) {
		Object editor = evaluationContext instanceof IEvaluationContext context
				? context.getVariable(ISources.ACTIVE_EDITOR_NAME)
				: null;
		setBaseEnabled(document(editor) != null);
	}

	/** @return the document {@code editor} shows, if its engine offers removing unused content, or {@code null} */
	public static EDocument document(Object editor) {
		EDocumentEditor documentEditor = editor == null ? null : Adapters.adapt(editor, EDocumentEditor.class);
		EDocument document = documentEditor == null ? null : documentEditor.getDocument();
		return document != null && document.isOpen() && document.getAttachments().canRemoveUnused() ? document
				: null;
	}

	/** The question before removing (03-errors.md, Message voice): buttons named as verbs. */
	static MessageDialog confirm(Shell shell, EDocument document) {
		return new MessageDialog(shell, "Remove Unused Attachments", null, question(document), MessageDialog.QUESTION,
				0, "Remove", "Cancel");
	}

	public static String question(EDocument document) {
		return "Remove the attachment content that nothing in " + document.getDisplayName()
				+ " uses? Its undo history is cleared, so earlier changes can no longer be undone.";
	}

	public static String saveFirst(EDocument document) {
		return "Save " + document.getDisplayName() + " first, then remove its unused attachments.";
	}

	/** @return the status line text after removing, such as "Removed 3 unused attachments (1.2 MB) from Orders." */
	public static String result(EDocument document, EDocumentAttachments.Removed removed) {
		if (removed.count() == 0) {
			return document.getDisplayName() + " has no unused attachments.";
		}
		return "Removed " + removed.count() + " unused " + (removed.count() == 1 ? "attachment" : "attachments") + " ("
				+ size(removed.bytes()) + ") from " + document.getDisplayName() + ".";
	}

	public static String size(long bytes) {
		if (bytes < 1024) {
			return bytes + (bytes == 1 ? " byte" : " bytes");
		}
		String[] units = { "KB", "MB", "GB", "TB" };
		double value = bytes;
		int unit = -1;
		do {
			value /= 1024;
			unit++;
		} while (value >= 1024 && unit < units.length - 1);
		return String.format(Locale.US, "%.1f %s", value, units[unit]);
	}
}
