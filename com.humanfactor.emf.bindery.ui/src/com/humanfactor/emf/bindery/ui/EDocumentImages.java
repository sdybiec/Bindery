/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui;

import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.IExtensionRegistry;
import org.eclipse.core.runtime.Path;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.viewers.DecorationOverlayIcon;
import org.eclipse.jface.viewers.IDecoration;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.widgets.Display;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;

/**
 * Bindery's icons and overlays (04-icons.md), drawn in {@code docs/brand/icons} and exported to this bundle's
 * {@code icons} folder at 16 px and 32 px, with light and dark variants. On a dark theme, judged by the
 * brightness of the list background, the dark variants are used.
 * <p>
 * Engine UI bundles contribute their engine icon, and the document overlays only the engine can tell, in the
 * {@code com.humanfactor.emf.bindery.ui.engines} extension point, or register them with {@link #registerEngineImage} and
 * {@link #registerOverlayProvider}; the XMI engine's icon is built in.
 */
public final class EDocumentImages {

	/** The Bindery product mark. */
	public static final String PRODUCT = "bindery_16";
	/** The XMI engine. */
	public static final String XMI = "xmi";
	/** The Save On... command (SPI-09). */
	public static final String SAVE_ON = "save_on";
	/** The Open From... command (SPI-10). */
	public static final String OPEN_FROM = "open_from";

	private static final String ENGINES_EXTENSION_POINT = "com.humanfactor.emf.bindery.ui.engines";

	/** Document overlays every engine uses (04-icons.md, State overlays), with their corners. */
	public enum DocumentOverlay {
		/** The document has changes not yet saved. */
		UNSAVED("ovr_unsaved", IDecoration.TOP_LEFT),
		/** The document can't be saved in place. */
		READ_ONLY("ovr_read_only", IDecoration.BOTTOM_LEFT),
		/** The document uses an older metamodel version. */
		UPGRADE_NEEDED("ovr_upgrade", IDecoration.TOP_RIGHT, 0),
		/** The server has changes the document hasn't brought in (offline engines); outranks {@link #UPGRADE_NEEDED}. */
		OUT_OF_DATE("ovr_out_of_date", IDecoration.TOP_RIGHT, 1),
		/** An Update found conflicts still to resolve (offline engines, SH-09); outranks {@link #OUT_OF_DATE}. */
		CONFLICT("ovr_conflict", IDecoration.TOP_RIGHT, 2),
		/** The connection to the server was lost (CDO, EDOC-602); outranks the others in its corner. */
		DISCONNECTED("ovr_disconnected", IDecoration.TOP_RIGHT, 3),
		/** Saved locally, not yet committed (offline engines). */
		PENDING_COMMIT("ovr_pending_commit", IDecoration.BOTTOM_RIGHT, 1),
		/** You hold a lock in the document (CDO). */
		LOCKED_BY_YOU("ovr_locked_by_you", IDecoration.BOTTOM_RIGHT, 0),
		/** Another user holds a lock in the document (CDO); outranks {@link #LOCKED_BY_YOU}. */
		LOCKED_BY_OTHERS("ovr_locked_by_others", IDecoration.BOTTOM_RIGHT, 2);

		final String image;
		final int corner;
		/** Of two overlays for one corner, the higher rank is drawn. */
		final int rank;

		DocumentOverlay(String image, int corner) {
			this(image, corner, 0);
		}

		DocumentOverlay(String image, int corner, int rank) {
			this.image = image;
			this.corner = corner;
			this.rank = rank;
		}
	}

	private static final Map<EDocumentObjectState, String> ELEMENT_OVERLAYS = Map.of(
			EDocumentObjectState.NEW, "ovr_new",
			EDocumentObjectState.CHANGED, "ovr_changed",
			EDocumentObjectState.CONFLICT, "ovr_conflict",
			EDocumentObjectState.NOT_LOADED, "ovr_not_loaded");

	private static final Map<EDocumentObjectState, Integer> ELEMENT_CORNERS = Map.of(
			EDocumentObjectState.NEW, IDecoration.TOP_LEFT,
			EDocumentObjectState.CHANGED, IDecoration.TOP_LEFT,
			EDocumentObjectState.CONFLICT, IDecoration.TOP_RIGHT,
			EDocumentObjectState.NOT_LOADED, IDecoration.BOTTOM_LEFT);

	private static EDocumentImages defaultInstance;

	private final BooleanSupplier dark;
	private final Map<String, ImageDescriptor> engineImages = new HashMap<>();
	private final Map<String, EDocumentOverlayProvider> overlayProviders = new HashMap<>();
	/** The engines extension point's icons: the contributing bundle and the icon's path in it. */
	private final Map<String, String[]> extensionImages = new HashMap<>();
	private boolean extensionsRead;

	/** @param dark whether to use the dark variants */
	public EDocumentImages(BooleanSupplier dark) {
		this.dark = dark;
	}

	/** @return the shared images, dark when the list background is dark */
	public static synchronized EDocumentImages getDefault() {
		if (defaultInstance == null) {
			defaultInstance = new EDocumentImages(EDocumentImages::isDarkTheme);
		}
		return defaultInstance;
	}

	/** @return whether the display's list background is dark, as on Eclipse's dark theme */
	public static boolean isDarkTheme() {
		Display display = Display.getCurrent() != null ? Display.getCurrent() : Display.getDefault();
		RGB background = display.getSystemColor(SWT.COLOR_LIST_BACKGROUND).getRGB();
		return 0.299 * background.red + 0.587 * background.green + 0.114 * background.blue < 128;
	}

	/**
	 * @param name one of this class's image names, such as {@link #XMI}, or an overlay's file name
	 * @return the image in this bundle's {@code icons} folder, in the variant for the theme; the 32 px file
	 *         is found by Eclipse's {@code @2x} naming
	 */
	public ImageDescriptor get(String name) {
		String folder = dark.getAsBoolean() && !PRODUCT.equals(name) ? "icons/dark/" : "icons/";
		Bundle bundle = FrameworkUtil.getBundle(EDocumentImages.class);
		URL url = bundle == null ? null : FileLocator.find(bundle, new Path(folder + name + ".png"));
		return url == null ? ImageDescriptor.getMissingImageDescriptor() : ImageDescriptor.createFromURL(url);
	}

	/** Lets an engine UI bundle show its engine icon, such as Vellum's (04-icons.md, Engine icons). */
	public synchronized void registerEngineImage(String engineId, ImageDescriptor image) {
		engineImages.put(engineId, image);
	}

	/** Lets an engine UI bundle add the document overlays only its engine can tell, such as CDO's locks. */
	public synchronized void registerOverlayProvider(String engineId, EDocumentOverlayProvider provider) {
		overlayProviders.put(engineId, provider);
	}

	/** @return the icon of the engine with short ID {@code engineId}, or the product mark if it has none */
	public synchronized ImageDescriptor getEngineImage(String engineId) {
		ImageDescriptor registered = engineImages.get(engineId);
		if (registered != null) {
			return registered;
		}
		readExtensions();
		String[] contributed = extensionImages.get(engineId);
		if (contributed != null) {
			return find(contributed[0], contributed[1]);
		}
		return get("xmi".equals(engineId) ? XMI : PRODUCT);
	}

	/** @return the icon at {@code path} in {@code bundleName}, from its {@code dark} folder on a dark theme */
	private ImageDescriptor find(String bundleName, String path) {
		Bundle bundle = Platform.getBundle(bundleName);
		if (bundle == null) {
			return get(PRODUCT);
		}
		if (dark.getAsBoolean()) {
			int slash = path.lastIndexOf('/');
			URL url = FileLocator.find(bundle, new Path(path.substring(0, slash + 1) + "dark/" + path.substring(slash + 1)));
			if (url != null) {
				return ImageDescriptor.createFromURL(url);
			}
		}
		URL url = FileLocator.find(bundle, new Path(path));
		return url == null ? get(PRODUCT) : ImageDescriptor.createFromURL(url);
	}

	/** Reads the engines extension point once, when running in Eclipse. */
	private void readExtensions() {
		if (extensionsRead) {
			return;
		}
		extensionsRead = true;
		IExtensionRegistry registry = Platform.getExtensionRegistry();
		if (registry == null) {
			return;
		}
		for (IConfigurationElement element : registry.getConfigurationElementsFor(ENGINES_EXTENSION_POINT)) {
			String id = element.getAttribute("id");
			if (!"engine".equals(element.getName()) || id == null) {
				continue;
			}
			if (element.getAttribute("icon") != null) {
				extensionImages.put(id, new String[] { element.getContributor().getName(), element.getAttribute("icon") });
			}
			if (element.getAttribute("overlays") != null && !overlayProviders.containsKey(id)) {
				try {
					overlayProviders.put(id, (EDocumentOverlayProvider) element.createExecutableExtension("overlays"));
				} catch (CoreException | ClassCastException e) {
					Platform.getLog(EDocumentImages.class).error("Engine " + id + " gave no usable overlay provider", e);
				}
			}
		}
	}

	private synchronized EDocumentOverlayProvider overlayProvider(String engineId) {
		readExtensions();
		return overlayProviders.get(engineId);
	}

	/** @return the icon of {@code document}'s engine */
	public ImageDescriptor getEngineImage(EDocument document) {
		return getEngineImage(document.getEngine().getId());
	}

	/**
	 * @return {@code base} with the overlays {@code document} calls for: Unsaved while a save is needed and
	 *         Read-only when it was opened read-only, Upgrade needed until the upgrade Open made is saved
	 *         (SPI-05); for a document with a local copy ({@link EDocumentSynchronization#hasLocalCopy()}, OFF-01)
	 *         Pending commit, Out of date and Conflict; and those its engine's {@link EDocumentOverlayProvider}
	 *         gives, such as CDO's locks
	 */
	public ImageDescriptor decorate(ImageDescriptor base, EDocument document) {
		if (document == null || !document.isOpen()) {
			return base;
		}
		DocumentOverlay[] chosen = new DocumentOverlay[6];
		if (document.isSaveNeeded()) {
			choose(chosen, DocumentOverlay.UNSAVED);
		}
		if (document.isReadOnly()) {
			choose(chosen, DocumentOverlay.READ_ONLY);
		}
		if (document.isUpgradeNeeded()) {
			choose(chosen, DocumentOverlay.UPGRADE_NEEDED);
		}
		if (!document.isConnected()) {
			choose(chosen, DocumentOverlay.DISCONNECTED);
		}
		// Where two compete for a corner the higher rank is drawn: Disconnected over Conflict over Out of date over Upgrade needed, and
		// Locked by someone else over Locked by you, since it is the lock that refuses a commit (EDOC-704).
		EDocumentSynchronization synchronization = document.getSynchronization();
		if (synchronization != null && synchronization.hasLocalCopy()) {
			if (synchronization.isCommitNeeded()) {
				choose(chosen, DocumentOverlay.PENDING_COMMIT);
			}
			if (synchronization.isOutOfDate()) {
				choose(chosen, DocumentOverlay.OUT_OF_DATE);
			}
			if (synchronization.hasConflicts()) {
				choose(chosen, DocumentOverlay.CONFLICT);
			}
		}
		EDocumentOverlayProvider provider = overlayProvider(document.getEngine().getId());
		if (provider != null) {
			for (DocumentOverlay overlay : provider.getOverlays(document)) {
				choose(chosen, overlay);
			}
		}
		ImageDescriptor[] overlays = new ImageDescriptor[6];
		for (DocumentOverlay overlay : chosen) {
			if (overlay != null) {
				put(overlays, overlay);
			}
		}
		return overlay(base, overlays);
	}

	/** @return {@code base} with the overlay {@code overlay} in its corner */
	public ImageDescriptor decorate(ImageDescriptor base, DocumentOverlay overlay) {
		ImageDescriptor[] overlays = new ImageDescriptor[6];
		put(overlays, overlay);
		return overlay(base, overlays);
	}

	/**
	 * Element overlays (SH-08): {@code base} marked with {@code state}'s overlay; clean elements, and engines
	 * that report no state (null), keep {@code base}.
	 */
	public ImageDescriptor decorate(ImageDescriptor base, EDocumentObjectState state) {
		String image = state == null ? null : ELEMENT_OVERLAYS.get(state);
		if (image == null) {
			return base;
		}
		ImageDescriptor[] overlays = new ImageDescriptor[6];
		overlays[ELEMENT_CORNERS.get(state)] = get(image);
		return overlay(base, overlays);
	}

	/** @return the overlay image for {@code state}, or null for {@link EDocumentObjectState#CLEAN} and null */
	public ImageDescriptor getOverlay(EDocumentObjectState state) {
		String image = state == null ? null : ELEMENT_OVERLAYS.get(state);
		return image == null ? null : get(image);
	}

	private static void choose(DocumentOverlay[] chosen, DocumentOverlay overlay) {
		DocumentOverlay there = chosen[overlay.corner];
		if (there == null || overlay.rank > there.rank) {
			chosen[overlay.corner] = overlay;
		}
	}

	private void put(ImageDescriptor[] overlays, DocumentOverlay overlay) {
		overlays[overlay.corner] = get(overlay.image);
	}

	/** @param overlays by corner, as {@link IDecoration#TOP_LEFT} and the others number them; may hold nulls */
	private static ImageDescriptor overlay(ImageDescriptor base, ImageDescriptor[] overlays) {
		ImageDescriptor result = base;
		for (int corner = 0; corner < overlays.length; corner++) {
			if (overlays[corner] != null) {
				result = new DecorationOverlayIcon(result, overlays[corner], corner);
			}
		}
		return result;
	}
}
