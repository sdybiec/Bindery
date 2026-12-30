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
import java.util.Objects;

/**
 * One commit in a document's history (ON-06), from {@link EDocumentHistory#getCommits}.
 *
 * @param id      identifies the commit to the engine that listed it; opaque to callers
 * @param time    when it was committed
 * @param user    the user ID that committed it, or "" if it had none
 * @param comment its comment ({@link EDocument#OPTION_COMMIT_COMMENT}), or "" if it had none
 * @param mergedFrom identifies the state of another branch that the commit merged ({@link EDocumentBranches#merge}), as
 *                {@code id} identifies a commit, or null if it merged none
 */
public record EDocumentCommit(String id, Instant time, String user, String comment, String mergedFrom) {

	public EDocumentCommit {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(time, "time");
		user = user == null ? "" : user;
		comment = comment == null ? "" : comment;
	}

	/** A commit that merged nothing. */
	public EDocumentCommit(String id, Instant time, String user, String comment) {
		this(id, time, user, comment, null);
	}

	/** @return whether the commit merged another branch */
	public boolean isMerge() {
		return mergedFrom != null;
	}
}
