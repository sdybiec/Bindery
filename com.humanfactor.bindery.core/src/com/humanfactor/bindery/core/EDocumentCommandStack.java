/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.bindery.core;

import org.eclipse.emf.common.command.CommandStack;

/**
 * The command stack of a document's editing domain (SPI-06). Every edit goes through it, so it knows whether
 * the document has changes not yet saved, and tells listeners when that changes, such as for an editor's
 * dirty marker. {@link BasicEDocumentCommandStack} implements it; engines extend that class, as the XMI
 * engine does to run each command in a Tessera operation for a partitioned document (FS-03).
 */
public interface EDocumentCommandStack extends CommandStack {

	/**
	 * @return whether the stack has changes not yet saved: a command executed, undone or redone since the last
	 *         {@link #saveIsDone()}, or {@link #markSaveNeeded()}
	 */
	boolean isSaveNeeded();

	/** Save is done: the document as saved is the document as the stack leaves it. */
	void saveIsDone();

	/**
	 * For engines: the document has changes that no command made, such as an upgrade on Open (SPI-05), so
	 * {@link #isSaveNeeded()} is true until the next {@link #saveIsDone()} or {@link #flush()}.
	 */
	void markSaveNeeded();

	/** Adds a listener that hears when {@link #isSaveNeeded()} changes; adding one twice has no effect. */
	void addSaveNeededListener(SaveNeededListener listener);

	void removeSaveNeededListener(SaveNeededListener listener);

	/** Hears when a command stack's {@link #isSaveNeeded()} changes. */
	@FunctionalInterface
	interface SaveNeededListener {

		/** @param saveNeeded the stack's new {@link EDocumentCommandStack#isSaveNeeded()} */
		void saveNeededChanged(EDocumentCommandStack stack, boolean saveNeeded);
	}
}
