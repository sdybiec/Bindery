/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.emf.common.EMFPlugin;
import org.eclipse.emf.ecore.EReference;

/**
 * The partition boundaries of each content type (FS-03): the containment references Tessera fragments a
 * model on. The XMI engine writes a document partitioned when its content type (SPI-08, the root
 * EPackage's nsURI) has boundaries here, and as one XMI file when it has none.
 * <p>
 * In Eclipse, {@link #getDefault()} reads the {@code com.humanfactor.emf.bindery.engine.xmi.partitioning}
 * extension point. Standalone, register boundaries with {@link #register}.
 */
public final class XmiPartitioning {

	/** The extension point that contributes boundaries. */
	public static final String EXTENSION_POINT = "com.humanfactor.emf.bindery.engine.xmi.partitioning";

	private static XmiPartitioning instance;

	/** Content type to its boundaries, each resolved when first asked for. */
	private final Map<String, List<Supplier<EReference>>> boundaries = new LinkedHashMap<>();

	/** @return the shared registry, which in Eclipse holds the extension point's boundaries */
	public static synchronized XmiPartitioning getDefault() {
		if (instance == null) {
			instance = new XmiPartitioning();
			if (EMFPlugin.IS_ECLIPSE_RUNNING) {
				PartitioningExtensionReader.readInto(instance);
			}
		}
		return instance;
	}

	/**
	 * Adds partition boundaries for a content type.
	 *
	 * @param contentType the nsURI, with its version, of the documents' root EPackage (SPI-08)
	 * @param references  containment references, generated with {@code containmentProxies="true"}
	 * @throws IllegalArgumentException if a reference is not a containment
	 */
	public void register(String contentType, EReference... references) {
		for (EReference reference : references) {
			if (!reference.isContainment()) {
				throw new IllegalArgumentException(reference.getEContainingClass().getName() + "." + reference.getName()
						+ " is not a containment reference, so it cannot be a partition boundary");
			}
			register(contentType, () -> reference);
		}
	}

	/** Adds a boundary that is resolved when first needed, as the extension point does. */
	synchronized void register(String contentType, Supplier<EReference> reference) {
		boundaries.computeIfAbsent(contentType, key -> new ArrayList<>()).add(reference);
	}

	/** @return whether documents of {@code contentType} are written partitioned */
	public synchronized boolean isPartitioned(String contentType) {
		return contentType != null && boundaries.containsKey(contentType);
	}

	/** @return the content types that have boundaries */
	public synchronized List<String> getContentTypes() {
		return List.copyOf(boundaries.keySet());
	}

	/**
	 * @return the boundaries of {@code contentType}, empty if it has none
	 * @throws IllegalStateException if a contributed boundary names a class or reference that does not exist
	 */
	public synchronized List<EReference> getBoundaries(String contentType) {
		List<EReference> resolved = new ArrayList<>();
		for (Supplier<EReference> reference : boundaries.getOrDefault(contentType, List.of())) {
			resolved.add(reference.get());
		}
		return resolved;
	}
}
