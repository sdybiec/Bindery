/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.bindery.core.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.common.command.IdentityCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.bindery.core.EDocumentCommandStack.SaveNeededListener;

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
}
