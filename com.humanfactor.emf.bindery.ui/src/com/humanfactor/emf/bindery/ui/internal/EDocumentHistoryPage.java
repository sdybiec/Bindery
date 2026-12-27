/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.eclipse.core.runtime.ILog;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryLabelProvider;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.ITreeViewerListener;
import org.eclipse.jface.viewers.TreeExpansionEvent;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.jface.viewers.TreeViewerColumn;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Link;
import org.eclipse.ui.part.PageBook;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;

/**
 * What the Document History view shows (ON-06): a document's versions, newest first, and under each, once it is
 * expanded, the elements it added or changed. The versions are listed in the background, again after each Commit and
 * Update; anything that reads the model runs while the user waits, since an engine's model isn't safe to read while
 * the user changes it.
 */
public final class EDocumentHistoryPage {

	/** The versions shown at first; the tree offers to show more. */
	static final int SHOWN_AT_ONCE = 200;

	static final String NO_DOCUMENT = "Open a document to see its history.";
	static final String NOTHING_LEFT = "Nothing this version added or changed is still in the document.";

	/** Where the page does its work and shows its results. */
	public interface Host {
		/** Runs {@code work} on another thread, while the user goes on. */
		void inBackground(String name, Runnable work);

		/** Runs {@code work} on another thread while the user waits, and returns when it is done. */
		void whileWaiting(Runnable work);

		/** Opens the model as {@code commit} left it. */
		void open(EDocument document, EDocumentCommit commit);

		/** Shows {@code element} in the document's editor. */
		void reveal(EDocument document, EObject element);

		void showError(EDocument document, EDocumentException failure);
	}

	/** A row for one version; {@code changed} is null until it is expanded. */
	static final class Version {
		final EDocumentCommit commit;
		List<Object> changed;

		Version(EDocumentCommit commit) {
			this.commit = commit;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Version version && commit.id().equals(version.commit.id());
		}

		@Override
		public int hashCode() {
			return commit.id().hashCode();
		}
	}

	/** A row for an element a version added or changed. */
	record Changed(Version version, EObject element) {
	}

	private static final Object[] LOADING = { "Loading..." };

	private final Host host;
	private final Display display;
	private final PageBook book;
	private final Link message;
	private final Composite history;
	private final Label heading;
	private final TreeViewer viewer;
	private final ComposedAdapterFactory adapterFactory = new ComposedAdapterFactory(
			ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
	/** The elements' labels, as the document's editor shows them. */
	private AdapterFactoryLabelProvider labels = new AdapterFactoryLabelProvider(adapterFactory);

	private EDocument document;
	/** Counts what was asked for, so that an answer that comes too late is dropped. */
	private int request;

	/** The document's events, which may come on any thread. */
	private final EDocumentListener listener = new EDocumentListener() {
		@Override
		public void saved(EDocument changed) {
			reload(changed); // Save As... may have made it another document
		}

		@Override
		public void committed(EDocument changed) {
			reload(changed);
		}

		@Override
		public void updated(EDocument changed) {
			reload(changed);
		}

		@Override
		public void serverChanged(EDocument changed) {
			onDisplay(() -> {
				if (changed == document) {
					showHeading();
				}
			});
		}

		private void reload(EDocument changed) {
			onDisplay(() -> {
				if (changed == document) {
					refresh();
				}
			});
		}
	};

	public EDocumentHistoryPage(Composite parent, Host host) {
		this.host = Objects.requireNonNull(host, "host");
		display = parent.getDisplay();
		book = new PageBook(parent, SWT.NONE);

		Composite messagePage = new Composite(book, SWT.NONE);
		GridLayoutFactory.swtDefaults().applyTo(messagePage);
		message = new Link(messagePage, SWT.WRAP);
		GridDataFactory.fillDefaults().grab(true, false).applyTo(message);
		message.addSelectionListener(SelectionListener.widgetSelectedAdapter(event -> load(true)));

		history = new Composite(book, SWT.NONE);
		GridLayoutFactory.fillDefaults().spacing(0, 2).applyTo(history);
		heading = new Label(history, SWT.WRAP);
		GridDataFactory.fillDefaults().grab(true, false).indent(4, 4).applyTo(heading);
		viewer = new TreeViewer(history, SWT.FULL_SELECTION | SWT.SINGLE | SWT.H_SCROLL | SWT.V_SCROLL);
		viewer.getTree().setHeaderVisible(true);
		GridDataFactory.fillDefaults().grab(true, true).applyTo(viewer.getControl());
		viewer.setUseHashlookup(true);
		viewer.setDisplayIncrementally(SHOWN_AT_ONCE);
		viewer.setContentProvider(new Rows());
		column("Time", 260, new ColumnLabelProvider() {
			@Override
			public String getText(Object row) {
				if (row instanceof Version version) {
					return CommitTexts.time(version.commit);
				}
				return row instanceof Changed changed ? labels.getText(changed.element()) : String.valueOf(row);
			}

			@Override
			public Image getImage(Object row) {
				return row instanceof Changed changed ? labels.getImage(changed.element()) : null;
			}
		});
		column("Author", 120, new ColumnLabelProvider() {
			@Override
			public String getText(Object row) {
				return row instanceof Version version ? version.commit.user() : "";
			}
		});
		column("Comment", 400, new ColumnLabelProvider() {
			@Override
			public String getText(Object row) {
				return row instanceof Version version ? version.commit.comment().strip().replaceAll("\\s+", " ") : "";
			}
		});
		viewer.addTreeListener(new ITreeViewerListener() {
			@Override
			public void treeExpanded(TreeExpansionEvent event) {
				if (event.getElement() instanceof Version version && version.changed == null) {
					// Once the tree has finished expanding the row.
					display.asyncExec(() -> loadChanged(version));
				}
			}

			@Override
			public void treeCollapsed(TreeExpansionEvent event) {
				// nothing to do
			}
		});
		viewer.addDoubleClickListener(event -> openSelected());
		book.addDisposeListener(event -> {
			listenTo(null);
			labels.dispose();
			adapterFactory.dispose();
		});
		show(null);
	}

	private void column(String title, int width, ColumnLabelProvider texts) {
		TreeViewerColumn column = new TreeViewerColumn(viewer, SWT.LEFT);
		column.getColumn().setText(title);
		column.getColumn().setWidth(width);
		column.getColumn().setResizable(true);
		column.setLabelProvider(texts);
	}

	public PageBook getControl() {
		return book;
	}

	public TreeViewer getViewer() {
		return viewer;
	}

	/** @return the document whose history the page shows, or {@code null} */
	public EDocument getDocument() {
		return document;
	}

	/** @return the message shown in place of the versions, or {@code null} while they show */
	public String getMessage() {
		return history.getVisible() ? null : message.getText();
	}

	/** @return the line above the versions */
	public String getHeading() {
		return heading.getText();
	}

	/** Shows the history of {@code next}, or that there is none to show for {@code null}. */
	public void show(EDocument next) {
		if (next == null || next != document) {
			viewer.setInput(null); // while the labels are still there for its rows
			listenTo(next);
			refresh();
		}
	}

	private void listenTo(EDocument next) {
		if (document != null) {
			document.removeListener(listener);
		}
		document = next;
		if (next != null) {
			labels.dispose();
			labels = new AdapterFactoryLabelProvider(
					next.getEditingDomain() instanceof AdapterFactoryEditingDomain domain ? domain.getAdapterFactory()
							: adapterFactory);
			next.addListener(listener);
		}
	}

	/** Lists the versions again, in the background. */
	public void refresh() {
		load(false);
	}

	/** @param attended whether the user asked for it and waits, so that they can be asked to sign in */
	private void load(boolean attended) {
		int asked = ++request;
		EDocument of = document;
		if (of == null || !of.isOpen()) {
			showMessage(NO_DOCUMENT, null);
			return;
		}
		EDocumentHistory source = of.getHistory();
		if (source == null) {
			showMessage(noHistory(of), null);
			return;
		}
		if (viewer.getInput() == null) {
			showMessage("Loading the history of " + of.getDisplayName() + "...", null);
		}
		Runnable work = () -> list(of, source, asked);
		if (attended) {
			host.whileWaiting(work);
		} else {
			host.inBackground("Loading the history of " + of.getDisplayName(), () -> Unattended.run(work));
		}
	}

	private static String noHistory(EDocument of) {
		EDocumentSynchronization synchronization = of.getSynchronization();
		return synchronization != null && !synchronization.isShared()
				? of.getDisplayName() + " has no history yet. It starts when you share the document."
				: of.getDisplayName() + " has no history.";
	}

	/** Runs off the display thread. */
	private void list(EDocument of, EDocumentHistory source, int asked) {
		List<Version> versions = new ArrayList<>();
		try {
			for (EDocumentCommit commit : source.getCommits(null)) {
				versions.add(new Version(commit));
			}
			answer(asked, () -> showVersions(versions));
		} catch (EDocumentException e) {
			answer(asked, () -> showMessage(e.getMessage(),
					e.getError() == EDocumentError.SIGN_IN_NEEDED ? "Sign In" : "Try Again"));
		} catch (RuntimeException e) {
			if (of.isOpen()) { // otherwise it was closed meanwhile
				ILog.of(EDocumentHistoryPage.class).error("The history of " + of.getURI() + " can't be listed", e);
				answer(asked, () -> showMessage("The history can't be shown. The error log says why.", "Try Again"));
			}
		}
	}

	private void answer(int asked, Runnable show) {
		onDisplay(() -> {
			if (asked == request) {
				show.run();
			}
		});
	}

	private void showVersions(List<Version> versions) {
		viewer.setInput(versions);
		showHeading();
		book.showPage(history);
	}

	private void showHeading() {
		if (document == null || !document.isOpen()) {
			return;
		}
		EDocumentSynchronization synchronization = document.getSynchronization();
		heading.setText((document.getDisplayName() + (synchronization != null && synchronization.isOutOfDate()
				? ": the server has newer versions. Update brings them in."
				: "")).replace("&", "&&"));
		history.layout();
	}

	/** @param action the link's text after the message, which loads the history again, or {@code null} for none */
	private void showMessage(String text, String action) {
		message.setText(text.replace("&", "&&") + (action == null ? "" : " <a>" + action + "</a>"));
		message.getParent().layout();
		book.showPage(message.getParent());
	}

	private void loadChanged(Version version) {
		EDocument of = document;
		EDocumentHistory source = of == null || !of.isOpen() ? null : of.getHistory();
		if (book.isDisposed() || source == null || version.changed != null) {
			return;
		}
		List<Object> rows = new ArrayList<>();
		EDocumentException[] failure = new EDocumentException[1];
		host.whileWaiting(() -> {
			try {
				for (EObject element : source.getChanged(version.commit, null)) {
					rows.add(new Changed(version, element));
				}
			} catch (EDocumentException e) {
				failure[0] = e;
			}
		});
		if (book.isDisposed() || of != document) {
			return;
		}
		if (failure[0] != null) {
			viewer.collapseToLevel(version, 1); // expanding it tries again
			host.showError(of, failure[0]);
			return;
		}
		if (rows.isEmpty()) {
			rows.add(NOTHING_LEFT);
		}
		version.changed = rows;
		viewer.refresh(version);
	}

	/** @return the version selected, or the one a selected element is listed under, or {@code null} */
	public EDocumentCommit getSelectedCommit() {
		Object row = viewer.getStructuredSelection().getFirstElement();
		return row instanceof Version version ? version.commit
				: row instanceof Changed changed ? changed.version().commit : null;
	}

	/** Opens the selected version. */
	public void openSelectedVersion() {
		EDocumentCommit commit = getSelectedCommit();
		if (commit != null && document != null && document.isOpen()) {
			host.open(document, commit);
		}
	}

	/** Double-click: opens the selected version, or shows the selected element in the editor. */
	void openSelected() {
		if (viewer.getStructuredSelection().getFirstElement() instanceof Changed changed) {
			if (document != null && document.isOpen()) {
				host.reveal(document, changed.element());
			}
		} else {
			openSelectedVersion();
		}
	}

	private void onDisplay(Runnable work) {
		if (display.isDisposed()) {
			return;
		}
		display.asyncExec(() -> {
			if (!book.isDisposed()) {
				work.run();
			}
		});
	}

	private static final class Rows implements ITreeContentProvider {
		@Override
		public Object[] getElements(Object input) {
			return ((List<?>) input).toArray();
		}

		@Override
		public Object[] getChildren(Object row) {
			if (row instanceof Version version) {
				return version.changed == null ? LOADING : version.changed.toArray();
			}
			return new Object[0];
		}

		@Override
		public Object getParent(Object row) {
			return row instanceof Changed changed ? changed.version() : null;
		}

		@Override
		public boolean hasChildren(Object row) {
			return row instanceof Version;
		}
	}
}
