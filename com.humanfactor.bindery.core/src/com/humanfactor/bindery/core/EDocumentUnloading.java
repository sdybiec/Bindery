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

import java.util.Collection;
import java.util.concurrent.Executor;

/**
 * A document whose engine can unload parts of its model to save memory, such as a partitioned XMI document with an
 * eviction budget (02-engines.md, Partitioning, Eviction). A view over the model tells it what it shows, so those
 * parts are unloaded last, and refreshes after parts are unloaded, when it holds unloaded copies of the elements.
 * An unloaded copy keeps its ID, so a viewer should find its elements by ID rather than by Java identity.
 * <p>
 * The generated editor does all this through {@code EDocumentEditorSupport.manage}; a hand-written view uses this
 * interface directly. A document that never unloads anything answers {@code false} to {@link #isUnloading()}, and
 * the other methods do nothing.
 */
public interface EDocumentUnloading {

	/** @return whether parts of the model may be unloaded: false when no budget is set */
	boolean isUnloading();

	/**
	 * What the views show now, such as their selection and expanded tree nodes, replacing what was reported
	 * before. The parts of the model they are in are unloaded only when nothing else can go. Loads nothing;
	 * elements that are not model objects are ignored. May be called on any thread.
	 */
	void show(Collection<?> elements);

	/**
	 * Runs {@code refresh} on {@code executor} once after parts of the model are unloaded, however many went at
	 * once: in SWT, {@code display::asyncExec}.
	 *
	 * @return closing it stops the refreshes
	 */
	AutoCloseable onUnloaded(Executor executor, Runnable refresh);
}
