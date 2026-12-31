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
import java.util.function.Supplier;

import org.eclipse.emf.cdo.internal.net4j.CDONet4jSessionConfigurationImpl;
import org.eclipse.emf.cdo.internal.net4j.RecoveringCDOSessionImpl;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.net4j.CDOSessionRecoveryException;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.net4j.channel.ChannelException;
import org.eclipse.net4j.connector.ConnectorException;
import org.eclipse.net4j.connector.IConnector;
import org.eclipse.emf.cdo.common.util.TransportException;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.io.IORuntimeException;
import org.eclipse.net4j.util.lifecycle.LifecycleException;
import org.eclipse.net4j.util.lifecycle.LifecycleState;
import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleEventAdapter;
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
	private volatile boolean connected = true;
	/**
	 * Guards {@link #current} and what the session talks to. A lost connection is noticed by the transport's thread and
	 * by the call that waited for it, at the same moment: without this, the one could close what the other just made.
	 */
	private final Object protocolLock = new Object();
	/** The protocol of the current connection. */
	private CDOSessionProtocol current;

	private CdoSession(Supplier<IConnector> connect, Runnable signInRefused) {
		this.connect = connect;
		this.signInRefused = signInRefused;
		setExceptionHandler(this::handle);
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
				// The configuration hands its handler to the session it configures; give it the session's own.
				super.setExceptionHandler(session.getExceptionHandler());
				return session;
			}
		};
	}

	/** @return whether the session's connection is up, as far as the session last heard */
	boolean isConnected() {
		return connected;
	}

	@Override
	protected void sessionProtocolDeactivated() {
		if (!isActive()) {
			return;
		}
		// Not on the transport's thread: the next call that needs the server reconnects (handle). Until then the
		// session talks to a protocol that fails every call as a lost transport, so each one reaches the handler.
		synchronized (protocolLock) {
			connected = false;
			setSessionProtocol(disconnected());
		}
	}

	/**
	 * Watches the connection a reconnect made. CDO's own listener stays with the first one, so without this the
	 * session wouldn't notice when a later connection is lost, and would never connect again.
	 */
	@Override
	public void setSessionProtocol(CDOSessionProtocol protocol) {
		synchronized (protocolLock) {
			current = protocol;
			if (!connected && protocol instanceof ILifecycle lifecycle && !Proxy.isProxyClass(protocol.getClass())) {
				lifecycle.addListener(new LifecycleEventAdapter() {
					@Override
					protected void onDeactivated(ILifecycle lost) {
						synchronized (protocolLock) {
							if (current == lost) {
								sessionProtocolDeactivated();
							}
						}
					}
				});
			}
			super.setSessionProtocol(protocol);
		}
	}

	/** @return a session protocol that answers every call that needs the server with a lost transport */
	private CDOSessionProtocol disconnected() {
		InvocationHandler handler = (proxy, method, args) -> switch (method.getName()) {
		case "getSession" -> this;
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
		return (CDOSessionProtocol) Proxy.newProxyInstance(CdoSession.class.getClassLoader(),
				new Class<?>[] { CDOSessionProtocol.class }, handler);
	}

	/** Reconnects once when a call fails for want of a connection; otherwise lets the failure through. */
	private void handle(CDOSession session, int attempt, Exception exception) throws Exception {
		if (attempt > 1 || connected && !isTransportFailure(exception)) {
			throw exception;
		}
		connected = false;
		try {
			recover();
		} catch (RuntimeException e) {
			dropConnection();
			if (CdoDocumentEngine.isSignInFailure(e)) {
				signInRefused.run();
			}
			throw new ConnectionLostException(e);
		}
		connected = true;
	}

	/**
	 * Lets go of the connection of a reconnect that failed. CDO keeps the one it made even if the server refused the
	 * sign-in: with no session behind it, the next call would wait for an answer until it times out. It is closed in the
	 * background, because Net4j takes 10 seconds to close a connection on which the server refused something.
	 */
	private void dropConnection() {
		CDOSessionProtocol failed;
		synchronized (protocolLock) {
			failed = current;
			if (!isActive() || Proxy.isProxyClass(failed.getClass())) {
				return;
			}
			super.setSessionProtocol(null); // or CDO would close it here, and wait
			sessionProtocolDeactivated();
		}
		Thread closer = new Thread(() -> LifecycleUtil.deactivate(failed), "Close failed CDO connection");
		closer.setDaemon(true);
		closer.start();
	}

	/** @return whether {@code exception} says the connection is gone, rather than the server refusing the call */
	private boolean isTransportFailure(Exception exception) {
		CDOSessionProtocol protocol = getSessionProtocol();
		return exception instanceof TransportException || exception instanceof ChannelException
				|| exception instanceof ConnectorException || exception instanceof IORuntimeException
				|| exception instanceof LifecycleException || protocol != null && !LifecycleUtil.isActive(protocol);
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
