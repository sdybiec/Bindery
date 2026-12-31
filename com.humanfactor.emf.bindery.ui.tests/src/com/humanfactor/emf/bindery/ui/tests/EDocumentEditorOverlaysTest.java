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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.provider.IItemLabelProvider;
import org.eclipse.emf.edit.provider.IViewerNotification;
import org.eclipse.emf.edit.provider.ReflectiveItemProviderAdapterFactory;
import org.eclipse.emf.edit.ui.provider.ExtendedImageRegistry;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryLabelProvider;
import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.widgets.Display;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentEditorSupport;
import com.humanfactor.emf.bindery.ui.EDocumentImages;
import com.humanfactor.emf.bindery.ui.EDocumentImages.DocumentOverlay;

/**
 * A generated editor's element overlays (SH-08) and tab image (04-icons.md): what
 * {@link EDocumentEditorSupport#decorate} and {@link EDocumentEditorSupport#setTitleImageListener} give.
 */
class EDocumentEditorOverlaysTest {

	@TempDir
	Path dir;
	XmiDocumentEngine xmi;
	EDocumentEditorSupport support;
	ComposedAdapterFactory decorated;
	final Map<EObject, EDocumentObjectState> states = new HashMap<>();
	final List<Image> titles = new ArrayList<>();
	final EDocumentImages images = EDocumentImages.getDefault();
	/** What the document answers for {@link EDocument#isConnected()}. */
	boolean connected = true;
	/** The listeners the support added to the document, which the test tells of lock changes. */
	final List<EDocumentListener> listeners = new ArrayList<>();
	/** What the XMI engine's overlay provider answers in {@link #spi11_theTabRedrawsWhenLocksChange}. */
	final java.util.Set<DocumentOverlay> locks = new java.util.HashSet<>();

	@BeforeEach
	void setUp() throws Exception {
		Display.getDefault();
		dir = dir.toRealPath();
		EDocumentActionsTest.registerTestModel();
		EDocumentEngines engines = new EDocumentEngines();
		xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
		support = new EDocumentEditorSupport(engines, request -> null, document -> null, Map.of(), e -> {
			throw new AssertionError(e);
		}, () -> false);
		decorated = support.decorate(new ComposedAdapterFactory(new ReflectiveItemProviderAdapterFactory()));
	}

	@AfterEach
	void tearDown() {
		images.registerOverlayProvider("xmi", null);
		support.dispose();
		decorated.dispose();
	}

	/** An XMI document that reports the element states in {@link #states}, as a shared engine does. */
	EDocument sharedDocument(String value) throws Exception {
		EDocument real = xmi.create(URI.createFileURI(dir.resolve("Notes.note").toString()),
				EDocumentActionsTest.newNote(value), Map.of(), null);
		InvocationHandler handler = (proxy, method, args) -> {
			if (method.getName().equals("getObjectState")) {
				return states.get(args[0]);
			}
			if (method.getName().equals("isConnected")) {
				return connected;
			}
			if (method.getName().equals("addListener")) {
				listeners.add((EDocumentListener) args[0]);
			} else if (method.getName().equals("removeListener")) {
				listeners.remove(args[0]);
			}
			try {
				return method.invoke(real, args);
			} catch (InvocationTargetException e) {
				throw e.getCause();
			}
		};
		return (EDocument) Proxy.newProxyInstance(EDocument.class.getClassLoader(), new Class<?>[] { EDocument.class },
				handler);
	}

	Object image(AdapterFactory factory, EObject element) {
		return ((IItemLabelProvider) factory.adapt(element, IItemLabelProvider.class)).getImage(element);
	}

	Object baseImage(EObject element) {
		ComposedAdapterFactory plain = new ComposedAdapterFactory(new ReflectiveItemProviderAdapterFactory());
		try {
			return image(plain, element);
		} finally {
			plain.dispose();
		}
	}

	@Test
	void sh08_anItemShowsItsElementsStateOverlay() throws Exception {
		EDocument document = sharedDocument("Hello");
		support.setDocument(document);
		EObject root = document.getRoot();
		ImageDescriptor base = ExtendedImageRegistry.getInstance().getImageDescriptor(baseImage(root));

		states.put(root, EDocumentObjectState.CHANGED);
		assertEquals(images.decorate(base, EDocumentObjectState.CHANGED), image(decorated, root));
		states.put(root, EDocumentObjectState.CONFLICT);
		assertEquals(images.decorate(base, EDocumentObjectState.CONFLICT), image(decorated, root));
		// The label provider the generated viewers use draws it too.
		AdapterFactoryLabelProvider labels = new AdapterFactoryLabelProvider(decorated);
		assertNotNull(labels.getImage(root));
		labels.dispose();
	}

	@Test
	void sh08_cleanElementsAndEnginesWithoutStatesKeepTheirImage() throws Exception {
		EDocument document = sharedDocument("Hello");
		support.setDocument(document);
		EObject root = document.getRoot();
		Object base = baseImage(root);

		assertEquals(base, image(decorated, root), "XMI reports no state");
		states.put(root, EDocumentObjectState.CLEAN);
		assertEquals(base, image(decorated, root));
		assertEquals(document.getRoot().eClass().getName(),
				((IItemLabelProvider) decorated.adapt(root, IItemLabelProvider.class)).getText(root).split(" ")[0]);
	}

	@Test
	void sh08_saveRedrawsTheItemsShownWithAState() throws Exception {
		EDocument document = sharedDocument("Hello");
		support.setDocument(document);
		EObject root = document.getRoot();
		states.put(root, EDocumentObjectState.CHANGED);
		image(decorated, root);
		List<Object> redrawn = new ArrayList<>();
		decorated.addListener(notification -> {
			if (notification instanceof IViewerNotification viewer && viewer.isLabelUpdate()) {
				redrawn.add(viewer.getElement());
			}
		});

		EDocumentActionsTest.edit(document, "Changed");
		assertTrue(redrawn.contains(root), "a command may change states");
		redrawn.clear();
		states.put(root, EDocumentObjectState.CLEAN);
		document.save(Map.of(), null);
		assertTrue(redrawn.contains(root), "Save makes the element clean");
	}

	@Test
	void theTabShowsTheEngineIconWithTheDocumentOverlays() throws Exception {
		EDocument document = sharedDocument("Hello");
		support.setDocument(document);
		support.setTitleImageListener(titles::add);
		assertEquals(1, titles.size());
		ImageDescriptor engine = images.getEngineImage(document);
		assertEquals(engine.getImageData(100).width, titles.get(0).getBounds().width);

		EDocumentActionsTest.edit(document, "Changed");
		assertEquals(2, titles.size(), "Unsaved");
		Image unsaved = titles.get(1);
		ImageDescriptor expected = images.decorate(engine, DocumentOverlay.UNSAVED);
		assertTrue(samePixels(expected, unsaved));
		assertTrue(!samePixels(engine, unsaved), "the overlay shows");
		assertTrue(titles.get(0).isDisposed(), "the image it replaced is released");

		EDocumentActionsTest.edit(document, "Changed again");
		assertEquals(2, titles.size(), "nothing new to show");
		document.save(Map.of(), null);
		assertEquals(3, titles.size(), "saved");
		assertTrue(samePixels(engine, titles.get(2)));

		support.dispose();
		assertTrue(titles.get(2).isDisposed());
	}

	@Test
	void spi11_theTabRedrawsWhenLocksChange() throws Exception {
		images.registerOverlayProvider("xmi", document -> java.util.Set.copyOf(locks));
		EDocument document = sharedDocument("Hello");
		support.setDocument(document);
		support.setTitleImageListener(titles::add);
		assertEquals(1, titles.size());

		locks.add(DocumentOverlay.LOCKED_BY_OTHERS);
		listeners.forEach(listener -> listener.locksChanged(document));
		assertEquals(2, titles.size(), "another user's lock");
		ImageDescriptor engine = images.getEngineImage(document);
		assertTrue(samePixels(images.decorate(engine, DocumentOverlay.LOCKED_BY_OTHERS), titles.get(1)));

		locks.clear();
		listeners.forEach(listener -> listener.locksChanged(document));
		assertEquals(3, titles.size(), "released");
		assertTrue(samePixels(engine, titles.get(2)));
	}

	@Test
	void spi11_theTabRedrawsWhenTheServerChanges() throws Exception {
		images.registerOverlayProvider("xmi", document -> java.util.Set.copyOf(locks));
		EDocument document = sharedDocument("Hello");
		support.setDocument(document);
		support.setTitleImageListener(titles::add);
		assertEquals(1, titles.size());

		locks.add(DocumentOverlay.OUT_OF_DATE);
		listeners.forEach(listener -> listener.serverChanged(document));
		assertEquals(2, titles.size(), "another user committed");
		ImageDescriptor engine = images.getEngineImage(document);
		assertTrue(samePixels(images.decorate(engine, DocumentOverlay.OUT_OF_DATE), titles.get(1)));
	}

	@Test
	void edoc602_theTabAndTheStatusLineShowThatTheConnectionIsLost() throws Exception {
		images.registerOverlayProvider("xmi", document -> java.util.Set.of(DocumentOverlay.CONFLICT));
		EDocument document = sharedDocument("Hello");
		List<String> notices = new ArrayList<>();
		support.setStatusLine(notices::add);
		support.setDocument(document);
		support.setTitleImageListener(titles::add);
		String name = document.getDisplayName();

		connected = false;
		listeners.forEach(listener -> listener.connectionChanged(document));
		ImageDescriptor engine = images.getEngineImage(document);
		assertTrue(samePixels(images.decorate(engine, DocumentOverlay.DISCONNECTED), titles.get(1)),
				"outranks the others in its corner");
		assertEquals(List.of(
				name + " lost the connection to its server. You can keep editing, and save once it is back."), notices);

		connected = true;
		listeners.forEach(listener -> listener.connectionChanged(document));
		assertTrue(samePixels(images.decorate(engine, DocumentOverlay.CONFLICT), titles.get(2)));
		assertEquals(name + " is connected to its server again.", notices.get(1));
	}

	@Test
	void spi11_theStatusLineSaysThatLocksAreLost() throws Exception {
		EDocument document = sharedDocument("Hello");
		List<String> notices = new ArrayList<>();
		support.setStatusLine(notices::add);
		support.setDocument(document);
		String name = document.getDisplayName();

		listeners.forEach(listener -> listener.locksLost(document, List.of(document.getRoot())));
		listeners.forEach(
				listener -> listener.locksLost(document, List.of(document.getRoot(), document.getRoot())));

		assertEquals(List.of(
				"You no longer have the lock on an element of " + name
						+ ". Another user changed or locked it while the connection was lost.",
				"You no longer have the lock on 2 elements of " + name
						+ ". Another user changed or locked them while the connection was lost."),
				notices);
	}

	@Test
	void spi11_theStatusLineSaysThatAnotherUserDeletedTheDocument() throws Exception {
		EDocument document = sharedDocument("Hello");
		List<String> notices = new java.util.ArrayList<>();
		support.setStatusLine(notices::add);
		support.setDocument(document);

		listeners.forEach(listener -> listener.deleted(document));

		assertEquals(List.of(EDocumentEditorSupport.deletedMessage(document.getDisplayName())), notices);
	}

	/** Whether {@code image} shows what {@code descriptor} draws. */
	static boolean samePixels(ImageDescriptor descriptor, Image image) {
		Image drawn = descriptor.createImage();
		try {
			ImageData a = drawn.getImageData();
			ImageData b = image.getImageData();
			if (a.width != b.width || a.height != b.height) {
				return false;
			}
			for (int x = 0; x < a.width; x++) {
				for (int y = 0; y < a.height; y++) {
					if (a.getPixel(x, y) != b.getPixel(x, y) || a.getAlpha(x, y) != b.getAlpha(x, y)) {
						return false;
					}
				}
			}
			return true;
		} finally {
			drawn.dispose();
		}
	}
}
