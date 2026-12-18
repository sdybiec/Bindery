/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.common.command.AbstractCommand;
import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.command.IdentityCommand;
import org.eclipse.emf.common.command.UnexecutableCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.Execution;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.ExecutionListener;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.SaveNeededListener;

/** The base command stack (SPI-06) and what it tells save-needed listeners. */
class BasicEDocumentCommandStackTest {

	BasicEDocumentCommandStack stack;
	List<Boolean> heard;
	SaveNeededListener listener;

	@BeforeEach
	void setUp() {
		stack = new BasicEDocumentCommandStack() {
			@Override
			protected void handleError(Exception exception) {
				// The failing listener's exception is expected; don't print it.
			}
		};
		heard = new ArrayList<>();
		listener = (s, saveNeeded) -> heard.add(saveNeeded);
		stack.addSaveNeededListener(listener);
	}

	@Test
	void spi06_listenersHearEachChangeOfSaveNeeded() {
		stack.execute(new IdentityCommand());
		stack.execute(new IdentityCommand()); // still needed: heard once
		stack.undo();
		stack.undo();
		stack.redo();
		stack.saveIsDone();
		assertEquals(List.of(true, false, true, false), heard);
		assertFalse(stack.isSaveNeeded());
	}

	@Test
	void spi06_markSaveNeededLastsUntilSaveOrFlush() {
		stack.markSaveNeeded();
		assertTrue(stack.isSaveNeeded());
		stack.execute(new IdentityCommand());
		stack.undo();
		assertTrue(stack.isSaveNeeded(), "undo does not take back a change no command made");
		stack.saveIsDone();
		stack.markSaveNeeded();
		stack.flush();
		assertFalse(stack.isSaveNeeded());
		assertEquals(List.of(true, false, true, false), heard);
	}

	@Test
	void spi06_listenersAreAddedOnceAndCanBeRemoved() {
		stack.addSaveNeededListener(listener);
		stack.execute(new IdentityCommand());
		stack.removeSaveNeededListener(listener);
		stack.undo();
		assertEquals(List.of(true), heard);
	}

	@Test
	void spi06_aFailingListenerDoesNotStopTheOthers() {
		BasicEDocumentCommandStack failing = new BasicEDocumentCommandStack() {
			@Override
			protected void handleError(Exception exception) {
				heard.add(null);
			}
		};
		failing.addSaveNeededListener((s, saveNeeded) -> {
			throw new IllegalStateException("listener failed");
		});
		failing.addSaveNeededListener(listener);
		failing.execute(new IdentityCommand());
		assertTrue(failing.isSaveNeeded());
		assertEquals(2, heard.size());
		assertEquals(Boolean.TRUE, heard.get(1));
	}

	/** Records what execution listeners hear, and what happens in between. */
	static final class Log implements ExecutionListener {

		final List<String> lines = new ArrayList<>();

		@Override
		public void started(EDocumentCommandStack stack, Execution execution, Command command) {
			lines.add("start " + execution + " " + label(command));
		}

		@Override
		public void ended(EDocumentCommandStack stack, Execution execution, Command command) {
			lines.add("end " + execution + " " + label(command));
		}

		static String label(Command command) {
			return command == null ? "none" : command.getLabel();
		}
	}

	/** A command that logs when it runs, and can run another command on the stack while it does. */
	final class Step extends AbstractCommand {

		final Log log;
		final Command inner;

		Step(String label, Log log, Command inner) {
			super(label);
			this.log = log;
			this.inner = inner;
		}

		@Override
		protected boolean prepare() {
			return true;
		}

		@Override
		public void execute() {
			log.lines.add("execute " + getLabel());
			if (inner != null) {
				stack.execute(inner);
			}
		}

		@Override
		public void undo() {
			log.lines.add("undo " + getLabel());
		}

		@Override
		public void redo() {
			log.lines.add("redo " + getLabel());
		}
	}

	@Test
	void spi06_executionListenersHearEachExecuteUndoAndRedoStartAndEnd() {
		Log log = new Log();
		stack.addExecutionListener(log);
		stack.addCommandStackListener(event -> log.lines.add("stack changed"));
		stack.execute(new Step("a", log, null));
		stack.undo();
		stack.redo();
		assertEquals(List.of(
				"start EXECUTE a", "execute a", "stack changed", "end EXECUTE a",
				"start UNDO a", "undo a", "stack changed", "end UNDO a",
				"start REDO a", "redo a", "stack changed", "end REDO a"), log.lines);
	}

	@Test
	void spi06_aCommandExecutedWhileAnotherRunsIsHeardInsideIt() {
		Log log = new Log();
		stack.addExecutionListener(log);
		stack.execute(new Step("outer", log, new Step("inner", log, null)));
		assertEquals(List.of(
				"start EXECUTE outer", "execute outer",
				"start EXECUTE inner", "execute inner", "end EXECUTE inner",
				"end EXECUTE outer"), log.lines);
	}

	@Test
	void spi06_everyStartHasItsEndEvenWhenNothingRuns() {
		Log log = new Log();
		stack.addExecutionListener(log);
		stack.execute(UnexecutableCommand.INSTANCE);
		stack.undo(); // nothing to undo
		stack.execute(new AbstractCommand("fails") {
			@Override
			protected boolean prepare() {
				return true;
			}

			@Override
			public void execute() {
				throw new IllegalStateException("command failed");
			}

			@Override
			public void redo() {
			}
		});
		assertEquals(List.of(
				"start EXECUTE " + UnexecutableCommand.INSTANCE.getLabel(),
				"end EXECUTE " + UnexecutableCommand.INSTANCE.getLabel(),
				"start UNDO none", "end UNDO none",
				"start EXECUTE fails", "end EXECUTE fails"), log.lines);
	}

	@Test
	void spi06_executionListenersAreAddedOnceAndCanBeRemoved() {
		Log log = new Log();
		stack.addExecutionListener(log);
		stack.addExecutionListener(log);
		stack.execute(new IdentityCommand("a"));
		stack.removeExecutionListener(log);
		stack.undo();
		assertEquals(List.of("start EXECUTE a", "end EXECUTE a"), log.lines);
	}

	@Test
	void spi06_aFailingExecutionListenerDoesNotStopTheCommandOrTheOthers() {
		Log log = new Log();
		stack.addExecutionListener(new ExecutionListener() {
			@Override
			public void started(EDocumentCommandStack s, Execution execution, Command command) {
				throw new IllegalStateException("listener failed");
			}
		});
		stack.addExecutionListener(log);
		stack.execute(new Step("a", log, null));
		assertEquals(List.of("start EXECUTE a", "execute a", "end EXECUTE a"), log.lines);
		assertTrue(stack.canUndo());
	}
}
