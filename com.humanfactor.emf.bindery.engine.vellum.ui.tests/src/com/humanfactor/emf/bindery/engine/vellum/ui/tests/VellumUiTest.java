/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum.ui.tests;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.net.URL;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Platform;
import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.graphics.ImageData;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.bindery.engine.vellum.ui.VellumCheckoutHandler;
import com.humanfactor.emf.bindery.engine.vellum.ui.VellumCommandHandler;
import com.humanfactor.emf.bindery.engine.vellum.ui.VellumOverlayProvider;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.EDocumentImages;
import com.humanfactor.emf.bindery.ui.EDocumentImages.DocumentOverlay;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Purpose;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Request;

/** The Vellum engine's UI (04-icons.md; OFF-01's Commit, Update and Sync). */
class VellumUiTest {

	static final String BUNDLE = "com.humanfactor.emf.bindery.engine.vellum.ui";

	static Bundle bundle() {
		return Platform.getBundle(BUNDLE);
	}

	/** @return the pixels of this bundle's PNG at {@code path} */
	static byte[] pixels(String path) {
		URL url = bundle().getEntry(path);
		assertNotNull(url, path);
		return pixels(ImageDescriptor.createFromURL(url));
	}

	static byte[] pixels(ImageDescriptor image) {
		ImageData data = image.getImageData(100);
		assertNotNull(data, "the image loads");
		byte[] alpha = data.alphaData == null ? new byte[0] : data.alphaData;
		byte[] both = Arrays.copyOf(data.data, data.data.length + alpha.length);
		System.arraycopy(alpha, 0, both, data.data.length, alpha.length);
		return both;
	}

	@Test
	void iconsAreShippedAtBothSizesInBothThemes() {
		for (String name : List.of("vellum", "commit", "update", "sync", "checkout", "share")) {
			for (String folder : List.of("icons/", "icons/dark/")) {
				for (String size : List.of("", "@2x")) {
					assertNotNull(bundle().getEntry(folder + name + size + ".png"), folder + name + size);
				}
			}
		}
	}

	@Test
	void theEngineIconComesFromTheEnginesExtensionPoint() {
		EDocumentImages light = new EDocumentImages(() -> false);
		EDocumentImages dark = new EDocumentImages(() -> true);

		assertArrayEquals(pixels("icons/vellum.png"), pixels(light.getEngineImage("vellum")));
		assertArrayEquals(pixels("icons/dark/vellum.png"), pixels(dark.getEngineImage("vellum")));
		assertFalse(Arrays.equals(pixels("icons/vellum.png"), pixels("icons/dark/vellum.png")));
	}

	@Test
	void pendingCommitConflictAndOutOfDateOverlays() {
		assertEquals(Set.of(), VellumOverlayProvider.overlays(false, false, false));
		assertEquals(Set.of(DocumentOverlay.PENDING_COMMIT), VellumOverlayProvider.overlays(true, false, false));
		assertEquals(Set.of(DocumentOverlay.CONFLICT), VellumOverlayProvider.overlays(false, true, false));
		assertEquals(Set.of(DocumentOverlay.OUT_OF_DATE), VellumOverlayProvider.overlays(false, false, true));
		assertEquals(Set.of(DocumentOverlay.PENDING_COMMIT, DocumentOverlay.CONFLICT, DocumentOverlay.OUT_OF_DATE),
				VellumOverlayProvider.overlays(true, true, true));
	}

	@Test
	void theOverlayProviderIgnoresOtherEnginesDocuments() {
		assertEquals(Set.of(), new VellumOverlayProvider().getOverlays(stub()));
	}

	@Test
	void off01_commitUpdateAndSyncAreCommandsWithHandlersAndIcons() throws Exception {
		Map<String, IConfigurationElement> commands = elements("org.eclipse.ui.commands", "command");
		Map<String, IConfigurationElement> handlers = elements("org.eclipse.ui.handlers", "handler");
		Map<String, IConfigurationElement> images = elements("org.eclipse.ui.commandImages", "image");
		Map<String, Class<?>> expected = Map.of("commit", VellumCommandHandler.Commit.class, "update",
				VellumCommandHandler.Update.class, "sync", VellumCommandHandler.Sync.class);
		for (Map.Entry<String, Class<?>> command : expected.entrySet()) {
			String id = BUNDLE + "." + command.getKey();
			assertTrue(commands.containsKey(id), id);
			assertEquals("com.humanfactor.emf.bindery.ui.category", commands.get(id).getAttribute("categoryId"));
			assertInstanceOf(command.getValue(), handlers.get(id).createExecutableExtension("class"));
			assertEquals("icons/" + command.getKey() + ".png", images.get(id).getAttribute("icon"));
		}
	}

	@Test
	void off01_checkoutAndShareAreCommandsWithHandlersAndIconsInNoMenu() throws Exception {
		Map<String, IConfigurationElement> commands = elements("org.eclipse.ui.commands", "command");
		Map<String, IConfigurationElement> handlers = elements("org.eclipse.ui.handlers", "handler");
		Map<String, IConfigurationElement> images = elements("org.eclipse.ui.commandImages", "image");
		Map<String, Class<?>> expected = Map.of("checkout", VellumCheckoutHandler.class, "share",
				VellumCommandHandler.Share.class);
		for (Map.Entry<String, Class<?>> command : expected.entrySet()) {
			String id = BUNDLE + "." + command.getKey();
			assertTrue(commands.containsKey(id), id);
			assertInstanceOf(command.getValue(), handlers.get(id).createExecutableExtension("class"));
			assertEquals("icons/" + command.getKey() + ".png", images.get(id).getAttribute("icon"));
		}
		// Placed by the application, not by this bundle (02-engines.md, Vellum engine, Checkout and Share).
		List<String> placed = Arrays.stream(Platform.getExtensionRegistry().getConfigurationElementsFor("org.eclipse.ui.menus"))
				.filter(e -> BUNDLE.equals(e.getContributor().getName()))
				.flatMap(e -> Arrays.stream(e.getChildren("command"))).map(c -> c.getAttribute("commandId")).toList();
		assertTrue(placed.contains(BUNDLE + ".commit"));
		assertFalse(placed.contains(BUNDLE + ".checkout"));
		assertFalse(placed.contains(BUNDLE + ".share"));
	}

	@Test
	void off01_checkoutAsksForAVellumModelAndChecksNothingOutWhenCancelled() throws Exception {
		VellumDocumentEngine engine = new VellumDocumentEngine(EDocumentEngines::new, VellumDocumentEngine.HTTP,
				() -> { throw new AssertionError("no local copy is touched"); });
		List<Request> asked = new java.util.ArrayList<>();
		EDocumentLocationChooser cancel = request -> {
			asked.add(request);
			return null;
		};

		assertNull(VellumCheckoutHandler.checkout(engine, cancel, Map.of()));
		assertEquals(1, asked.size());
		assertEquals(Purpose.OPEN_FROM, asked.get(0).purpose());
		assertEquals(List.of(engine), asked.get(0).engines());
	}

	@Test
	void commandsAreForVellumDocumentsOnly() {
		assertNull(VellumCommandHandler.document(null));
		assertNull(VellumCommandHandler.document("not an editor"));
		EDocumentEditor xmiEditor = new EDocumentEditor() {
			@Override
			public EDocument getDocument() {
				return stub();
			}

			@Override
			public void setDocument(EDocument document) {
			}
		};
		assertNull(VellumCommandHandler.document(xmiEditor));
	}

	/** This bundle's contributions to {@code point}, by their commandId. */
	static Map<String, IConfigurationElement> elements(String point, String name) {
		return Arrays.stream(Platform.getExtensionRegistry().getConfigurationElementsFor(point))
				.filter(e -> name.equals(e.getName()) && BUNDLE.equals(e.getContributor().getName()))
				.collect(Collectors.toMap(e -> e.getAttribute("id") != null ? e.getAttribute("id")
						: e.getAttribute("commandId"), Function.identity()));
	}

	/** A document of another engine named Orders. */
	static EDocument stub() {
		EDocumentEngine engine = (EDocumentEngine) Proxy.newProxyInstance(VellumUiTest.class.getClassLoader(),
				new Class<?>[] { EDocumentEngine.class }, (proxy, method, args) -> switch (method.getName()) {
				case "getId" -> "xmi";
				case "getDisplayName" -> "Orders";
				default -> null;
				});
		return (EDocument) Proxy.newProxyInstance(VellumUiTest.class.getClassLoader(), new Class<?>[] { EDocument.class },
				(proxy, method, args) -> switch (method.getName()) {
				case "getEngine" -> engine;
				case "getURI" -> URI.createURI("vellum://server/orders/orders");
				case "getDisplayName" -> "Orders";
				case "isOpen" -> true;
				default -> method.getReturnType() == boolean.class ? false : null;
				});
	}
}
