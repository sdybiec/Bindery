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

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.emf.common.command.BasicCommandStack;
import org.eclipse.emf.common.command.Command;

/**
 * The base {@link EDocumentCommandStack} (SPI-06): EMF's {@link BasicCommandStack}, which tells
 * {@link SaveNeededListener}s when {@link #isSaveNeeded()} changes. Execute, Undo, Redo, {@link #saveIsDone()},
 * {@link #markSaveNeeded()} and {@link #flush()} can each change it. It also tells {@link ExecutionListener}s
 * when each Execute, Undo and Redo starts and ends.
 */
public class BasicEDocumentCommandStack extends BasicCommandStack implements EDocumentCommandStack {

	private final List<SaveNeededListener> saveNeededListeners = new CopyOnWriteArrayList<>();
	private final List<ExecutionListener> executionListeners = new CopyOnWriteArrayList<>();
	/** Whether {@link #markSaveNeeded()} was called since the last save or flush. */
	private boolean marked;
	/** {@link #isSaveNeeded()} as listeners last heard it. */
	private boolean lastSaveNeeded;

	public BasicEDocumentCommandStack() {
		// Execute, Undo, Redo and flush notify command stack listeners.
		addCommandStackListener(event -> saveNeededMayHaveChanged());
	}

	@Override
	public void execute(Command command) {
		started(Execution.EXECUTE, command);
		try {
			super.execute(command);
		} finally {
			ended(Execution.EXECUTE, command);
		}
	}

	@Override
	public void undo() {
		Command command = getUndoCommand();
		started(Execution.UNDO, command);
		try {
			super.undo();
		} finally {
			ended(Execution.UNDO, command);
		}
	}

	@Override
	public void redo() {
		Command command = getRedoCommand();
		started(Execution.REDO, command);
		try {
			super.redo();
		} finally {
			ended(Execution.REDO, command);
		}
	}

	@Override
	public boolean isSaveNeeded() {
		return marked || super.isSaveNeeded();
	}

	@Override
	public void saveIsDone() {
		super.saveIsDone();
		marked = false;
		saveNeededMayHaveChanged();
	}

	@Override
	public void markSaveNeeded() {
		marked = true;
		saveNeededMayHaveChanged();
	}

	@Override
	public void flush() {
		marked = false;
		super.flush();
		saveNeededMayHaveChanged();
	}

	@Override
	public void addSaveNeededListener(SaveNeededListener listener) {
		if (!saveNeededListeners.contains(listener)) {
			saveNeededListeners.add(listener);
		}
	}

	@Override
	public void removeSaveNeededListener(SaveNeededListener listener) {
		saveNeededListeners.remove(listener);
	}

	@Override
	public void addExecutionListener(ExecutionListener listener) {
		if (!executionListeners.contains(listener)) {
			executionListeners.add(listener);
		}
	}

	@Override
	public void removeExecutionListener(ExecutionListener listener) {
		executionListeners.remove(listener);
	}

	private void started(Execution execution, Command command) {
		for (ExecutionListener listener : executionListeners) {
			try {
				listener.started(this, execution, command);
			} catch (RuntimeException e) {
				handleError(e);
			}
		}
	}

	private void ended(Execution execution, Command command) {
		for (ExecutionListener listener : executionListeners) {
			try {
				listener.ended(this, execution, command);
			} catch (RuntimeException e) {
				handleError(e);
			}
		}
	}

	/** Tells the listeners if {@link #isSaveNeeded()} differs from what they last heard. */
	protected void saveNeededMayHaveChanged() {
		boolean saveNeeded = isSaveNeeded();
		if (saveNeeded == lastSaveNeeded) {
			return;
		}
		lastSaveNeeded = saveNeeded;
		for (SaveNeededListener listener : saveNeededListeners) {
			try {
				listener.saveNeededChanged(this, saveNeeded);
			} catch (RuntimeException e) {
				// A failing listener must not stop the edit or the others from hearing it.
				handleError(e);
			}
		}
	}
}
