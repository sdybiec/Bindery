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

/**
 * Hears of a replica's updates (REP-03). The methods are called one at a time, normally on a thread of the engine's own,
 * and the next update waits until they return. They may read the replica. One that throws is logged, and hears the next
 * change.
 */
public interface EDocumentReplicaListener {

	/** The replica has another version, which readers can see now. */
	default void changed(EDocumentReplica replica, EDocumentReplicaChange change) {
	}

	/** The document was deleted on the server. The replica keeps its last model, and stops following. */
	default void deleted(EDocumentReplica replica) {
	}
}
