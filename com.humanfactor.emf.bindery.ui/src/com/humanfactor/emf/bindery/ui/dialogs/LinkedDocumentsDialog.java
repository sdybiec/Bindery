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

import java.util.List;

import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;

import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.Decision;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.LinkedDocument;
import com.humanfactor.emf.bindery.core.EDocumentNames;

/** EDOC-804 (DIR-05): lists the documents a document links to, and offers to add them, or to save without the links. */
final class LinkedDocumentsDialog extends MessageDialog {

	static final String ADD = "Add Documents";
	static final String LEAVE_OUT = "Save Without Links";

	private final List<LinkedDocument> documents;
	private final boolean canAdd;

	LinkedDocumentsDialog(Shell shell, EDocumentDiagnostic question, List<LinkedDocument> documents) {
		super(shell, question.getError().getCatalogName(), null, message(question, documents), MessageDialog.QUESTION, 0,
				canAdd(documents) ? new String[] { ADD, LEAVE_OUT, "Cancel" } : new String[] { LEAVE_OUT, "Cancel" });
		this.documents = documents;
		this.canAdd = canAdd(documents);
		setShellStyle(getShellStyle() | SWT.RESIZE);
	}

	private static boolean canAdd(List<LinkedDocument> documents) {
		return documents.stream().anyMatch(LinkedDocument::canBeAdded);
	}

	private static String message(EDocumentDiagnostic question, List<LinkedDocument> documents) {
		return question.getMessage() + (canAdd(documents)
				? " Add copies of them to keep the links? The originals stay as they are."
				: " Links to them can't be saved here.");
	}

	@Override
	protected Control createCustomArea(Composite parent) {
		Table table = new Table(parent, SWT.BORDER | SWT.FULL_SELECTION | SWT.V_SCROLL | SWT.H_SCROLL);
		table.setHeaderVisible(true);
		table.setLinesVisible(true);
		boolean details = canAdd || documents.stream().anyMatch(document -> document.problem() != null);
		column(table, "Document");
		column(table, "Location");
		if (details) {
			column(table, canAdd ? "Copy to" : "Problem");
		}
		for (LinkedDocument document : documents) {
			TableItem item = new TableItem(table, SWT.NONE);
			item.setText(0, EDocumentNames.displayName(document.source()));
			item.setText(1, text(document.source()));
			if (details) {
				item.setText(2, document.canBeAdded() ? text(document.target())
						: document.problem() == null ? "" : canAdd ? "Not added: " + document.problem() : document.problem());
			}
		}
		for (TableColumn column : table.getColumns()) {
			column.pack();
		}
		GridDataFactory.fillDefaults().grab(true, true)
				.hint(convertWidthInCharsToPixels(90), table.getItemHeight() * Math.min(8, documents.size() + 1))
				.applyTo(table);
		if (!canAdd) {
			return table;
		}
		Label note = new Label(parent, SWT.WRAP);
		note.setText("Links to documents that aren't added are left out.");
		GridDataFactory.fillDefaults().grab(true, false).applyTo(note);
		return table;
	}

	private static void column(Table table, String title) {
		new TableColumn(table, SWT.LEFT).setText(title);
	}

	private static String text(URI uri) {
		return uri.isFile() ? uri.toFileString() : URI.decode(uri.toString());
	}

	/** Opens the dialog; closing it cancels. */
	Decision ask() {
		int pressed = open();
		if (canAdd) {
			return pressed == 0 ? Decision.ADD : pressed == 1 ? Decision.LEAVE_OUT : Decision.CANCEL;
		}
		return pressed == 0 ? Decision.LEAVE_OUT : Decision.CANCEL;
	}
}
