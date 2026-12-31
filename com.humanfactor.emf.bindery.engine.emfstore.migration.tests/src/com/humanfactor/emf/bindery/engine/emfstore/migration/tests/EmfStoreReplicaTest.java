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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.emfstore.migration.cambium.CambiumUpgraders;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentReplicaChange;
import com.humanfactor.emf.bindery.core.EDocumentReplicaListener;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.ContentTypeStatus;
import com.humanfactor.emf.upgrade.IModelUpgrader;

/** Replicas of documents under another metamodel version than the application's (REP-01, SPI-05). */
class EmfStoreReplicaTest {

	private static final String NEWER = TrackerEvolution.HOST + "Tracker/3.0.0";

	private static TestServer server;
	private static TrackerEvolution tracker;
	private static TrackerEvolution.Version old;
	private static TrackerEvolution.Version current;

	private final List<EmfStoreDocumentEngine> engines = new ArrayList<>();
	private final List<EDocumentReplicaChange> changes = new CopyOnWriteArrayList<>();
	private final Map<String, Object> options = Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
			(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(TestServer.SUPER_USER,
					TestServer.SUPER_PASSWORD.toCharArray()),
			EDocumentReplicas.OPTION_UPDATE_DELAY, Duration.ofMillis(50));

	@BeforeAll
	static void startServer() throws Exception {
		tracker = TrackerEvolution.get();
		CambiumUpgraders.getDefault().register(tracker.upgrader());
		server = TestServer.start();
		old = tracker.version(TrackerEvolution.OLD);
		current = tracker.version(TrackerEvolution.NEW);
	}

	@AfterEach
	void close() {
		engines.forEach(EmfStoreDocumentEngine::dispose);
	}

	@Test
	void edoc202_anOlderDocumentIsNotUpgraded() throws Exception {
		URI uri = share(old, "Old", "One");

		EDocumentException e = assertThrows(EDocumentException.class, () -> open(engine(tracker.upgrader()), uri));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError(), e.getMessage());
		assertEquals("1.0.0", e.getDiagnostic().getValues().get("from"));
		assertEquals("2.0.0", e.getDiagnostic().getValues().get("to"));
	}

	@Test
	void rep01_aDocumentOfTheApplicationsOwnVersion() throws Exception {
		EDocumentReplica replica = open(engine(tracker.upgrader()), share(current, "Current", "One"));

		assertEquals(List.of("Committed"), replica.<List<Object>, RuntimeException>read(
				model -> current.titlesOf(model.getRoot())));
	}

	@Test
	void edoc204_aNewerDocument() throws Exception {
		EPackage newer = EcoreUtil.copy(current.board().getEPackage());
		newer.setNsURI(NEWER);
		new XMIResourceImpl(URI.createURI(NEWER)).getContents().add(newer); // written by namespace, as a generated one is
		EPackage.Registry.INSTANCE.put(NEWER, newer);
		try {
			URI uri = share(versionOf(newer), "Newer", "One");
			assertNewer(assertThrows(EDocumentException.class, () -> open(engine(tracker.upgrader()), uri)));
			// an older application usually doesn't have the newer package at all
			EPackage.Registry.INSTANCE.remove(NEWER);
			assertNewer(assertThrows(EDocumentException.class, () -> open(engine(tracker.upgrader()), uri)));
			EDocumentException e = assertThrows(EDocumentException.class, () -> open(engine(null), uri));
			assertEquals(EDocumentError.UNKNOWN_CONTENT_TYPE, e.getError(), e.getMessage());
			assertEquals(NEWER, e.getDiagnostic().getValues().get("nsUri"));
		} finally {
			// other tests of this server load every project
			EPackage.Registry.INSTANCE.put(NEWER, newer);
		}
	}

	private static void assertNewer(EDocumentException e) {
		assertEquals(EDocumentError.NEWER_VERSION, e.getError(), e.getMessage());
		assertEquals("3.0.0", e.getDiagnostic().getValues().get("version"));
	}

	@Test
	void edoc204_aRunningReplicaKeepsItsLastVersion() throws Exception {
		URI uri = share(old, "Upgraded while following", "One", "Two");
		EmfStoreDocumentEngine olderApplication = engine(upgraderOfAnOlderApplication());
		EDocumentReplica replica = open(olderApplication, uri);

		server.migrate();

		long deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
		while (replica.getProblem() == null || replica.getProblem().getError() != EDocumentError.NEWER_VERSION) {
			assertTrue(System.nanoTime() < deadline, () -> "the problem is " + replica.getProblem());
			Thread.sleep(100);
		}
		assertEquals("2.0.0", replica.getProblem().getDiagnostic().getValues().get("version"));
		assertEquals(List.of("Committed", "Two"), replica.<List<Object>, RuntimeException>read(
				model -> old.titlesOf(model.getRoot())));
		assertEquals(List.of(), changes);
		assertEquals(EDocumentError.NEWER_VERSION,
				assertThrows(EDocumentException.class, () -> open(olderApplication, uri)).getError());
	}

	/** The migrator that upgrades projects on the server also upgrades a saved replica, if the application has it. */
	@Test
	void rep05_aFolderOfAnOlderVersionIsUpgraded(@TempDir Path folder) throws Exception {
		URI uri = share(old, "Saved", "One", "Two");
		Map<String, Object> saved = new HashMap<>(options);
		saved.put(EDocumentReplicas.OPTION_FOLDER, folder.toFile());
		engine(upgraderOfAnOlderApplication()).getReplicas().open(uri, saved, null, null).close();

		// the application is updated before the server
		EDocumentReplica replica = engine(tracker.upgrader()).getReplicas().open(uri, saved, null, null);

		assertEquals(List.of("Committed", "Two"), currentTitles(replica));
		EDocumentException e = assertThrows(EDocumentException.class, () -> replica.refresh(null));
		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError(), e.getMessage());
		assertEquals(EDocumentError.UPGRADE_NEEDED, replica.getProblem().getError());
		assertEquals(List.of("Committed", "Two"), currentTitles(replica));

		server.migrate();
		replica.refresh(null);

		assertNull(replica.getProblem());
		assertEquals(List.of("Committed", "Two"), currentTitles(replica));
	}

	private static List<Object> currentTitles(EDocumentReplica replica) {
		return replica.<List<Object>, RuntimeException>read(model -> current.titlesOf(model.getRoot()));
	}

	/** An upgrader that knows the tracker up to 1.0.0, and that 2.0.0 is newer. */
	private static IModelUpgrader upgraderOfAnOlderApplication() {
		IModelUpgrader upgrader = tracker.upgrader();
		return (IModelUpgrader) Proxy.newProxyInstance(EmfStoreReplicaTest.class.getClassLoader(),
				new Class<?>[] { IModelUpgrader.class }, (proxy, method, arguments) -> {
					if ("classify".equals(method.getName())) {
						return TrackerEvolution.NEW.equals(arguments[0]) ? ContentTypeStatus.NEWER
								: ContentTypeStatus.CURRENT;
					}
					try {
						return method.invoke(upgrader, arguments);
					} catch (InvocationTargetException e) {
						throw e.getCause();
					}
				});
	}

	// --- Helpers ---

	private EmfStoreDocumentEngine engine(IModelUpgrader upgrader) {
		XmiUpgrading upgrading = new XmiUpgrading();
		if (upgrader != null) {
			upgrading.register(upgrader);
		}
		EmfStoreDocumentEngine engine = new EmfStoreDocumentEngine(EDocumentEngines::getDefault, () -> upgrading);
		engine.setPollInterval(Duration.ZERO);
		engines.add(engine);
		return engine;
	}

	private EDocumentReplica open(EmfStoreDocumentEngine engine, URI uri) throws EDocumentException {
		return engine.getReplicas().open(uri, options, new EDocumentReplicaListener() {
			@Override
			public void changed(EDocumentReplica replica, EDocumentReplicaChange change) {
				changes.add(change);
			}
		}, null);
	}

	private static TrackerEvolution.Version versionOf(EPackage ePackage) {
		EClass board = (EClass) ePackage.getEClassifiers().get(0);
		EClass issue = (EClass) ePackage.getEClassifiers().get(1);
		return new TrackerEvolution.Version(board,
				(EAttribute) board.getEStructuralFeature("name"),
				(EReference) board.getEStructuralFeature("issues"), issue,
				(EAttribute) issue.getEStructuralFeature("name"), null);
	}

	/** @return the address of a new project at {@code version}, with a second commit */
	private URI share(TrackerEvolution.Version version, String name, String... titles) throws Exception {
		EmfStoreDocument document = (EmfStoreDocument) engine(null).create(
				server.uri().appendSegment("new").appendSegment(name), version.newBoard(name, titles), options, null);
		document.getEditingDomain().getCommandStack().execute(SetCommand.create(document.getEditingDomain(),
				version.issuesOf(document.getRoot()).get(0), version.title(), "Committed"));
		document.commit(options, null);
		URI uri = document.getURI();
		document.close(EDocument.UnsavedChanges.DISCARD, options, null);
		return uri;
	}
}
