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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.ReplicaContract;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.repository.blob.InMemoryBlobStore;
import com.humanfactor.emf.repository.event.InMemoryNotificationTransport;
import com.humanfactor.emf.repository.security.AclAuthorizationStrategy;
import com.humanfactor.emf.repository.security.AuthenticationException;
import com.humanfactor.emf.repository.security.SessionManager;
import com.humanfactor.emf.repository.server.RepositoryService;
import com.humanfactor.emf.repository.server.SecuredRepositoryService;
import com.humanfactor.emf.repository.server.VersioningEngine;
import com.humanfactor.emf.repository.server.persistence.InMemoryPersistenceProvider;
import com.humanfactor.emf.repository.server.persistence.PersistenceProvider;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;
import com.humanfactor.emf.repository.transport.http.server.RepositoryHttpServer;
import com.humanfactor.emf.repository.version.Version;

/** The replica contract on Vellum, with a server in this Java runtime that can stop and start again. */
class VellumReplicaTest extends ReplicaContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private static final Map<String, String> PASSWORDS = new ConcurrentHashMap<>(Map.of(OWNER, OWNER, READER, READER));
	private static final AclAuthorizationStrategy GRANTS = new AclAuthorizationStrategy();

	private static PersistenceProvider store = new InMemoryPersistenceProvider();
	private static SessionManager sessions;
	private static RepositoryHttpServer server;
	private static int port;

	@BeforeAll
	static void up() {
		sessions = new SessionManager(credentials -> {
			if (!credentials.password().equals(PASSWORDS.get(credentials.username()))) {
				throw new AuthenticationException("wrong user name or password");
			}
			return credentials.username();
		});
		InMemoryNotificationTransport events = new InMemoryNotificationTransport();
		server = new RepositoryHttpServer(
				new SecuredRepositoryService(
						new RepositoryService(new VersioningEngine(store)).withNotifications(events), sessions, GRANTS),
				sessions, port).withWorkerThreads(12).withNotifications(events).withBlobStore(new InMemoryBlobStore())
				.start();
		port = server.port();
	}

	@AfterAll
	static void down() {
		server.stop();
	}

	@Override
	protected EDocumentEngine connect(String account) {
		EDocumentEngines engines = new EDocumentEngines();
		Path workspace = folder.resolve("client" + COUNT.incrementAndGet());
		VellumDocumentEngine engine = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> workspace);
		engines.register(engine, "vellum");
		return engine;
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((VellumDocumentEngine) engine).dispose();
	}

	@Override
	protected Map<String, Object> options(String account) {
		return signIn(account, account);
	}

	@Override
	protected Map<String, Object> wrongPassword(String account) {
		return signIn(account, "wrong");
	}

	private static Map<String, Object> signIn(String user, String password) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user,
						password.toCharArray()));
	}

	/** A connector may sign its clients in some other way, and then nobody is asked. */
	@Test
	void sh07_aConnectorThatSignsInNeedsNoProvider() throws Exception {
		EDocumentEngine owner = connect(OWNER);
		VellumDocumentEngine signedIn = new VellumDocumentEngine(EDocumentEngines::new, name -> {
			RepositoryHttpClient client = VellumDocumentEngine.HTTP.connect(name);
			client.login(OWNER, OWNER);
			return client;
		}, () -> folder.resolve("none"));
		try {
			URI uri = newUri();
			owner.create(uri, tracker("One"), options(OWNER), null).close(UnsavedChanges.DISCARD, null, null);

			assertEquals("v0", signedIn.getReplicas().open(uri, null, null, null).getVersion());
		} finally {
			disconnect(owner);
			disconnect(signedIn);
		}
	}

	@Override
	protected URI newUri() {
		return uri("replicated-" + COUNT.incrementAndGet());
	}

	private static URI uri(String project) {
		return container("localhost:" + port).appendSegment(project).appendSegment(project);
	}

	private static URI container(String host) {
		return URI.createURI("vellum://" + host);
	}

	@Override
	protected URI container() {
		return container("localhost:" + port);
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
	protected void stopServer() {
		down();
	}

	@Override
	protected void startServer() {
		up();
	}

	@Override
	protected void endSessions(String account) {
		sessions.revokeUser(account);
	}

	@Override
	protected void changePassword(String account, boolean back) {
		PASSWORDS.put(account, back ? account : "changed");
	}

	/** Starts the server on a store with the project's versions up to {@code version}, as a backup would have them. */
	@Override
	protected AutoCloseable restore(URI uri, String version) {
		String project = uri.segment(0);
		PersistenceProvider current = store;
		PersistenceProvider backup = new InMemoryPersistenceProvider();
		for (Version each : current.versions(project)) {
			if (backup.hasProject(project)) {
				backup.append(project, each);
			} else {
				backup.createProject(project, each);
			}
			backup.setBranchHead(project, each.branch(), each.id());
			if (each.id().value().equals(version)) {
				break;
			}
		}
		current.metamodel(project).ifPresent(nsURI -> backup.setMetamodel(project, nsURI));
		switchTo(backup);
		return () -> switchTo(current);
	}

	private static void switchTo(PersistenceProvider other) {
		down();
		store = other;
		up();
	}

	@Override
	protected void damage(Path folder) throws Exception {
		try (Stream<Path> files = Files.list(folder)) {
			for (Path file : files.filter(each -> each.getFileName().toString().startsWith("model-")).toList()) {
				byte[] bytes = Files.readAllBytes(file);
				bytes[bytes.length / 2] ^= 1;
				Files.write(file, bytes);
			}
		}
	}
}
