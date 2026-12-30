/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.ecore.resource.ResourceSet;

import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;

/**
 * The CDO engine's offline mode (02-engines.md, CDO engine, Offline mode), which the fragment
 * {@code com.humanfactor.emf.bindery.engine.cdo.offline} adds. The engine knows it only through this interface, so it
 * needs neither CDO's workspace nor a local database unless the fragment is installed.
 */
interface CdoOffline {

	/** The class the fragment adds, which implements this interface and has a constructor taking the engine. */
	String SUPPORT = "com.humanfactor.emf.bindery.engine.cdo.CdoOfflineSupport";

	/** How {@link #acquire} finds the local copy. */
	enum Checkout {
		/** Resume the local copy, or check the repository out if there is none. */
		IF_NEEDED,
		/** Resume the local copy; EDOC-108 if there is none. */
		NEVER,
		/** Check the repository out into a new local copy, replacing one already there after asking (EDOC-103). */
		REPLACE
	}

	/**
	 * @return the local copy of {@code address}'s repository, opening it, checking it out or replacing it as
	 *         {@code checkout} says; {@link Copy#release()} it when done
	 * @throws EDocumentException EDOC-108 if there is no local copy and {@code checkout} is {@code NEVER}; EDOC-109
	 *                            if the repository isn't set up for offline work; EDOC-103 if replacing was
	 *                            cancelled; EDOC-501, EDOC-601 or EDOC-603 if checking out needs a server that
	 *                            can't be used
	 */
	Copy acquire(CdoAddress address, Map<String, ?> options, Checkout checkout, File folder, Monitor monitor)
			throws EDocumentException;

	/** Closes every local copy. */
	void dispose();

	/** A local copy of one repository's {@code MAIN} branch, shared by the offline documents opened on it. */
	interface Copy {

		/** @return the session on the local repository */
		CDONet4jSession session();

		/** @return a view on the local repository, a transaction unless {@code readOnly} */
		CDOView open(ResourceSet resourceSet, boolean readOnly);

		/** @return the offline actions for a document opened on this copy */
		Document attach(CdoDocument document);

		/** Gives back what {@link CdoOffline#acquire} gave; the last release closes the copy. */
		void release();
	}

	/** One offline document's actions beyond NOSSC (OFF-01) and its state against the server (SH-08, SH-09). */
	interface Document {

		/** Commit: saves, then sends the local copy's saved changes to the server. */
		void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException;

		/** Update: saves, then merges the server's newer commits into the local copy. */
		void update(Map<String, ?> options, Monitor monitor) throws EDocumentException;

		/** @return whether there are saved or unsaved changes the server doesn't have */
		boolean isCommitNeeded();

		/** @return the resources that saved changes the server doesn't have are in, of any document (DIR-04) */
		Set<CDOResource> changedResources();

		/** @return whether the server has commits the local copy hasn't taken */
		boolean isOutOfDate();

		/** @return the element's state against the server, or {@code null} to use the transaction's */
		EDocumentObjectState state(CDOObject object);

		/** @return the conflicts the last Update found (SH-09) */
		EDocumentConflicts conflicts();

		/** @return the duplicates to decide before the local copy's changes are committed (SH-10) */
		List<CdoKeys.Found> findKeys(CdoKeys keys);

		/** The document is closing. */
		void closed();
	}
}
