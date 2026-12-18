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

import java.util.Collection;
import java.util.concurrent.Executor;

import org.eclipse.emf.ecore.resource.Resource;

/**
 * A document whose engine can unload parts of its model to save memory, such as a partitioned XMI document with an
 * eviction budget (02-engines.md, Partitioning, Eviction). A view over the model tells it what it shows, so those
 * parts are unloaded last, and refreshes after parts are unloaded, when it holds unloaded copies of the elements.
 * An unloaded copy keeps its ID, so a viewer should find its elements by ID rather than by Java identity.
 * <p>
 * The generated editor does all this through {@code EDocumentEditorSupport.manage}; a hand-written view uses this
 * interface directly. A document that never unloads anything answers {@code false} to {@link #isUnloading()}, and
 * {@link #show}, {@link #select} and {@link #onUnloaded} do nothing.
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
	 * What the views have selected now, replacing what was selected before. The parts of the model the selected
	 * elements are in stay loaded until the selection changes, whatever else is loaded meanwhile, since actions and
	 * the Properties view change the selected elements: a change to an unloaded copy would be refused (EDOC-307).
	 * These parts count against the budget, so a budget should leave room for at least two more beyond what the
	 * views select and show. Loads nothing: give it the live elements ({@link #current}); unloaded copies and
	 * elements that are not model objects are ignored. May be called on any thread.
	 */
	void select(Collection<?> selected);

	/**
	 * The live element for {@code element}, an unloaded copy of a model element, loading its part of the model:
	 * actions and property sheets act on the live element, since a change to an unloaded copy is refused
	 * (EDOC-307). Use it on what a view hands out, such as its selection.
	 *
	 * @return the live element; {@code element} itself if it is live or not a model object; {@code null} if it was
	 *         deleted since
	 */
	Object current(Object element);

	/**
	 * @return whether {@code resource} holds one part of the model rather than the document itself, such as a
	 *         partition of a partitioned XMI document: a view over the resource set leaves such resources out, since
	 *         their elements already show under the document's root
	 */
	boolean isPart(Resource resource);

	/**
	 * Runs {@code refresh} on {@code executor} once after parts of the model are unloaded, however many went at
	 * once: in SWT, {@code display::asyncExec}.
	 *
	 * @return closing it stops the refreshes
	 */
	AutoCloseable onUnloaded(Executor executor, Runnable refresh);
}
