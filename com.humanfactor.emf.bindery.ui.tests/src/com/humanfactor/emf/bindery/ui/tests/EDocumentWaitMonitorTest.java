/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.ui.dialogs.EDocumentWaitMonitor;

/** The dialog of a Sync that waits for another user (02-engines.md, Several users at once, Canceling). */
class EDocumentWaitMonitorTest {

	@Test
	void off01_aLongWaitShowsADialogWhoseCancelEndsIt() {
		Display.getDefault().syncExec(() -> {
			Display display = Display.getCurrent();
			int before = display.getShells().length;
			EDocumentWaitMonitor monitor = new EDocumentWaitMonitor(null, "Waiting for another user");
			try {
				assertFalse(monitor.isCanceled());
				assertEquals(before, display.getShells().length, "a short wait shows nothing");

				sleep(600);
				assertFalse(monitor.isCanceled());
				Shell[] shells = display.getShells();
				assertEquals(before + 1, shells.length);

				Button cancel = null;
				for (Shell shell : shells) {
					cancel = cancel == null ? button(shell) : cancel;
				}
				assertNotNull(cancel, "Cancel");
				assertTrue(cancel.isEnabled());
				cancel.notifyListeners(SWT.Selection, null);
				assertTrue(monitor.isCanceled());
				assertTrue(monitor.wasCanceled());
			} finally {
				monitor.close();
			}
			assertEquals(before, display.getShells().length, "the dialog closed");
		});
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException e) {
			throw new AssertionError(e);
		}
	}

	private static Button button(Composite parent) {
		for (Control child : parent.getChildren()) {
			if (child instanceof Button button) {
				return button;
			}
			Button nested = child instanceof Composite composite ? button(composite) : null;
			if (nested != null) {
				return nested;
			}
		}
		return null;
	}
}
