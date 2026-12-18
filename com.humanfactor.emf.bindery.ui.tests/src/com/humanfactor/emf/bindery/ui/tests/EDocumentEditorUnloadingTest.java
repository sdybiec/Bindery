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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.provider.ReflectiveItemProviderAdapterFactory;
import org.eclipse.emf.edit.provider.resource.ResourceItemProviderAdapterFactory;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryContentProvider;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryLabelProvider;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentUnloading;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentEditorSupport;

/**
 * The generated editor's viewers over a model whose engine unloads parts of it to save memory (02-engines.md,
 * Partitioning, Eviction, Editors): {@link EDocumentEditorSupport#manage} gives them Tessera's ID comparer, reports
 * what they show, and refreshes them after parts are unloaded. The document is an XMI document that answers as an
 * {@link EDocumentUnloading} one, recording what it is told.
 */
class EDocumentEditorUnloadingTest {

	@TempDir
	Path dir;
	XmiDocumentEngine xmi;
	EDocumentEditorSupport support;
	ComposedAdapterFactory adapters;
	Shell shell;
	TreeViewer viewer;

	/** What the views reported as shown, each call's elements. */
	final List<List<Object>> shown = new ArrayList<>();
	/** The executor and refresh the support asked for, and whether it stopped them. */
	Executor refreshExecutor;
	Runnable refresh;
	boolean refreshStopped;
	boolean unloading = true;

	@BeforeEach
	void setUp() throws Exception {
		Display display = Display.getDefault();
		dir = dir.toRealPath();
		EDocumentActionsTest.registerTestModel();
		EDocumentEngines engines = new EDocumentEngines();
		xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
		support = new EDocumentEditorSupport(engines, request -> null, document -> null, Map.of(), e -> {
			throw new AssertionError(e);
		}, () -> false);
		adapters = new ComposedAdapterFactory(new AdapterFactory[] { new ResourceItemProviderAdapterFactory(),
				new ReflectiveItemProviderAdapterFactory() });
		shell = new Shell(display);
		viewer = new TreeViewer(shell);
		viewer.setContentProvider(new AdapterFactoryContentProvider(adapters));
		viewer.setLabelProvider(new AdapterFactoryLabelProvider(adapters));
	}

	@AfterEach
	void tearDown() {
		support.dispose();
		shell.dispose();
		adapters.dispose();
	}

	/** An XMI document that answers as an {@link EDocumentUnloading} one, recording what it is told. */
	EDocument unloadingDocument() throws Exception {
		EDocument real = xmi.create(URI.createFileURI(dir.resolve("Notes.note").toString()),
				EDocumentActionsTest.newNote("Hello"), Map.of(), null);
		InvocationHandler handler = (proxy, method, args) -> {
			switch (method.getName()) {
			case "isUnloading":
				return unloading;
			case "show":
				shown.add(List.copyOf((Collection<?>) args[0]));
				return null;
			case "onUnloaded":
				refreshExecutor = (Executor) args[0];
				refresh = (Runnable) args[1];
				return (AutoCloseable) () -> refreshStopped = true;
			default:
				try {
					return method.invoke(real, args);
				} catch (InvocationTargetException e) {
					throw e.getCause();
				}
			}
		};
		return (EDocument) Proxy.newProxyInstance(EDocument.class.getClassLoader(),
				new Class<?>[] { EDocument.class, EDocumentUnloading.class }, handler);
	}

	static void dispatch() {
		Display display = Display.getDefault();
		while (display.readAndDispatch()) {
			// run what was posted
		}
	}

	@Test
	void fs03_aManagedViewerFindsElementsByIdAndReportsItsSelection() throws Exception {
		EDocument document = unloadingDocument();
		support.setDocument(document);
		viewer.setInput(document.getRootResource());
		support.manage(viewer);

		assertNotNull(viewer.getComparer(), "the viewer finds its elements by ID");
		assertTrue(viewer.getComparer().getClass().getName().endsWith("ObjectIdComparer"));
		EObject root = document.getRoot();
		viewer.setSelection(new StructuredSelection(root));
		assertTrue(shown.get(shown.size() - 1).contains(root), "the selection is reported as shown: " + shown);
	}

	@Test
	void fs03_theViewerIsRefreshedOnItsDisplayAfterPartsAreUnloaded() throws Exception {
		EDocument document = unloadingDocument();
		support.setDocument(document);
		viewer.setInput(document.getRootResource());
		support.manage(viewer);
		assertNotNull(refresh, "the support asked to hear of unloads");

		List<Runnable> posted = new ArrayList<>();
		refreshExecutor.execute(() -> posted.add(refresh));
		dispatch();
		assertEquals(1, posted.size(), "the refresh runs on the viewer's display");
		int reports = shown.size();
		posted.get(0).run();
		assertTrue(shown.size() > reports, "after the refresh, what is shown is reported again");
	}

	@Test
	void fs03_anotherDocumentStopsTheRefreshes() throws Exception {
		support.setDocument(unloadingDocument());
		support.manage(viewer);
		EDocument plain = xmi.create(URI.createFileURI(dir.resolve("Other.note").toString()),
				EDocumentActionsTest.newNote("Other"), Map.of(), null);
		support.setDocument(plain);
		assertTrue(refreshStopped);
	}

	@Test
	void fs03_aDocumentThatNeverUnloadsLeavesTheViewerAsItIs() throws Exception {
		unloading = false;
		EDocument document = unloadingDocument();
		support.setDocument(document);
		viewer.setInput(document.getRootResource());
		support.manage(viewer);
		viewer.setSelection(new StructuredSelection(document.getRoot()));

		assertNull(viewer.getComparer());
		assertTrue(shown.isEmpty());
		assertNull(refresh);
	}
}
