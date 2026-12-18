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

import java.lang.System.Logger.Level;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Platform;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;

/**
 * Reads the {@code partitioning} extension point (FS-03) into {@link XmiPartitioning}. Loaded only when
 * Eclipse is running, so standalone use does not need {@code org.eclipse.core.runtime}. Each boundary is
 * resolved through the EPackage registry when it is first needed, so reading the extension point does
 * not load any metamodel.
 */
final class PartitioningExtensionReader {

	private static final System.Logger LOG = System.getLogger(PartitioningExtensionReader.class.getName());

	private PartitioningExtensionReader() {
	}

	static void readInto(XmiPartitioning registry) {
		for (IConfigurationElement contentType : Platform.getExtensionRegistry()
				.getConfigurationElementsFor(XmiPartitioning.EXTENSION_POINT)) {
			if (!"contentType".equals(contentType.getName())) {
				continue;
			}
			String nsUri = contentType.getAttribute("nsURI");
			for (IConfigurationElement boundary : contentType.getChildren("boundary")) {
				String eClass = boundary.getAttribute("eClass");
				String reference = boundary.getAttribute("reference");
				if (nsUri == null || eClass == null || reference == null) {
					LOG.log(Level.ERROR, "A partition boundary from " + contentType.getContributor().getName()
							+ " needs nsURI, eClass and reference");
					continue;
				}
				registry.register(nsUri, () -> resolve(nsUri, eClass, reference));
			}
		}
	}

	private static EReference resolve(String nsUri, String eClass, String reference) {
		EPackage ePackage = EPackage.Registry.INSTANCE.getEPackage(nsUri);
		EClassifier classifier = ePackage == null ? null : ePackage.getEClassifier(eClass);
		EStructuralFeature feature = classifier instanceof EClass c ? c.getEStructuralFeature(reference) : null;
		if (feature instanceof EReference r && r.isContainment()) {
			return r;
		}
		throw new IllegalStateException("Partition boundary " + eClass + "." + reference + " of " + nsUri
				+ " is not a containment reference of an installed metamodel");
	}
}
