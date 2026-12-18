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

import java.lang.System.Logger.Level;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The listeners of one document or registry (SPI-11), for engines to keep. Listeners may be added and
 * removed while they are being told something; one that throws is logged and the others are still told.
 *
 * @param <L> the listener type
 */
public final class EDocumentListeners<L> {

	private static final System.Logger LOG = System.getLogger(EDocumentListeners.class.getName());

	private final List<L> listeners = new CopyOnWriteArrayList<>();

	/** Adds {@code listener}, unless it is already there. */
	public void add(L listener) {
		if (listener == null) {
			throw new IllegalArgumentException("listener is null");
		}
		if (!listeners.contains(listener)) {
			listeners.add(listener);
		}
	}

	/** Removes {@code listener}, if it is there. */
	public void remove(L listener) {
		listeners.remove(listener);
	}

	/** @return whether there are no listeners */
	public boolean isEmpty() {
		return listeners.isEmpty();
	}

	/** Tells every listener, in the order they were added. */
	public void fire(Consumer<? super L> event) {
		for (L listener : listeners) {
			try {
				event.accept(listener);
			} catch (RuntimeException | LinkageError e) {
				LOG.log(Level.ERROR, "A Bindery document listener failed", e);
			}
		}
	}
}
