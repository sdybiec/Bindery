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
import java.util.Map;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.ecore.EObject;

/**
 * Conflicts between this user's uncommitted changes and other users' commits (SH-09), from
 * {@link EDocument#getConflicts}.
 */
public interface EDocumentConflicts {

	/** @return each element in conflict now, in no particular order; empty when there are none */
	List<EDocumentConflict> getConflicts();

	/**
	 * Resolves every conflict at once: each element as {@code choices} says, and
	 * {@link EDocumentConflict.Resolution#KEEP_MINE} for one it doesn't name. This user's changes to elements not
	 * in conflict are kept. The changes stay uncommitted, and the command stack is emptied, as by Rollback.
	 *
	 * @throws IllegalArgumentException if an element another user deleted is to be kept as mine
	 * @throws EDocumentException       EDOC-701 if other users' commits kept arriving while resolving; EDOC-602 if
	 *                                  the server can't be reached
	 */
	void resolve(Map<? extends EObject, EDocumentConflict.Resolution> choices, Monitor monitor)
			throws EDocumentException;
}
