/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.ui.tests;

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
import com.humanfactor.emf.bindery.engine.cdo.ui.CdoCommandHandler;
import com.humanfactor.emf.bindery.engine.cdo.ui.CdoOverlayProvider;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;
import com.humanfactor.emf.bindery.ui.EDocumentImages;
import com.humanfactor.emf.bindery.ui.EDocumentImages.DocumentOverlay;

/** The CDO engine's UI (04-icons.md; ON-09's Commit and Rollback). */
class CdoUiTest {

	static final String BUNDLE = "com.humanfactor.emf.bindery.engine.cdo.ui";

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
		for (String name : List.of("cdo", "commit", "rollback")) {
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

		assertArrayEquals(pixels("icons/cdo.png"), pixels(light.getEngineImage("cdo")));
		assertArrayEquals(pixels("icons/dark/cdo.png"), pixels(dark.getEngineImage("cdo")));
		assertFalse(Arrays.equals(pixels("icons/cdo.png"), pixels("icons/dark/cdo.png")));
	}

	@Test
	void lockedBySomeoneElseOutranksLockedByYou() {
		assertEquals(Set.of(), CdoOverlayProvider.overlays(false, false));
		assertEquals(Set.of(DocumentOverlay.LOCKED_BY_YOU), CdoOverlayProvider.overlays(true, false));
		assertEquals(Set.of(DocumentOverlay.LOCKED_BY_OTHERS), CdoOverlayProvider.overlays(false, true));
		assertEquals(Set.of(DocumentOverlay.LOCKED_BY_OTHERS), CdoOverlayProvider.overlays(true, true));
	}

	@Test
	void off01_anOfflineDocumentShowsPendingCommitOutOfDateAndConflict() {
		// 02-engines.md, CDO engine, Offline mode; 04-icons.md, State overlays.
		assertEquals(Set.of(), CdoOverlayProvider.overlays(true, false, false, false, false, false));
		assertEquals(Set.of(DocumentOverlay.PENDING_COMMIT),
				CdoOverlayProvider.overlays(true, false, false, true, false, false));
		assertEquals(Set.of(DocumentOverlay.OUT_OF_DATE),
				CdoOverlayProvider.overlays(true, false, false, false, true, false));
		assertEquals(Set.of(DocumentOverlay.CONFLICT),
				CdoOverlayProvider.overlays(true, false, false, false, false, true));
		assertEquals(Set.of(DocumentOverlay.PENDING_COMMIT, DocumentOverlay.OUT_OF_DATE, DocumentOverlay.CONFLICT),
				CdoOverlayProvider.overlays(true, false, false, true, true, true));
		assertEquals(CdoOverlayProvider.offlineOverlays(true, true, false),
				CdoOverlayProvider.overlays(true, false, false, true, true, false));
	}

	@Test
	void anOnlineDocumentShowsOnlyItsLocks() {
		// Online, Pending commit would repeat Unsaved and hide Locked by you; isOutOfDate() is never true (ON-03).
		assertEquals(Set.of(), CdoOverlayProvider.overlays(false, false, false, true, true, true));
		assertEquals(Set.of(DocumentOverlay.LOCKED_BY_YOU),
				CdoOverlayProvider.overlays(false, true, false, true, false, false));
		assertEquals(Set.of(DocumentOverlay.LOCKED_BY_OTHERS),
				CdoOverlayProvider.overlays(false, true, true, true, false, false));
	}

	@Test
	void conflictOutranksOutOfDate() {
		// 04-icons.md, State overlays: of Conflict and Out of date, Conflict is drawn.
		EDocumentImages images = new EDocumentImages(() -> false);
		images.registerOverlayProvider("cdo", document -> CdoOverlayProvider.offlineOverlays(false, true, true));
		ImageDescriptor base = images.get(EDocumentImages.PRODUCT);

		byte[] both = pixels(images.decorate(base, stub("cdo")));
		assertArrayEquals(pixels(images.decorate(base, DocumentOverlay.CONFLICT)), both);
		assertFalse(Arrays.equals(pixels(images.decorate(base, DocumentOverlay.OUT_OF_DATE)), both));
	}

	@Test
	void theOverlayProviderIgnoresOtherEnginesDocuments() {
		assertEquals(Set.of(), new CdoOverlayProvider().getOverlays(stub()));
	}

	@Test
	void on09_commitAndRollbackAreCommandsWithHandlersAndIcons() throws Exception {
		Map<String, IConfigurationElement> commands = elements("org.eclipse.ui.commands", "command");
		assertTrue(commands.containsKey("com.humanfactor.emf.bindery.engine.cdo.ui.commit"));
		assertTrue(commands.containsKey("com.humanfactor.emf.bindery.engine.cdo.ui.rollback"));
		assertEquals("com.humanfactor.emf.bindery.ui.category",
				commands.get("com.humanfactor.emf.bindery.engine.cdo.ui.commit").getAttribute("categoryId"));

		Map<String, IConfigurationElement> handlers = elements("org.eclipse.ui.handlers", "handler");
		assertInstanceOf(CdoCommandHandler.Commit.class, handlers.get("com.humanfactor.emf.bindery.engine.cdo.ui.commit")
				.createExecutableExtension("class"));
		assertInstanceOf(CdoCommandHandler.Rollback.class,
				handlers.get("com.humanfactor.emf.bindery.engine.cdo.ui.rollback").createExecutableExtension("class"));

		Map<String, IConfigurationElement> images = elements("org.eclipse.ui.commandImages", "image");
		assertEquals("icons/commit.png", images.get("com.humanfactor.emf.bindery.engine.cdo.ui.commit").getAttribute("icon"));
		assertEquals("icons/rollback.png",
				images.get("com.humanfactor.emf.bindery.engine.cdo.ui.rollback").getAttribute("icon"));
	}

	@Test
	void commandsAreForCdoDocumentsOnly() {
		assertNull(CdoCommandHandler.document(null));
		assertNull(CdoCommandHandler.document("not an editor"));
		EDocumentEditor xmiEditor = new EDocumentEditor() {
			@Override
			public EDocument getDocument() {
				return stub();
			}

			@Override
			public void setDocument(EDocument document) {
			}
		};
		assertNull(CdoCommandHandler.document(xmiEditor));
	}

	@Test
	void rollbackAsksByTheDocumentsDisplayName() {
		String question = CdoCommandHandler.Rollback.question(stub());

		assertEquals("Discard the uncommitted changes to Orders?", question);
		assertFalse(question.contains("cdo:"), "the URI goes in Details, not the message");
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
		return stub("xmi");
	}

	/** An open document named Orders, of the engine with short ID {@code engineId}, saved and writable. */
	static EDocument stub(String engineId) {
		EDocumentEngine engine = (EDocumentEngine) Proxy.newProxyInstance(CdoUiTest.class.getClassLoader(),
				new Class<?>[] { EDocumentEngine.class }, (proxy, method, args) -> switch (method.getName()) {
				case "getId" -> engineId;
				case "getDisplayName" -> "Orders";
				default -> null;
				});
		return (EDocument) Proxy.newProxyInstance(CdoUiTest.class.getClassLoader(), new Class<?>[] { EDocument.class },
				(proxy, method, args) -> switch (method.getName()) {
				case "getEngine" -> engine;
				case "getURI" -> URI.createURI("cdo://server/repo/Orders.tracker");
				case "getDisplayName" -> "Orders";
				case "isOpen" -> true;
				default -> method.getReturnType() == boolean.class ? false : null;
				});
	}
}
