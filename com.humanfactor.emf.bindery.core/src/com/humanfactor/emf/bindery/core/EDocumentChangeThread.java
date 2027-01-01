/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core;

import java.util.concurrent.Executor;

/**
 * The thread on which other users' changes come into an open document ({@link EDocument#OPTION_CHANGE_THREAD},
 * SPI-11), usually the user interface's: in SWT, {@code execute} is {@code display::asyncExec}.
 * <p>
 * {@code execute} must return without waiting for the work, and run it on that thread, in turn. The work may be a
 * user's whole commit, with the notifications and the document's listeners. An action of the document that runs on
 * the thread and waits for a change, such as Save, brings the changes in itself meanwhile. So don't let the thread
 * wait in another way for an action that runs on another thread: that action may wait for a change.
 */
public interface EDocumentChangeThread extends Executor {

	/** @return whether the caller runs on this thread */
	boolean isCurrent();
}
