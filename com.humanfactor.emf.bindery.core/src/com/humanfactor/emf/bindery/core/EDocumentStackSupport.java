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

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.eclipse.emf.common.command.Command;

import com.humanfactor.emf.bindery.core.EDocumentCommandStack.Execution;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.ExecutionListener;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.SaveNeededListener;

/**
 * The bookkeeping an {@link EDocumentCommandStack} needs beyond EMF's own stack (SPI-06): its save-needed and
 * execution listeners, {@link EDocumentCommandStack#markSaveNeeded()}, and the
 * {@link EDocumentStackOperation} around each Execute, Undo and Redo. {@link BasicEDocumentCommandStack}
 * uses it; so can a stack that extends another EMF stack, such as a transactional one, so it behaves as the
 * engines' own.
 * <p>
 * The stack calls {@link #run} for each Execute, Undo and Redo, {@link #saveIsDone()} after its own,
 * {@link #unmark()} before its own flush and {@link #saveNeededMayHaveChanged()} after it, and
 * {@link #saveNeededMayHaveChanged()} from a command stack listener.
 */
public final class EDocumentStackSupport {

	private final EDocumentCommandStack stack;
	private final BooleanSupplier stackSaveNeeded;
	private final EDocumentStackOperation operation;
	private final Consumer<RuntimeException> errors;
	private final List<SaveNeededListener> saveNeededListeners = new CopyOnWriteArrayList<>();
	private final List<ExecutionListener> executionListeners = new CopyOnWriteArrayList<>();
	/** Whether {@link #markSaveNeeded()} was called since the last save or flush. */
	private boolean marked;
	/** {@link #isSaveNeeded()} as listeners last heard it. */
	private boolean lastSaveNeeded;
	/** What the command running now threw, reported before its end; {@code null} while it has not. */
	private Exception failure;

	/**
	 * @param stack           the stack this supports, as listeners are told it
	 * @param stackSaveNeeded whether the stack itself has changes not yet saved, such as EMF's
	 *                        {@code BasicCommandStack.isSaveNeeded()}
	 * @param operation       what to run each Execute, Undo and Redo inside
	 * @param errors          handles a listener's failure, such as {@code BasicCommandStack.handleError}
	 */
	public EDocumentStackSupport(EDocumentCommandStack stack, BooleanSupplier stackSaveNeeded,
			EDocumentStackOperation operation, Consumer<RuntimeException> errors) {
		this.stack = stack;
		this.stackSaveNeeded = stackSaveNeeded;
		this.operation = operation == null ? EDocumentStackOperation.NONE : operation;
		this.errors = errors;
	}

	/**
	 * Runs one Execute, Undo or Redo: inside the operation, telling the execution listeners when it starts and
	 * ends, even if it fails.
	 */
	public void run(Execution execution, Command command, Runnable action) {
		operation.run(() -> {
			Exception outer = failure;
			failure = null;
			started(execution, command);
			try {
				action.run();
			} finally {
				Exception failed = failure;
				failure = outer;
				if (failed != null) {
					failed(execution, command, failed);
				}
				ended(execution, command);
			}
		});
	}

	/**
	 * The command running now threw: its listeners hear it with {@code failed} before its end. A stack calls it
	 * from {@code handleError}, where EMF's stacks would only log the failure. Outside a command it does nothing.
	 *
	 * @param exception what the command threw, or the {@link EDocumentException} it maps to
	 */
	public void commandFailed(Exception exception) {
		if (failure == null) {
			failure = exception;
		}
	}

	/** The stack dropped its {@code count} oldest commands from the history: its listeners hear it. */
	public void historyShortened(int count) {
		for (ExecutionListener listener : executionListeners) {
			try {
				listener.historyShortened(stack, count);
			} catch (RuntimeException e) {
				errors.accept(e);
			}
		}
	}

	private void failed(Execution execution, Command command, Exception exception) {
		for (ExecutionListener listener : executionListeners) {
			try {
				listener.failed(stack, execution, command, exception);
			} catch (RuntimeException e) {
				errors.accept(e);
			}
		}
	}

	/** @return whether the stack has changes not yet saved, including {@link #markSaveNeeded()} */
	public boolean isSaveNeeded() {
		return marked || stackSaveNeeded.getAsBoolean();
	}

	/** Call after the stack's own save is done. */
	public void saveIsDone() {
		marked = false;
		saveNeededMayHaveChanged();
	}

	public void markSaveNeeded() {
		marked = true;
		saveNeededMayHaveChanged();
	}

	/** Forgets {@link #markSaveNeeded()}: call before the stack's own flush. */
	public void unmark() {
		marked = false;
	}

	public void addSaveNeededListener(SaveNeededListener listener) {
		if (!saveNeededListeners.contains(listener)) {
			saveNeededListeners.add(listener);
		}
	}

	public void removeSaveNeededListener(SaveNeededListener listener) {
		saveNeededListeners.remove(listener);
	}

	public void addExecutionListener(ExecutionListener listener) {
		if (!executionListeners.contains(listener)) {
			executionListeners.add(listener);
		}
	}

	public void removeExecutionListener(ExecutionListener listener) {
		executionListeners.remove(listener);
	}

	private void started(Execution execution, Command command) {
		for (ExecutionListener listener : executionListeners) {
			try {
				listener.started(stack, execution, command);
			} catch (RuntimeException e) {
				errors.accept(e);
			}
		}
	}

	private void ended(Execution execution, Command command) {
		for (ExecutionListener listener : executionListeners) {
			try {
				listener.ended(stack, execution, command);
			} catch (RuntimeException e) {
				errors.accept(e);
			}
		}
	}

	/** Tells the listeners if {@link #isSaveNeeded()} differs from what they last heard. */
	public void saveNeededMayHaveChanged() {
		boolean saveNeeded = isSaveNeeded();
		if (saveNeeded == lastSaveNeeded) {
			return;
		}
		lastSaveNeeded = saveNeeded;
		for (SaveNeededListener listener : saveNeededListeners) {
			try {
				listener.saveNeededChanged(stack, saveNeeded);
			} catch (RuntimeException e) {
				// A failing listener must not stop the edit or the others from hearing it.
				errors.accept(e);
			}
		}
	}
}
