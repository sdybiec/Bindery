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

import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.TITLE;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.issues;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.set;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.signedIn;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.repository.api.ModelUpgradedException;
import com.humanfactor.emf.repository.clientkit.emf.LiveEmfProjection;
import com.humanfactor.emf.repository.clientkit.projection.GuardedReplica;
import com.humanfactor.emf.repository.launch.ServerLauncher;
import com.humanfactor.emf.repository.model.Project;
import com.humanfactor.emf.repository.security.Credentials;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;

/**
 * What a replica built from Vellum's client kit does when the project's metamodel changes (08-replicas.md, What the
 * prototypes found).
 */
class VellumReplicaPrototypeTest {

	private static ServerLauncher.Node server;

	@TempDir
	Path dir;

	@BeforeAll
	static void startServer() throws Exception {
		server = ServerLauncher.launch(new ServerLauncher.Config(0, 0, -1, null, null, null, Map.of("admin", "admin"),
				Set.of("admin"), ServerLauncher.Config.Auth.memory(), null, null, 5, 4, null, null, null, null, null,
				null, 10, ServerLauncher.Config.Tuning.none()));
		server.admin().withMigration("tracker-2", new VellumUpgradingTest.ToV2());
	}

	@AfterAll
	static void stopServer() throws Exception {
		server.close();
	}

	@Test
	void itFollowsCommitsAndKeepsItsLastVersionWhenTheProjectIsUpgraded() throws Exception {
		EDocumentEngines engines = new EDocumentEngines();
		VellumDocumentEngine engine = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP,
				() -> dir.resolve("writer"), XmiUpgrading::new);
		try {
			String project = "followed";
			EDocument document = engine.create(
					URI.createURI("vellum://localhost:" + server.repositoryPort() + "/" + project + "/" + project),
					tracker("Orders", "a", "b"), signedIn(), null);
			RepositoryHttpClient client = new RepositoryHttpClient(
					java.net.URI.create("http://localhost:" + server.repositoryPort()), HttpClient.newHttpClient());
			client.login("admin", "admin");
			var checkout = client.checkout(project, "trunk");
			GuardedReplica replica = new GuardedReplica(checkout.project(), checkout.version());
			EPackage metamodel = document.getRoot().eClass().getEPackage();
			LiveEmfProjection live = replica
					.registerNew(state -> new LiveEmfProjection(state, metamodel, checkout.version()));

			set(document, issues(document.getRoot()).get(0), TITLE, "changed");
			((VellumDocument) document).commit(null, null);

			assertTrue(pull(client, project, replica));
			assertEquals(List.of("changed", "b"), titles(replica, live));

			Set<String> before = replica.read(VellumReplicaPrototypeTest::ids);
			server.admin().migrate(server.sessions().login(new Credentials("admin", "admin")).id(), project, "trunk",
					"tracker-2");

			assertThrows(ModelUpgradedException.class, () -> pull(client, project, replica));
			assertEquals(List.of("changed", "b"), titles(replica, live), "readers go on with the last version");
			assertEquals(before, ids(client.checkout(project, "trunk").project()), "every element keeps its ID");
			document.close(EDocument.UnsavedChanges.DISCARD, null, null);
		} finally {
			engine.dispose();
		}
	}

	/** Brings the replica up to date, as Vellum's sample follower does. */
	private static boolean pull(RepositoryHttpClient client, String project, GuardedReplica replica) throws Exception {
		return replica.advance(base -> {
			var span = client.update(project, "trunk", base);
			return span.isUpToDate() ? GuardedReplica.Span.upToDate()
					: new GuardedReplica.Span(span.head(), span.operations());
		});
	}

	private static List<Object> titles(GuardedReplica replica, LiveEmfProjection live) {
		EObject root = replica.readProjection(live).getContents().get(0);
		return issues(root).stream().map(issue -> issue.eGet(TITLE)).toList();
	}

	private static Set<String> ids(Project project) {
		Set<String> ids = new TreeSet<>();
		project.elementIds().forEach(id -> ids.add(id.toString()));
		return ids;
	}
}
