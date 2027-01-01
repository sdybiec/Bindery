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

import java.io.IOException;
import java.util.Queue;

import org.eclipse.net4j.connector.ConnectorException;
import org.eclipse.net4j.connector.IConnector;
import org.eclipse.net4j.internal.tcp.TCPClientConnector;
import org.eclipse.net4j.internal.tcp.TCPConnector;
import org.eclipse.net4j.internal.tcp.TCPConnectorFactory;
import org.eclipse.net4j.tcp.TCPUtil;
import org.eclipse.net4j.util.collection.RoundRobinBlockingQueue;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleState;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.spi.net4j.InternalChannel;

/**
 * Net4j's TCP transport without three faults of Net4j 4.28 (02-engines.md, CDO engine, Connecting over TCP). It uses
 * Net4j's connector as internal API.
 */
final class CdoTcp {

	/** As long as Net4j waits. */
	private static final long TIMEOUT_MILLIS = 10_000;

	private CdoTcp() {
	}

	/** Prepares a container for TCP connections whose closed channels don't hold up the others. */
	static void prepareContainer(IManagedContainer container) {
		TCPUtil.prepareContainer(container);
		container.registerFactory(new TCPConnectorFactory() {
			@Override
			protected TCPConnector createConnector() {
				TCPConnector connector = new TCPClientConnector();
				connector.setWriteQueue(new OpenChannels());
				return connector;
			}
		});
	}

	/**
	 * Connects to a server, or takes the connection there is, as {@link TCPUtil#getConnector} does. That waits 10
	 * seconds for a server that refuses, and also for one that answers just between its look at the state and its
	 * starting to listen for a change, as one on the same computer can. This looks until the state changes.
	 *
	 * @throws ConnectorException if the server refuses, or doesn't answer in time
	 */
	static IConnector connect(IManagedContainer container, String server) {
		TCPConnector connector;
		synchronized (container) { // or two threads could each create one
			connector = (TCPConnector) container.getElement(TCPConnectorFactory.PRODUCT_GROUP, TCPUtil.FACTORY_TYPE,
					server, false);
			if (isGoingAway(connector)) {
				container.removeElement(TCPConnectorFactory.PRODUCT_GROUP, TCPUtil.FACTORY_TYPE, server);
				connector = (TCPConnector) container.getElement(TCPConnectorFactory.PRODUCT_GROUP,
						TCPUtil.FACTORY_TYPE, server, false);
			}
		}
		ILifecycle lifecycle = connector;
		try {
			lifecycle.activate();
			long end = System.nanoTime() + TIMEOUT_MILLIS * 1_000_000;
			while (lifecycle.getLifecycleState() == LifecycleState.ACTIVATING && System.nanoTime() < end) {
				Thread.sleep(2);
			}
			if (lifecycle.isActive()) {
				return connector;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (RuntimeException e) {
			forget(container, connector);
			throw new ConnectorException("Could not connect to " + server, e);
		}
		forget(container, connector);
		throw new ConnectorException("Could not connect to " + server);
	}

	/**
	 * When a connection is lost, Net4j first ends the calls on it, which connect again, and only then takes its
	 * connector out of the container. Such a connector can't be used again. A new one has its socket already.
	 */
	private static boolean isGoingAway(TCPConnector connector) {
		LifecycleState state = ((ILifecycle) connector).getLifecycleState();
		return state == LifecycleState.DEACTIVATING
				|| state == LifecycleState.INACTIVE && connector.getSocketChannel() == null;
	}

	/** Lets the next call try again with a new connector: the container keeps one that never connected. */
	private static void forget(IManagedContainer container, TCPConnector connector) {
		String[] key = LifecycleUtil.isActive(container) ? container.getElementKey(connector) : null;
		if (key != null) {
			container.removeElement(key[0], key[1], key[2]);
		}
		LifecycleUtil.deactivate(connector);
		if (connector.getSocketChannel() != null) {
			try {
				connector.getSocketChannel().close(); // not done by deactivating a connector that wasn't active
			} catch (IOException e) {
				// It never connected.
			}
		}
	}

	/**
	 * The channels with something to send. A channel that closes drops what it still had to send but stays in the
	 * connector's queue, and the connector waits for it there forever, sending nothing for the channels behind it.
	 */
	private static final class OpenChannels extends RoundRobinBlockingQueue<InternalChannel> {

		@Override
		public InternalChannel peek() {
			for (InternalChannel next = super.peek(); next != null; next = super.peek()) {
				Queue<?> sending = next.getSendQueue();
				if (sending != null && !sending.isEmpty()) {
					return next;
				}
				poll();
			}
			return null;
		}
	}
}
