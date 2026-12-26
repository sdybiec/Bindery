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

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

/**
 * Answers a modal dialog a test is about to open: once a shell with the dialog's title shows, it runs an
 * action on it, such as pressing a button. It finds the dialog by its title, not by the order of the
 * display's shells, which differs between platforms. If the dialog does not show within
 * {@link #TIMEOUT_MILLIS}, or the action fails, it closes every dialog so the test goes on and fails
 * instead of waiting forever.
 */
final class DialogDriver {

	static final long TIMEOUT_MILLIS = 10_000;

	private final Display display;
	private final Shell parent;
	private final List<String> failures = new ArrayList<>();
	private boolean stopped;

	DialogDriver(Display display, Shell parent) {
		this.display = display;
		this.parent = parent;
	}

	/** Runs {@code action} on the dialog titled {@code title} once it shows, on the display's thread. */
	void when(String title, Consumer<Shell> action) {
		poll(title, action, System.currentTimeMillis() + TIMEOUT_MILLIS);
	}

	/** Presses the button labeled {@code label} in the dialog titled {@code title} once it shows. */
	void press(String title, String label) {
		when(title, shell -> {
			var button = EDocumentDialogsTest.button(shell, label);
			if (button == null) {
				throw new AssertionError("The dialog " + title + " has no button " + label);
			}
			EDocumentDialogsTest.press(button);
		});
	}

	/** Fails if a dialog titled {@code title} shows before {@link #stop}, and closes it, so the test doesn't hang. */
	void never(String title) {
		display.timerExec(20, () -> {
			if (stopped) {
				return;
			}
			if (find(title) != null) {
				failures.add("The dialog " + title + " showed");
				closeDialogs();
			}
			never(title);
		});
	}

	private void poll(String title, Consumer<Shell> action, long deadline) {
		display.timerExec(20, () -> {
			if (stopped) {
				return;
			}
			Shell shell = find(title);
			if (shell != null) {
				try {
					action.accept(shell);
				} catch (RuntimeException | AssertionError e) {
					failures.add(String.valueOf(e));
					closeDialogs();
				}
			} else if (System.currentTimeMillis() > deadline) {
				failures.add("No dialog titled " + title + " showed within " + TIMEOUT_MILLIS + " ms");
				closeDialogs();
			} else {
				poll(title, action, deadline);
			}
		});
	}

	private Shell find(String title) {
		for (Shell shell : display.getShells()) {
			if (shell != parent && !shell.isDisposed() && shell.isVisible() && title.equals(shell.getText())) {
				return shell;
			}
		}
		return null;
	}

	private void closeDialogs() {
		for (Shell shell : display.getShells()) {
			if (shell != parent && !shell.isDisposed()) {
				shell.close();
			}
		}
	}

	/** Stops answering, and fails if an answer could not be given. Call after each test. */
	void stop() {
		stopped = true;
		assertEquals(List.of(), failures);
	}
}
