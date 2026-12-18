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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.ActionContributionItem;
import org.eclipse.jface.action.IContributionItem;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.actions.CompoundContributionItem;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentEditors;
import com.humanfactor.emf.bindery.ui.EDocumentRecentDocuments;
import com.humanfactor.emf.bindery.ui.EDocumentRecentDocuments.Entry;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.internal.OpenFromHandler.EditorOpener;

/**
 * The File menu's recent documents (01-base-spi.md, Recent documents): one item per document, most recent
 * first, numbered 1 to 9 then 0 as mnemonics, with the URI as the tooltip.
 */
public class RecentDocumentsMenu extends CompoundContributionItem {

	@Override
	protected IContributionItem[] getContributionItems() {
		EDocumentRecentDocuments recent = EDocumentRecentDocuments.getDefault();
		List<IContributionItem> items = new ArrayList<>();
		List<Entry> entries = recent.getEntries();
		for (int i = 0; i < entries.size(); i++) {
			Entry entry = entries.get(i);
			Action action = new Action(label(i, entry)) {
				@Override
				public void run() {
					openInWorkbench(entry, recent);
				}
			};
			action.setToolTipText(entry.uri().toString());
			items.add(new ActionContributionItem(action));
		}
		return items.toArray(IContributionItem[]::new);
	}

	/** @return "&amp;1 Orders" for the first entry, ..., "&amp;0 Orders" for the tenth; ampersands doubled */
	public static String label(int index, Entry entry) {
		String name = entry.displayName().replace("&", "&&");
		return "&" + (index + 1) % 10 + " " + name;
	}

	private static void openInWorkbench(Entry entry, EDocumentRecentDocuments recent) {
		IWorkbenchWindow window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
		if (window == null || window.getActivePage() == null) {
			return;
		}
		IWorkbenchPage page = window.getActivePage();
		Shell shell = window.getShell();
		Map<String, ?> options = WorkbenchActions.options(() -> shell);
		try {
			open(entry, EDocumentEngines.getDefault(), options, EDocumentEditors.getDefault(), recent,
					uri -> activate(page, uri),
					(document, editorId) -> page.openEditor(new EDocumentEditorInput(document), editorId),
					document -> MessageDialog.openInformation(shell, "Open",
							"No editor is installed for " + document.getDisplayName() + "."),
					failure -> EDocumentDialogs.showError(shell, failure));
		} catch (PartInitException e) {
			MessageDialog.openError(shell, "Open", e.getMessage());
		}
	}

	private static boolean activate(IWorkbenchPage page, URI uri) {
		IEditorPart editor = page.findEditor(new EDocumentEditorInput(uri));
		if (editor == null) {
			return false;
		}
		page.activate(editor);
		return true;
	}

	/**
	 * Opens a recent document: activates the editor that already shows it (EDOC-105), or opens it as Open
	 * From... does. If it is no longer there (EDOC-101), the failure is reported and the entry leaves the list;
	 * other failures are reported and the entry stays.
	 *
	 * @param activateEditor activates the editor showing a URI, and says whether there was one
	 * @return the document opened, or {@code null}
	 * @throws PartInitException if the editor could not be opened
	 */
	public static EDocument open(Entry entry, EDocumentEngines engines, Map<String, ?> options,
			EDocumentEditors editors, EDocumentRecentDocuments recent, Predicate<URI> activateEditor,
			EditorOpener opener, Consumer<EDocument> noEditor, Consumer<EDocumentException> errors)
			throws PartInitException {
		if (activateEditor.test(entry.uri())) {
			return null;
		}
		try {
			EDocument document = engines.open(entry.uri(), options, null);
			return OpenFromHandler.showInEditor(document, editors, opener, noEditor);
		} catch (EDocumentException e) {
			if (e.getError() == EDocumentError.NOT_FOUND) {
				recent.remove(entry.uri());
			}
			errors.accept(e);
		}
		return null;
	}
}
