/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocumentNames;

/** Message voice rule 2: documents are named by display name. */
class EDocumentNamesTest {

	@Test
	void dropsFolderAndExtension() {
		assertEquals("Orders", EDocumentNames.displayName(URI.createURI("file:/models/Orders.xmi")));
	}

	@Test
	void decodesTheName() {
		assertEquals("Q3 Orders", EDocumentNames.displayName(URI.createURI("file:/models/Q3%20Orders.xmi")));
	}

	@Test
	void keepsANameWithoutExtension() {
		assertEquals("orders", EDocumentNames.displayName(URI.createURI("cdo://repo/models/orders")));
	}

	@Test
	void keepsALeadingDot() {
		assertEquals(".project", EDocumentNames.displayName(URI.createURI("file:/p/.project")));
	}
}
