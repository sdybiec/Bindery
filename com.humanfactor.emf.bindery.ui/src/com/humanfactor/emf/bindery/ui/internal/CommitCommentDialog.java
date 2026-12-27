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

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/**
 * Asks for the comment a Commit or Sync records with the new version (ON-06). The comment may be left empty; Cancel
 * runs nothing.
 */
final class CommitCommentDialog extends Dialog {

	private final String action;
	private final String document;
	private String comment;
	private Text text;

	/**
	 * @param action   the action's name, which is the dialog's title and its button
	 * @param document the document's display name
	 * @param comment  the comment to start with, or ""
	 */
	CommitCommentDialog(Shell parent, String action, String document, String comment) {
		super(parent);
		this.action = action;
		this.document = document;
		this.comment = comment;
	}

	@Override
	protected void configureShell(Shell shell) {
		super.configureShell(shell);
		shell.setText(action);
	}

	@Override
	protected Control createDialogArea(Composite parent) {
		Composite area = (Composite) super.createDialogArea(parent);
		GridLayoutFactory.swtDefaults().applyTo(area);
		Label label = new Label(area, SWT.WRAP);
		// A name's & would otherwise be read as a mnemonic.
		label.setText("C&omment on your changes to " + document.replace("&", "&&") + " (optional):");
		GridDataFactory.fillDefaults().hint(420, SWT.DEFAULT).applyTo(label);
		text = new Text(area, SWT.BORDER | SWT.SINGLE);
		text.setText(comment);
		text.selectAll();
		GridDataFactory.fillDefaults().grab(true, false).applyTo(text);
		text.setFocus();
		return area;
	}

	@Override
	protected void createButtonsForButtonBar(Composite parent) {
		createButton(parent, IDialogConstants.OK_ID, action, true);
		createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
	}

	@Override
	protected void okPressed() {
		comment = text.getText().strip();
		super.okPressed();
	}

	/** @return the comment the user gave, "" for none */
	String getComment() {
		return comment;
	}
}
