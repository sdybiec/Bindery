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

import java.util.function.Supplier;

import org.eclipse.emf.cdo.common.util.TransportException;
import org.eclipse.emf.cdo.internal.net4j.CDONet4jSessionConfigurationImpl;
import org.eclipse.emf.cdo.internal.net4j.RecoveringCDOSessionImpl;
import org.eclipse.emf.cdo.net4j.CDOSessionRecoveryException;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.net4j.channel.ChannelException;
import org.eclipse.net4j.connector.ConnectorException;
import org.eclipse.net4j.connector.IConnector;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.io.IORuntimeException;
import org.eclipse.net4j.util.lifecycle.LifecycleException;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

/**
 * A CDO session that outlives its connection (EDOC-602): when the connection drops, its views and transactions stay
 * open with their uncommitted changes, as CDO's recovering sessions keep them. The next call that needs the server
 * connects again once, through the engine's {@link CdoDocumentEngine.Connector}, signs in again, and reopens the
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

	private final Supplier<IConnector> connect;
	private final Runnable signInRefused;
	private CdoConnection connection;

	private CdoSession(Supplier<IConnector> connect, Runnable signInRefused) {
		this.connect = connect;
		this.signInRefused = signInRefused;
	}

	/**
	 * @param container the engine's Net4j container
	 * @param connect   connects to the server again
	 * @param signInRefused called when the server refused the sign-in as a session connected again
	 * @return a configuration whose sessions are {@code CdoSession}s that reconnect with {@code connect}
	 */
	static CDONet4jSessionConfigurationImpl configuration(IManagedContainer container, Supplier<IConnector> connect,
			Runnable signInRefused) {
		return new CDONet4jSessionConfigurationImpl() {
			@Override
			public CdoSession createSession() {
				CdoSession session = new CdoSession(connect, signInRefused);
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

	/** Reconnects once when a call fails for want of a connection; otherwise lets the failure through. */
	void handle(int attempt, Exception exception) throws Exception {
		if (attempt > 1 || isConnected() && !isTransportFailure(exception)) {
			throw exception;
		}
		connection.drop();
		try {
			recover();
		} catch (RuntimeException e) {
			connection.drop();
			if (CdoDocumentEngine.isSignInFailure(e)) {
				signInRefused.run();
			}
			throw new ConnectionLostException(e);
		}
	}

	/** @return whether {@code exception} says the connection is gone, rather than the server refusing the call */
	static boolean isTransportFailure(Throwable exception) {
		return exception instanceof TransportException || exception instanceof ChannelException
				|| exception instanceof ConnectorException || exception instanceof IORuntimeException
				|| exception instanceof LifecycleException;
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
	}

	/** Brings in the changes that a reconnect held back while a commit was without its answer. */
	void catchUp() {
		if (isConnected() && connection.takeBehind()) {
			refresh(options().isPassiveUpdateEnabled());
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
