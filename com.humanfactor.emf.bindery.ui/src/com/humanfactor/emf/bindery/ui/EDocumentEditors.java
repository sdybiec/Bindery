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

import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Platform;

/**
 * Which editor opens a document of each content type (01-base-spi.md, Editors), for Open From... (SPI-10).
 * Editors register with the {@code com.humanfactor.emf.bindery.ui.editors} extension point, or with
 * {@link #register}. The content type is the nsURI, with its version, of the root element's EPackage
 * (SPI-08).
 */
public final class EDocumentEditors {

	public static final String EXTENSION_POINT = "com.humanfactor.emf.bindery.ui.editors";

	private static EDocumentEditors defaultEditors;

	private final Map<String, String> editorIds = new LinkedHashMap<>();

	/** @return the registry the workbench uses, read from the extension point the first time */
	public static synchronized EDocumentEditors getDefault() {
		if (defaultEditors == null) {
			defaultEditors = new EDocumentEditors();
			if (Platform.isRunning()) {
				defaultEditors.readExtensions();
			}
		}
		return defaultEditors;
	}

	/** Registers {@code editorId} for documents of {@code contentType}, replacing any editor registered before. */
	public synchronized void register(String contentType, String editorId) {
		editorIds.put(contentType, editorId);
	}

	/** @return the ID of the editor for {@code contentType}, or {@code null} if none is registered */
	public synchronized String getEditorId(String contentType) {
		return editorIds.get(contentType);
	}

	private void readExtensions() {
		for (IConfigurationElement element : Platform.getExtensionRegistry()
				.getConfigurationElementsFor(EXTENSION_POINT)) {
			if ("editor".equals(element.getName())) {
				String editorId = element.getAttribute("id");
				for (IConfigurationElement contentType : element.getChildren("contentType")) {
					register(contentType.getAttribute("nsURI"), editorId);
				}
			}
		}
	}
}
