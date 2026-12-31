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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.graphics.ImageData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
import com.humanfactor.emf.bindery.ui.EDocumentImages;
import com.humanfactor.emf.bindery.ui.EDocumentImages.DocumentOverlay;

/** Bindery's icons and overlays (04-icons.md). */
class EDocumentImagesTest {

	static final List<String> ICONS = List.of(EDocumentImages.XMI, EDocumentImages.SAVE_ON, EDocumentImages.OPEN_FROM,
			"commit", "update", "sync");
	static final List<String> OVERLAYS = List.of("ovr_unsaved", "ovr_read_only", "ovr_upgrade", "ovr_new",
			"ovr_changed", "ovr_conflict", "ovr_not_loaded", "ovr_locked_by_you", "ovr_locked_by_others",
			"ovr_pending_commit", "ovr_out_of_date", "ovr_disconnected");
	static final String CDO_UI = "com.humanfactor.emf.bindery.engine.cdo.ui";
	static final String VELLUM_UI = "com.humanfactor.emf.bindery.engine.vellum.ui";
	static final String EMFSTORE_UI = "com.humanfactor.emf.bindery.engine.emfstore.ui";
	/** Drawings engines' UI bundles ship, by the bundles (04-icons.md, Engine icons and Action icons). */
	static final Map<String, List<String>> ENGINE_DRAWINGS = Map.of("cdo", List.of(CDO_UI), "rollback",
			List.of(CDO_UI), "vellum", List.of(VELLUM_UI), "checkout", List.of(VELLUM_UI, EMFSTORE_UI), "share",
			List.of(VELLUM_UI, EMFSTORE_UI));

	@TempDir
	Path dir;
	final EDocumentImages light = new EDocumentImages(() -> false);
	final EDocumentImages dark = new EDocumentImages(() -> true);
	Bundle bundle;

	@BeforeEach
	void setUp() {
		bundle = FrameworkUtil.getBundle(EDocumentImages.class);
		EDocumentActionsTest.registerTestModel();
	}

	static ImageData data(ImageDescriptor descriptor) {
		ImageData data = descriptor.getImageData(100);
		assertNotNull(data, "the image loads");
		return data;
	}

	@Test
	void everyIconIs16PxWithA32PxFileInBothThemes() {
		for (String name : ICONS) {
			for (String folder : List.of("icons/", "icons/dark/")) {
				assertNotNull(bundle.getEntry(folder + name + ".png"), folder + name);
				assertNotNull(bundle.getEntry(folder + name + "@2x.png"), folder + name + "@2x");
			}
			ImageData data = data(light.get(name));
			assertEquals(16, data.width, name);
			assertEquals(16, data.height, name);
			assertEquals(32, light.get(name).getImageData(200).width, name + " at 200%");
		}
	}

	@Test
	void overlaysAre7By8Px() {
		for (String name : OVERLAYS) {
			for (EDocumentImages images : List.of(light, dark)) {
				ImageData data = data(images.get(name));
				assertEquals(7, data.width, name);
				assertEquals(8, data.height, name);
			}
		}
	}

	@Test
	void theDarkThemeUsesTheDarkVariants() {
		assertNotEquals(pixels(light.get(EDocumentImages.XMI)), pixels(dark.get(EDocumentImages.XMI)));
		assertEquals(pixels(light.get(EDocumentImages.PRODUCT)), pixels(dark.get(EDocumentImages.PRODUCT)),
				"the product mark has one variant");
	}

	@Test
	void everyDrawingInTheBrandFolderIsExported() throws IOException {
		Path icons = Path.of(System.getProperty("bindery.spec.dir")).resolve("../brand/icons");
		try (Stream<Path> files = Files.list(icons)) {
			List<String> names = files.map(path -> path.getFileName().toString()).filter(n -> n.endsWith(".svg"))
					.toList();
			assertEquals(2 * (ICONS.size() + OVERLAYS.size() + ENGINE_DRAWINGS.size()), names.size(),
					"light and dark drawings: " + names);
			for (String svg : names) {
				boolean isDark = svg.endsWith("-dark.svg");
				String name = svg.substring(0, svg.length() - (isDark ? "-dark.svg" : ".svg").length());
				String png = (isDark ? "icons/dark/" : "icons/") + name + ".png";
				List<String> others = ENGINE_DRAWINGS.get(name);
				if (others == null) {
					assertNotNull(bundle.getEntry(png), svg + " is exported to " + png);
				} else {
					// Other bundles ship it; the checkout has them beside this one.
					for (String other : others) {
						Path file = icons.resolve("../../..").resolve(other).resolve(png);
						assertTrue(Files.isRegularFile(file), svg + " is exported to " + other + "/" + png);
					}
				}
			}
		}
	}

	@Test
	void engineIcons() {
		assertEquals(pixels(light.get(EDocumentImages.XMI)), pixels(light.getEngineImage("xmi")));
		assertEquals(pixels(light.get(EDocumentImages.PRODUCT)), pixels(light.getEngineImage("vellum")),
				"an engine without an icon shows the product mark");
		ImageDescriptor vellum = light.get(EDocumentImages.SAVE_ON);
		light.registerEngineImage("vellum", vellum);
		assertSame(vellum, light.getEngineImage("vellum"));
	}

	@Test
	void documentOverlaysShowUnsavedAndReadOnly() throws Exception {
		EDocumentEngines engines = new EDocumentEngines();
		XmiDocumentEngine xmi = new XmiDocumentEngine(() -> engines);
		engines.register(xmi, "file", "platform");
		URI uri = URI.createFileURI(dir.resolve("Note.xmi").toString());
		EDocument doc = xmi.create(uri, EDocumentActionsTest.newNote("Hello"), Map.of(), null);
		ImageDescriptor base = light.getEngineImage(doc);
		assertSame(base, light.decorate(base, doc), "a saved, writable document has no overlay");

		EDocumentActionsTest.edit(doc, "Changed");
		ImageDescriptor unsaved = light.decorate(base, doc);
		assertNotSame(base, unsaved);
		assertEquals(16, data(unsaved).width);
		assertNotEquals(pixels(base), pixels(unsaved));
		assertEquals(pixels(unsaved), pixels(light.decorate(base, DocumentOverlay.UNSAVED)));

		doc.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		EDocument readOnly = xmi.open(uri, Map.of(EDocument.OPTION_READ_ONLY, true), null);
		assertEquals(pixels(light.decorate(base, DocumentOverlay.READ_ONLY)), pixels(light.decorate(base, readOnly)));
		assertSame(base, light.decorate(base, (EDocument) null));
	}

	@Test
	void spi05_anUnsavedUpgradeShowsUpgradeNeeded() {
		// A stub document: open, saved, writable, with an upgrade Open made and no save has written yet.
		EDocument upgraded = (EDocument) java.lang.reflect.Proxy.newProxyInstance(EDocument.class.getClassLoader(),
				new Class<?>[] { EDocument.class }, (proxy, method, args) -> switch (method.getName()) {
				case "isOpen", "isConnected", "isUpgradeNeeded" -> true;
				case "isSaveNeeded", "isReadOnly" -> false;
				case "getEngine" -> engine("xmi");
				case "getSynchronization" -> null;
				default -> throw new UnsupportedOperationException(method.getName());
				});
		ImageDescriptor base = light.get(EDocumentImages.XMI);

		ImageDescriptor decorated = light.decorate(base, upgraded);

		assertNotEquals(pixels(base), pixels(decorated));
		assertEquals(pixels(light.decorate(base, DocumentOverlay.UPGRADE_NEEDED)), pixels(decorated));
	}

	@Test
	void anEnginesOverlayProviderAddsItsOverlays() {
		EDocument locked = (EDocument) java.lang.reflect.Proxy.newProxyInstance(EDocument.class.getClassLoader(),
				new Class<?>[] { EDocument.class }, (proxy, method, args) -> switch (method.getName()) {
				case "isOpen", "isConnected" -> true;
				case "isSaveNeeded", "isReadOnly", "isUpgradeNeeded" -> false;
				case "getEngine" -> engine("locking");
				case "getSynchronization" -> null;
				default -> throw new UnsupportedOperationException(method.getName());
				});
		ImageDescriptor base = light.get(EDocumentImages.XMI);
		assertEquals(pixels(base), pixels(light.decorate(base, locked)), "no provider, no overlay");

		light.registerOverlayProvider("locking", document -> Set.of(DocumentOverlay.LOCKED_BY_YOU));
		assertEquals(pixels(light.decorate(base, DocumentOverlay.LOCKED_BY_YOU)), pixels(light.decorate(base, locked)));

		light.registerOverlayProvider("locking",
				document -> Set.of(DocumentOverlay.LOCKED_BY_YOU, DocumentOverlay.LOCKED_BY_OTHERS));
		assertEquals(pixels(light.decorate(base, DocumentOverlay.LOCKED_BY_OTHERS)), pixels(light.decorate(base, locked)),
				"Locked by someone else outranks Locked by you");
		assertNotEquals(pixels(light.decorate(base, DocumentOverlay.LOCKED_BY_YOU)),
				pixels(light.decorate(base, DocumentOverlay.LOCKED_BY_OTHERS)));
	}

	@Test
	void conflictOutranksUpgradeNeededAndPendingCommitSharesNoCorner() {
		EDocument document = (EDocument) java.lang.reflect.Proxy.newProxyInstance(EDocument.class.getClassLoader(),
				new Class<?>[] { EDocument.class }, (proxy, method, args) -> switch (method.getName()) {
				case "isOpen", "isConnected", "isUpgradeNeeded" -> true;
				case "isSaveNeeded", "isReadOnly" -> false;
				case "getEngine" -> engine("offline");
				case "getSynchronization" -> null;
				default -> throw new UnsupportedOperationException(method.getName());
				});
		ImageDescriptor base = light.get(EDocumentImages.XMI);
		light.registerOverlayProvider("offline", d -> Set.of(DocumentOverlay.CONFLICT));
		assertEquals(pixels(light.decorate(base, DocumentOverlay.CONFLICT)), pixels(light.decorate(base, document)),
				"Conflict outranks Upgrade needed");
		assertNotEquals(pixels(light.decorate(base, DocumentOverlay.UPGRADE_NEEDED)),
				pixels(light.decorate(base, DocumentOverlay.CONFLICT)));

		light.registerOverlayProvider("offline", d -> Set.of(DocumentOverlay.PENDING_COMMIT));
		ImageDescriptor both = light.decorate(light.decorate(base, DocumentOverlay.UPGRADE_NEEDED),
				DocumentOverlay.PENDING_COMMIT);
		assertEquals(pixels(both), pixels(light.decorate(base, document)));
	}

	@Test
	void outOfDateOutranksUpgradeNeededAndConflictOutranksOutOfDate() {
		EDocument document = (EDocument) java.lang.reflect.Proxy.newProxyInstance(EDocument.class.getClassLoader(),
				new Class<?>[] { EDocument.class }, (proxy, method, args) -> switch (method.getName()) {
				case "isOpen", "isConnected", "isUpgradeNeeded" -> true;
				case "isSaveNeeded", "isReadOnly" -> false;
				case "getEngine" -> engine("offline");
				case "getSynchronization" -> null;
				default -> throw new UnsupportedOperationException(method.getName());
				});
		ImageDescriptor base = light.get(EDocumentImages.XMI);
		light.registerOverlayProvider("offline", d -> Set.of(DocumentOverlay.OUT_OF_DATE));
		assertEquals(pixels(light.decorate(base, DocumentOverlay.OUT_OF_DATE)), pixels(light.decorate(base, document)),
				"Out of date outranks Upgrade needed");
		assertNotEquals(pixels(light.decorate(base, DocumentOverlay.UPGRADE_NEEDED)),
				pixels(light.decorate(base, DocumentOverlay.OUT_OF_DATE)));

		light.registerOverlayProvider("offline", d -> Set.of(DocumentOverlay.OUT_OF_DATE, DocumentOverlay.CONFLICT));
		assertEquals(pixels(light.decorate(base, DocumentOverlay.CONFLICT)), pixels(light.decorate(base, document)),
				"Conflict outranks Out of date");
		assertNotEquals(pixels(light.decorate(base, DocumentOverlay.OUT_OF_DATE)),
				pixels(light.decorate(base, DocumentOverlay.CONFLICT)));
	}

	@Test
	void off01_aDocumentWithALocalCopyShowsPendingCommitOutOfDateAndConflict() {
		ImageDescriptor base = light.get(EDocumentImages.XMI);
		Synced synced = new Synced();
		assertSame(base, light.decorate(base, synced.document), "nothing pending, current, no conflicts");

		synced.states.add("isCommitNeeded");
		assertEquals(pixels(light.decorate(base, DocumentOverlay.PENDING_COMMIT)),
				pixels(light.decorate(base, synced.document)));
		synced.states.add("isOutOfDate");
		assertEquals(pixels(light.decorate(light.decorate(base, DocumentOverlay.PENDING_COMMIT),
				DocumentOverlay.OUT_OF_DATE)), pixels(light.decorate(base, synced.document)));
		synced.states.add("hasConflicts");
		assertEquals(pixels(light.decorate(light.decorate(base, DocumentOverlay.PENDING_COMMIT),
				DocumentOverlay.CONFLICT)), pixels(light.decorate(base, synced.document)), "Conflict outranks Out of date");
	}

	@Test
	void on09_aDocumentWithoutALocalCopyShowsNoneOfThemSoItsLocksStayVisible() {
		ImageDescriptor base = light.get(EDocumentImages.XMI);
		Synced online = new Synced();
		online.localCopy = false;
		online.states.addAll(Set.of("isCommitNeeded", "isOutOfDate", "hasConflicts"));
		assertSame(base, light.decorate(base, online.document));

		light.registerOverlayProvider("synced", d -> Set.of(DocumentOverlay.LOCKED_BY_YOU));
		assertEquals(pixels(light.decorate(base, DocumentOverlay.LOCKED_BY_YOU)),
				pixels(light.decorate(base, online.document)));
	}

	/** An open, writable, saved document on an engine with a server, and what its synchronization answers and runs. */
	static final class Synced {
		boolean localCopy = true;
		/** The questions answered with true, by method name. */
		final Set<String> states = new java.util.HashSet<>();
		/** The actions run, by method name. */
		final List<String> ran = new java.util.ArrayList<>();
		/** The comment each action was given, or null. */
		final List<String> comments = new java.util.ArrayList<>();
		com.humanfactor.emf.bindery.core.EDocumentException failure;
		final com.humanfactor.emf.bindery.core.EDocumentSynchronization synchronization = proxy(
				com.humanfactor.emf.bindery.core.EDocumentSynchronization.class, (proxy, method, args) -> {
					if (method.getReturnType() == boolean.class) {
						return "hasLocalCopy".equals(method.getName()) ? localCopy : states.contains(method.getName());
					}
					ran.add(method.getName());
					comments.add(args[0] == null ? null
							: (String) ((java.util.Map<?, ?>) args[0]).get(EDocument.OPTION_COMMIT_COMMENT));
					if (failure != null) {
						throw failure;
					}
					return null;
				});
		boolean open = true;
		boolean readOnly;
		boolean saveNeeded;
		final EDocument document = proxy(EDocument.class, (proxy, method, args) -> switch (method.getName()) {
		case "isOpen" -> open;
		case "isConnected" -> true;
		case "isReadOnly" -> readOnly;
		case "isSaveNeeded" -> saveNeeded;
		case "isUpgradeNeeded" -> false;
		case "getDisplayName" -> "Orders";
		case "getEngine" -> engine("synced");
		case "getSynchronization" -> synchronization;
		default -> throw new UnsupportedOperationException(method.getName());
		});

		private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
			return type.cast(java.lang.reflect.Proxy.newProxyInstance(EDocument.class.getClassLoader(),
					new Class<?>[] { type }, handler));
		}
	}

	/** @return an engine stub with short ID {@code id} */
	static com.humanfactor.emf.bindery.core.EDocumentEngine engine(String id) {
		return (com.humanfactor.emf.bindery.core.EDocumentEngine) java.lang.reflect.Proxy.newProxyInstance(
				EDocument.class.getClassLoader(), new Class<?>[] { com.humanfactor.emf.bindery.core.EDocumentEngine.class },
				(proxy, method, args) -> "getId".equals(method.getName()) ? id : null);
	}

	@Test
	void sh08_elementOverlaysMarkEveryStateButClean() {
		ImageDescriptor base = light.get(EDocumentImages.XMI);
		assertSame(base, light.decorate(base, EDocumentObjectState.CLEAN));
		assertSame(base, light.decorate(base, (EDocumentObjectState) null), "engines without sharing report null");
		for (EDocumentObjectState state : List.of(EDocumentObjectState.NEW, EDocumentObjectState.CHANGED,
				EDocumentObjectState.CONFLICT, EDocumentObjectState.NOT_LOADED)) {
			ImageDescriptor marked = light.decorate(base, state);
			assertNotEquals(pixels(base), pixels(marked), state.toString());
			assertNotNull(light.getOverlay(state));
		}
		assertEquals(null, light.getOverlay(EDocumentObjectState.CLEAN));
	}

	@Test
	void editorInputsShowTheirEnginesIcon() {
		ImageDescriptor descriptor = new EDocumentEditorInput(URI.createURI("nothing:Doc")).getImageDescriptor();
		assertTrue(data(descriptor).width == 16);
	}

	/** @return the image's pixels and alpha, comparable with equals */
	static String pixels(ImageDescriptor descriptor) {
		ImageData data = data(descriptor);
		StringBuilder text = new StringBuilder();
		for (int y = 0; y < data.height; y++) {
			for (int x = 0; x < data.width; x++) {
				text.append(Integer.toHexString(data.getPixel(x, y))).append(':').append(data.getAlpha(x, y))
						.append(' ');
			}
		}
		return text.toString();
	}
}
