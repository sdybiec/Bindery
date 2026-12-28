/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.migration.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.emfstore.client.ESReplica;
import org.eclipse.emf.emfstore.client.ESReplicaChange;
import org.eclipse.emf.emfstore.client.ESReplicaListener;
import org.eclipse.emf.emfstore.client.ESReplicaOptions;
import org.eclipse.emf.emfstore.migration.cambium.CambiumUpgraders;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.exceptions.ESPackageNotAcceptedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/** What EMFStore's replica does when a project's metamodel changes (08-replicas.md, What the prototypes found). */
class EmfStoreReplicaPrototypeTest {

	private static TestServer server;
	private static TrackerEvolution.Version old;
	private static TrackerEvolution.Version current;

	private EmfStoreDocumentEngine engine;
	private Map<String, Object> options;
	private Predicate<EPackage> accepted;
	private final List<ESReplica> replicas = new ArrayList<>();
	private final List<ESReplicaChange> changes = new CopyOnWriteArrayList<>();

	@BeforeAll
	static void startServer() throws Exception {
		TrackerEvolution tracker = TrackerEvolution.get();
		CambiumUpgraders.getDefault().register(tracker.upgrader());
		server = TestServer.start();
		old = tracker.version(TrackerEvolution.OLD);
		current = tracker.version(TrackerEvolution.NEW);
	}

	@BeforeEach
	void createEngine() {
		engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(Duration.ZERO);
		options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	@AfterEach
	void close() {
		replicas.forEach(ESReplica::close);
		engine.dispose();
	}

	@Test
	void anOlderProjectOpensAsItIs() throws Exception {
		ESReplica replica = open(share("Old", "One"));

		assertEquals(TrackerEvolution.OLD, metamodel(replica), "EMFStore doesn't compare metamodel versions");
	}

	@Test
	void aRunningReplicaMovesToTheNewMetamodelByItself() throws Exception {
		ESReplica replica = open(share("Upgraded while following", "One", "Two"));
		Map<String, String> before = ids(replica);
		int version = replica.getVersion().getIdentifier();

		server.migrate();

		for (int i = 0; i < 120 && changes.isEmpty(); i++) {
			Thread.sleep(500);
		}
		assertEquals(TrackerEvolution.NEW, metamodel(replica), "so it doesn't keep the last version it had");
		assertEquals(1, changes.size());
		assertTrue(changes.get(0).isReloaded());
		assertEquals(version, replica.getVersion().getIdentifier(), "the upgrade is no version of its own");
		assertNull(replica.getProblem());
		assertEquals(before, ids(replica), "every element keeps its ID");
	}

	/** Metamodel versions (SPI-05) in 08-replicas.md: a running replica keeps the last version it understood. */
	@Test
	void aRunningReplicaKeepsItsVersionIfTheNewMetamodelIsNotAccepted() throws Exception {
		accepted = ePackage -> !TrackerEvolution.NEW.equals(ePackage.getNsURI());
		String id = share("Upgraded, not accepted", "One", "Two");
		ESReplica replica = open(id);
		Map<String, String> before = ids(replica);

		server.migrate();

		for (int i = 0; i < 120 && replica.getProblem() == null; i++) {
			Thread.sleep(500);
		}
		assertNotAccepted(replica.getProblem());
		assertEquals(TrackerEvolution.OLD, metamodel(replica));
		assertEquals(before, ids(replica));
		assertEquals(List.of(), changes);
		assertNotAccepted(assertThrows(ESException.class, () -> open(id)));
	}

	private static void assertNotAccepted(ESException problem) {
		assertEquals(Set.of(TrackerEvolution.NEW),
				assertInstanceOf(ESPackageNotAcceptedException.class, problem).getNsURIs());
	}

	@Test
	void aMetamodelTheApplicationDoesNotHaveFailsOpenWithAnESException() throws Exception {
		String id = share("Upgraded, not installed", "One");
		server.migrate();
		open(id); // the server, in this JVM, has loaded the project now
		// Written by its namespace URI, as a generated package is, rather than by the file the test keeps it in.
		Resource ecore = current.board().getEPackage().eResource();
		URI file = ecore.getURI();
		ecore.setURI(URI.createURI(TrackerEvolution.NEW));
		Object installed = EPackage.Registry.INSTANCE.remove(TrackerEvolution.NEW);
		try {
			assertThrows(ESException.class, () -> open(id));
		} finally {
			EPackage.Registry.INSTANCE.put(TrackerEvolution.NEW, installed);
			ecore.setURI(file);
		}
	}

	private static String metamodel(ESReplica replica) {
		return replica.read(model -> model.getModelElements().get(0).eClass().getEPackage().getNsURI());
	}

	private static Map<String, String> ids(ESReplica replica) {
		return replica.read(model -> {
			Map<String, String> ids = new TreeMap<>();
			model.getAllModelElements().forEach(e -> ids.put(model.getModelElementId(e).getId(),
					String.valueOf(e.eGet(e.eClass().getEStructuralFeatures().get(0)))));
			return ids;
		});
	}

	private ESReplica open(String id) throws Exception {
		ESReplica replica = server.server().openReplica(id, TestServer.SUPER_USER, TestServer.SUPER_PASSWORD,
				new ESReplicaOptions().setCollectMs(50).setAcceptedPackages(accepted)
						.setListener(new ESReplicaListener() {
							@Override
							public void changed(ESReplica changed, ESReplicaChange change) {
								changes.add(change);
							}
						}),
				null);
		replicas.add(replica);
		return replica;
	}

	/** @return the ID of a new project at the old version, with a second version */
	private String share(String name, String... titles) throws Exception {
		EmfStoreDocument document = (EmfStoreDocument) engine
				.create(server.uri().appendSegment("new").appendSegment(name), old.newBoard(name, titles), options, null);
		document.getEditingDomain().getCommandStack().execute(SetCommand.create(document.getEditingDomain(),
				old.issuesOf(document.getRoot()).get(0), old.title(), "Committed"));
		document.commit(options, null);
		URI uri = document.getURI();
		document.close(EDocument.UnsavedChanges.DISCARD, options, null);
		return uri.segment(0);
	}
}
