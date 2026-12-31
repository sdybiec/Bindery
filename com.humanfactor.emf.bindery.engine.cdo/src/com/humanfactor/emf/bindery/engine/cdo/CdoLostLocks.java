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
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.common.lock.CDOLockUtil;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.LockTimeoutException;
import org.eclipse.emf.cdo.util.StaleRevisionLockException;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.spi.cdo.CDOLockStateCache;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOView;
import org.eclipse.net4j.util.concurrent.IRWLockManager.LockType;
import org.eclipse.net4j.util.event.Event;

/**
 * The locks that the server released because a session lost its connection (02-engines.md, CDO engine, Watching the
 * connection, Locks). Once the session is connected again, takes each of them again, unless another user changed or
 * locked the element meanwhile: the lock no longer keeps its promise then, and the document says so.
 */
final class CdoLostLocks {

	/** What a view knows about locks was read from the server again; {@code lost} are the elements to tell about. */
	static final class LocksEvent extends Event {
		private static final long serialVersionUID = 1L;
		final transient InternalCDOView view;
		final transient Set<CDOID> locked;
		final transient List<EObject> lost;

		LocksEvent(CdoSession session, InternalCDOView view, Set<CDOID> locked, List<EObject> lost) {
			super(session);
			this.view = view;
			this.locked = locked;
			this.lost = lost;
		}
	}

	/** @param since the server's time up to which the session had every commit while it still had the lock */
	private record Lock(EObject element, Set<LockType> types, long since) {
	}

	/** How long the server waits for another user's lock, in milliseconds. */
	private static final long TIMEOUT = 100;

	private final CdoSession session;
	/** The locks to take again. Guarded by itself. */
	private final Map<InternalCDOTransaction, Map<CDOID, Lock>> locks = new HashMap<>();
	/** Elements whose locks are lost, until the documents hear of it. Used by the keeper's thread only. */
	private final Map<InternalCDOTransaction, List<EObject>> untold = new HashMap<>();
	/** The IDs the session had on earlier connections. Guarded by {@link #locks}. */
	private final Set<Integer> former = new HashSet<>();

	CdoLostLocks(CdoSession session) {
		this.session = session;
	}

	/** The connection is lost, and no new one is there yet. Needs the lock of no view. */
	void remember() {
		long since = session.getLastUpdateTime();
		synchronized (locks) {
			former.add(session.getSessionID());
			for (InternalCDOView view : session.getViews()) {
				CDOLockOwner owner = view.getLockOwner();
				if (view instanceof InternalCDOTransaction transaction && owner != null) {
					remember(transaction, owner, since);
					// A transaction learns that the last connection made it another owner only when it has caught up.
					remember(transaction,
							CDOLockUtil.createLockOwner(session.getSessionID(), view.getViewID(), null), since);
				}
			}
		}
	}

	private void remember(InternalCDOTransaction transaction, CDOLockOwner owner, long since) {
		session.getLockStateCache().forEachLockState(transaction.getBranch(), owner, state -> {
			Set<LockType> types = EnumSet.noneOf(LockType.class);
			for (LockType type : LockType.values()) {
				if (state.isLocked(type, owner, false)) {
					types.add(type);
				}
			}
			if (!types.isEmpty()) {
				locks.computeIfAbsent(transaction, key -> new LinkedHashMap<>()).putIfAbsent(state.getID(),
						new Lock(null, types, since));
			}
		});
	}

	/** @return whether the session had this ID on an earlier connection */
	boolean isFormer(int sessionID) {
		synchronized (locks) {
			return former.contains(sessionID);
		}
	}

	/** The user gave up the locks of {@code transaction}: a commit or rollback released them. */
	void forget(InternalCDOTransaction transaction) {
		synchronized (locks) {
			locks.remove(transaction);
		}
	}

	/** The user released the lock on {@code id}. */
	void forget(InternalCDOTransaction transaction, CDOID id) {
		synchronized (locks) {
			Map<CDOID, Lock> mine = locks.get(transaction);
			if (mine != null) {
				mine.remove(id);
			}
		}
	}

	private Map<InternalCDOTransaction, Map<CDOID, Lock>> open() {
		Map<InternalCDOTransaction, Map<CDOID, Lock>> open = new HashMap<>();
		synchronized (locks) {
			locks.keySet().removeIf(transaction -> transaction.isClosed());
			locks.values().removeIf(Map::isEmpty);
			locks.forEach((transaction, mine) -> open.put(transaction, new LinkedHashMap<>(mine)));
		}
		return open;
	}

	/** Before other users' changes come in, finds the elements: one that was deleted can't be found afterward. */
	void find() {
		open().forEach((transaction, mine) -> mine.forEach((id, lock) -> {
			CDOObject object = lock.element() == null ? transaction.getObject(id, false) : null;
			if (object != null) {
				EObject element = CDOUtil.getEObject(object);
				synchronized (locks) {
					locks.getOrDefault(transaction, new HashMap<>()).computeIfPresent(id,
							(key, same) -> new Lock(element, same.types(), same.since()));
				}
			}
		}));
	}

	/**
	 * After they came in, over a new connection: reads all lock states again, since nobody told the session what was
	 * locked and released meanwhile, and takes the user's locks again.
	 */
	void restore() {
		CDOLockStateCache cache = session.getLockStateCache();
		Map<CDOBranch, List<CDOLockState>> states = new HashMap<>();
		for (InternalCDOView view : session.getViews()) {
			states.computeIfAbsent(view.getBranch(), branch -> new ArrayList<>());
		}
		if (states.isEmpty()) {
			return;
		}
		// No IDs: every lock in the repository.
		CDOBranch main = session.getBranchManager().getMainBranch();
		for (CDOLockState state : session.getSessionProtocol().getLockStates2(main.getID(), List.of(),
				CDOLockState.DEPTH_NONE)) {
			// Without branches, a lock state names none.
			List<CDOLockState> known = states.get(state.getBranch() == null ? main : state.getBranch());
			if (known != null) {
				known.add(state);
			}
		}
		states.forEach((branch, known) -> {
			cache.removeLockStates(branch);
			cache.addLockStates(branch, known, null);
		});
		takeAgain();
		for (InternalCDOView view : session.getViews()) {
			Set<CDOID> ids = new HashSet<>();
			states.getOrDefault(view.getBranch(), List.of()).forEach(state -> ids.add(state.getID()));
			session.fireEvent(new LocksEvent(session, view, ids, List.of()));
		}
	}

	/** Tries again for the locks that the server still counts as held over the lost connection. */
	void retry() {
		takeAgain();
		tell();
	}

	/** Tells the documents which locks are lost, once they have heard that the connection is back. */
	void tell() {
		Map<InternalCDOTransaction, List<EObject>> lost = new HashMap<>(untold);
		untold.clear();
		lost.forEach((transaction, elements) -> session
				.fireEvent(new LocksEvent(session, transaction, Set.of(), List.copyOf(elements))));
	}

	private void takeAgain() {
		open().forEach((transaction, mine) -> {
			if (session.isCommitTaken(transaction)) {
				forget(transaction); // with the commit whose answer was lost
				return;
			}
			mine.forEach((id, lock) -> {
				Boolean taken = take(transaction, id, lock);
				if (taken != null) {
					forget(transaction, id);
					if (!taken && lock.element() != null) {
						untold.computeIfAbsent(transaction, key -> new ArrayList<>()).add(lock.element());
					}
				}
			});
		});
	}

	/** @return whether the user has the lock again, or {@code null} if only the lost connection is in the way */
	private Boolean take(InternalCDOTransaction transaction, CDOID id, Lock lock) {
		synchronized (transaction.getViewMonitor()) {
			CDOObject object = isUnchanged(transaction, id, lock) ? transaction.getObject(id, false) : null;
			if (object == null) {
				return false;
			}
			Set<LockType> taken = EnumSet.noneOf(LockType.class);
			try {
				for (LockType type : lock.types()) {
					transaction.lockObjects(List.of(object), type, TIMEOUT);
					taken.add(type);
				}
			} catch (LockTimeoutException | StaleRevisionLockException e) {
				release(transaction, object, taken);
				return isHeldByLostConnection(transaction, id) ? null : false;
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return null;
			}
			if (!isUnchanged(transaction, id, lock)) { // a commit that arrived just before the lock
				release(transaction, object, taken);
				return false;
			}
			return true;
		}
	}

	private static void release(InternalCDOTransaction transaction, CDOObject object, Collection<LockType> types) {
		for (LockType type : types) {
			transaction.unlockObjects(List.of(object), type);
		}
	}

	private static boolean isUnchanged(InternalCDOTransaction transaction, CDOID id, Lock lock) {
		CDORevision revision = transaction.getRevision(id, true);
		return revision != null && revision.getTimeStamp() <= lock.since();
	}

	/** Whether the server hasn't noticed yet that the earlier connection is gone, and keeps the lock for it. */
	private boolean isHeldByLostConnection(InternalCDOTransaction transaction, CDOID id) {
		CDOLockState[] now = { null };
		CDOBranch branch = transaction.getBranch();
		session.getLockStateCache().removeLockStates(branch, List.of(id), null);
		session.getLockStateCache().getLockStates(branch, List.of(id), true, state -> now[0] = state);
		if (now[0] == null) {
			return false;
		}
		String user = CdoDocument.lockOwner(session, now[0]);
		synchronized (locks) {
			List<CDOLockOwner> owners = CdoDocument.owners(now[0]);
			// A server that restarted gives out the same IDs again.
			return !owners.isEmpty() && owners.stream().allMatch(owner -> former.contains(owner.getSessionID()))
					&& (user.equals(session.getUserID()) || user.equals(CdoDocument.UNKNOWN_USER));
		}
	}
}
