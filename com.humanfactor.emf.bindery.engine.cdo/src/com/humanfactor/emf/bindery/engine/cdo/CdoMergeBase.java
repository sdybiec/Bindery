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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.spi.common.branch.CDOBranchUtil;
import org.eclipse.emf.cdo.spi.common.commit.CDORevisionAvailabilityInfo;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionManager;
import org.eclipse.emf.spi.cdo.InternalCDOSession;

/**
 * Finds where two branches last met (ON-06): the newest state that both contain, through any merges of one into the
 * other, or of other branches into both. CDO's own choice looks at the merges into one of them, and then compares the
 * other with where the branches began, so that what was merged before, and decided, comes up again.
 */
final class CdoMergeBase {

	private final InternalCDOSession session;

	CdoMergeBase(CDOSession session) {
		this.session = (InternalCDOSession) session;
	}

	/** @return the state that both points started from */
	CdoStates find(CDOBranchPoint one, CDOBranchPoint other) {
		List<CDOBranchPoint> met = met(one, other);
		CdoStates base = CdoStates.at(session.getRevisionManager(), met.get(0));
		// Two merges that crossed: each branch has the other's state from before the other merge. What both of these
		// states contain is where the branches met.
		for (CDOBranchPoint each : met.subList(1, met.size())) {
			CdoStates before = find(met.get(0), each);
			CdoStates state = CdoStates.at(session.getRevisionManager(), each);
			base = base.plus(before, state, differing(before, state), (id, feature) -> false);
		}
		return base;
	}

	/**
	 * Asks the server, and not the session's cache: the session doesn't hear of every deletion, above all on a branch
	 * that it has no document open on, and would take a deleted element for one that is still there.
	 *
	 * @return the elements that may differ between two states, which then have them as the server does
	 */
	Set<CDOID> differing(CdoStates from, CdoStates to) {
		CDORevisionAvailabilityInfo older = new CDORevisionAvailabilityInfo(from.point());
		CDORevisionAvailabilityInfo newer = new CDORevisionAvailabilityInfo(to.point());
		Set<CDOID> ids = new LinkedHashSet<>(
				session.getSessionProtocol().loadMergeData2(newer, older, null, null).getIDs());
		load(from, older, ids);
		load(to, newer, ids);
		ids.addAll(from.changed());
		ids.addAll(to.changed());
		return ids;
	}

	private void load(CdoStates state, CDORevisionAvailabilityInfo sent, Set<CDOID> ids) {
		InternalCDORevisionManager revisions = session.getRevisionManager();
		CDOBranchPoint point = state.point();
		for (CDOID id : ids) {
			CDORevision cached = sent.containsRevision(id) ? null : revisions.getCache().getRevision(id, point);
			if (cached != null && cached.getBranch() == point.getBranch() && !cached.isHistorical()) {
				revisions.getCache().removeRevision(id, cached);
			}
		}
		sent.getAvailableRevisions().values().forEach(each -> revisions.internRevision((CDORevision) each));
		List<CDOID> list = List.copyOf(ids);
		List<CDORevision> loaded = revisions.getRevisions(list, point, CDORevision.UNCHUNKED, CDORevision.DEPTH_NONE,
				true);
		for (int i = 0; i < list.size(); i++) {
			state.learn(list.get(i), (InternalCDORevision) loaded.get(i));
		}
	}

	/** @return the newest points that both points' histories contain; more than one only if merges crossed */
	private List<CDOBranchPoint> met(CDOBranchPoint one, CDOBranchPoint other) {
		CDOBranchPoint began = CDOBranchUtil.getAncestor(one, other);
		Map<CDOBranch, Long> ones = history(one, began);
		Map<CDOBranch, Long> others = history(other, began);
		List<CDOBranchPoint> common = new ArrayList<>();
		ones.forEach((branch, time) -> {
			if (others.containsKey(branch)) {
				common.add(branch.getPoint(Math.min(time, others.get(branch))));
			}
		});
		Map<CDOBranchPoint, Map<CDOBranch, Long>> histories = new HashMap<>();
		common.forEach(each -> histories.put(each, history(each, began)));
		List<CDOBranchPoint> newest = new ArrayList<>(common);
		newest.removeIf(each -> common.stream().anyMatch(newer -> newer != each
				&& histories.get(newer).getOrDefault(each.getBranch(), -1L) >= each.getTimeStamp()));
		return newest;
	}

	/** @return up to when {@code point} contains the commits of each branch, by itself or through merges */
	private Map<CDOBranch, Long> history(CDOBranchPoint point, CDOBranchPoint began) {
		Map<CDOBranch, Long> both = new HashMap<>(); // what was merged by then is in both, so it doesn't matter
		for (CDOBranchPoint at = began; at != null && at.getBranch() != null; at = at.getBranch().getBase()) {
			both.put(at.getBranch(), at.getTimeStamp());
		}
		Map<CDOBranch, Long> history = new HashMap<>();
		List<CDOBranchPoint> open = new ArrayList<>(List.of(point));
		while (!open.isEmpty()) {
			CDOBranchPoint at = open.remove(open.size() - 1);
			CDOBranch branch = at.getBranch();
			if (branch == null) {
				continue;
			}
			Long known = history.get(branch);
			if (known != null && known >= at.getTimeStamp()) {
				continue;
			}
			history.put(branch, at.getTimeStamp());
			CDOBranchPoint base = branch.getBase();
			long from = Math.max(both.getOrDefault(branch, 0L),
					known != null ? known : base.getBranch() == null ? 0 : base.getTimeStamp());
			if (from >= at.getTimeStamp()) {
				open.add(base);
				continue;
			}
			session.getCommitInfoManager().getCommitInfos(branch, from + 1, at.getTimeStamp(), info -> {
				CDOBranchPoint source = info.getMergeSource();
				if (source != null) {
					open.add(source);
				}
			});
			open.add(base);
		}
		return history;
	}
}
