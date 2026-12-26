/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.ui.tests;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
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
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.bindery.engine.emfstore.ui.EmfStoreCheckoutHandler;
import com.humanfactor.emf.bindery.engine.emfstore.ui.EmfStoreShareHandler;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.EDocumentImages;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Purpose;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Request;

/** The EMFStore engine's UI (04-icons.md; OFF-01's Checkout and Share). */
class EmfStoreUiTest {

	static final String BUNDLE = "com.humanfactor.emf.bindery.engine.emfstore.ui";

	static Bundle bundle() {
		return Platform.getBundle(BUNDLE);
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
	void actionIconsAreShippedAtBothSizesInBothThemes() {
		for (String name : List.of("checkout", "share")) {
			for (String folder : List.of("icons/", "icons/dark/")) {
				for (String size : List.of("", "@2x")) {
					assertNotNull(bundle().getEntry(folder + name + size + ".png"), folder + name + size);
				}
			}
		}
	}

	@Test
	void emfStoreDocumentsShowTheProductMarkUntilAnIconIsDrawn() {
		// 04-icons.md, Engine icons.
		EDocumentImages images = new EDocumentImages(() -> false);
		assertArrayEquals(pixels(images.get(EDocumentImages.PRODUCT)), pixels(images.getEngineImage("emfstore")));
	}

	@Test
	void off01_checkoutAndShareAreCommandsWithHandlersAndIconsInNoMenu() throws Exception {
		Map<String, IConfigurationElement> commands = elements("org.eclipse.ui.commands", "command");
		Map<String, IConfigurationElement> handlers = elements("org.eclipse.ui.handlers", "handler");
		Map<String, IConfigurationElement> images = elements("org.eclipse.ui.commandImages", "image");
		Map<String, Class<?>> expected = Map.of("checkout", EmfStoreCheckoutHandler.class, "share",
				EmfStoreShareHandler.class);
		for (Map.Entry<String, Class<?>> command : expected.entrySet()) {
			String id = BUNDLE + "." + command.getKey();
			assertTrue(commands.containsKey(id), id);
			assertInstanceOf(command.getValue(), handlers.get(id).createExecutableExtension("class"));
			assertEquals("icons/" + command.getKey() + ".png", images.get(id).getAttribute("icon"));
		}
		// Placed by the application, not by this bundle (02-engines.md, EMFStore engine, Commands).
		IConfigurationElement[] menus = Platform.getExtensionRegistry().getConfigurationElementsFor("org.eclipse.ui.menus");
		List<String> placed = Arrays.stream(menus).filter(e -> BUNDLE.equals(e.getContributor().getName()))
				.flatMap(e -> Arrays.stream(e.getChildren("command"))).map(c -> c.getAttribute("commandId")).toList();
		assertEquals(List.of(), placed);
	}

	@Test
	void off01_checkoutAsksForAnEmfStoreProjectAndChecksNothingOutWhenCancelled() throws Exception {
		EmfStoreDocumentEngine engine = new EmfStoreDocumentEngine(EDocumentEngines::new);
		List<Request> asked = new ArrayList<>();
		EDocumentLocationChooser cancel = request -> {
			asked.add(request);
			return null;
		};

		assertNull(EmfStoreCheckoutHandler.checkout(engine, cancel, Map.of()));
		assertEquals(1, asked.size());
		assertEquals(Purpose.OPEN_FROM, asked.get(0).purpose());
		assertEquals(List.of(engine), asked.get(0).engines());
	}

	@Test
	void shareIsForEmfStoreDocumentsOnly() {
		assertNull(EmfStoreShareHandler.document(null));
		assertNull(EmfStoreShareHandler.document("not an editor"));
		EDocumentEditor xmiEditor = new EDocumentEditor() {
			@Override
			public EDocument getDocument() {
				return stub("xmi");
			}

			@Override
			public void setDocument(EDocument document) {
			}
		};
		assertNull(EmfStoreShareHandler.document(xmiEditor));
	}

	/** This bundle's contributions to {@code point}, by their id or commandId. */
	static Map<String, IConfigurationElement> elements(String point, String name) {
		return Arrays.stream(Platform.getExtensionRegistry().getConfigurationElementsFor(point))
				.filter(e -> name.equals(e.getName()) && BUNDLE.equals(e.getContributor().getName()))
				.collect(Collectors.toMap(e -> e.getAttribute("id") != null ? e.getAttribute("id")
						: e.getAttribute("commandId"), Function.identity()));
	}

	/** An open document named Orders, of the engine with short ID {@code engineId}, saved and writable. */
	static EDocument stub(String engineId) {
		EDocumentEngine engine = (EDocumentEngine) Proxy.newProxyInstance(EmfStoreUiTest.class.getClassLoader(),
				new Class<?>[] { EDocumentEngine.class }, (proxy, method, args) -> switch (method.getName()) {
				case "getId" -> engineId;
				case "getDisplayName" -> "Orders";
				default -> null;
				});
		return (EDocument) Proxy.newProxyInstance(EmfStoreUiTest.class.getClassLoader(),
				new Class<?>[] { EDocument.class }, (proxy, method, args) -> switch (method.getName()) {
				case "getEngine" -> engine;
				case "getURI" -> URI.createURI("emfstore://models.example.com/_2HLeMPqPEfGNpMb1aG0G3w");
				case "getDisplayName" -> "Orders";
				case "isOpen" -> true;
				default -> method.getReturnType() == boolean.class ? false : null;
				});
	}
}
