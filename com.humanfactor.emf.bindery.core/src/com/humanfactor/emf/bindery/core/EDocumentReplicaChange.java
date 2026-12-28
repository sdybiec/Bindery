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

import java.util.Objects;
import java.util.Set;

import org.eclipse.emf.ecore.EClass;

/**
 * What an update of a replica changed (REP-03), so that a cache can drop only what depends on it.
 *
 * @param previousVersion the version before the update
 * @param version         the version after it
 * @param reloaded        whether the whole model was loaded again, so that anything may have changed; {@code elements}
 *                        and {@code types} are empty then
 * @param elements        the IDs of the elements created, changed, moved or deleted, and of everything inside those
 *                        created or deleted
 * @param types           the classes of those elements, without supertypes
 */
public record EDocumentReplicaChange(String previousVersion, String version, boolean reloaded, Set<String> elements,
		Set<EClass> types) {

	public EDocumentReplicaChange {
		Objects.requireNonNull(previousVersion, "previousVersion");
		Objects.requireNonNull(version, "version");
		elements = Set.copyOf(elements);
		types = Set.copyOf(types);
	}
}
