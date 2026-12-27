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

import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;

import org.eclipse.core.runtime.Adapters;
import org.eclipse.core.runtime.ILog;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.IJobFunction;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.emf.common.ui.viewer.IViewerProvider;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.MenuManager;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IPartListener2;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchPartReference;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.ViewPart;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentEditors;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/**
 * The Document History view (ON-06, 01-base-spi.md, Document History): the versions of the active
 * {@link EDocumentEditor}'s document, on any engine with a history, each of which opens read-only in the editor
 * registered for the document. It asks the server only while it is visible.
 */
public final class EDocumentHistoryView extends ViewPart implements EDocumentHistoryPage.Host {

	/** The view's ID. */
	public static final String ID = "com.humanfactor.emf.bindery.ui.history";

	private EDocumentHistoryPage page;
	private Action openVersion;
	private boolean visible = true;
	/** The document whose closing the view waits for. */
	private EDocument watched;

	/** Revert and Close close the document the view shows; it then goes on with the active editor's. */
	private final EDocumentListener closing = new EDocumentListener() {
		@Override
		public void closed(EDocument document) {
			PlatformUI.getWorkbench().getDisplay().asyncExec(EDocumentHistoryView.this::follow);
		}
	};

	private final IPartListener2 parts = new IPartListener2() {
		@Override
		public void partActivated(IWorkbenchPartReference reference) {
			follow();
		}

		@Override
		public void partBroughtToTop(IWorkbenchPartReference reference) {
			follow();
		}

		@Override
		public void partClosed(IWorkbenchPartReference reference) {
			follow();
		}

		@Override
		public void partInputChanged(IWorkbenchPartReference reference) {
			follow(); // Save On... and Save As... give the editor another document
		}

		@Override
		public void partVisible(IWorkbenchPartReference reference) {
			if (reference.getPart(false) == EDocumentHistoryView.this) {
				visible = true;
				follow();
			}
		}

		@Override
		public void partHidden(IWorkbenchPartReference reference) {
			if (reference.getPart(false) == EDocumentHistoryView.this) {
				visible = false;
			}
		}
	};

	@Override
	public void createPartControl(Composite parent) {
		page = new EDocumentHistoryPage(parent, this);
		openVersion = new Action("Open Version") {
			@Override
			public void run() {
				page.openSelectedVersion();
			}
		};
		openVersion.setToolTipText("Open the document as the selected version left it, read-only");
		openVersion.setEnabled(false);
		Action refresh = new Action("Refresh") {
			@Override
			public void run() {
				page.refresh();
			}
		};
		refresh.setToolTipText("List the document's versions again");
		page.getViewer().addSelectionChangedListener(
				event -> openVersion.setEnabled(page.getSelectedCommit() != null));
		var toolBar = getViewSite().getActionBars().getToolBarManager();
		toolBar.add(openVersion);
		toolBar.add(refresh);
		MenuManager menu = new MenuManager();
		menu.add(openVersion);
		menu.add(refresh);
		page.getViewer().getControl().setMenu(menu.createContextMenu(page.getViewer().getControl()));
		getSite().getPage().addPartListener(parts);
		follow();
	}

	/** @return what the view shows */
	public EDocumentHistoryPage getHistoryPage() {
		return page;
	}

	@Override
	public void setFocus() {
		page.getControl().setFocus();
	}

	@Override
	public void dispose() {
		getSite().getPage().removePartListener(parts);
		watch(null);
		super.dispose();
	}

	/** Shows the active editor's document; an editor on a past version of the document shown leaves it. */
	private void follow() {
		if (!visible || page == null || page.getControl().isDisposed()) {
			return;
		}
		IEditorPart active = getSite().getPage().getActiveEditor();
		EDocumentEditor editor = active == null ? null : Adapters.adapt(active, EDocumentEditor.class);
		EDocument next = editor == null ? null : editor.getDocument();
		if (next != null && !next.isOpen()) {
			next = null;
		}
		EDocument shown = page.getDocument();
		if (next != null && shown != null && shown.isOpen() && next != shown
				&& active.getEditorInput() instanceof EDocumentEditorInput input && input.getCommit() != null
				&& input.getURI().equals(shown.getURI())) {
			return;
		}
		watch(next);
		if (next != shown) {
			page.show(next);
		}
	}

	private void watch(EDocument next) {
		if (next == watched) {
			return;
		}
		if (watched != null) {
			watched.removeListener(closing);
		}
		watched = next;
		if (next != null) {
			next.addListener(closing);
		}
	}

	@Override
	public void inBackground(String name, Runnable work) {
		Job job = Job.createSystem(name, (IJobFunction) (IProgressMonitor monitor) -> {
			work.run();
			return Status.OK_STATUS;
		});
		job.schedule();
	}

	@Override
	public void whileWaiting(Runnable work) {
		try {
			PlatformUI.getWorkbench().getProgressService().busyCursorWhile(monitor -> work.run());
		} catch (InvocationTargetException e) {
			ILog.of(EDocumentHistoryView.class).error("The document's history can't be read", e.getCause());
			MessageDialog.openError(getSite().getShell(), "Document History",
					"The document's history can't be read. The error log says why.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public void open(EDocument document, EDocumentCommit commit) {
		IWorkbenchPage workbench = getSite().getPage();
		IEditorPart there = workbench.findEditor(new EDocumentEditorInput(document, commit));
		if (there != null) {
			workbench.activate(there);
			return;
		}
		String editorId = EDocumentEditors.getDefault().getEditorId(document.getContentType());
		if (editorId == null) {
			MessageDialog.openInformation(getSite().getShell(), "Open Version",
					"No editor is installed for " + document.getDisplayName() + ".");
			return;
		}
		EDocumentHistory history = document.getHistory();
		if (history == null) {
			return;
		}
		Map<String, ?> options = WorkbenchActions.options(() -> getSite().getShell());
		EDocument[] opened = new EDocument[1];
		EDocumentException[] failure = new EDocumentException[1];
		whileWaiting(() -> {
			try {
				opened[0] = history.open(commit, options, null);
			} catch (EDocumentException e) {
				failure[0] = e;
			}
		});
		if (failure[0] != null) {
			showError(document, failure[0]);
		} else if (opened[0] != null) {
			try {
				workbench.openEditor(new EDocumentEditorInput(opened[0], commit), editorId);
			} catch (PartInitException e) {
				try {
					opened[0].close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
				} catch (EDocumentException closing) {
					EDocumentDialogs.log(closing);
				}
				MessageDialog.openError(getSite().getShell(), "Open Version", e.getMessage());
			}
		}
	}

	@Override
	public void reveal(EDocument document, EObject element) {
		if (element.eResource() == null) {
			return; // deleted since the version was expanded
		}
		for (var reference : getSite().getPage().getEditorReferences()) {
			IEditorPart part = reference.getEditor(false);
			EDocumentEditor editor = part == null ? null : Adapters.adapt(part, EDocumentEditor.class);
			if (editor != null && editor.getDocument() == document) {
				getSite().getPage().activate(part);
				Viewer viewer = part instanceof IViewerProvider provider ? provider.getViewer() : null;
				if (viewer != null) {
					viewer.setSelection(new StructuredSelection(List.of(element)), true);
				}
				return;
			}
		}
	}

	@Override
	public void showError(EDocument document, EDocumentException failure) {
		EDocumentDialogs.showError(getSite().getShell(), failure, document);
	}
}
