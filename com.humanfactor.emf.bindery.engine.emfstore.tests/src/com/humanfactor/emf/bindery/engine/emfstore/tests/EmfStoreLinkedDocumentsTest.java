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

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.internal.client.model.ESWorkspaceProviderImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.LinkedDocumentsContract;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/** The question about linked documents (DIR-05) on EMFStore, where a project holds one document. */
class EmfStoreLinkedDocumentsTest extends LinkedDocumentsContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private static TestServer server;

	@BeforeAll
	static void startServer() throws Exception {
		server = TestServer.start();
	}

	@AfterEach
	void removeCopies() throws Exception {
		for (ESLocalProject local : ESWorkspaceProviderImpl.getInstance().getWorkspace().getLocalProjects()) {
			local.delete(new NullProgressMonitor());
		}
	}

	@Override
	protected EDocumentEngines connect() {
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

	@Override
	protected URI newUri() {
		return server.uri().appendSegment("new").appendSegment("Linked " + COUNT.incrementAndGet());
	}

	/** New names a project that has no address yet. */
	@Override
	protected void assertStoredNothing(URI target) throws Exception {
		assertTrue(server.server().getRemoteProjects(server.superUser()).stream()
				.noneMatch(project -> project.getProjectName().equals(URI.decode(target.lastSegment()))));
		assertTrue(ESWorkspaceProviderImpl.getInstance().getWorkspace().getLocalProjects().isEmpty());
	}

	@Override
	protected boolean addsDocuments() {
		return false;
	}
}
