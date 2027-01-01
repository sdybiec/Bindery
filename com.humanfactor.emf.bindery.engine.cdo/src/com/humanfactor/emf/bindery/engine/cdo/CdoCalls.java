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

import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.net4j.buffer.BufferInputStream;
import org.eclipse.net4j.channel.IChannel;
import org.eclipse.net4j.connector.ConnectorException;
import org.eclipse.net4j.signal.ISignalProtocol;
import org.eclipse.net4j.signal.RemoteException;
import org.eclipse.net4j.util.io.IStreamWrapper;
import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleEventAdapter;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

/**
 * The calls that wait for an answer on one connection, which end once it is known to be lost (EDOC-602). Net4j lets
 * them wait for their timeout, 10 seconds, although no answer can come, and tells of the lost connection only after
 * them.
 */
final class CdoCalls implements IStreamWrapper {

	/** Ends a call whose connection was lost. Net4j accepts only this kind of exception for a waiting call. */
	static final class LostException extends RemoteException {
		private static final long serialVersionUID = 1L;

		LostException() {
			super(new ConnectorException("The connection to the server was lost"), null, false);
		}
	}

	/**
	 * How long a call may still get an answer that arrived before the connection closed. A server that refuses a
	 * sign-in answers and closes the connection at once, and Net4j delivers the two on different threads.
	 */
	private static final long GRACE_MILLIS = 1000;

	private final Set<BufferInputStream> waiting = new HashSet<>();
	private boolean lost;

	private CdoCalls() {
	}

	/** @return the calls on the connection of {@code protocol}, from now on */
	static CdoCalls on(ISignalProtocol<?> protocol) {
		CdoCalls calls = new CdoCalls();
		protocol.addStreamWrapper(calls);
		IChannel channel = protocol.getChannel();
		if (channel != null) {
			channel.addListener(new LifecycleEventAdapter() {
				@Override
				protected void onAboutToDeactivate(ILifecycle closing) {
					CompletableFuture.delayedExecutor(GRACE_MILLIS, TimeUnit.MILLISECONDS).execute(calls::end);
				}
			});
		}
		if (!LifecycleUtil.isActive(channel)) {
			calls.end();
		}
		return calls;
	}

	/** Ends the calls that wait, and any that start after this. */
	synchronized void end() {
		lost = true;
		waiting.forEach(CdoCalls::end);
	}

	private static void end(BufferInputStream answer) {
		if (answer.getException() == null) { // or the server's answer would be lost
			answer.setException(new LostException()); // one for each, because Net4j notes the call's stack in it
		}
	}

	@Override
	public synchronized InputStream wrapInputStream(InputStream in) {
		if (in instanceof BufferInputStream answer) {
			waiting.add(answer);
			if (lost) {
				end(answer);
			}
		}
		return in;
	}

	@Override
	public synchronized void finishInputStream(InputStream in) {
		waiting.remove(in);
	}

	@Override
	public OutputStream wrapOutputStream(OutputStream out) {
		return out;
	}

	@Override
	public void finishOutputStream(OutputStream out) {
		// Nothing to do.
	}
}
