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
import org.eclipse.emf.common.util.URI;

/**
 * Share, Commit, Update and Sync (OFF-01), from {@link EDocument#getSynchronization}: the same actions with the same
 * meaning and errors on every engine with a server (02-engines.md, Extended actions), so an application needs no
 * engine's own type. The questions are answered from what the engine has heard, without asking its server.
 * <p>
 * An online CDO document is always shared and current: Share and Commit save it, Update does nothing, and Sync
 * commits.
 */
public interface EDocumentSynchronization {

	/** @return whether the server holds the document; false for one that exists only locally, until {@link #share} */
	boolean isShared();

	/**
	 * @return whether the document is a copy on the user's computer, which Save writes and Commit sends to the server;
	 *         false for an online CDO document, whose Save is its commit and which other users' commits reach on their
	 *         own. An application offers Update and Sync, and shows the overlays for the state against the server, only
	 *         where this is true.
	 */
	boolean hasLocalCopy();

	/** @return whether the document has changes the server hasn't received, saved or not (Pending commit overlay) */
	boolean isCommitNeeded();

	/**
	 * @return the addresses of the documents whose changes a Commit from this one would send (DIR-04): this one, if it
	 *         has any, and others of its project with saved changes, open or not. An application can name them before it
	 *         commits
	 */
	List<URI> getPendingDocuments();

	/**
	 * @return whether the engine knows the server holds changes the document hasn't brought in, until Update or Sync
	 *         does (Out of date overlay)
	 */
	boolean isOutOfDate();

	/** @return whether there are conflicts to resolve (SH-09, Conflict overlay), as after EDOC-702 */
	boolean hasConflicts();

	/**
	 * Share: publishes a document that exists only locally to its server. Does nothing if it is shared already.
	 *
	 * @throws EDocumentException if it could not be published; the document stays local, with its changes
	 */
	void share(Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * Commit: saves, then sends the document's changes to the server as a new version, with
	 * {@link EDocument#OPTION_COMMIT_COMMENT}.
	 *
	 * @throws EDocumentException EDOC-703 if the document is behind the server: Sync, or Update first; EDOC-706 if it
	 *                            was never shared; or another code. The changes stay pending in every case.
	 */
	void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * Update: saves, then brings the server's newer changes into the document, merged with its own.
	 *
	 * @throws EDocumentException EDOC-702 on conflicts, which {@link EDocument#getConflicts()} then lists; EDOC-706 if
	 *                            the document was never shared; or another code
	 */
	void update(Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * Sync: Update, then Commit. While other users sync or commit first, it waits or tries again until
	 * {@link EDocument#OPTION_SYNC_TIMEOUT}, or until {@code monitor} is canceled
	 * (02-engines.md, Several users at once).
	 *
	 * @throws EDocumentException EDOC-702 on conflicts, with nothing committed; EDOC-703 or EDOC-707 if other users
	 *                            were in the way until the time limit; or as {@link #commit}. The document's own
	 *                            changes stay pending; other users' may already be in it.
	 */
	void sync(Map<String, ?> options, Monitor monitor) throws EDocumentException;
}
