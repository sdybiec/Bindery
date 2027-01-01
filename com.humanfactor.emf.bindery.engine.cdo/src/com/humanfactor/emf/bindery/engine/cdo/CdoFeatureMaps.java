/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.cdo.common.model.EMFUtil;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.FeatureMapUtil;

import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;

/**
 * Refuses elements CDO can't store (EDOC-408): those whose class has a stored feature map. CDO dropped feature maps in
 * version 4.5, and its server refuses such an element even if the feature map is empty. It takes the rest of a
 * metamodel that has such a class.
 */
final class CdoFeatureMaps {

	private CdoFeatureMaps() {
	}

	/** Checks {@code root} and everything it contains, before any of it is added to a transaction. */
	static void check(CdoDocumentEngine engine, URI uri, EObject root) throws EDocumentException {
		check(engine, uri, List.of(root).iterator());
		check(engine, uri, EcoreUtil.getAllProperContents(root, false));
	}

	/** Checks the elements themselves, not what they contain. */
	static void check(CdoDocumentEngine engine, URI uri, Iterator<? extends EObject> elements)
			throws EDocumentException {
		Set<EClass> checked = new HashSet<>();
		while (elements.hasNext()) {
			EClass type = elements.next().eClass();
			if (checked.add(type)) {
				for (EStructuralFeature feature : type.getEAllStructuralFeatures()) {
					if (FeatureMapUtil.isFeatureMap(feature) && EMFUtil.isPersistent(feature)) {
						throw engine.diagnostic(EDocumentError.MODEL_NOT_SUPPORTED, uri)
								.value("engine", engine.getName())
								.value("feature", feature.getEContainingClass().getName() + "." + feature.getName())
								.toException();
					}
				}
			}
		}
	}
}
