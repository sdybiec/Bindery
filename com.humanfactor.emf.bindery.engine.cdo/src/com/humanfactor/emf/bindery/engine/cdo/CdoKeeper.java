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

import java.time.Duration;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.eclipse.net4j.util.event.Event;

/**
 * Looks after a session's connection on a thread of its own (02-engines.md, CDO engine, Watching the connection):
 * checks that the server still answers, connects again when the connection is lost, and tells the session's listeners
 * when it is lost or back.
 */
final class CdoKeeper {

	/** The connection was lost, or is back and the open documents have caught up. */
	static final class ConnectionEvent extends Event {
		private static final long serialVersionUID = 1L;

		ConnectionEvent(CdoSession session) {
			super(session);
		}
	}

	/** Pauses between attempts to connect again, in seconds; the last one stays. */
	private static final int[] PAUSES = { 1, 2, 5, 10, 20, 30 };

	private final CdoSession session;
	private final Supplier<Duration> interval;
	private final ScheduledThreadPoolExecutor thread;
	private Future<?> next;
	private int failures;
	/** What the listeners heard last. */
	private boolean connected = true;

	/** @param interval how often to check the connection; zero to neither check nor connect again */
	CdoKeeper(CdoSession session, Supplier<Duration> interval) {
		this.session = session;
		this.interval = interval;
		thread = new ScheduledThreadPoolExecutor(1, task -> {
			Thread made = new Thread(task, "Bindery CDO connection");
			made.setDaemon(true);
			return made;
		});
		thread.setRemoveOnCancelPolicy(true);
		thread.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
		changed();
	}

	/** The connection may have been lost or made, or the interval set: tells the listeners, and plans the next turn. */
	void changed() {
		run(() -> {
			announce();
			plan();
		});
	}

	/** A call got no answer: checks the connection now rather than at the next turn. */
	void suspect() {
		run(() -> {
			if (!interval.get().isZero()) {
				turn();
			}
		});
	}

	/** Brings in what the open documents missed, then tells the listeners. */
	void catchUp() {
		run(() -> {
			session.bringUpToDate();
			announce();
			session.tellLostLocks();
			plan();
		});
	}

	void stop() {
		thread.shutdown();
	}

	private void run(Runnable task) {
		if (!thread.isShutdown()) {
			try {
				thread.execute(task);
			} catch (java.util.concurrent.RejectedExecutionException e) {
				// The session was closed meanwhile.
			}
		}
	}

	private void turn() {
		if (session.isConnected()) {
			session.check();
		} else {
			try {
				session.reconnect(null, false, true);
			} catch (RuntimeException e) {
				failures++;
			}
		}
		announce();
		plan();
	}

	private void announce() {
		boolean now = session.isConnected();
		if (now && !session.isCaughtUp()) {
			return; // once it has
		}
		if (now != connected) {
			connected = now;
			failures = 0;
			session.fireEvent(new ConnectionEvent(session));
		}
	}

	private void plan() {
		if (next != null) {
			next.cancel(false);
			next = null;
		}
		long millis = interval.get().toMillis();
		if (millis == 0 || thread.isShutdown() || !session.isConnected() && session.isSignInRefused()) {
			return;
		}
		if (!session.isConnected()) {
			// Not all at once: every client of a server that restarts notices at the same moment.
			int pause = PAUSES[Math.min(failures, PAUSES.length - 1)] * 1000;
			millis = ThreadLocalRandom.current().nextInt(pause / 2, pause + 1);
		}
		try {
			next = thread.schedule(this::turn, millis, TimeUnit.MILLISECONDS);
		} catch (java.util.concurrent.RejectedExecutionException e) {
			// The session was closed meanwhile.
		}
	}
}
