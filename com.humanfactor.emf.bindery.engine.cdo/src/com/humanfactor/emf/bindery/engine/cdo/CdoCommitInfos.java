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

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOCommitData;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfoHandler;
import org.eclipse.emf.cdo.internal.common.commit.CDOCommitInfoImpl;
import org.eclipse.emf.cdo.internal.common.commit.CDOCommitInfoManagerImpl;

/**
 * A session's commits, of which it keeps only those that came with their changes (ON-03).
 * <p>
 * The server answers a question about commits without their changes. CDO keeps such an answer, and when the commit's
 * notification arrives after it, uses the answer in its place and asks the server for the changes. A repository
 * without past states can't tell them, so the session would take in neither this commit nor any later one.
 */
@SuppressWarnings("restriction")
final class CdoCommitInfos extends CDOCommitInfoManagerImpl {

	CdoCommitInfos() {
		super(true);
	}

	@Override
	public CDOCommitInfo createCommitInfo(CDOBranch branch, long timeStamp, long previousTimeStamp, String userID,
			String comment, CDOBranchPoint mergeSource, CDOCommitData commitData) {
		if (commitData == null) {
			CDOCommitInfo known = getCommitInfo(timeStamp, false);
			return known != null ? known
					: new CDOCommitInfoImpl(this, branch, timeStamp, previousTimeStamp, userID, comment, mergeSource, null);
		}
		return super.createCommitInfo(branch, timeStamp, previousTimeStamp, userID, comment, mergeSource, commitData);
	}

	/** As CDO's own, but doesn't keep what the server answers. */
	@Override
	public void getCommitInfos(CDOBranch branch, long startTime, long endTime, CDOCommitInfoHandler handler) {
		checkActive();
		getCommitInfoLoader().loadCommitInfos(branch, startTime, endTime, handler);
	}
}
