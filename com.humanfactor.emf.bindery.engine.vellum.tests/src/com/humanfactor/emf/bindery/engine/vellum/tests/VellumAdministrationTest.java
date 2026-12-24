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

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.AdministrationContract;
import com.humanfactor.emf.bindery.core.tests.contract.ContractModel;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.repository.launch.ServerLauncher;
import com.humanfactor.emf.repository.security.Role;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;

/** The administration contract on Vellum, with a server in this Java runtime that asks for a sign-in. */
class VellumAdministrationTest extends AdministrationContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private static ServerLauncher.Node server;

	@TempDir
	Path folder;

	private final Map<EDocumentEngine, Path> workspaces = new HashMap<>();

	@BeforeAll
	static void startServer() throws Exception {
		server = ServerLauncher.launch(new ServerLauncher.Config(0, 0, -1, null, null, null,
				Map.of("admin", "admin", OWNER, OWNER, WRITER, WRITER), Set.of("admin", OWNER, WRITER),
				ServerLauncher.Config.Auth.memory(), null, null, 5, 4, null, null, null, null, null, null, 10,
				ServerLauncher.Config.Tuning.none()));
	}

	@AfterAll
	static void stopServer() throws Exception {
		if (server != null) {
			server.close();
		}
	}

	private static String host() {
		return "localhost:" + server.repositoryPort();
	}

	@Override
	protected EDocumentEngine connect(String account) {
		EDocumentEngines engines = new EDocumentEngines();
		Path workspace = folder.resolve("client" + workspaces.size());
		VellumDocumentEngine engine = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> workspace);
		engines.register(engine, "vellum");
		workspaces.put(engine, workspace);
		return engine;
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((VellumDocumentEngine) engine).dispose();
	}

	@Override
	protected Map<String, Object> options(String account) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(account,
						account.toCharArray()));
	}

	@Override
	protected URI newUri() {
		return uri("administration-" + COUNT.incrementAndGet());
	}

	private static URI uri(String project) {
		return URI.createURI("vellum://" + host() + "/" + project + "/" + project);
	}

	@Override
	protected URI container() {
		return URI.createURI("vellum://" + host());
	}

	@Override
	protected URI missing() {
		return uri("missing");
	}

	@Override
	protected URI unreachable() {
		return URI.createURI("vellum://localhost:1/gone/gone");
	}

	@Override
	protected void admitWriter(URI uri) {
		RepositoryHttpClient owner = new RepositoryHttpClient(java.net.URI.create("http://" + host()),
				HttpClient.newHttpClient()).withRequestTimeout(Duration.ofSeconds(30));
		owner.login(OWNER, OWNER);
		owner.grantRole(uri.segment(0), WRITER, Role.WRITER);
	}

	@Override
	protected boolean hasAdministrators() {
		return true;
	}

	@Override
	protected boolean hasLocalCopies() {
		return true;
	}

	@Override
	protected String lastChangedBy() {
		return OWNER;
	}

	@Override
	protected String metamodel() {
		return ContractModel.NS_URI;
	}

	@Override
	protected boolean hasLocalCopy(EDocumentEngine engine, URI uri) throws Exception {
		Path workspace = workspaces.get(engine);
		if (!Files.isDirectory(workspace)) {
			return false;
		}
		try (Stream<Path> files = Files.walk(workspace)) {
			return files.anyMatch(file -> file.endsWith("model.xmi")
					&& file.getParent().getFileName().toString().equals(uri.segment(0)));
		}
	}

	@Override
	protected void commit(EDocument document) throws Exception {
		((VellumDocument) document).commit(null, null);
	}
}
