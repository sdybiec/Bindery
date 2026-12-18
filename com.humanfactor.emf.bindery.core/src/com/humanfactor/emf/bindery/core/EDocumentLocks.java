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

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.ecore.EObject;

/**
 * Element locks (ON-10), from {@link EDocument#getLocks}: who holds a lock on each element, and taking and
 * releasing the user's own. Locks are answered from what the engine has heard, without asking its server.
 */
public interface EDocumentLocks {

	/** Who holds a lock on an element. */
	enum LockState {
		/** Nobody the engine knows of. */
		NONE,
		/** This user, through this document. */
		YOURS,
		/** Another user, whose commits to the element are refused with EDOC-704. */
		OTHERS
	}

	/** @return who holds a lock on {@code element}; {@link LockState#NONE} for one not in the document */
	LockState getLockState(EObject element);

	/**
	 * @return the user ID that holds another user's lock on {@code element}, "another user" if it has none, or
	 *         null if no other user holds one
	 */
	String getLockHolder(EObject element);

	/**
	 * Locks each element, not its contents, so that only this user can commit changes to it, until Commit,
	 * Rollback, Close or {@link #unlock}. Takes all the locks or none.
	 *
	 * @throws EDocumentException EDOC-704 if another user holds a lock on one of them, naming it and its holder;
	 *                            EDOC-602 if the server can't be reached
	 */
	void lock(Collection<? extends EObject> elements, Monitor monitor) throws EDocumentException;

	/** Releases this user's locks on the elements; elements it holds none on are skipped. */
	void unlock(Collection<? extends EObject> elements);
}
