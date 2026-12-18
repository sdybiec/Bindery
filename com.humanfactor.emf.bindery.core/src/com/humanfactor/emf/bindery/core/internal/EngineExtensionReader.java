/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.internal;

import java.lang.System.Logger.Level;
import java.util.function.Supplier;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Platform;

import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;

/**
 * Reads the {@code com.humanfactor.emf.bindery.core.engines} extension point into a registry. Loaded only
 * when Eclipse is running, so standalone use does not need {@code org.eclipse.core.runtime}.
 */
public final class EngineExtensionReader {

	public static final String EXTENSION_POINT = "com.humanfactor.emf.bindery.core.engines";

	private static final System.Logger LOG = System.getLogger(EngineExtensionReader.class.getName());

	private EngineExtensionReader() {
	}

	public static void readInto(EDocumentEngines registry) {
		for (IConfigurationElement element : Platform.getExtensionRegistry()
				.getConfigurationElementsFor(EXTENSION_POINT)) {
			if (!"engine".equals(element.getName())) {
				continue;
			}
			String id = element.getAttribute("id");
			String[] schemes = java.util.Arrays.stream(element.getChildren("scheme"))
					.map(scheme -> scheme.getAttribute("name")).toArray(String[]::new);
			try {
				registry.register(lazy(element), schemes);
			} catch (RuntimeException e) {
				LOG.log(Level.ERROR, "Bindery engine '" + id + "' from " + element.getContributor().getName()
						+ " was not registered: " + e.getMessage(), e);
			}
		}
	}

	private static Supplier<EDocumentEngine> lazy(IConfigurationElement element) {
		return () -> {
			try {
				return (EDocumentEngine) element.createExecutableExtension("class");
			} catch (CoreException e) {
				throw new IllegalStateException("Bindery engine '" + element.getAttribute("id")
						+ "' could not be created", e);
			}
		};
	}
}
