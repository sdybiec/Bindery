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

import java.time.Instant;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;

/**
 * A read-only copy of a stored document, held in memory, that follows the newest version by itself (REP-02 to REP-04).
 * {@link EDocumentReplicas#open} opens it.
 * <p>
 * It isn't an {@link EDocument}: it has no Save, undo, conflicts or editing domain. Any thread may use it, and many can
 * read at once.
 */
public interface EDocumentReplica extends AutoCloseable {

	/** @return the document's URI */
	URI getURI();

	/**
	 * Reads the model, which doesn't change until {@code reader} returns, so all it sees belongs to one version (REP-02).
	 * <p>
	 * An update waits for running readers, so a reader must be quick and not wait for the network. It returns values or
	 * copies: elements of the model must not be used after it returned, and never be changed. A reader may call this
	 * method again, and sees the same version there.
	 *
	 * @return what {@code reader} returned
	 * @throws E                     if {@code reader} throws it
	 * @throws IllegalStateException if an update failed halfway and there is no usable model until the server can be
	 *                               reached; the cause is {@link #getProblem}
	 */
	<T, E extends Exception> T read(Reader<T, E> reader) throws E;

	/**
	 * @return the version this replica has now, to show or to compare for equality. It can be older than one before it, if
	 *         the server was restored from a backup.
	 */
	String getVersion();

	/** @return when this was last known to be the newest version, or null if that isn't known since it opened */
	Instant getLastCurrent();

	/**
	 * Tells why the replica may be out of date (REP-04). It keeps trying by itself, unless the document was deleted
	 * (EDOC-101).
	 *
	 * @return the failure of the last attempt to reach the server or to update, or null if it succeeded
	 */
	EDocumentException getProblem();

	/**
	 * Brings the replica up to date now. Not needed normally.
	 *
	 * @throws EDocumentException    if that fails; the replica keeps the version it has
	 * @throws IllegalStateException if a reader calls this, or the replica is closed
	 */
	void refresh(Monitor monitor) throws EDocumentException;

	/**
	 * Stops following the server, and saves the model if the replica has a folder. The model can still be read.
	 *
	 * @throws IllegalStateException if a reader calls this
	 */
	@Override
	void close();

	/** Reads the model of a replica. */
	@FunctionalInterface
	interface Reader<T, E extends Exception> {

		/** @return the result: values or copies, not elements of {@code model} */
		T read(EDocumentReplicaModel model) throws E;
	}
}
