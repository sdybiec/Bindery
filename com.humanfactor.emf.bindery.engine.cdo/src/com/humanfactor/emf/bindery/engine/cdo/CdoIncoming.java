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

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.emf.cdo.util.CDOUpdatable;
import org.eclipse.emf.spi.cdo.InternalCDOView.ViewInvalidationData;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentChangeThread;

/**
 * The changes other users committed that a view hasn't applied yet, when the application names the thread for that
 * ({@link EDocument#OPTION_CHANGE_THREAD}, SPI-11). Only that thread applies them, one commit at a time and in the
 * order they came: when it gets to them, or at once while it waits for one.
 */
@SuppressWarnings("restriction")
final class CdoIncoming {

	/** Waits for the view to be as new as a time, for so many milliseconds at most. */
	@FunctionalInterface
	interface Wait {
		boolean until(long updateTime, long millis);
	}

	/** How often a thread that waits for the view looks for changes to apply, in milliseconds. */
	private static final long LOOK = 5;

	private record Change(ViewInvalidationData data, CountDownLatch applied) {
	}

	private final EDocumentChangeThread thread;
	private final Consumer<ViewInvalidationData> apply;
	private final Queue<Change> changes = new ConcurrentLinkedQueue<>();
	private volatile boolean opened;
	private volatile boolean closed;
	/** Only the change thread reads and writes it. */
	private boolean applying;
	/** How many turns came while a change was being applied. */
	private int skipped;

	/** @param apply applies a commit to the view */
	CdoIncoming(EDocumentChangeThread thread, Consumer<ViewInvalidationData> apply) {
		this.thread = thread;
		this.apply = apply;
	}

	/** The view is open: CDO tells it of commits a little sooner, which are applied from now on. */
	void opened() {
		opened = true;
		changes.forEach(change -> thread.execute(this::applyNext));
	}

	/** The view is closed: nothing more is applied. */
	void closed() {
		closed = true;
		changes.clear();
	}

	/** Takes what a commit changed. Unless CDO lets it come later, waits until it is applied or the view is closed. */
	void add(ViewInvalidationData data) {
		Change change = new Change(data, new CountDownLatch(1));
		changes.add(change);
		if (!data.isAsync() && thread.isCurrent()) {
			applyAll();
			return;
		}
		thread.execute(this::applyNext);
		if (!data.isAsync()) {
			try {
				while (!closed && !change.applied().await(50, TimeUnit.MILLISECONDS)) {
					// Or the view was closed, and nobody applies it.
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/** One at a time, so that a window stays usable while others commit without a pause. */
	private void applyNext() {
		if (!opened) {
			return; // opened() sees to it
		}
		if (applying) {
			skipped++; // in an event loop that a listener runs: after the change that is being applied
			return;
		}
		Change change = changes.poll();
		if (change == null) {
			return;
		}
		applying = true;
		try {
			if (!closed) {
				apply.accept(change.data());
			}
		} finally {
			applying = false;
			change.applied().countDown();
			if (skipped > 0) {
				skipped--;
				thread.execute(this::applyNext);
			}
		}
	}

	/** Applies what has come, if the caller runs on the change thread. */
	void applyAll() {
		if (thread.isCurrent()) {
			while (!applying && opened && !changes.isEmpty()) {
				applyNext();
			}
		}
	}

	/** Does what {@code CDOView.waitForUpdate} does, applying changes meanwhile if nobody else can. */
	boolean await(long updateTime, long timeout, Wait wait) {
		if (!thread.isCurrent() || applying) {
			return wait.until(updateTime, timeout);
		}
		long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
		while (true) {
			applyAll();
			long left = timeout == CDOUpdatable.NO_TIMEOUT ? LOOK
					: Math.min(LOOK, TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime()));
			if (wait.until(updateTime, Math.max(left, 0))) {
				return true;
			}
			if (left <= 0) {
				return false;
			}
		}
	}
}
