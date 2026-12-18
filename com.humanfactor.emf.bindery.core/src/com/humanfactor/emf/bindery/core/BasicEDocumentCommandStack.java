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

import org.eclipse.emf.common.command.BasicCommandStack;
import org.eclipse.emf.common.command.Command;

/**
 * The base {@link EDocumentCommandStack} (SPI-06): EMF's {@link BasicCommandStack}, which tells
 * {@link SaveNeededListener}s when {@link #isSaveNeeded()} changes. Execute, Undo, Redo, {@link #saveIsDone()},
 * {@link #markSaveNeeded()} and {@link #flush()} can each change it. It also tells {@link ExecutionListener}s
 * when each Execute, Undo and Redo starts and ends, and runs each inside its {@link EDocumentStackOperation}.
 * The bookkeeping is {@link EDocumentStackSupport}'s.
 */
public class BasicEDocumentCommandStack extends BasicCommandStack implements EDocumentCommandStack {

	private final EDocumentStackSupport support;

	public BasicEDocumentCommandStack() {
		this(EDocumentStackOperation.NONE);
	}

	/** @param operation what to run each Execute, Undo and Redo inside, such as a partitioned document's */
	public BasicEDocumentCommandStack(EDocumentStackOperation operation) {
		support = new EDocumentStackSupport(this, super::isSaveNeeded, operation, this::listenerFailed);
		// Execute, Undo, Redo and flush notify command stack listeners.
		addCommandStackListener(event -> saveNeededMayHaveChanged());
	}

	@Override
	public void execute(Command command) {
		support.run(Execution.EXECUTE, command, () -> super.execute(command));
	}

	@Override
	public void undo() {
		support.run(Execution.UNDO, getUndoCommand(), super::undo);
	}

	@Override
	public void redo() {
		support.run(Execution.REDO, getRedoCommand(), super::redo);
	}

	/** Whether {@link #handleError} is handling a listener's failure rather than a command's. */
	private boolean listenerFailing;

	/**
	 * Handles what a command threw, as EMF's stack does, and reports it to the execution listeners (SPI-06). Also
	 * called for a listener that throws, which is not reported to the others as a command's failure.
	 */
	@Override
	protected void handleError(Exception exception) {
		if (!listenerFailing) {
			support.commandFailed(exception);
		}
		super.handleError(exception);
	}

	private void listenerFailed(RuntimeException exception) {
		boolean outer = listenerFailing;
		listenerFailing = true;
		try {
			handleError(exception);
		} finally {
			listenerFailing = outer;
		}
	}

	@Override
	public boolean isSaveNeeded() {
		return support.isSaveNeeded();
	}

	@Override
	public void saveIsDone() {
		super.saveIsDone();
		support.saveIsDone();
	}

	@Override
	public void markSaveNeeded() {
		support.markSaveNeeded();
	}

	@Override
	public void flush() {
		support.unmark();
		super.flush();
		support.saveNeededMayHaveChanged();
	}

	@Override
	public void addSaveNeededListener(SaveNeededListener listener) {
		support.addSaveNeededListener(listener);
	}

	@Override
	public void removeSaveNeededListener(SaveNeededListener listener) {
		support.removeSaveNeededListener(listener);
	}

	@Override
	public void addExecutionListener(ExecutionListener listener) {
		support.addExecutionListener(listener);
	}

	@Override
	public void removeExecutionListener(ExecutionListener listener) {
		support.removeExecutionListener(listener);
	}

	/** Tells the listeners if {@link #isSaveNeeded()} differs from what they last heard. */
	protected void saveNeededMayHaveChanged() {
		support.saveNeededMayHaveChanged();
	}
}
