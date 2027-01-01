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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.commit.CDOCommitData;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.model.CDOPackageUnit;
import org.eclipse.emf.cdo.common.protocol.CDOProtocolConstants;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.commit.CDOCommitInfoUtil;
import org.eclipse.emf.cdo.spi.common.revision.CDOReferenceAdjuster;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.CommitTransactionResult;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.InternalCDOCommitContext;

/**
 * A commit sent to the server whose answer hasn't come: a copy of what it held, to tell afterwards whether the server
 * took it (EDOC-602, ON-02). Sending it again blindly would meet its own changes and fail as a conflict.
 * <p>
 * CDO's server remembers a transaction's last commit only as long as the session, which ends with the connection, so
 * the copy is compared with the server's elements. The commit was taken if each element it changed has the next
 * version on the server with the same content, all of one time, and each element it added is there too.
 */
final class CdoSentCommit {

	/** What the server holds of a commit it took. */
	private final class Taken {
		/** Each element the commit changed or added, as the server has it from that commit, by the server's ID. */
		final Map<CDOID, InternalCDORevision> revisions = new HashMap<>();
		/** The server's IDs of the elements the commit added, by the ID they had here. */
		final Map<CDOID, CDOID> ids = new HashMap<>();
		long time = CDORevision.UNSPECIFIED_DATE;

		CDOID id(CDOID id) {
			return ids.getOrDefault(id, id);
		}

		/** @return a copy of {@code revision} that refers to added elements by the server's IDs */
		InternalCDORevision adjusted(InternalCDORevision revision) {
			InternalCDORevision copy = revision.copy();
			copy.adjustReferences(adjuster());
			return copy;
		}

		CDOReferenceAdjuster adjuster() {
			return (reference, feature, index) -> {
				// A change made since the last commit can still hold the element itself.
				Object id = reference instanceof EObject ? transaction.provideCDOID(reference) : reference;
				return id instanceof CDOID cdoID ? id(cdoID) : id;
			};
		}
	}

	private final InternalCDOTransaction transaction;
	private final CDOBranch branch;
	private final Map<CDOID, InternalCDORevision> added = new LinkedHashMap<>();
	private final Map<CDOID, InternalCDORevision> changed = new LinkedHashMap<>();
	private final Set<CDOID> detached;
	private final Collection<CDOPackageUnit> packages;
	private Taken taken;

	CdoSentCommit(InternalCDOCommitContext context) {
		transaction = context.getTransaction();
		branch = context.getBranch();
		context.getNewObjects().forEach((id, object) -> added.put(id, copy(object)));
		context.getDirtyObjects().forEach((id, object) -> changed.put(id, copy(object)));
		detached = Set.copyOf(context.getDetachedObjects().keySet());
		packages = List.copyOf(context.getNewPackageUnits());
	}

	/** A commit that a recovery file tells of (EDOC-409): the elements as they were sent. */
	CdoSentCommit(InternalCDOTransaction transaction, Map<CDOID, InternalCDORevision> added,
			Map<CDOID, InternalCDORevision> changed, Set<CDOID> detached) {
		this.transaction = transaction;
		branch = transaction.getBranch();
		this.added.putAll(added);
		this.changed.putAll(changed);
		this.detached = Set.copyOf(detached);
		packages = List.of();
	}

	/** A copy of the element as it is now, which later edits don't change, with IDs for the elements it refers to. */
	private InternalCDORevision copy(CDOObject object) {
		InternalCDORevision copy = ((InternalCDORevision) object.cdoRevision()).copy();
		copy.convertEObjects(transaction);
		return copy;
	}

	/**
	 * Asks the server whether it took this commit.
	 *
	 * @return {@code false} if it didn't, or if what it holds can't be told from another user's commit
	 * @throws RuntimeException if the connection is lost again
	 */
	boolean isTaken(CdoConnection connection) {
		if (taken == null) {
			taken = find(connection);
		}
		return taken != null;
	}

	/** @return the server's IDs of all elements that this commit, which the server took, changed, added or removed */
	Set<CDOID> elements() {
		Set<CDOID> ids = new HashSet<>(taken.revisions.keySet());
		ids.addAll(detached);
		return ids;
	}

	private Taken find(CdoConnection connection) {
		if (changed.isEmpty()) {
			return null; // each added element is in a changed one, so there is nothing to go by
		}
		Taken found = new Taken();
		Deque<CDOID> open = new ArrayDeque<>(changed.keySet());
		Map<CDOID, InternalCDORevision> sent = new HashMap<>(changed);
		added.forEach((id, revision) -> {
			if (!id.isTemporary()) { // a repository whose clients make the IDs
				sent.put(id, revision);
				open.add(id);
			}
		});
		Set<CDOID> seen = new HashSet<>(open);
		while (!open.isEmpty()) {
			CDOID id = open.remove();
			InternalCDORevision mine = sent.get(id);
			boolean isNew = !changed.containsKey(id);
			int version = isNew || !branch.equals(mine.getBranch()) ? CDORevision.FIRST_VERSION : mine.getVersion() + 1;
			InternalCDORevision theirs = connection.load(id, branch.getVersion(version));
			if (theirs == null || theirs.getEClass() != mine.getEClass()
					|| found.time != CDORevision.UNSPECIFIED_DATE && found.time != theirs.getTimeStamp()) {
				return null;
			}
			found.time = theirs.getTimeStamp();
			found.revisions.put(id, theirs);
			// Both list their references in the same order, so the IDs of added elements pair up.
			List<CDOID> here = references(mine);
			List<CDOID> there = references(theirs);
			if (here.size() != there.size()) {
				return null;
			}
			for (int i = 0; i < here.size(); i++) {
				CDOID local = here.get(i);
				if (added.containsKey(local) && local.isTemporary()) {
					CDOID known = found.ids.putIfAbsent(local, there.get(i));
					if (known != null && !known.equals(there.get(i))) {
						return null;
					}
					if (seen.add(there.get(i))) {
						sent.put(there.get(i), added.get(local));
						open.add(there.get(i));
					}
				}
			}
		}
		if (found.revisions.size() != changed.size() + added.size()) {
			return null;
		}
		for (Map.Entry<CDOID, InternalCDORevision> each : found.revisions.entrySet()) {
			if (!difference(found.adjusted(sent.get(each.getKey())), each.getValue()).isEmpty()) {
				return null;
			}
		}
		return found;
	}

	/** @return the elements {@code revision} refers to, its container and resource included, in CDO's order */
	private static List<CDOID> references(InternalCDORevision revision) {
		List<CDOID> ids = new ArrayList<>();
		revision.copy().adjustReferences((reference, feature, index) -> {
			if (reference instanceof CDOID id) {
				ids.add(id);
			}
			return reference;
		});
		return ids;
	}

	/** @return what changes {@code theirs} into {@code mine} */
	private static InternalCDORevisionDelta difference(InternalCDORevision mine, InternalCDORevision theirs) {
		mine.setID(theirs.getID());
		return mine.compare(theirs);
	}

	/**
	 * What the user changed since this commit, which the server took: {@code context}, built from the elements as they
	 * are now, without what the server has.
	 *
	 * @return the context to send, whose commit data may be empty; or {@code null} if the user took back the removal
	 *         of an element: the server doesn't have it anymore, and CDO can't add one with an ID it had
	 */
	InternalCDOCommitContext since(InternalCDOCommitContext context) {
		CDOCommitData now = context.getCommitData();
		List<CDOIDAndVersion> newObjects = new ArrayList<>();
		List<CDORevisionKey> changes = new ArrayList<>();
		List<CDOIDAndVersion> removed = new ArrayList<>();
		Map<CDOID, CDOObject> newNow = context.getNewObjects();
		Map<CDOID, CDOObject> dirtyNow = context.getDirtyObjects();
		Map<CDOID, CDOObject> detachedNow = context.getDetachedObjects();

		if (!detachedNow.keySet().containsAll(detached)) {
			return null;
		}
		for (CDOID id : changed.keySet()) {
			if (!dirtyNow.containsKey(id) && !detachedNow.containsKey(id)) {
				// Undone: for CDO it is unchanged, but the server has the change.
				addDifference(taken.adjusted(copy(transaction.getObject(id))), taken.revisions.get(id), changes);
			}
		}
		newNow.forEach((id, object) -> {
			InternalCDORevision mine = taken.adjusted(copy(object));
			if (added.containsKey(id)) {
				addDifference(mine, taken.revisions.get(taken.id(id)), changes);
			} else {
				newObjects.add(mine);
			}
		});
		dirtyNow.forEach((id, object) -> {
			if (changed.containsKey(id)) {
				addDifference(taken.adjusted(copy(object)), taken.revisions.get(id), changes);
			} else {
				CDORevisionDelta delta = context.getRevisionDeltas().get(id);
				InternalCDORevisionDelta copy = (InternalCDORevisionDelta) delta.copy();
				copy.adjustReferences(taken.adjuster());
				changes.add(copy);
			}
		});
		for (CDOID id : added.keySet()) {
			if (!newNow.containsKey(id)) {
				removed.add(CDOIDUtil.createIDAndVersion(taken.id(id), taken.revisions.get(taken.id(id)).getVersion()));
			}
		}
		for (CDOIDAndVersion each : now.getDetachedObjects()) {
			InternalCDORevision theirs = taken.revisions.get(each.getID());
			if (!detached.contains(each.getID())) {
				removed.add(theirs == null ? each : CDOIDUtil.createIDAndVersion(each.getID(), theirs.getVersion()));
			}
		}
		List<CDOPackageUnit> newPackages = now.getNewPackageUnits().stream().filter(unit -> !packages.contains(unit))
				.toList();
		CDOCommitData data = CDOCommitInfoUtil.createCommitData(newPackages, newObjects, changes, removed);
		return (InternalCDOCommitContext) Proxy.newProxyInstance(CdoSentCommit.class.getClassLoader(),
				new Class<?>[] { InternalCDOCommitContext.class }, (proxy, method, args) -> {
					if (method.getName().equals("getCommitData")) {
						return data;
					}
					try {
						return method.invoke(context, args);
					} catch (InvocationTargetException e) {
						throw e.getCause();
					}
				});
	}

	private static void addDifference(InternalCDORevision mine, InternalCDORevision theirs, List<CDORevisionKey> to) {
		InternalCDORevisionDelta delta = difference(mine, theirs);
		if (!delta.isEmpty()) {
			to.add(delta);
		}
	}

	/** @return the answer to a Save that {@link #since} can't express */
	CommitTransactionResult refusal() {
		long now = transaction.getSession().getLastUpdateTime();
		CommitTransactionResult answer = new CommitTransactionResult();
		answer.setIDProvider(transaction);
		answer.setBranchPoint(branch.getPoint(now));
		answer.setPreviousTimeStamp(now);
		answer.setRollbackReason(CDOProtocolConstants.ROLLBACK_REASON_COMMIT_CONFLICT);
		answer.setRollbackMessage("The server took the last commit, which removed an element that is back here");
		return answer;
	}

	/** @return the answer the server gave to this commit, as far as the client needs it */
	CommitTransactionResult answer() {
		CommitTransactionResult answer = new CommitTransactionResult();
		answer.setIDProvider(transaction);
		answer.setBranchPoint(branch.getPoint(taken.time));
		answer.setPreviousTimeStamp(transaction.getSession().getLastUpdateTime());
		return answered(answer);
	}

	/**
	 * Completes the server's answer to a commit of {@link #since}: CDO then gives the added elements the server's IDs,
	 * and counts each changed element's version up from the one this commit made.
	 */
	CommitTransactionResult answer(CommitTransactionResult answer, InternalCDOCommitContext context,
			InternalCDOCommitContext since) {
		if (answer.getRollbackMessage() != null) {
			return answer;
		}
		Map<CDOID, CDOObject> objects = new HashMap<>(context.getDirtyObjects());
		context.getNewObjects().forEach((id, object) -> objects.put(taken.id(id), object));
		for (CDORevisionKey change : since.getCommitData().getChangedObjects()) {
			InternalCDORevision theirs = taken.revisions.get(change.getID());
			CDOObject object = objects.get(change.getID());
			if (theirs != null && object != null) { // an undone one is brought in as others' changes are
				InternalCDORevision mine = (InternalCDORevision) object.cdoRevision();
				mine.setBranchPoint(branch.getPoint(taken.time));
				mine.setVersion(theirs.getVersion());
			}
		}
		return answered(answer);
	}

	private CommitTransactionResult answered(CommitTransactionResult answer) {
		taken.ids.forEach(answer::addIDMapping);
		answer.setClearResourcePathCache(true);
		return answer;
	}
}
