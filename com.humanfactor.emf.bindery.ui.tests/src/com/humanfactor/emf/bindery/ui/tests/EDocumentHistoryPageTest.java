/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.common.command.BasicCommandStack;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.provider.ReflectiveItemProviderAdapterFactory;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Link;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentSignIn;
import com.humanfactor.emf.bindery.ui.internal.CommitTexts;
import com.humanfactor.emf.bindery.ui.internal.EDocumentHistoryPage;
import com.humanfactor.emf.bindery.ui.internal.Unattended;

/** What the Document History view shows (ON-06), without a workbench. */
class EDocumentHistoryPageTest {

	static final EDocumentCommit SECOND = new EDocumentCommit("2", Instant.parse("2026-12-24T10:15:30Z"), "ann",
			"Add the\ncover");
	static final EDocumentCommit FIRST = new EDocumentCommit("1", Instant.EPOCH, "", "Shared by Bindery");

	/** A document on a server whose answers the test gives. */
	static final class Served {
		final List<EDocumentListener> listeners = new ArrayList<>();
		final List<EDocumentCommit> commits = new ArrayList<>(List.of(SECOND, FIRST));
		final List<EObject> changed = new ArrayList<>();
		EDocumentException failure;
		boolean hasHistory = true;
		boolean shared = true;
		boolean outOfDate;
		boolean open = true;
		int asked;
		final EDocumentHistory history = proxy(EDocumentHistory.class, (proxy, method, args) -> {
			asked++;
			if (failure != null) {
				throw failure;
			}
			return "getCommits".equals(method.getName()) ? List.copyOf(commits) : List.copyOf(changed);
		});
		final EDocumentSynchronization synchronization = proxy(EDocumentSynchronization.class,
				(proxy, method, args) -> switch (method.getName()) {
				case "isShared" -> shared;
				case "isOutOfDate" -> outOfDate;
				default -> throw new UnsupportedOperationException(method.getName());
				});
		final AdapterFactoryEditingDomain domain = new AdapterFactoryEditingDomain(
				new ReflectiveItemProviderAdapterFactory(), new BasicCommandStack());
		final EDocument document = proxy(EDocument.class, (proxy, method, args) -> switch (method.getName()) {
		case "isOpen" -> open;
		case "getURI" -> URI.createURI("served:Orders");
		case "getDisplayName" -> "Orders";
		case "getHistory" -> hasHistory ? history : null;
		case "getSynchronization" -> synchronization;
		case "getEditingDomain" -> domain;
		case "addListener" -> listeners.add((EDocumentListener) args[0]) ? null : null;
		case "removeListener" -> listeners.remove(args[0]) ? null : null;
		case "equals" -> proxy == args[0];
		case "hashCode" -> System.identityHashCode(proxy);
		case "toString" -> "Orders";
		default -> throw new UnsupportedOperationException(method.getName());
		});

		private static <T> T proxy(Class<T> type, InvocationHandler handler) {
			return type.cast(Proxy.newProxyInstance(EDocument.class.getClassLoader(), new Class<?>[] { type }, handler));
		}
	}

	/** Runs background work when the test says so. */
	static final class Host implements EDocumentHistoryPage.Host {
		final List<Runnable> background = new ArrayList<>();
		final List<String> done = new ArrayList<>();

		@Override
		public void inBackground(String name, Runnable work) {
			background.add(work);
		}

		@Override
		public void whileWaiting(Runnable work) {
			done.add("waited");
			work.run();
		}

		@Override
		public void open(EDocument document, EDocumentCommit commit) {
			done.add("open " + commit.id());
		}

		@Override
		public void reveal(EDocument document, EObject element) {
			done.add("reveal " + element.eGet(EDocumentActionsTest.text));
		}

		@Override
		public void showError(EDocument document, EDocumentException failure) {
			done.add(failure.getError().getCode());
		}
	}

	final Served served = new Served();
	final Host host = new Host();
	Shell shell;
	EDocumentHistoryPage page;

	@BeforeEach
	void setUp() {
		EDocumentActionsTest.registerTestModel();
		shell = new Shell(Display.getDefault());
		shell.setLayout(new FillLayout());
		page = new EDocumentHistoryPage(shell, host);
		shell.setSize(800, 400);
		shell.open();
	}

	@AfterEach
	void tearDown() {
		shell.dispose();
		assertEquals(List.of(), served.listeners, "the page stops listening when it goes away");
	}

	void events() {
		while (shell.getDisplay().readAndDispatch()) {
			// what the page posted
		}
	}

	/** Does the background work asked for so far. */
	void answer() {
		List<Runnable> work = List.copyOf(host.background);
		host.background.clear();
		work.forEach(Runnable::run);
		events();
	}

	Tree tree() {
		return page.getViewer().getTree();
	}

	void expand(int row) {
		Object version = tree().getItem(row).getData();
		page.getViewer().setExpandedState(version, true);
		Event event = new Event();
		event.item = tree().getItem(row);
		tree().notifyListeners(SWT.Expand, event);
		events();
	}

	static EDocumentException failure(EDocumentError error) {
		return EDocumentDiagnostic.of(error).document(URI.createURI("served:Orders"), "Orders").value("server", "server")
				.toException();
	}

	@Test
	void on06_listsTheVersionsNewestFirst() {
		page.show(served.document);
		assertEquals("Loading the history of Orders...", page.getMessage());
		assertEquals(0, served.asked, "the server is asked in the background");
		answer();
		assertNull(page.getMessage());
		assertEquals("Orders", page.getHeading());
		assertEquals(2, tree().getItemCount());
		TreeItem newest = tree().getItem(0);
		assertEquals(CommitTexts.time(SECOND), newest.getText(0));
		assertEquals("ann", newest.getText(1));
		assertEquals("Add the cover", newest.getText(2), "on one line");
		assertEquals("Unknown time", tree().getItem(1).getText(0));
	}

	@Test
	void on06_saysWhyThereIsNothingToShow() {
		assertEquals("Open a document to see its history.", page.getMessage());
		served.hasHistory = false;
		page.show(served.document);
		assertEquals("Orders has no history.", page.getMessage());
		served.shared = false;
		page.refresh();
		assertEquals("Orders has no history yet. It starts when you share the document.", page.getMessage());
		page.show(null);
		assertEquals("Open a document to see its history.", page.getMessage());
	}

	@Test
	void on06_listsAgainAfterCommitAndUpdateButOnlyShowsTheLatestAnswer() {
		page.show(served.document);
		answer();
		served.commits.add(0, new EDocumentCommit("3", Instant.now(), "bob", ""));
		served.listeners.get(0).committed(served.document);
		served.listeners.get(0).updated(served.document);
		events();
		assertEquals(2, host.background.size());
		assertEquals(2, tree().getItemCount(), "the old list stays until the new one is here");
		Runnable late = host.background.remove(0);
		answer();
		assertEquals(3, tree().getItemCount());
		served.commits.clear();
		late.run();
		events();
		assertEquals(3, tree().getItemCount(), "an older request's answer is dropped");
	}

	@Test
	void on06_saysWhenTheServerHasNewerVersions() {
		page.show(served.document);
		answer();
		served.outOfDate = true;
		served.listeners.get(0).serverChanged(served.document);
		events();
		assertEquals("Orders: the server has newer versions. Update brings them in.", page.getHeading());
		assertEquals(1, served.asked, "nothing new is listed until Update");
	}

	@Test
	void on06_expandingAVersionListsWhatItChanged() {
		served.changed.add(EDocumentActionsTest.newNote("Hello"));
		page.show(served.document);
		answer();
		expand(0);
		assertEquals(1, tree().getItem(0).getItemCount());
		assertTrue(tree().getItem(0).getItem(0).getText().contains("Hello"), tree().getItem(0).getItem(0).getText());
		assertEquals(List.of("waited"), host.done, "the model is read while the user waits");

		page.getViewer().setSelection(new StructuredSelection(tree().getItem(0).getItem(0).getData()));
		assertSame(SECOND.id(), page.getSelectedCommit().id());
		tree().notifyListeners(SWT.DefaultSelection, new Event());
		assertEquals("reveal Hello", host.done.get(1));

		served.changed.clear();
		expand(1);
		assertEquals("Nothing this version added or changed is still in the document.",
				tree().getItem(1).getItem(0).getText());
	}

	@Test
	void on06_aVersionWhoseChangesCanNotBeReadCanBeExpandedAgain() {
		page.show(served.document);
		answer();
		served.failure = failure(EDocumentError.SERVER_UNREACHABLE);
		expand(0);
		assertEquals(List.of("waited", "EDOC-601"), host.done);
		assertFalse(tree().getItem(0).getExpanded());
		served.failure = null;
		expand(0);
		assertEquals(1, tree().getItem(0).getItemCount());
	}

	@Test
	void on06_opensTheSelectedVersion() {
		page.show(served.document);
		answer();
		page.getViewer().setSelection(StructuredSelection.EMPTY); // GTK selects the first row on focus
		page.openSelectedVersion();
		assertEquals(List.of(), host.done, "none is selected");
		page.getViewer().setSelection(new StructuredSelection(tree().getItem(1).getData()));
		tree().notifyListeners(SWT.DefaultSelection, new Event());
		assertEquals(List.of("open 1"), host.done);
	}

	@Test
	void edoc601_aServerThatCanNotBeReachedIsTriedAgainFromTheMessage() {
		served.failure = failure(EDocumentError.SERVER_UNREACHABLE);
		page.show(served.document);
		answer();
		assertEquals(served.failure.getMessage() + " <a>Try Again</a>", page.getMessage());
		served.failure = null;
		link().notifyListeners(SWT.Selection, new Event());
		events();
		assertNull(page.getMessage());
		assertEquals(List.of("waited"), host.done);
	}

	private Link link() {
		for (Control control : page.getControl().getChildren()) {
			if (control instanceof org.eclipse.swt.widgets.Composite composite
					&& composite.getChildren()[0] instanceof Link link) {
				return link;
			}
		}
		throw new AssertionError("no link");
	}

	/** An engine asks for credentials holding its lock, so listing in the background must not wait for a dialog. */
	@Test
	void sh07_onlyTheUsersOwnRequestAsksToSignIn() {
		List<String> asked = new ArrayList<>();
		EDocumentSignIn signIn = new EDocumentSignIn(request -> {
			asked.add("dialog");
			return null;
		}, new EDocumentSignIn.PasswordStore() {
			@Override
			public char[] load(String engineId, String server, String userName) {
				asked.add("store");
				return null;
			}

			@Override
			public void save(String engineId, String server, String userName, char[] password) {
				// not reached
			}

			@Override
			public void delete(String engineId, String server, String userName) {
				// not reached
			}
		});
		EDocumentCredentialProvider.Request request = new EDocumentCredentialProvider.Request("vellum", "server", "ann",
				null);
		Unattended.run(() -> Unattended.run(() -> assertNull(signIn.ask(request))));
		assertEquals(List.of(), asked);
		signIn.ask(request);
		assertEquals(List.of("store", "dialog"), asked);

		served.failure = failure(EDocumentError.SIGN_IN_NEEDED);
		page.show(served.document);
		answer();
		assertTrue(page.getMessage().endsWith(" <a>Sign In</a>"), page.getMessage());
	}

	@Test
	void on06_aPastVersionsEditorInputIsItsOwn() {
		EDocumentEditorInput now = new EDocumentEditorInput(served.document);
		EDocumentEditorInput second = new EDocumentEditorInput(served.document, SECOND);
		assertNotEquals(now, second);
		assertNotEquals(second, new EDocumentEditorInput(served.document, FIRST));
		assertEquals(second, new EDocumentEditorInput(served.document, SECOND));
		assertEquals(second.hashCode(), new EDocumentEditorInput(served.document, SECOND).hashCode());
		assertEquals("Orders (" + CommitTexts.time(SECOND) + ")", second.getName());
		assertEquals("Orders", now.getName());
	}
}
