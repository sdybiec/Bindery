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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;

/** SPI-02: the URI scheme picks the engine; EDOC-104 and EDOC-102 when it can't. */
class EDocumentEnginesTest {

	@Test
	void spi02_schemePicksTheEngine() throws EDocumentException {
		EDocumentEngines registry = new EDocumentEngines();
		FakeEngine xmi = new FakeEngine("xmi", "XMI");
		registry.register(xmi, "file", "platform");

		assertSame(xmi, registry.getEngine(URI.createURI("file:/models/Orders.xmi")));
		assertSame(xmi, registry.getEngine(URI.createPlatformResourceURI("/project/Orders.xmi", true)));
		assertSame(xmi, registry.getEngine(URI.createURI("FILE:/models/Orders.xmi")));
	}

	@Test
	void edoc104_noEngineForScheme() {
		EDocumentEngines registry = new EDocumentEngines();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> registry.getEngine(URI.createURI("cdo://repo/orders")));
		assertSame(EDocumentError.NO_ENGINE_FOR_SCHEME, e.getError());
		assertEquals("No persistence engine is configured for cdo addresses.", e.getMessage());
	}

	@Test
	void edoc102_engineRejectsTheAddress() {
		EDocumentEngines registry = new EDocumentEngines();
		registry.register(new FakeEngine("xmi", "XMI"), "platform");
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> registry.getEngine(URI.createPlatformPluginURI("/bundle/Orders.xmi", true)));
		assertSame(EDocumentError.INVALID_URI, e.getError());
		assertEquals("Orders is not a valid XMI document address.", e.getMessage());
		assertEquals("xmi", e.getDiagnostic().getEngineId());
	}

	@Test
	void spi02_aSchemeHasOneEngine() {
		EDocumentEngines registry = new EDocumentEngines();
		registry.register(new FakeEngine("xmi", "XMI"), "file");
		assertThrows(IllegalStateException.class, () -> registry.register(new FakeEngine("other", "Other"), "file"));
	}

	@Test
	void lazyEngineIsCreatedOnceForAllItsSchemes() throws EDocumentException {
		EDocumentEngines registry = new EDocumentEngines();
		AtomicInteger created = new AtomicInteger();
		registry.register(() -> {
			created.incrementAndGet();
			return new FakeEngine("xmi", "XMI");
		}, "file", "platform");

		assertEquals(0, created.get());
		EDocumentEngine fromFile = registry.getEngine(URI.createURI("file:/a.xmi"));
		EDocumentEngine fromPlatform = registry.getEngine(URI.createPlatformResourceURI("/p/a.xmi", true));
		assertSame(fromFile, fromPlatform);
		assertEquals(1, created.get());
		assertTrue(registry.getSchemes().containsAll(java.util.List.of("file", "platform")));
	}

	/** Accepts any URI except platform:/plugin, like the XMI engine. */
	private record FakeEngine(String id, String name) implements EDocumentEngine {

		@Override
		public String getId() {
			return id;
		}

		@Override
		public String getName() {
			return name;
		}

		@Override
		public boolean canHandle(URI uri) {
			return !uri.isPlatformPlugin();
		}

		@Override
		public EDocumentNamespace getNamespace() {
			throw new UnsupportedOperationException();
		}

		@Override
		public EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor) {
			throw new UnsupportedOperationException();
		}

		@Override
		public EDocument open(URI uri, Map<String, ?> options, Monitor monitor) {
			throw new UnsupportedOperationException();
		}
	}
}
