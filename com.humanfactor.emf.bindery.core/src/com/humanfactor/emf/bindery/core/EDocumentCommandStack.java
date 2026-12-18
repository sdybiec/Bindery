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

import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.command.CommandStack;

/**
 * The command stack of a document's editing domain (SPI-06). Every edit goes through it, so it knows whether
 * the document has changes not yet saved, and tells listeners when that changes, such as for an editor's
 * dirty marker. {@link BasicEDocumentCommandStack} implements it, running each command inside an
 * {@link EDocumentStackOperation}, such as a Tessera operation for a partitioned document (FS-03); a stack that
 * extends another EMF stack, such as one an {@link EDocumentEditingDomainFactory} supplies, can implement it
 * with {@link EDocumentStackSupport}. It also tells
 * {@link ExecutionListener}s when each Execute, Undo and Redo starts and ends, so that a client can treat the
 * changes in between as one.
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

	/** Adds a listener that hears when each Execute, Undo and Redo starts and ends; adding one twice has no effect. */
	void addExecutionListener(ExecutionListener listener);

	void removeExecutionListener(ExecutionListener listener);

	/** What a stack is doing with a command. */
	enum Execution {
		EXECUTE, UNDO, REDO
	}

	/**
	 * Hears when a command stack starts and ends an Execute, Undo or Redo (SPI-06), such as to handle the
	 * notifications sent in between as one batch.
	 * <p>
	 * {@link #started} comes before the command does anything, and {@link #ended} after it, after the stack's
	 * {@link org.eclipse.emf.common.command.CommandStackListener}s, even if the command failed or could not run.
	 * Every start has its end. A command that throws, which EMF's stacks catch and only log, is reported with
	 * {@link #failed} before the end, so that the application can tell the user. A command executed on the same
	 * stack while another runs, such as by a listener,
	 * is heard inside it: its start and end come between the outer start and end. A listener added or removed
	 * while a command runs may hear only one of that command's start and end.
	 */
	interface ExecutionListener {

		/**
		 * @param command the command to execute, or for Undo and Redo the one to be undone or redone; {@code null}
		 *                when there is none
		 */
		default void started(EDocumentCommandStack stack, Execution execution, Command command) {
		}

		/** @param command the same command as {@link #started} was given */
		default void ended(EDocumentCommandStack stack, Execution execution, Command command) {
		}

		/**
		 * The command threw, so it changed nothing it could undo and is not in the history. Comes before
		 * {@link #ended}.
		 *
		 * @param failure what it threw, or an {@link EDocumentException} when it maps to an error code, such as
		 *                EDOC-307 for a change to an element that was unloaded to save memory (FS-03)
		 */
		default void failed(EDocumentCommandStack stack, Execution execution, Command command, Exception failure) {
		}

		/**
		 * The stack dropped its {@code count} oldest commands from the history, so Undo now goes back less far,
		 * such as to keep the partitions the history needs within a limit (FS-03).
		 */
		default void historyShortened(EDocumentCommandStack stack, int count) {
		}
	}

	/** Hears when a command stack's {@link #isSaveNeeded()} changes. */
	@FunctionalInterface
	interface SaveNeededListener {

		/** @param saveNeeded the stack's new {@link EDocumentCommandStack#isSaveNeeded()} */
		void saveNeededChanged(EDocumentCommandStack stack, boolean saveNeeded);
	}
}
