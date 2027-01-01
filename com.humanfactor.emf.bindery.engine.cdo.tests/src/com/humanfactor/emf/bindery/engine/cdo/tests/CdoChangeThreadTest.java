/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionManager;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.RemoveCommand;
import org.eclipse.net4j.signal.SignalCounter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentChangeThread;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** Other users' changes on the thread the application names ({@link EDocument#OPTION_CHANGE_THREAD}). */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SAME_THREAD)
class CdoChangeThreadTest {

	/** The test's thread, which works only when told to, as a window's does between its own work. */
	private static final class Turns implements EDocumentChangeThread {
		private final Thread thread = Thread.currentThread();
		private final BlockingQueue<Runnable> work = new LinkedBlockingQueue<>();

		@Override
		public void execute(Runnable task) {
			work.add(task);
		}

		@Override
		public boolean isCurrent() {
			return Thread.currentThread() == thread;
		}

		void one() throws InterruptedException {
			Runnable task = work.poll(20, TimeUnit.SECONDS);
			assertTrue(task != null, "nothing came");
			task.run();
		}

		void until(BooleanSupplier condition) throws InterruptedException {
			long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
			while (!condition.getAsBoolean()) {
				assertTrue(System.nanoTime() < end, "nothing came");
				Runnable task = work.poll(10, TimeUnit.MILLISECONDS);
				if (task != null) {
					task.run();
				}
			}
		}

		void came(int count) throws InterruptedException {
			long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
			while (work.size() < count) {
				assertTrue(System.nanoTime() < end, () -> work.size() + " came");
				Thread.sleep(5);
			}
		}
	}

	private CdoTestServer server;
	private EDocumentEngines engines;
	private CdoDocumentEngine engine;
	private CdoDocumentEngine other;
	private Turns turns;
	private EDocument mine;
	private EDocument theirs;
	private final List<String> heard = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		start(true);
	}

	private void start(boolean history) throws Exception {
		server = new CdoTestServer(Map.of("sam", "secret", "dana", "secret"), history, "repo");
		engines = new EDocumentEngines();
		engine = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		other = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		turns = new Turns();
		mine = engine.create(server.uri("repo/Orders.tracker"), Tracker.newTracker("Orders", "One", "Two", "Three"),
				as("sam", turns), null);
		theirs = other.open(mine.getURI(), as("dana", null), null);
		mine.addListener(new EDocumentListener() {
			@Override
			public void updating(EDocument document) {
				heard.add("updating " + turns.isCurrent());
			}

			@Override
			public void updated(EDocument document) {
				heard.add("updated " + turns.isCurrent());
			}
		});
		turns.until(turns.work::isEmpty);
	}

	@AfterEach
	void tearDown() {
		CdoTestServer.waitForRunningCalls(true);
		engine.dispose();
		other.dispose();
		server.close();
	}

	private static Map<String, Object> as(String user, EDocumentChangeThread thread) {
		Map<String, Object> options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user,
						"secret".toCharArray()));
		if (thread != null) {
			options.put(EDocument.OPTION_CHANGE_THREAD, thread);
		}
		return options;
	}

	private static void set(EDocument document, int issue, String title) {
		CdoDocumentEngineTest.set(document, Tracker.issues(document.getRoot()).get(issue), Tracker.TITLE, title);
	}

	private void commit(int issue, String title) throws Exception {
		set(theirs, issue, title);
		theirs.save(null, null);
	}

	private static List<?> titles(EDocument document) {
		return Tracker.titles(document.getRoot());
	}

	@Test
	void spi11_changesWaitForTheThreadAndComeInTurn() throws Exception {
		commit(0, "Uno");
		commit(0, "Eins");
		turns.came(2);
		assertEquals(List.of("One", "Two", "Three"), titles(mine), "not while the thread does something else");
		assertEquals(List.of(), heard);

		turns.one();
		assertEquals(List.of("Uno", "Two", "Three"), titles(mine));
		assertEquals(List.of("updating true", "updated true"), heard);
		turns.one();
		assertEquals(List.of("Eins", "Two", "Three"), titles(mine));
	}

	@Test
	void spi11_aReadOnlyDocumentDoesToo() throws Exception {
		Map<String, Object> options = as("sam", turns);
		options.put(EDocument.OPTION_READ_ONLY, true);
		CdoDocumentEngine third = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM);
		try {
			EDocument read = third.open(mine.getURI(), options, null);
			assertEquals(List.of("One", "Two", "Three"), titles(read));
			commit(0, "Uno");
			turns.came(2);
			assertEquals(List.of("One", "Two", "Three"), titles(read));
			turns.until(() -> titles(read).contains("Uno"));
		} finally {
			third.dispose();
		}
	}

	/** Save waits for its own commit to come back, and for those before it. */
	@Test
	void on02_saveBringsInTheChangesItWaitsFor() throws Exception {
		commit(0, "Uno");
		turns.came(1);
		set(mine, 1, "Dos");
		long start = System.nanoTime();
		mine.save(null, null);
		mine.getHistory().getCommits(null);
		assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 5, "didn't wait for itself");
		turns.until(() -> titles(mine).equals(List.of("Uno", "Dos", "Three")));
		assertTrue(heard.stream().allMatch(each -> each.endsWith("true")), heard::toString);
		assertFalse(mine.isSaveNeeded());
	}

	/** A conflict found by the server: Save waits for what the changes conflict with. */
	@Test
	void sh08_aRefusedSaveShowsWhatItConflictsWith() throws Exception {
		set(mine, 0, "Mine");
		commit(0, "Theirs");
		turns.came(1);
		long start = System.nanoTime();
		assertThrows(EDocumentException.class,
				() -> mine.save(null, null));
		assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 5, "didn't wait for itself");
		assertTrue(((CdoDocument) mine).hasConflicts(), "the change came before Save returned");
		assertEquals("updated true", heard.getLast());
	}

	@Test
	void on06_switchingAndMergingBranchesDoNotWaitForThemselves() throws Exception {
		commit(0, "Uno");
		turns.came(1);
		long start = System.nanoTime();
		mine.getBranches().switchTo(mine.getBranches().createBranch("summer", null, null), null);
		commit(1, "Dos");
		mine.getBranches().merge("MAIN", null);
		assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 5, "didn't wait for itself");
		assertEquals(List.of("Uno", "Dos", "Three"), titles(mine));
		mine.save(null, null);
		mine.getBranches().switchTo("MAIN", null);
		assertEquals(List.of("Uno", "Dos", "Three"), titles(mine));
		assertTrue(heard.stream().allMatch(each -> each.endsWith("true")), heard::toString);
	}

	/** What changed while there was no connection comes on the thread too, and a save meanwhile gets it. */
	@Test
	void edoc602_connectingAgainBringsInChangesOnTheThread() throws Exception {
		server.disconnect();
		assertFalse(mine.isConnected());
		server.reconnect();
		commit(0, "Uno");
		AtomicBoolean connected = new AtomicBoolean();
		mine.addListener(new EDocumentListener() {
			@Override
			public void connectionChanged(EDocument document) {
				connected.set(document.isConnected());
			}
		});
		turns.until(() -> titles(mine).contains("Uno") && connected.get());
		assertTrue(heard.stream().allMatch(each -> each.endsWith("true")), heard::toString);

		heard.clear();
		server.disconnect();
		server.reconnect();
		commit(1, "Dos");
		set(mine, 2, "Tres");
		long start = System.nanoTime();
		mine.save(null, null); // while the thread that connects again hands over Dana's change
		assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 15, "nobody waited for the other");
		turns.until(() -> titles(mine).equals(List.of("Uno", "Dos", "Tres")));
		assertTrue(heard.stream().allMatch(each -> each.endsWith("true")), heard::toString);
	}

	@Test
	void spi11_nothingComesAfterClose() throws Exception {
		commit(0, "Uno");
		turns.came(1);
		mine.close(EDocument.UnsavedChanges.DISCARD, null, null);
		turns.one();
		assertEquals(List.of(), heard);
	}

	/** CDO 4.28 then counted the element as loaded with nothing in it, and every read failed from then on. */
	@Test
	void on03_anElementCanBeReadWhileItsDeletionIsOnTheWay() throws Exception {
		EObject issue = deleteFirst();
		CDOUtil.getCDOObject(issue).cdoReload(); // has the view fetch it again when it is read
		assertEquals("One", issue.eGet(Tracker.TITLE), "as it was");
		assertSame(mine.getRoot(), issue.eContainer());
		deletionComes(issue);
	}

	/** Neither the session nor a server without history can say any more what the element was like. */
	@Test
	void on03_anElementNobodyHasAnyMoreIsEmptyUntilItsDeletionComes() throws Exception {
		tearDown();
		heard.clear();
		start(false);
		EObject issue = deleteFirst();
		CDOObject object = CDOUtil.getCDOObject(issue);
		((InternalCDORevisionManager) object.cdoView().getSession().getRevisionManager()).getCache().clear();
		object.cdoReload();
		assertNull(issue.eGet(Tracker.TITLE));
		assertNull(issue.eResource());
		deletionComes(issue);
	}

	/** Or a window that is behind would get slower with every change, and never catch up. */
	@Test
	void on03_readingAListAgainDoesNotAskForElementsWhoseDeletionIsOnTheWay() throws Exception {
		deleteFirst();
		assertEquals(List.of("One", "Two", "Three"), titles(mine));
		SignalCounter requests = CdoLoadingTest.countOn(mine);
		assertEquals(List.of("One", "Two", "Three"), titles(mine));
		assertEquals(0, CdoLoadingTest.count(requests));
	}

	/** As it was when it was added, though the view says only after that commit that it has come so far. */
	@Test
	void on03_anElementAddedAndDeletedMeanwhileComesAndGoes() throws Exception {
		List<Object> seen = new ArrayList<>();
		SignalCounter requests = CdoLoadingTest.countOn(mine);
		mine.getRoot().eAdapters().add(new AdapterImpl() {
			@Override
			public void notifyChanged(Notification change) {
				if (change.getEventType() == Notification.ADD) {
					seen.add(titles(mine));
					CdoLoadingTest.count(requests);
					titles(mine);
					seen.add(CdoLoadingTest.count(requests));
				}
			}
		});
		var domain = theirs.getEditingDomain();
		EObject added = Tracker.newIssue("Four");
		domain.getCommandStack().execute(AddCommand.create(domain, theirs.getRoot(), Tracker.ISSUES, added));
		theirs.save(null, null);
		domain.getCommandStack().execute(RemoveCommand.create(domain, theirs.getRoot(), Tracker.ISSUES, added));
		theirs.save(null, null);
		turns.came(2);
		turns.one();
		assertEquals(List.of(List.of("One", "Two", "Three", "Four"), 0), seen, "and the second time without a request");
		turns.one();
		assertEquals(List.of("One", "Two", "Three"), titles(mine));
	}

	private EObject deleteFirst() throws Exception {
		EObject issue = Tracker.issues(mine.getRoot()).get(0);
		theirs.getEditingDomain().getCommandStack().execute(RemoveCommand.create(theirs.getEditingDomain(),
				theirs.getRoot(), Tracker.ISSUES, Tracker.issues(theirs.getRoot()).get(0)));
		theirs.save(null, null);
		turns.came(1);
		return issue;
	}

	private void deletionComes(EObject issue) throws Exception {
		turns.until(() -> titles(mine).equals(List.of("Two", "Three")));
		issue.eGet(Tracker.TITLE);
		assertNull(issue.eResource());
	}

	/** Without a pause, while the thread reads everything and commits now and then. */
	@Test
	void spi11_readingNeverMeetsAChange() throws Exception {
		AtomicBoolean done = new AtomicBoolean();
		FutureTask<Integer> changing = new FutureTask<>(() -> {
			int commits = 0;
			for (; !done.get(); commits++) {
				var domain = theirs.getEditingDomain();
				List<EObject> issues = Tracker.issues(theirs.getRoot());
				EObject issue = Tracker.newIssue("New " + commits);
				domain.getCommandStack().execute(AddCommand.create(domain,
						theirs.getRoot(), Tracker.ISSUES, issue, commits % issues.size() + 1));
				if (issues.size() > 30) {
					domain.getCommandStack().execute(RemoveCommand.create(domain,
							theirs.getRoot(), Tracker.ISSUES, issues.get(commits % 20 + 1)));
				}
				theirs.save(null, null);
			}
			return commits;
		});
		new Thread(changing, "Dana").start();
		try {
			long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
			long longest = 0;
			for (int round = 0; System.nanoTime() < end; round++) {
				for (int i = 0; i < 20; i++) {
					for (EObject issue : Tracker.issues(mine.getRoot())) {
						assertSame(mine.getRoot(), issue.eContainer());
						issue.eGet(Tracker.TITLE);
					}
				}
				Runnable task = turns.work.poll();
				if (task != null) {
					task.run();
				}
				if (round % 50 == 49) {
					long start = System.nanoTime();
					set(mine, 0, "Round " + round); // which Dana leaves alone
					mine.save(null, null);
					longest = Math.max(longest, System.nanoTime() - start);
				}
			}
			assertTrue(Duration.ofNanos(longest).toSeconds() < 5, "a save took " + Duration.ofNanos(longest));
		} finally {
			done.set(true);
		}
		assertTrue(changing.get(20, TimeUnit.SECONDS) > 20, "both were busy");
		turns.until(() -> titles(mine).equals(titles(theirs)));
		assertTrue(heard.stream().allMatch(each -> each.endsWith("true")));
	}
}
