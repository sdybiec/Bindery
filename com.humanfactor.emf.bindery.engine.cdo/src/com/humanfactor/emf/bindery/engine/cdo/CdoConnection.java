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

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.util.TransportException;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.spi.common.branch.CDOBranchUtil;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.internal.cdo.session.DelegatingSessionProtocol;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.InternalCDOCommitContext;
import org.eclipse.net4j.signal.ISignalProtocol;
import org.eclipse.net4j.util.WrappedException;
import org.eclipse.net4j.util.concurrent.TimeoutRuntimeException;
import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleEventAdapter;
import org.eclipse.net4j.util.lifecycle.LifecycleState;
import org.eclipse.net4j.util.concurrent.ConcurrencyUtil;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.monitor.OMMonitor;

/**
 * What a {@link CdoSession} talks to, for as long as it lives: the protocol of its current connection, or, while there
 * is none, one that fails every call as a lost transport, so that each call reaches the session's handler and
 * connects again (EDOC-602).
 * <p>
 * It also settles commits whose answer was lost ({@link CdoSentCommit}). Such a commit is not sent again before the
 * server was asked whether it took it, and until then its elements are left out of the changes that a reconnect
 * brings in, because the commit's own changes would be taken for another user's.
 */
@SuppressWarnings("restriction")
final class CdoConnection extends DelegatingSessionProtocol {

	private final CdoSession session;
	/** The protocol of the current connection, or {@code null} while there is none. */
	private CDOSessionProtocol current;
	/** The calls that wait for an answer on it. */
	private CdoCalls calls;
	/** The thread that is connecting again, the only one that can use the new connection until it has signed in. */
	private Thread connecting;
	/** The commits sent without an answer, at most one for each transaction. */
	private final Map<InternalCDOTransaction, List<CdoSentCommit>> unanswered = new LinkedHashMap<>();
	/** Whether a reconnect held back changes. */
	private volatile boolean behind;
	/** The protocol that each thread's last call went to, or {@code null} if there was no connection. */
	private final ThreadLocal<CDOSessionProtocol> used = new ThreadLocal<>();
	/** The views open on the server by ID, to open again on the next connection. */
	private final Map<Integer, OpenView> views = new ConcurrentHashMap<>();

	private record OpenView(boolean readOnly, CDOBranchPoint at) {
	}

	CdoConnection(CdoSession session) {
		super(disconnected(session), (cdo, attempt, exception) -> session.handle(attempt, exception));
		this.session = session;
	}

	@Override
	public CDOSession getSession() {
		return session;
	}

	/** @return the current connection's protocol, as CDO expects it, or {@code null} while there is none */
	@Override
	public synchronized CDOSessionProtocol getDelegate() {
		return current;
	}

	@Override
	public ExecutorService getExecutorService() {
		return ConcurrencyUtil.getExecutorService(getDelegate());
	}

	/**
	 * Uses {@code protocol} from now on, until its connection drops. CDO would close the previous one here and wait
	 * for that; {@link #drop} did it.
	 */
	@Override
	public void setDelegate(CDOSessionProtocol protocol) {
		if (protocol == null) {
			close(); // CDO closes the session
			super.setDelegate(null);
		} else {
			use(protocol);
		}
	}

	private synchronized void use(CDOSessionProtocol protocol) {
		current = protocol;
		calls = protocol instanceof ISignalProtocol<?> net4j ? CdoCalls.on(net4j) : null;
		((ILifecycle) protocol).addListener(new LifecycleEventAdapter() {
			@Override
			protected void onDeactivated(ILifecycle lost) {
				lost((CDOSessionProtocol) lost);
			}
		});
		super.setDelegate(facade(protocol, connecting));
		if (!LifecycleUtil.isActive(protocol)) {
			lost(protocol); // it dropped before it was watched
		}
	}

	private synchronized void lost(CDOSessionProtocol protocol) {
		if (current == protocol && session.isActive()) {
			current = null;
			super.setDelegate(disconnected(session));
			session.connectionChanged();
		}
	}

	/** @return whether there is a connection, signed in and with the session's views open on it */
	synchronized boolean isConnected() {
		return current != null && connecting == null;
	}

	/** From now on, only this thread can use the connection it makes, until {@link #connected}. */
	synchronized void connecting() {
		connecting = Thread.currentThread();
	}

	/** Lets every thread use the new connection, or stay without one if {@link #connecting()} came to nothing. */
	synchronized void connected() {
		connecting = null;
		if (current != null) {
			super.setDelegate(facade(current, null));
		}
	}

	/** @return the current connection's protocol, whose calls don't connect again, or {@code null} */
	synchronized CDOSessionProtocol current() {
		return isConnected() ? current : null;
	}

	/** @return the connection's protocol on which this thread's last call failed, or {@code null} without one */
	CDOSessionProtocol failed() {
		return used.get();
	}

	/** Lets go of {@code protocol} if it is still the current connection's. */
	void drop(CDOSessionProtocol protocol) {
		if (current() == protocol) {
			drop();
		}
	}

	/**
	 * Lets go of the current connection, if there is one. It is closed in the background, because Net4j takes 10
	 * seconds to close a connection on which the server refused something.
	 */
	void drop() {
		CDOSessionProtocol failed;
		CdoCalls waiting;
		synchronized (this) {
			failed = current;
			waiting = calls;
			if (failed == null || !session.isActive()) {
				return;
			}
			lost(failed);
		}
		if (waiting != null) {
			waiting.end();
		}
		closeInBackground(failed);
	}

	static void closeInBackground(Object failed) {
		Thread closer = new Thread(() -> LifecycleUtil.deactivate(failed), "Close failed CDO connection");
		closer.setDaemon(true);
		closer.start();
	}

	/** Closes the connection of a session that is closed. */
	void close() {
		CDOSessionProtocol made;
		synchronized (this) {
			made = current;
			current = null;
		}
		if (made != null) {
			LifecycleUtil.deactivate(made);
		}
	}

	/**
	 * What the superclass delegates to: {@code protocol}, without its lifecycle. The superclass would close a delegate
	 * it replaces, and end this object when the delegate ends, after which CDO would recover the session by itself.
	 *
	 * @param only the only thread that may use the connection yet, or {@code null} for every thread
	 */
	private CDOSessionProtocol facade(CDOSessionProtocol protocol, Thread only) {
		CDOSessionProtocol none = disconnected(session);
		return (CDOSessionProtocol) Proxy.newProxyInstance(CdoConnection.class.getClassLoader(),
				new Class<?>[] { CDOSessionProtocol.class }, (proxy, method, args) -> {
					boolean real = (only == null || only == Thread.currentThread()) && switch (method.getName()) {
					case "activate", "deactivate", "addListener", "removeListener" -> false;
					default -> true;
					};
					try {
						return method.invoke(real ? protocol : none, args);
					} catch (InvocationTargetException e) {
						used.set(real ? protocol : null);
						throw e.getCause();
					}
				});
	}

	/** @return the current connection's protocol, whose calls don't connect again; without one, they all fail */
	private CDOSessionProtocol server() {
		CDOSessionProtocol protocol = current();
		used.set(protocol);
		return protocol != null ? protocol : disconnected(session);
	}

	/** @return a protocol that answers every call that needs the server with a lost transport */
	private static CDOSessionProtocol disconnected(CdoSession session) {
		InvocationHandler handler = (proxy, method, args) -> switch (method.getName()) {
		case "getSession" -> session;
		case "isActive" -> Boolean.TRUE;
		case "getLifecycleState" -> LifecycleState.ACTIVE;
		// The server forgot the old session's views and subscriptions with it: closing them needs no reconnect.
		case "activate", "deactivate", "addListener", "removeListener", "closeView", "disablePassiveUpdate",
				"unsubscribeRemoteSessions" -> method.getReturnType() == boolean.class ? Boolean.FALSE : null;
		case "hashCode" -> System.identityHashCode(proxy);
		case "equals" -> proxy == args[0];
		case "toString" -> "Disconnected session protocol";
		default -> throw new TransportException("The connection to the server was lost");
		};
		return (CDOSessionProtocol) Proxy.newProxyInstance(CdoConnection.class.getClassLoader(),
				new Class<?>[] { CDOSessionProtocol.class }, handler);
	}

	/**
	 * Commits, connecting again if the connection drops, as every call does. When it dropped after the commit was
	 * sent, now or at an earlier Save, first asks the server whether it took that commit: then only what the user
	 * changed since is sent, if anything.
	 */
	@Override
	public CommitTransactionResult commitTransaction(InternalCDOCommitContext context, OMMonitor monitor) {
		for (int attempt = 1;; attempt++) {
			try {
				CommitTransactionResult answer;
				session.commitStarts(context.getTransaction());
				try {
					answer = commit(context, monitor);
				} finally {
					session.commitEnds();
				}
				if (answer.getRollbackMessage() == null) {
					session.committed(context.getTransaction());
				}
				if (context.getCommitData().isEmpty()) {
					session.catchUp(context.getTransaction()); // CDO only does so for a commit with changes, and waits
				}
				return answer;
			} catch (Exception e) {
				try {
					session.handle(attempt, e);
				} catch (Exception failure) {
					throw WrappedException.wrap(failure);
				}
			}
		}
	}

	private CommitTransactionResult commit(InternalCDOCommitContext context, OMMonitor monitor) {
		InternalCDOTransaction transaction = context.getTransaction();
		CdoSentCommit earlier = taken(unanswered(transaction));
		if (earlier != null) {
			InternalCDOCommitContext since = earlier.since(context);
			if (since == null) {
				return earlier.refusal(); // until Rollback
			}
			CommitTransactionResult answer = since.getCommitData().isEmpty() ? earlier.answer()
					: earlier.answer(server().commitTransaction(since, monitor), context, since);
			if (answer.getRollbackMessage() == null) {
				if (since.getCommitData().isEmpty() && transaction.options().isAutoReleaseLocksEnabled()) {
					// The commit released them, but the session may have taken them again since.
					server().unlockObjects2(transaction, null, null, false);
				}
				forget(transaction);
				behind = true;
			}
			return answer;
		}
		CdoSentCommit sent = new CdoSentCommit(context);
		List<CdoSentCommit> before = unanswered(transaction);
		synchronized (unanswered) {
			unanswered.computeIfAbsent(transaction, key -> new ArrayList<>()).add(sent);
		}
		// Only an answer settles it: the server can also fail after it took a commit.
		CommitTransactionResult answer = server().commitTransaction(context, monitor);
		if (answer.getRollbackMessage() != null && taken(before) != null) {
			// It was still on its way to the server when asked.
			synchronized (unanswered) {
				unanswered.put(transaction, new ArrayList<>(before));
			}
			return commit(context, monitor);
		}
		forget(transaction);
		return answer;
	}

	/** @return the commits of {@code transaction} that have no answer, oldest first: each Save without one adds one */
	private List<CdoSentCommit> unanswered(InternalCDOTransaction transaction) {
		synchronized (unanswered) {
			return List.copyOf(unanswered.getOrDefault(transaction, List.of()));
		}
	}

	/** @return the one that the server took, or {@code null}; it refuses the others, which change the same versions */
	private CdoSentCommit taken(List<CdoSentCommit> sent) {
		for (CdoSentCommit each : sent) {
			if (each.isTaken(this)) {
				return each;
			}
		}
		return null;
	}

	/** @return whether the server took a commit of {@code transaction} whose answer never came */
	boolean isTaken(InternalCDOTransaction transaction) {
		return taken(unanswered(transaction)) != null;
	}

	/** @return whether a commit of {@code transaction} was sent and its answer never came */
	boolean isUnanswered(InternalCDOTransaction transaction) {
		return !unanswered(transaction).isEmpty();
	}

	/** {@code commit} of an earlier program, which the server took, is {@code transaction}'s own (EDOC-409). */
	void keep(InternalCDOTransaction transaction, CdoSentCommit commit) {
		synchronized (unanswered) {
			unanswered.put(transaction, new ArrayList<>(List.of(commit)));
		}
	}

	/** The transaction's last commit is settled, or no longer matters. */
	void forget(InternalCDOTransaction transaction) {
		synchronized (unanswered) {
			unanswered.remove(transaction);
		}
	}

	/** @return whether changes were held back, so that the session has to {@code refresh} once more */
	boolean isBehind() {
		return behind;
	}

	/**
	 * CDO asks this after a commit failed, to learn whether the server took it. For a commit without an answer,
	 * {@link CdoSentCommit} finds out, and asking here would connect again within the same Save.
	 */
	@Override
	public CDOCommitInfo resetTransaction(int transactionID, int commitNumber) {
		synchronized (unanswered) {
			for (InternalCDOTransaction transaction : unanswered.keySet()) {
				if (transaction.getViewID() == transactionID) {
					return null;
				}
			}
		}
		return super.resetTransaction(transactionID, commitNumber);
	}

	/**
	 * The last step of a reconnect: what changed on the server meanwhile, without the elements of a commit that has no
	 * answer yet but was taken. {@link CdoSession#catchUp} brings those in once the commit is settled.
	 */
	@Override
	public RefreshSessionResult refresh(long lastUpdateTime,
			Map<CDOBranch, Map<CDOID, InternalCDORevision>> viewedRevisions, int initialChunkSize,
			boolean enablePassiveUpdates) {
		RefreshSessionResult all = super.refresh(lastUpdateTime, viewedRevisions, initialChunkSize,
				enablePassiveUpdates);
		List<CdoSentCommit> open;
		synchronized (unanswered) {
			open = unanswered.values().stream().flatMap(List::stream).toList();
		}
		Set<CDOID> held = new HashSet<>();
		for (CdoSentCommit sent : open) {
			if (sent.isTaken(this)) {
				held.addAll(sent.elements());
			}
		}
		behind = !held.isEmpty();
		if (!behind) {
			return all;
		}
		RefreshSessionResult rest = new RefreshSessionResult(all.getLastUpdateTime());
		all.getPackageUnits().forEach(rest::addPackageUnit);
		for (CDOBranch branch : viewedRevisions.keySet()) {
			for (InternalCDORevision changed : all.getChangedObjects(branch)) {
				if (!held.contains(changed.getID())) {
					rest.addChangedObject(changed);
				}
			}
			for (CDOIDAndVersion detached : all.getDetachedObjects(branch)) {
				if (!held.contains(detached.getID())) {
					rest.addDetachedObject(CDORevisionUtil.createRevisionKey(detached.getID(), branch,
							detached.getVersion()));
				}
			}
		}
		return rest;
	}

	// Remembered here, because asking a view itself takes its lock, and a thread that has it may be waiting for the new
	// connection.
	@Override
	public void openView(int viewID, boolean readOnly, CDOBranchPoint branchPoint) {
		// First, or a new connection made meanwhile could miss it. The server doesn't mind a view opened twice.
		views.put(viewID, new OpenView(readOnly, CDOBranchUtil.copyBranchPoint(branchPoint)));
		try {
			super.openView(viewID, readOnly, branchPoint);
		} catch (RuntimeException e) {
			views.remove(viewID);
			throw e;
		}
	}

	@Override
	public void switchTarget(int viewID, CDOBranchPoint branchPoint, List<InternalCDOObject> invalidObjects,
			List<CDORevisionKey> allChangedObjects, List<CDOIDAndVersion> allDetachedObjects, OMMonitor monitor) {
		super.switchTarget(viewID, branchPoint, invalidObjects, allChangedObjects, allDetachedObjects, monitor);
		views.computeIfPresent(viewID,
				(id, view) -> new OpenView(view.readOnly(), CDOBranchUtil.copyBranchPoint(branchPoint)));
	}

	/** Opens the session's views again, on the connection that was just made. */
	void reopenViews() {
		CDOSessionProtocol made;
		synchronized (this) {
			made = current;
		}
		if (made == null) {
			throw new TransportException("The connection to the server was lost");
		}
		views.forEach((id, view) -> made.openView(id, view.readOnly(), view.at()));
	}

	@Override
	public void closeView(int viewID) {
		views.remove(viewID);
		synchronized (unanswered) {
			unanswered.keySet().removeIf(transaction -> transaction.getViewID() == viewID);
		}
		super.closeView(viewID);
	}

	/** @return an element as the server has it in one version, or {@code null} if it hasn't */
	InternalCDORevision load(CDOID id, CDOBranchVersion version) {
		try {
			return server().loadRevisionByVersion(id, version, CDORevision.UNCHUNKED);
		} catch (RuntimeException e) {
			if (!isConnected() || CdoSession.isTransportFailure(e) || e instanceof TimeoutRuntimeException) {
				throw e;
			}
			return null; // a repository that keeps no past versions says so with an exception
		}
	}
}
