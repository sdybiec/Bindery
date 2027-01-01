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

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.delta.CDOContainerFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.common.util.NotAuthenticatedException;
import org.eclipse.emf.cdo.common.util.TransportException;
import org.eclipse.emf.cdo.internal.net4j.CDONet4jSessionConfigurationImpl;
import org.eclipse.emf.cdo.internal.net4j.RecoveringCDOSessionImpl;
import org.eclipse.emf.cdo.net4j.CDOSessionRecoveryException;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.ObjectNotFoundException;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.internal.cdo.transaction.CDOTransactionImpl;
import org.eclipse.emf.internal.cdo.view.CDOViewImpl;
import org.eclipse.emf.spi.cdo.CDOLockStateCache;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOView;
import org.eclipse.net4j.channel.ChannelException;
import org.eclipse.net4j.connector.ConnectorException;
import org.eclipse.net4j.connector.IConnector;
import org.eclipse.net4j.signal.RemoteException;
import org.eclipse.net4j.util.concurrent.TimeoutRuntimeException;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.io.IORuntimeException;
import org.eclipse.net4j.util.io.IOTimeoutException;
import org.eclipse.net4j.util.lifecycle.LifecycleException;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

/**
 * A CDO session that outlives its connection (EDOC-602): when the connection drops, its views and transactions stay
 * open with their uncommitted changes, as CDO's recovering sessions keep them. {@link CdoKeeper} connects again in the
 * background. Until it has, a call that needs the server connects once itself, through the engine's {@link CdoDocumentEngine.Connector}, signs in again, and reopens the
 * views; if the server still can't be reached, the call fails with {@link ConnectionLostException} at once rather
 * than waiting, so Save reports EDOC-602 and the user can retry or Save On... a local file.
 * <p>
 * CDO's own {@code ReconnectingCDOSessionImpl} does the same for TCP only, and retries in a loop inside the call;
 * this class builds on the recovering session CDO's net4j bundle exports to its friends, which Bindery uses as
 * internal API.
 */
@SuppressWarnings("restriction")
final class CdoSession extends RecoveringCDOSessionImpl {

	/** A call that needed the server found the connection lost and could not connect again (EDOC-602). */
	static final class ConnectionLostException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		ConnectionLostException(Throwable cause) {
			super("The connection to the server was lost", cause);
		}
	}

	/** Signs a session in when it connects again. */
	interface SignIn {
		/** @param quietly whether to do without asking the user from now on */
		void quietly(boolean quietly);

		/** The server refused what the session signed in with. */
		void refused();
	}

	/** How long a commit waits for the changes that a new connection brings in. */
	private static final Duration CATCH_UP_LIMIT = Duration.ofSeconds(30);

	private final Supplier<IConnector> connect;
	private final SignIn signIn;
	private CdoConnection connection;
	private volatile CdoKeeper keeper;
	/** Held while connecting again, and never while waiting for a view's lock. */
	private final ReentrantLock reconnecting = new ReentrantLock();
	/** How often the session tried to connect again, and why the last attempt failed. */
	private volatile int attempts;
	private volatile ConnectionLostException lastFailure;
	private volatile boolean signInRefused;
	/** The thread that is opening the session on a new connection. */
	private volatile Thread opening;
	private volatile Thread changingOwners;
	/** The connection whose changes the open documents have all; not the current one while they are brought in. */
	private volatile CDOSessionProtocol caughtUpWith;
	/** The keeper's thread while it brings changes in. */
	private volatile Thread catchingUp;
	/** The commits on their way to the server: guards {@link #commits}. */
	private final Object gate = new Object();
	private final CdoLostLocks locks = new CdoLostLocks(this);
	/** The connection over which the locks were taken again. */
	private volatile CDOSessionProtocol locksRestoredOn;
	private int commits;
	private volatile boolean heardOfCommit;

	private CdoSession(Supplier<IConnector> connect, SignIn signIn) {
		this.connect = connect;
		this.signIn = signIn;
	}

	/**
	 * @param container the engine's Net4j container
	 * @param connect   connects to the server again
	 * @param signIn    signs in when a session connects again
	 * @return a configuration whose sessions are {@code CdoSession}s that reconnect with {@code connect}
	 */
	static CDONet4jSessionConfigurationImpl configuration(IManagedContainer container, Supplier<IConnector> connect,
			SignIn signIn) {
		return new CDONet4jSessionConfigurationImpl() {
			@Override
			public CdoSession createSession() {
				CdoSession session = new CdoSession(connect, signIn);
				session.setContainer(container);
				return session;
			}
		};
	}

	/** @return whether the session's connection is up, as far as the session last heard */
	boolean isConnected() {
		return connection != null && connection.isConnected();
	}

	/** CDO calls this with the protocol of each connection it makes; the session itself talks to one that stays. */
	@Override
	public void setSessionProtocol(CDOSessionProtocol protocol) {
		if (connection == null) {
			connection = new CdoConnection(this);
			super.setSessionProtocol(connection);
		}
		connection.setDelegate(protocol);
	}

	/** CDO would recover the session here, even while it is being closed. {@link CdoConnection} does what is needed. */
	@Override
	protected void sessionProtocolDeactivated() {
		// Nothing to do.
	}

	/** Reconnects once when a call fails for want of a connection; otherwise lets the failure through. */
	void handle(int attempt, Exception exception) throws Exception {
		if (attempt > 1 && isTransportFailure(exception)) {
			throw new ConnectionLostException(exception); // lost again within the same call
		}
		if (attempt > 1 || isConnected() && !isTransportFailure(exception)) {
			if (isTimeout(exception) && keeper != null) {
				keeper.suspect();
			}
			throw exception;
		}
		if (keeper == null || reconnecting.isHeldByCurrentThread() || catchingUp == Thread.currentThread()) {
			throw exception; // the first connection failed, or the new one was lost too
		}
		reconnect(connection.failed(), isTimeout(exception), false);
	}

	/**
	 * Connects again, signs in and reopens the session's views, then lets the keeper bring in what changed on the
	 * server meanwhile. If another thread is at it, waits for that and takes its outcome.
	 * <p>
	 * This never waits for the lock of a view, since the caller may have one, in the middle of a call that needs the
	 * server.
	 *
	 * @param failed the connection that is known to be of no use, if any; with another one there is nothing to do
	 * @param silent whether the server gave no answer on it
	 * @param quietly not to ask the user to sign in
	 * @throws ConnectionLostException if the server can't be reached, or refuses the sign-in
	 */
	void reconnect(CDOSessionProtocol failed, boolean silent, boolean quietly) {
		int before = attempts;
		reconnecting.lock();
		try {
			CDOSessionProtocol old = connection.current();
			if (old != null && old != failed) {
				return; // another thread connected
			}
			ConnectionLostException theirs = lastFailure;
			if (attempts != before && theirs != null && !signInRefused) {
				throw new ConnectionLostException(theirs.getCause());
			}
			connection.drop();
			if (silent) {
				abandonConnector();
			}
			connection.connecting();
			signIn.quietly(quietly);
			try {
				updateConnectorAndRepositoryName();
				locks.remember();
				opening = Thread.currentThread();
				try {
					if (openSession() == null) {
						throw new NotAuthenticatedException();
					}
				} finally {
					opening = null;
				}
				connection.openedSession();
				connection.reopenViews();
				lastFailure = null;
				signInRefused = false;
			} catch (RuntimeException e) {
				connection.drop();
				if (isTimeout(e)) {
					abandonConnector();
				} else if (CdoDocumentEngine.isSignInFailure(e)) {
					signInRefused = true;
					signIn.refused();
				}
				lastFailure = new ConnectionLostException(e);
				throw lastFailure;
			} finally {
				attempts++;
				signIn.quietly(false);
				connection.connected();
			}
		} finally {
			reconnecting.unlock();
		}
		if (!isActive()) {
			connection.close(); // closed meanwhile
			return;
		}
		keeper.catchUp();
	}

	/**
	 * Brings in what changed on the server while there was no connection, or was held back. Only the keeper's thread
	 * does: that takes the lock of each view, so two threads that each have one would wait for each other forever. No
	 * commit is on its way meanwhile, or its outcome could come in as another user's change.
	 */
	void bringUpToDate() {
		CDOSessionProtocol made = connection.current();
		if (made == null || caughtUpWith == made && !connection.isBehind()) {
			return;
		}
		catchingUp = Thread.currentThread();
		try {
			synchronized (gate) {
				caughtUpWith = null;
				while (commits > 0) {
					gate.wait();
				}
			}
			tellNewOwners();
			for (InternalCDOView view : getViews()) {
				((CDOViewImpl.OptionsImpl) view.options()).recoverView();
			}
			boolean isNew = locksRestoredOn != made;
			if (isNew) {
				locks.find();
			}
			// CDO sets aside a commit it hears of before the refresh is done, until the next one comes.
			for (int i = 0; i == 0 || heardOfCommit && i < 3; i++) {
				heardOfCommit = false;
				refresh(options().isPassiveUpdateEnabled());
			}
			if (isNew) {
				locks.restore();
				locksRestoredOn = made;
			}
			caughtUpWith = made;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (RuntimeException e) {
			connection.drop(made);
		} finally {
			catchingUp = null;
		}
	}

	/** Takes the lock of each transaction, so this is no part of {@link #reconnect}. */
	private void tellNewOwners() {
		changingOwners = Thread.currentThread();
		try {
			for (InternalCDOView view : getViews()) {
				if (view instanceof Transaction transaction) {
					transaction.sessionChanged();
				}
			}
		} finally {
			changingOwners = null;
		}
	}

	/** @return whether the open documents have everything from the current connection */
	boolean isCaughtUp() {
		return keeper == null || caughtUpWith == connection.current();
	}

	/**
	 * Asks the server something that takes a session: it still tells the time on a connection whose session it ended.
	 * The mode is the one it has already.
	 *
	 * @return {@code null} if it answered, or else what went wrong
	 */
	private RuntimeException ask(CDOSessionProtocol protocol) {
		try {
			protocol.setPassiveUpdateMode(options().getPassiveUpdateMode());
			return null;
		} catch (RuntimeException e) {
			return e;
		}
	}

	/** Lets go of the connection if the server doesn't answer on it, twice in a row, or ended the session. */
	void check() {
		CDOSessionProtocol protocol = connection.current();
		if (protocol == null || ask(protocol) == null) {
			retryLocks();
			return;
		}
		RuntimeException broken = ask(protocol);
		if (broken == null) {
			return;
		}
		reconnecting.lock();
		try {
			if (connection.current() == protocol) {
				connection.drop(protocol);
				if (isTimeout(broken)) {
					abandonConnector();
				}
			}
		} finally {
			reconnecting.unlock();
		}
	}

	/** On the keeper's thread, after the documents heard that the connection is back. */
	void tellLostLocks() {
		if (isCaughtUp()) {
			locks.tell();
		}
	}

	private void retryLocks() {
		if (!isConnected() || !isCaughtUp()) {
			return;
		}
		catchingUp = Thread.currentThread();
		try {
			locks.retry();
		} catch (RuntimeException e) {
			// At the next check.
		} finally {
			catchingUp = null;
		}
	}

	/**
	 * CDO opens a session again under the ID it had. The server then takes the new session off its list when it notices
	 * that the old connection is gone, and sends it no more changes; and after a restart, the ID may be another user's.
	 * Asking for none gets a new one.
	 */
	@Override
	public int getSessionID() {
		return opening == Thread.currentThread() ? 0 : super.getSessionID();
	}

	/** Knows its own locks by the session's ID, which is another one on each connection. */
	private static final class Transaction extends CDOTransactionImpl {
		Transaction(CdoSession session, CDOBranch branch) {
			super(session, branch);
		}

		void sessionChanged() {
			if (getLockOwner() != null) {
				adjustLockOwner();
			}
		}

		/**
		 * CDO deletes what an element contains along with it, also an element that the same changes move elsewhere.
		 * That one it puts back, but not what it contains in turn. So each element leaves its parent first.
		 */
		@Override
		public ApplyChangeSetResult applyChangeSet(CDOChangeSetData changes, CDORevisionProvider baseProvider,
				CDORevisionProvider targetProvider, CDOBranchPoint source, boolean keepVersions)
				throws ChangeSetOutdatedException {
			Set<CDOID> moved = new HashSet<>();
			for (CDORevisionKey change : changes.getChangedObjects()) {
				if (((CDORevisionDelta) change).getFeatureDelta(CDOContainerFeatureDelta.CONTAINER_FEATURE) != null) {
					moved.add(change.getID());
				}
			}
			synchronized (getViewMonitor()) {
				lockView();
				try {
					if (!moved.isEmpty()) {
						changes.getDetachedObjects().forEach(each -> letGo(each.getID(), moved));
					}
					return super.applyChangeSet(changes, baseProvider, targetProvider, source, keepVersions);
				} finally {
					unlockView();
				}
			}
		}

		/** Takes the elements {@code moved} out of the element with {@code id}, which is about to be deleted. */
		private void letGo(CDOID id, Set<CDOID> moved) {
			InternalCDOObject object;
			try {
				object = getObject(id);
			} catch (ObjectNotFoundException e) {
				return; // another user deleted it
			}
			InternalCDORevision revision = object.cdoRevision(true);
			InternalCDORevision left = revision.copy();
			boolean changed = false;
			for (EStructuralFeature feature : left.getClassInfo().getAllPersistentFeatures()) {
				if (!(feature instanceof EReference reference) || !reference.isContainment()) {
					continue;
				}
				if (!feature.isMany()) {
					if (moved.contains(left.getValue(feature))) {
						left.setValue(feature, null);
						changed = true;
					}
					continue;
				}
				List<?> list = left.getListOrNull(feature);
				for (int i = list == null ? -1 : list.size() - 1; i >= 0; i--) {
					if (moved.contains(list.get(i))) {
						list.remove(i);
						changed = true;
					}
				}
			}
			if (changed) {
				getCleanRevisions().putIfAbsent(object, revision);
				object.cdoInternalSetRevision(left);
				object.cdoInternalPostLoad();
			}
		}
	}

	/**
	 * A transaction that learns its new owner would have the cache put it in the old one's place, for good: a server
	 * that restarted could give the old session's ID to another user, whose locks would then count as this user's.
	 */
	@Override
	public CDOLockStateCache getLockStateCache() {
		return changingOwners == Thread.currentThread() ? KEEPS_OWNERS : super.getLockStateCache();
	}

	private static final CDOLockStateCache KEEPS_OWNERS = (CDOLockStateCache) Proxy.newProxyInstance(
			CdoSession.class.getClassLoader(), new Class<?>[] { CDOLockStateCache.class }, (proxy, method, args) -> {
				if ("remapOwner".equals(method.getName())) {
					return null;
				}
				throw new UnsupportedOperationException(method.getName());
			});

	/** @return whether a lock belongs to this session, or did before it had to connect again */
	boolean isMine(CDOLockOwner owner) {
		return owner.getSessionID() == getSessionID() || !isCaughtUp() && locks.isFormer(owner.getSessionID());
	}

	@Override
	protected InternalCDOTransaction createTransaction(CDOBranch branch) {
		return new Transaction(this, branch);
	}

	/** @return whether the server took {@code commit}, which an earlier program sent (EDOC-409) */
	boolean isTaken(CdoSentCommit commit) {
		return commit.isTaken(connection);
	}

	/** Has the next commit of {@code transaction} go on from {@code commit}, which the server took (EDOC-409). */
	void keepSent(InternalCDOTransaction transaction, CdoSentCommit commit) {
		connection.keep(transaction, commit);
	}

	/** @return whether the server took a commit of {@code transaction} that is still without its answer */
	boolean isCommitTaken(InternalCDOTransaction transaction) {
		return connection.isTaken(transaction);
	}

	/** A commit of {@code transaction} was answered, which released its locks unless it was told not to. */
	void committed(InternalCDOTransaction transaction) {
		if (transaction.options().isAutoReleaseLocksEnabled()) {
			locks.forget(transaction);
		}
	}

	/** The user releases the lock on {@code id}. */
	void unlocking(CDOTransaction transaction, CDOID id) {
		locks.forget((InternalCDOTransaction) transaction, id);
	}

	/**
	 * Closes the connector to a server that doesn't answer. Net4j keeps one for each server and would hand it out
	 * again, since nothing told it that nobody is at the other end. Every session on it is cut off as well.
	 */
	private void abandonConnector() {
		IConnector dead = getConnector();
		if (dead == null) {
			return;
		}
		setConnector(null);
		String[] key = getContainer().getElementKey(dead);
		if (key != null) {
			getContainer().removeElement(key[0], key[1], key[2]);
		}
		CdoConnection.closeInBackground(dead);
	}

	/**
	 * Before a commit is sent: waits until the changes that the keeper is bringing in have arrived. Until {@link
	 * #commitEnds}, it brings in no more.
	 *
	 * @throws TransportException if the connection is lost meanwhile
	 */
	void commitStarts(InternalCDOTransaction transaction) {
		while (true) {
			awaitCaughtUp(transaction);
			synchronized (gate) {
				if (isCaughtUp()) {
					commits++;
					return;
				}
			}
		}
	}

	void commitEnds() {
		synchronized (gate) {
			commits--;
			gate.notifyAll();
		}
	}

	/** Lets go of the view's lock meanwhile, which the keeper needs. */
	private void awaitCaughtUp(InternalCDOTransaction transaction) {
		long end = System.nanoTime() + CATCH_UP_LIMIT.toNanos();
		Object lock = transaction.getViewMonitor();
		synchronized (lock) {
			while (!isCaughtUp()) {
				if (!isActive() || !isConnected() || System.nanoTime() > end) {
					throw new TransportException("The connection was lost while the document was catching up");
				}
				try {
					lock.wait(20);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("Interrupted while connecting again", e);
				}
			}
		}
	}

	/** The connection was lost or is back; also called when it only may have been. */
	void connectionChanged() {
		if (keeper != null) {
			keeper.changed();
		}
	}

	/** @return whether the server refused the last sign-in, so that connecting again takes the user */
	boolean isSignInRefused() {
		return signInRefused;
	}

	/** Watches the connection until the session is closed. */
	void keep(Supplier<Duration> interval) {
		caughtUpWith = connection.current();
		keeper = new CdoKeeper(this, interval);
	}

	@Override
	public void invalidate(InvalidationData data) {
		heardOfCommit = true;
		super.invalidate(data);
	}

	@Override
	protected void doDeactivate() throws Exception {
		if (keeper != null) {
			keeper.stop();
		}
		super.doDeactivate();
	}

	static boolean isTimeout(Throwable exception) {
		for (Throwable t = exception; t != null; t = t.getCause()) {
			if (t instanceof TimeoutRuntimeException || t instanceof IOTimeoutException) {
				return true;
			}
		}
		return false;
	}

	/** @return whether {@code exception} says the connection is gone, rather than the server refusing the call */
	static boolean isTransportFailure(Throwable exception) {
		return exception instanceof TransportException || exception instanceof ChannelException
				|| exception instanceof ConnectorException || exception instanceof IORuntimeException
				|| exception instanceof LifecycleException // or the server ended the session:
				|| exception instanceof RemoteException && exception.getCause() instanceof LifecycleException;
	}

	/**
	 * @return whether the last commit of {@code transaction} was sent and its answer hasn't come, so that the server
	 *         may have it
	 */
	boolean isUnanswered(CDOTransaction transaction) {
		return connection.isUnanswered((InternalCDOTransaction) transaction);
	}

	/** The user gave up the changes of {@code transaction}: it no longer matters whether its last commit arrived. */
	void forget(CDOTransaction transaction) {
		connection.forget((InternalCDOTransaction) transaction);
		locks.forget((InternalCDOTransaction) transaction);
		if (!isConnected()) {
			// Nor remember them again if the next attempt to connect fails.
			getLockStateCache().removeOwner(transaction.getBranch(), transaction.getLockOwner(), null);
			fireEvent(new CdoLostLocks.LocksEvent(this, (InternalCDOTransaction) transaction, Set.of(), List.of()));
		}
	}

	/**
	 * Waits for the changes that the keeper is bringing in, and then for those that were held back while a commit of
	 * {@code transaction} was without its answer. If the connection is lost meanwhile, they come with the next one.
	 */
	void catchUp(CDOTransaction transaction) {
		if (keeper == null || !isConnected()) {
			return;
		}
		try {
			awaitCaughtUp((InternalCDOTransaction) transaction);
			if (connection.isBehind()) {
				synchronized (gate) {
					caughtUpWith = null;
				}
				keeper.catchUp();
				awaitCaughtUp((InternalCDOTransaction) transaction);
			}
		} catch (TransportException e) {
			// As above.
		}
	}

	@Override
	protected void updateConnectorAndRepositoryName() throws CDOSessionRecoveryException {
		IConnector current = getConnector();
		if (current != null && LifecycleUtil.isActive(current)) {
			return; // the first activation, with the connector the engine gave
		}
		try {
			setConnector(connect.get());
		} catch (RuntimeException e) {
			throw new CDOSessionRecoveryException(this, e);
		}
	}
}
