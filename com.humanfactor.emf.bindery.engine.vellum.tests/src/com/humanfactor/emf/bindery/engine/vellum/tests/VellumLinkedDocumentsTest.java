/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum.tests;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.LinkedDocumentsContract;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.repository.launch.ServerLauncher;

/** The question about linked documents (DIR-05) on Vellum, where a project holds one document. */
class VellumLinkedDocumentsTest extends LinkedDocumentsContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private static ServerLauncher.Node server;

	@TempDir
	Path folder;

	@BeforeAll
	static void startServer() throws Exception {
		ServerLauncher.Config.Tuning none = ServerLauncher.Config.Tuning.none();
		ServerLauncher.Config.Tuning withBlobs = new ServerLauncher.Config.Tuning(none.rateLimitMax(),
				none.rateLimitWindowMillis(), none.admissionMaxConcurrent(), none.logLevel(), none.tracingSampleRate(),
				none.httpProvider(), none.requestTimeoutMillis(), none.eventsEnabled(), none.presenceEnabled(),
				none.presenceRelay(), none.speculationEnabled(), none.allowedOrigins(), none.uiDir(),
				Files.createTempDirectory("vellum-blobs").toString(), none.region(), none.tenantRegions(),
				none.projectTenants(), none.operations());
		server = ServerLauncher.launch(new ServerLauncher.Config(0, 0, -1, null, null, null, Map.of("admin", "admin"), Set.of("admin"),
				ServerLauncher.Config.Auth.memory(), null, null, 5, 4, null, null, null, null, null, null, 10,
				withBlobs));
	}

	@AfterAll
	static void stopServer() throws Exception {
		if (server != null) {
			server.close();
		}
	}

	@Override
	protected EDocumentEngines connect() throws Exception {
		EDocumentEngines engines = new EDocumentEngines();
		Path workspace = Files.createTempDirectory(folder, "client");
		engines.register(new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> workspace), "vellum");
		engines.register(new XmiDocumentEngine(() -> engines), "file");
		return engines;
	}

	@Override
	protected void disconnect(EDocumentEngines engines) {
		((VellumDocumentEngine) engines.findEngine("vellum").orElseThrow()).dispose();
	}

	@Override
	protected Map<String, Object> options() {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials("admin",
						"admin".toCharArray()));
	}

	@Override
	protected URI newUri() {
		String project = "linked-" + COUNT.incrementAndGet();
		return URI.createURI("vellum://localhost:" + server.repositoryPort() + "/" + project + "/" + project);
	}

	@Override
	protected boolean addsDocuments() {
		return false;
	}
}
