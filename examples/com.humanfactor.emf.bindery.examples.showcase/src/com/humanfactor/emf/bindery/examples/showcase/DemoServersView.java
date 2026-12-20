/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.showcase;

import java.util.List;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.action.MenuManager;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.swt.SWT;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.ui.part.ViewPart;

/**
 * Lists the {@link DemoServer demo servers} with their addresses, and starts and stops them. Double-click a server to
 * start or stop it; its context menu copies its address, which the Save On... and Open From... dialogs take.
 */
public final class DemoServersView extends ViewPart {

	/** The view's ID. */
	public static final String ID = "com.humanfactor.emf.bindery.examples.showcase.demoServers";

	private TableViewer viewer;
	private final DemoServers.Listener listener = (server, running) -> refresh();

	@Override
	public void createPartControl(Composite parent) {
		Composite area = new Composite(parent, SWT.NONE);
		area.setLayout(new GridLayout(1, false));
		Label hint = new Label(area, SWT.WRAP);
		hint.setText("These servers run inside the showcase, on this computer only. Vellum and EMFStore ask you to"
				+ " sign in: use " + DemoServer.USER + " / " + DemoServer.PASSWORD + ".");
		hint.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

		viewer = new TableViewer(area, SWT.FULL_SELECTION | SWT.SINGLE | SWT.BORDER);
		viewer.getTable().setHeaderVisible(true);
		viewer.getTable().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
		column("Server", 120, server -> server.label());
		column("Address", 260, server -> server.serverUri().toString());
		column("Status", 100, server -> ShowcasePlugin.servers().isRunning(server) ? "Running" : "Stopped");
		viewer.setContentProvider(ArrayContentProvider.getInstance());
		viewer.setInput(DemoServer.values());
		viewer.addDoubleClickListener(event -> toggle(selected()));

		MenuManager menu = new MenuManager();
		menu.add(new Action("Copy Address") {
			@Override
			public void run() {
				DemoServer server = selected();
				if (server != null) {
					Clipboard clipboard = new Clipboard(viewer.getControl().getDisplay());
					clipboard.setContents(new Object[] { server.serverUri().toString() },
							new Transfer[] { TextTransfer.getInstance() });
					clipboard.dispose();
				}
			}
		});
		viewer.getControl().setMenu(menu.createContextMenu(viewer.getControl()));

		IToolBarManager toolbar = getViewSite().getActionBars().getToolBarManager();
		toolbar.add(new Action("Start All") {
			@Override
			public void run() {
				startAll();
			}
		});
		toolbar.add(new Action("Stop All") {
			@Override
			public void run() {
				DemoServersView.run("Stopping the demo servers", () -> {
					ShowcasePlugin.servers().stopAll();
					return List.of();
				});
			}
		});
		ShowcasePlugin.servers().addListener(listener);
	}

	private void column(String title, int width, java.util.function.Function<DemoServer, String> text) {
		TableViewerColumn column = new TableViewerColumn(viewer, SWT.NONE);
		column.getColumn().setText(title);
		column.getColumn().setWidth(width);
		column.setLabelProvider(new ColumnLabelProvider() {
			@Override
			public String getText(Object element) {
				return text.apply((DemoServer) element);
			}
		});
	}

	private DemoServer selected() {
		return (DemoServer) ((IStructuredSelection) viewer.getSelection()).getFirstElement();
	}

	private void toggle(DemoServer server) {
		if (server == null) {
			return;
		}
		DemoServers servers = ShowcasePlugin.servers();
		if (servers.isRunning(server)) {
			run("Stopping the " + server.label() + " demo server", () -> {
				servers.stop(server);
				return List.of();
			});
		} else {
			run("Starting the " + server.label() + " demo server", () -> {
				try {
					servers.start(server);
					return List.of();
				} catch (Exception e) {
					return List.of(e);
				}
			});
		}
	}

	/** Starts every demo server in the background. */
	static void startAll() {
		run("Starting the demo servers", () -> ShowcasePlugin.servers().startAll());
	}

	private static void run(String name, java.util.function.Supplier<List<Exception>> work) {
		Job job = Job.create(name, (IProgressMonitor monitor) -> {
			List<Exception> failures = work.get();
			if (failures.isEmpty()) {
				return Status.OK_STATUS;
			}
			failures.forEach(failure -> ShowcasePlugin.log(failure.getMessage(), failure));
			return Status.error(failures.get(0).getMessage(), failures.get(0));
		});
		job.setUser(false);
		job.schedule();
	}

	private void refresh() {
		if (viewer != null && !viewer.getControl().isDisposed()) {
			viewer.getControl().getDisplay().asyncExec(() -> {
				if (!viewer.getControl().isDisposed()) {
					viewer.refresh();
				}
			});
		}
	}

	@Override
	public void setFocus() {
		viewer.getControl().setFocus();
	}

	@Override
	public void dispose() {
		ShowcasePlugin.servers().removeListener(listener);
		super.dispose();
	}
}
