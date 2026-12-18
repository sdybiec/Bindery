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

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider.Request;
import com.humanfactor.emf.bindery.ui.EDocumentSignIn.Answer;

/**
 * Sign in to a shared engine's server (SH-07): the engine's message, such as "Sign in to
 * models.example.com to open Orders.", a user name, a password, and Remember password, cleared by default.
 * The buttons are Sign In and Cancel.
 */
public class EDocumentSignInDialog extends Dialog {

	/** The dialog's title. */
	public static final String TITLE = "Sign In";

	private final Request request;
	private Text userName;
	private Text password;
	private Button remember;
	private Answer answer;

	public EDocumentSignInDialog(Shell parent, Request request) {
		super(parent);
		this.request = request;
	}

	@Override
	protected void configureShell(Shell shell) {
		super.configureShell(shell);
		shell.setText(TITLE);
	}

	@Override
	protected Control createDialogArea(Composite parent) {
		Composite area = (Composite) super.createDialogArea(parent);
		GridLayoutFactory.swtDefaults().numColumns(2).applyTo(area);
		Label message = new Label(area, SWT.WRAP);
		message.setText(request.reason() == null ? TITLE + " to " + request.server() + "."
				: request.reason().getMessage());
		GridDataFactory.fillDefaults().span(2, 1).hint(360, SWT.DEFAULT).applyTo(message);

		new Label(area, SWT.NONE).setText("&User name:");
		userName = new Text(area, SWT.BORDER | SWT.SINGLE);
		GridDataFactory.fillDefaults().grab(true, false).applyTo(userName);
		if (request.userName() != null) {
			userName.setText(request.userName());
		}
		new Label(area, SWT.NONE).setText("&Password:");
		password = new Text(area, SWT.BORDER | SWT.SINGLE | SWT.PASSWORD);
		GridDataFactory.fillDefaults().grab(true, false).applyTo(password);

		remember = new Button(area, SWT.CHECK);
		remember.setText("&Remember password");
		remember.setSelection(false);
		GridDataFactory.fillDefaults().span(2, 1).applyTo(remember);

		userName.addModifyListener(e -> update());
		(request.userName() == null || request.userName().isEmpty() ? userName : password).setFocus();
		return area;
	}

	@Override
	protected void createButtonsForButtonBar(Composite parent) {
		createButton(parent, IDialogConstants.OK_ID, "Sign In", true);
		createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
		update();
	}

	private void update() {
		Button signIn = getButton(IDialogConstants.OK_ID);
		if (signIn != null) {
			signIn.setEnabled(!userName.getText().isBlank());
		}
	}

	@Override
	protected void okPressed() {
		answer = new Answer(userName.getText().strip(), password.getTextChars(), remember.getSelection());
		super.okPressed();
	}

	/** @return what the user typed, or null if they cancelled */
	public Answer getAnswer() {
		return answer;
	}
}
