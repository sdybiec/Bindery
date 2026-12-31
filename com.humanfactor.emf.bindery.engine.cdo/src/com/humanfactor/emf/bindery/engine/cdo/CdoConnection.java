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
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.util.TransportException;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.internal.cdo.session.DelegatingSessionProtocol;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.InternalCDOCommitContext;
import org.eclipse.net4j.util.WrappedException;
import org.eclipse.net4j.util.concurrent.TimeoutRuntimeException;
import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleEventAdapter;
import org.eclipse.net4j.util.lifecycle.LifecycleState;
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
	/** The commits sent without an answer, at most one for each transaction. */
	private final Map<InternalCDOTransaction, CdoSentCommit> unanswered = new LinkedHashMap<>();
	/** Whether a reconnect held back changes. */
	private volatile boolean behind;

	CdoConnection(CdoSession session) {
		super(disconnected(session), (cdo, attempt, exception) -> session.handle(attempt, exception));
		this.session = session;
	}

	@Override
	public CDOSession getSession() {
		return session;
	}

	/**
	 * Uses {@code protocol} from now on, until its connection drops. CDO would close the previous one here and wait
	 * for that; {@link #drop} did it.
	 */
	@Override
	public synchronized void setDelegate(CDOSessionProtocol protocol) {
		current = protocol;
		((ILifecycle) protocol).addListener(new LifecycleEventAdapter() {
			@Override
			protected void onDeactivated(ILifecycle lost) {
				lost((CDOSessionProtocol) lost);
			}
		});
		super.setDelegate(protocol);
		if (!LifecycleUtil.isActive(protocol)) {
			lost(protocol); // it dropped before it was watched
		}
	}

	private synchronized void lost(CDOSessionProtocol protocol) {
		if (current == protocol && session.isActive()) {
			current = null;
			super.setDelegate(disconnected(session));
		}
	}

	synchronized boolean isConnected() {
		return current != null;
	}

	/**
	 * Lets go of the current connection, if there is one. It is closed in the background, because Net4j takes 10
	 * seconds to close a connection on which the server refused something.
	 */
	void drop() {
		CDOSessionProtocol failed;
		synchronized (this) {
			failed = current;
			if (failed == null || !session.isActive()) {
				return;
			}
			super.setDelegate(null); // or CDO would close it here, and wait
			lost(failed);
		}
		Thread closer = new Thread(() -> LifecycleUtil.deactivate(failed), "Close failed CDO connection");
		closer.setDaemon(true);
		closer.start();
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
				return commit(context, monitor);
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
		CdoSentCommit earlier = unanswered(transaction);
		if (earlier != null && earlier.isTaken(this)) {
			InternalCDOCommitContext since = earlier.since(context);
			if (since == null) {
				return earlier.refusal(); // until Rollback
			}
			CommitTransactionResult answer = since.getCommitData().isEmpty() ? earlier.answer()
					: earlier.answer(getDelegate().commitTransaction(since, monitor), context, since);
			if (answer.getRollbackMessage() == null) {
				forget(transaction);
				behind = true;
				if (context.getCommitData().isEmpty()) {
					session.catchUp(); // CDO only does so for a commit with changes, and waits for it
				}
			}
			return answer;
		}
		CdoSentCommit sent = new CdoSentCommit(context);
		synchronized (unanswered) {
			unanswered.put(transaction, sent);
		}
		// Only an answer settles it: the server can also fail after it took a commit.
		CommitTransactionResult answer = getDelegate().commitTransaction(context, monitor);
		if (answer.getRollbackMessage() != null && earlier != null && earlier.isTaken(this)) {
			// The first one was still on its way to the server when asked.
			synchronized (unanswered) {
				unanswered.put(transaction, earlier);
			}
			return commit(context, monitor);
		}
		forget(transaction);
		return answer;
	}

	private CdoSentCommit unanswered(InternalCDOTransaction transaction) {
		synchronized (unanswered) {
			return unanswered.get(transaction);
		}
	}

	/** @return whether a commit of {@code transaction} was sent and its answer hasn't come */
	boolean isUnanswered(InternalCDOTransaction transaction) {
		return unanswered(transaction) != null;
	}

	/** The transaction's last commit is settled, or no longer matters. */
	void forget(InternalCDOTransaction transaction) {
		synchronized (unanswered) {
			unanswered.remove(transaction);
		}
	}

	/** @return whether changes were held back since the last call, so that the session has to {@code refresh} */
	boolean takeBehind() {
		boolean was = behind;
		behind = false;
		return was;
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
			open = List.copyOf(unanswered.values());
		}
		Set<CDOID> held = new HashSet<>();
		for (CdoSentCommit sent : open) {
			if (sent.isTaken(this)) {
				held.addAll(sent.elements());
			}
		}
		if (held.isEmpty()) {
			return all;
		}
		behind = true;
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

	@Override
	public void closeView(int viewID) {
		synchronized (unanswered) {
			unanswered.keySet().removeIf(transaction -> transaction.getViewID() == viewID);
		}
		super.closeView(viewID);
	}

	/** @return an element as the server has it in one version, or {@code null} if it hasn't */
	InternalCDORevision load(CDOID id, CDOBranchVersion version) {
		try {
			return getDelegate().loadRevisionByVersion(id, version, CDORevision.UNCHUNKED);
		} catch (RuntimeException e) {
			if (!isConnected() || CdoSession.isTransportFailure(e) || e instanceof TimeoutRuntimeException) {
				throw e;
			}
			return null; // a repository that keeps no past versions says so with an exception
		}
	}
}
