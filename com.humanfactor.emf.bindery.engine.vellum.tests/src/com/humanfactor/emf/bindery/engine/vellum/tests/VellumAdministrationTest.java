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

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.tracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAdministration.Role;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.tests.contract.AdministrationContract;
import com.humanfactor.emf.bindery.core.tests.contract.ContractModel;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.repository.launch.ServerLauncher;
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
		owner.grantRole(uri.segment(0), WRITER,
				com.humanfactor.emf.repository.security.Role.WRITER);
	}

	@Override
	protected boolean hasAdministrators() {
		return true;
	}

	@Override
	protected boolean hasAccess() {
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

	/** Vellum's server doesn't check the name. The grant is of use once such a user signs in. */
	@Test
	void adm03_aNameTheServerDoesNotKnowIsAccepted() throws Exception {
		EDocumentEngine engine = connect(OWNER);
		try {
			URI uri = newUri();
			engine.create(uri, tracker("One"), options(OWNER), null).close(UnsavedChanges.DISCARD, null, null);
			String name = "zo\u00eb+%41?@example.org";
			engine.getAdministration().grant(uri, name, Role.READER, options(OWNER), null);
			assertEquals(Role.READER, engine.getAdministration().getAccess(uri, options(OWNER), null).get(name));
			engine.getAdministration().revoke(uri, name, options(OWNER), null);
			assertEquals(Map.of(OWNER, Role.ADMINISTRATOR),
					engine.getAdministration().getAccess(uri, options(OWNER), null));
		} finally {
			disconnect(engine);
		}
	}

	/** Vellum's client would send another name, and the change would be made for that one. */
	@Test
	void adm03_aRoleReachesAUserWhoseNameHasASpace() throws Exception {
		EDocumentEngine engine = connect(OWNER);
		try {
			URI uri = newUri();
			engine.create(uri, tracker("One"), options(OWNER), null).close(UnsavedChanges.DISCARD, null, null);
			engine.getAdministration().grant(uri, "Zo\u00eb Example", Role.READER, options(OWNER), null);
			assertEquals(Map.of(OWNER, Role.ADMINISTRATOR, "Zo\u00eb Example", Role.READER),
					engine.getAdministration().getAccess(uri, options(OWNER), null));
			engine.getAdministration().revoke(uri, "Zo\u00eb Example", options(OWNER), null);
			assertEquals(Map.of(OWNER, Role.ADMINISTRATOR),
					engine.getAdministration().getAccess(uri, options(OWNER), null));
		} finally {
			disconnect(engine);
		}
	}

	@Test
	void edoc506_aNameVellumCannotSendIsRefused() throws Exception {
		EDocumentEngine engine = connect(OWNER);
		try {
			URI uri = newUri();
			engine.create(uri, tracker("One"), options(OWNER), null).close(UnsavedChanges.DISCARD, null, null);
			for (String name : List.of("a/b", "..")) {
				for (Executable call : List.<Executable>of(
						() -> engine.getAdministration().grant(uri, name, Role.READER, options(OWNER), null),
						() -> engine.getAdministration().revoke(uri, name, options(OWNER), null))) {
					EDocumentException e = assertThrows(EDocumentException.class, call);
					assertEquals(EDocumentError.ACCESS_NOT_CHANGED, e.getError(), e.getMessage());
					assertTrue(e.getMessage().startsWith(name + "'s access to "), e.getMessage());
				}
			}
			assertEquals(Map.of(OWNER, Role.ADMINISTRATOR),
					engine.getAdministration().getAccess(uri, options(OWNER), null));
		} finally {
			disconnect(engine);
		}
	}
}
