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

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

/**
 * The monitor of an action that changes the document, and so runs in the UI thread, but may have to wait for other
 * users. The action asks whether it was canceled only while it has to wait. Once that has taken half a second, a
 * dialog opens that says so and offers Cancel. The dialog keeps the window painted and the document from being edited.
 */
public final class EDocumentWaitMonitor extends BasicMonitor implements AutoCloseable {

	private static final long QUIET_NANOS = 500_000_000;

	private final long start = System.nanoTime();
	private final ProgressMonitorDialog dialog;
	private final String message;
	private boolean shown;

	public EDocumentWaitMonitor(Shell shell, String message) {
		this.message = message;
		dialog = new ProgressMonitorDialog(shell) {
			{
				setBlockOnOpen(false);
			}
		};
		dialog.setCancelable(true);
	}

	@Override
	public boolean isCanceled() {
		if (!shown) {
			if (System.nanoTime() - start < QUIET_NANOS) {
				return false;
			}
			shown = true;
			dialog.open();
			dialog.getProgressMonitor().beginTask(message, IProgressMonitor.UNKNOWN);
		}
		Display display = Display.getCurrent();
		while (display != null && display.readAndDispatch()) {
			// repaint, and hear Cancel
		}
		return wasCanceled();
	}

	/** @return whether the user chose Cancel */
	public boolean wasCanceled() {
		return shown && dialog.getProgressMonitor().isCanceled();
	}

	@Override
	public void close() {
		if (shown) {
			dialog.close();
		}
	}
}
