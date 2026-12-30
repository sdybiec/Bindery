/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.tests;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.LinkedDocumentsContract;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/** The question about linked documents (DIR-05) on EMFStore, whose projects hold documents in folders. */
class EmfStoreLinkedDocumentsTest extends LinkedDocumentsContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private static TestServer server;

	@BeforeAll
	static void startServer() throws Exception {
		server = TestServer.start();
		TestServer.deleteLocalCopies(); // those of other tests, whose metamodels may be gone
	}

	@AfterEach
	void removeCopies() throws Exception {
		TestServer.deleteLocalCopies();
	}

	@Override
	protected EDocumentEngines connect() throws Exception {
		server.newUser();
		EDocumentEngines engines = new EDocumentEngines();
		EmfStoreDocumentEngine engine = new EmfStoreDocumentEngine(() -> engines);
		engine.setPollInterval(Duration.ZERO);
		engines.register(engine, "emfstore");
		engines.register(new XmiDocumentEngine(() -> engines), "file");
		return engines;
	}

	@Override
	protected void disconnect(EDocumentEngines engines) {
		((EmfStoreDocumentEngine) engines.findEngine("emfstore").orElseThrow()).dispose();
	}

	@Override
	protected Map<String, Object> options() {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	/** In an existing project, so that the documents that are added have an address before the project has. */
	@Override
	protected URI newUri() {
		try {
			return server.newProject("Linked " + COUNT.incrementAndGet())
					.appendSegments(new String[] { "sales", "Orders" });
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}
}
