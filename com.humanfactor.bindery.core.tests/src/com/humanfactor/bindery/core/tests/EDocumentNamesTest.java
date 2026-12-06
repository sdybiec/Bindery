package com.humanfactor.bindery.core.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.Test;

import com.humanfactor.bindery.core.EDocumentNames;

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
