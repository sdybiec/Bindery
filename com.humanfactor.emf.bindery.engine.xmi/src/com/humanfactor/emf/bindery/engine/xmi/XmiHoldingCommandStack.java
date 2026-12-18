/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi;

import java.util.function.BiFunction;

import org.eclipse.emf.common.command.Command;

import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.core.EDocumentStackSupport;
import com.humanfactor.emf.partitioning.core.DefaultPartitionManager;
import com.humanfactor.emf.partitioning.edit.HoldingCommandStack;

/**
 * The command stack of a partitioned document with an eviction budget (FS-03, Eviction): Tessera's
 * {@link HoldingCommandStack}, which keeps loaded the partitions its undo history acts on, up to a limit, with the
 * bookkeeping every document's stack has (SPI-06). A command that throws is reported to the execution listeners
 * with {@code failed}, as the {@link com.humanfactor.emf.bindery.core.EDocumentException} it maps to (EDOC-307 for a
 * change to an element that was unloaded), and when the history drops its oldest commands to stay within the
 * limit, they hear {@code historyShortened}.
 */
final class XmiHoldingCommandStack extends HoldingCommandStack implements EDocumentCommandStack {

	private final EDocumentStackSupport support;
	/** The command being executed, undone or redone, to name in a failure; {@code null} between them. */
	private Command running;

	/**
	 * @param maxHeldPartitions the most partitions the undo history keeps loaded
	 * @param operation         what each Execute, Undo and Redo runs inside: the document's Tessera operation
	 * @param failures          maps what a command threw, and the command, to what the listeners hear
	 */
	XmiHoldingCommandStack(DefaultPartitionManager manager, int maxHeldPartitions, EDocumentStackOperation operation,
			BiFunction<Exception, Command, Exception> failures) {
		this(manager, maxHeldPartitions, operation, failures, new Holder());
	}

	private XmiHoldingCommandStack(DefaultPartitionManager manager, int maxHeldPartitions,
			EDocumentStackOperation operation, BiFunction<Exception, Command, Exception> failures, Holder holder) {
		// HoldingCommandStack's callbacks run only once a command runs, after the support exists.
		super(manager, maxHeldPartitions, e -> holder.stack.failed(failures.apply(e, holder.stack.running), e),
				count -> holder.stack.support.historyShortened(count));
		holder.stack = this;
		support = new EDocumentStackSupport(this, super::isSaveNeeded, operation, this::log);
		addCommandStackListener(event -> support.saveNeededMayHaveChanged());
	}

	/** Lets the constructor's callbacks reach the stack once it exists. */
	private static final class Holder {
		XmiHoldingCommandStack stack;
	}

	private void failed(Exception reported, Exception thrown) {
		support.commandFailed(reported);
		log(thrown);
	}

	/** Logs as EMF's {@code BasicCommandStack} does. */
	private void log(Exception exception) {
		org.eclipse.emf.edit.EMFEditPlugin.INSTANCE.log(exception);
	}

	@Override
	public void execute(Command command) {
		run(Execution.EXECUTE, command, () -> super.execute(command));
	}

	@Override
	public void undo() {
		run(Execution.UNDO, getUndoCommand(), super::undo);
	}

	@Override
	public void redo() {
		run(Execution.REDO, getRedoCommand(), super::redo);
	}

	private void run(Execution execution, Command command, Runnable action) {
		Command outer = running;
		running = command;
		try {
			support.run(execution, command, action);
		} finally {
			running = outer;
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
}
