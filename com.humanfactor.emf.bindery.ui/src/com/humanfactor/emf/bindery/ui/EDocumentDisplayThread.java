/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui;

import java.util.Objects;

import org.eclipse.swt.widgets.Display;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentChangeThread;

/**
 * Has other users' changes come into a document on the thread of a display, between the window's own work, so that no
 * viewer reads a list while it changes ({@link EDocument#OPTION_CHANGE_THREAD}, SPI-11). The generated editors open
 * their documents with it.
 */
public record EDocumentDisplayThread(Display display) implements EDocumentChangeThread {

	public EDocumentDisplayThread {
		Objects.requireNonNull(display, "display");
	}

	@Override
	public void execute(Runnable work) {
		if (!display.isDisposed()) {
			display.asyncExec(work);
		}
	}

	@Override
	public boolean isCurrent() {
		return Display.getCurrent() == display;
	}
}
