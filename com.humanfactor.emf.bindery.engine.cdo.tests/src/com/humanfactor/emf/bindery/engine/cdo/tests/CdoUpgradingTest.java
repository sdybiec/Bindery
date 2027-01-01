/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.net4j.signal.SignalCounter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.IModelUpgrader;
import com.humanfactor.emf.upgrade.MigrationCancelledException;
import com.humanfactor.emf.upgrade.ModelEvolutionException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * Cambium upgrades on Open in the CDO engine (SPI-05, EDOC-202, EDOC-203, EDOC-204), as 02-engines.md, CDO engine,
 * Upgrading, describes them. A fake upgrader stands in for Cambium: tracker 2.0.0 renamed the issue's {@code title}
 * to {@code summary}. Documents at 1.0.0 are written by a client that knows no upgrader.
 */
class CdoUpgradingTest {

	static final String OLD = Tracker.NS_URI;
	static final String NEW = "http://bindery.test/cdo/tracker/2.0.0";
	static final String NEWER = "http://bindery.test/cdo/tracker/3.0.0";
	static final Version V2 = Version.register(NEW, "summary");
	static final Version V3 = Version.register(NEWER, "summary");

	/** A version of the tracker metamodel after 1.0.0: a Tracker with a name and issues, an Issue with a summary. */
	record Version(EClass tracker, EClass issue, EAttribute name, EReference issues, EAttribute summary) {

		static Version register(String nsUri, String summaryName) {
			EcoreFactory f = EcoreFactory.eINSTANCE;
			EPackage pkg = f.createEPackage();
			pkg.setName("tracker");
			pkg.setNsPrefix("tracker");
			pkg.setNsURI(nsUri);
			EClass tracker = f.createEClass();
			tracker.setName("Tracker");
			EClass issue = f.createEClass();
			issue.setName("Issue");
			pkg.getEClassifiers().addAll(List.of(tracker, issue));
			EAttribute name = f.createEAttribute();
			name.setName("name");
			name.setEType(EcorePackage.Literals.ESTRING);
			tracker.getEStructuralFeatures().add(name);
			EReference issues = f.createEReference();
			issues.setName("issues");
			issues.setEType(issue);
			issues.setContainment(true);
			issues.setUpperBound(-1);
			tracker.getEStructuralFeatures().add(issues);
			EAttribute summary = f.createEAttribute();
			summary.setName(summaryName);
			summary.setEType(EcorePackage.Literals.ESTRING);
			issue.getEStructuralFeatures().add(summary);
			CDOUtil.prepareDynamicEPackage(pkg);
			EPackage.Registry.INSTANCE.put(nsUri, pkg);
			return new Version(tracker, issue, name, issues, summary);
		}

		@SuppressWarnings("unchecked")
		List<String> summaries(EObject root) {
			return ((List<EObject>) root.eGet(issues)).stream().map(i -> (String) i.eGet(summary)).toList();
		}

		EObject newTracker(String trackerName, String... summaries) {
			EObject root = tracker.getEPackage().getEFactoryInstance().create(tracker);
			root.eSet(name, trackerName);
			for (String s : summaries) {
				EObject i = issue.getEPackage().getEFactoryInstance().create(issue);
				i.eSet(summary, s);
				@SuppressWarnings("unchecked")
				List<EObject> list = (List<EObject>) root.eGet(issues);
				list.add(i);
			}
			return root;
		}
	}

	/** Upgrades 1.0.0 trackers to 2.0.0 by rewriting the XMI text, as Cambium would for a rename. */
	static final class FakeUpgrader implements IModelUpgrader {
		int upgrades;
		/** Thrown by the next upgrade instead of upgrading, if set. */
		Exception failure;
		Monitor monitor;
		URI uri;

		@Override
		public InputStream upgradeModel(InputStream in, URI uri, String source, String target, Monitor monitor)
				throws IOException, ModelEvolutionException {
			this.uri = uri;
			return upgradeModel(in, source, target, monitor);
		}

		@Override
		public InputStream upgradeModel(InputStream in, String source, String target, Monitor monitor)
				throws IOException, ModelEvolutionException {
			upgrades++;
			this.monitor = monitor;
			assertEquals(OLD, source);
			assertEquals(NEW, target);
			if (failure instanceof ModelEvolutionException e) {
				throw e;
			}
			if (failure instanceof IOException e) {
				throw e;
			}
			String xmi = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			return new ByteArrayInputStream(
					xmi.replace(OLD, NEW).replace(" title=", " summary=").getBytes(StandardCharsets.UTF_8));
		}

		@Override
		public List<EPackage> getEPackages(String contentType) throws ModelEvolutionException {
			return List.of(EPackage.Registry.INSTANCE.getEPackage(contentType));
		}

		@Override
		public boolean needsUpgrade(String contentType) throws ModelEvolutionException {
			if (OLD.equals(contentType)) {
				return true;
			}
			if (NEW.equals(contentType)) {
				return false;
			}
			if (contentType.startsWith("http://bindery.test/cdo/tracker/")) {
				throw new NewerVersionException(contentType, NEW);
			}
			throw new ModelEvolutionException(contentType + " is not in this evolution");
		}

		@Override
		public int getNumberOfUpgradesNeeded(String source, String target) {
			return 1;
		}

		@Override
		public int getUpgradedFileSize() {
			return 0;
		}

		@Override
		public String getMostRecentContentType() {
			return NEW;
		}

		@Override
		public void setResourceSet(ResourceSet resourceSet) {
		}
	}

	CdoTestServer server;
	EDocumentEngines engines;
	/** A client that knows no upgrader, so it writes and reads 1.0.0 as it is. */
	CdoDocumentEngine writer;
	/** A client with Cambium's tracker upgrader. */
	CdoDocumentEngine engine;
	FakeUpgrader upgrader;

	@BeforeEach
	void setUp() {
		server = new CdoTestServer("repo");
		engines = new EDocumentEngines();
		writer = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM, XmiUpgrading::new);
		upgrader = new FakeUpgrader();
		XmiUpgrading upgrading = new XmiUpgrading();
		upgrading.register(upgrader);
		engine = new CdoDocumentEngine(() -> engines, CdoTestServer.JVM, () -> upgrading);
		engines.register(engine, "cdo");
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		writer.dispose();
		server.close();
	}

	static Map<String, Object> answering(Decision decision, List<EDocumentDiagnostic> asked) {
		return Map.of(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			asked.add(warning);
			return decision;
		});
	}

	/** Writes a 1.0.0 tracker with an issue per title, as a client without the upgrader would. */
	URI writeOld(String path, String... titles) throws EDocumentException {
		URI uri = server.uri("repo/" + path);
		writer.create(uri, Tracker.newTracker("Orders", titles), null, null)
				.close(EDocument.UnsavedChanges.DISCARD, null, null);
		return uri;
	}

	/** @return the content type and titles or summaries stored at {@code uri}, as the writer reads them now */
	String stored(URI uri) throws EDocumentException {
		EDocument doc = writer.open(uri, null, null);
		try {
			EObject root = doc.getRoot();
			String contentType = doc.getContentType();
			return contentType.equals(OLD) ? OLD + " " + Tracker.titles(root) : contentType + " " + V2.summaries(root);
		} finally {
			doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		}
	}

	@Test
	void spi05_currentDocumentOpensWithoutAsking() throws Exception {
		URI uri = server.uri("repo/Current.tracker");
		engine.create(uri, V2.newTracker("Orders", "One"), null, null).close(EDocument.UnsavedChanges.DISCARD,
				null, null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, answering(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty());
		assertEquals(0, upgrader.upgrades);
		assertFalse(doc.isSaveNeeded());
		assertFalse(doc.isUpgradeNeeded());
		assertEquals(List.of("One"), V2.summaries(doc.getRoot()));
	}

	@Test
	void edoc202_oldDocumentAsksAndCancelFailsOpen() throws Exception {
		URI uri = writeOld("Orders.tracker", "One");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CANCEL, asked), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals(1, asked.size());
		assertEquals("1.0.0", asked.get(0).getValues().get("from"));
		assertEquals("2.0.0", asked.get(0).getValues().get("to"));
		assertEquals(0, upgrader.upgrades, "Cambium runs only after the user agrees");
		assertEquals(OLD + " [One]", stored(uri));
		// Cancelled, so not open: a later Open asks again.
		assertThrows(EDocumentException.class, () -> engine.open(uri, null, null));
	}

	@Test
	void spi05_continueUpgradesInTheTransactionAndSaveCommitsTheNewVersion() throws Exception {
		URI uri = writeOld("Orders.tracker", "One", "Two");
		Monitor monitor = new BasicMonitor();
		Map<String, Object> options = new HashMap<>(answering(Decision.CONTINUE, new ArrayList<>()));

		EDocument doc = engine.open(uri, options, monitor);

		assertEquals(1, upgrader.upgrades);
		assertSame(monitor, upgrader.monitor, "Cambium reports progress to Open's monitor");
		assertEquals(uri, upgrader.uri, "Cambium reads the document under its own URI");
		assertEquals(NEW, doc.getContentType());
		assertEquals("Orders", doc.getRoot().eGet(V2.name()));
		assertEquals(List.of("One", "Two"), V2.summaries(doc.getRoot()));
		assertTrue(doc.isSaveNeeded(), "the upgrade is a change Save commits");
		assertTrue(doc.isUpgradeNeeded());
		assertEquals(OLD + " [One, Two]", stored(uri), "nothing is committed until Save");

		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertFalse(doc.isUpgradeNeeded());
		assertEquals(NEW + " [One, Two]", stored(uri), "the commit replaced the old objects");
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertFalse(doc.isUpgradeNeeded(), "closed");
		EDocument again = engine.open(uri, answering(Decision.CANCEL, new ArrayList<>()), null);
		assertFalse(again.isUpgradeNeeded());
		assertEquals(1, upgrader.upgrades);
	}

	/** An upgrade that wasn't saved before a crash comes back with the edits made since (EDOC-409). */
	@Test
	void edoc409_anUnsavedUpgradeIsRestoredWithoutUpgradingAgain(@TempDir Path temp) throws Exception {
		URI uri = writeOld("Orders.tracker", "One", "Two");
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		Map<String, Object> options = new HashMap<>(answering(Decision.CONTINUE, asked));
		Path folder = temp.resolve("first");
		options.put(EDocument.OPTION_RECOVERY_FOLDER, folder.toFile());
		EDocument doc = engine.open(uri, options, null);
		CdoDocumentEngineTest.set(doc, doc.getRoot(), V2.name(), "Mine");
		long end = System.nanoTime() + 20_000_000_000L;
		while (!CdoRecoveryTest.holds(folder, "Mine")) {
			assertTrue(System.nanoTime() < end, "the edits are written");
			Thread.sleep(20);
		}
		Path left = temp.resolve("left");
		CdoRecoveryTest.copy(folder, left);
		engine.dispose();
		asked.clear();
		options.put(EDocument.OPTION_RECOVERY_FOLDER, left.toFile());

		doc = engine.open(uri, options, null);

		assertEquals(List.of(EDocumentError.UNSAVED_EDITS_FOUND),
				asked.stream().map(EDocumentDiagnostic::getError).toList());
		assertEquals(1, upgrader.upgrades);
		assertTrue(doc.isUpgradeNeeded());
		assertEquals("Mine", doc.getRoot().eGet(V2.name()));
		assertEquals(OLD + " [One, Two]", stored(uri));
		doc.save(null, null);
		assertFalse(doc.isUpgradeNeeded());
		assertEquals(NEW + " [One, Two]", stored(uri));
	}

	@Test
	void on04_theOldVersionIsFetchedInOneGo() throws Exception {
		EDocument other = engine.open(writeOld("Small.tracker", "One"), answering(Decision.CONTINUE, new ArrayList<>()),
				null);
		String[] titles = java.util.stream.IntStream.range(0, 300).mapToObj(i -> "Issue " + i).toArray(String[]::new);
		URI uri = writeOld("Large.tracker", titles);
		SignalCounter requests = CdoLoadingTest.countOn(other);

		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null);

		assertEquals(List.of(titles), V2.summaries(doc.getRoot()));
		int count = CdoLoadingTest.count(requests);
		assertTrue(count > 0 && count <= 20, "The upgrade asked the server " + count + " times");
	}

	@Test
	void spi05_closeWithoutSavingLeavesTheOldVersion() throws Exception {
		URI uri = writeOld("Orders.tracker", "One");
		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null);

		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);

		assertFalse(doc.isUpgradeNeeded());
		assertEquals(OLD + " [One]", stored(uri));
	}

	@Test
	void spi05_readOnlyShowsTheUpgradedCopyWithoutAsking() throws Exception {
		URI uri = writeOld("Orders.tracker", "One");
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		Map<String, Object> options = new HashMap<>(answering(Decision.CANCEL, asked));
		options.put(EDocument.OPTION_READ_ONLY, Boolean.TRUE);

		EDocument doc = engine.open(uri, options, null);

		assertTrue(asked.isEmpty(), "nothing is written, so nothing to agree to");
		assertTrue(doc.isReadOnly());
		assertEquals(NEW, doc.getContentType());
		assertEquals(List.of("One"), V2.summaries(doc.getRoot()));
		assertSame(doc.getRoot().eResource(), doc.getRootResource());
		assertTrue(doc.isUpgradeNeeded());
		assertFalse(doc.isSaveNeeded());
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertEquals(OLD + " [One]", stored(uri));
	}

	@Test
	void spi05_saveAsOfAReadOnlyUpgradeWritesTheNewVersionAndLeavesTheOriginal() throws Exception {
		URI uri = writeOld("Orders.tracker", "One");
		Map<String, Object> options = new HashMap<>();
		options.put(EDocument.OPTION_READ_ONLY, Boolean.TRUE);
		EDocument doc = engine.open(uri, options, null);
		URI copy = server.uri("repo/Orders-2.tracker");

		doc.saveAs(copy, null, null);

		assertEquals(copy, doc.getURI());
		assertFalse(doc.isReadOnly());
		assertFalse(doc.isUpgradeNeeded());
		assertEquals(NEW + " [One]", stored(copy));
		assertEquals(OLD + " [One]", stored(uri));
	}

	@Test
	void spi11_aReadOnlyUpgradedCopyOutlivesTheDeletedOriginal() throws Exception {
		URI uri = writeOld("Orders.tracker", "One");
		Map<String, Object> options = new HashMap<>();
		options.put(EDocument.OPTION_READ_ONLY, Boolean.TRUE);
		EDocument doc = engine.open(uri, options, null);
		java.util.concurrent.CountDownLatch deleted = new java.util.concurrent.CountDownLatch(1);
		CdoSharingTest.events(doc, deleted);
		CdoDocumentEngine remover = new CdoDocumentEngine(EDocumentEngines::new, CdoTestServer.JVM);
		try {
			CdoSharingTest.deleteAsDana(remover.open(uri, null, null));
		} finally {
			remover.dispose();
		}
		assertTrue(deleted.await(10, java.util.concurrent.TimeUnit.SECONDS));

		assertEquals(List.of("One"), V2.summaries(doc.getRoot()));
		URI copy = server.uri("repo/Orders-2.tracker");
		doc.saveAs(copy, null, null);

		assertEquals(NEW + " [One]", stored(copy));
		assertFalse(((com.humanfactor.emf.bindery.engine.cdo.CdoDocument) doc).isDeleted());
	}

	@Test
	void edoc203_aFailedUpgradeFailsOpenAndLeavesTheDocument() throws Exception {
		URI uri = writeOld("Orders.tracker", "One");
		upgrader.failure = new ModelEvolutionException("step 2 of 3 (rename title) failed");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_FAILED, e.getError());
		assertEquals("1.0.0", e.getDiagnostic().getValues().get("from"));
		assertEquals("2.0.0", e.getDiagnostic().getValues().get("to"));
		assertEquals("step 2 of 3 (rename title) failed", e.getDiagnostic().getValues().get("detail"));
		assertSame(upgrader.failure, e.getCause());
		assertEquals(OLD + " [One]", stored(uri));
		upgrader.failure = null;
		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null);
		assertTrue(doc.isUpgradeNeeded(), "the failed Open left nothing behind");
	}

	@Test
	void edoc202_cancellingTheUpgradeIsDeclining() throws Exception {
		URI uri = writeOld("Orders.tracker", "One");
		upgrader.failure = new MigrationCancelledException("cancelled");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals(OLD + " [One]", stored(uri));
	}

	@Test
	void edoc204_aNewerVersionFailsOpen() throws Exception {
		URI uri = server.uri("repo/Newer.tracker");
		writer.create(uri, V3.newTracker("Orders", "One"), null, null).close(EDocument.UnsavedChanges.DISCARD, null,
				null);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.NEWER_VERSION, e.getError());
		assertEquals("3.0.0", e.getDiagnostic().getValues().get("version"));
		assertEquals(0, upgrader.upgrades);
		assertThrows(EDocumentException.class, () -> engine.open(uri, null, null), "not left open");
	}

	@Test
	void spi05_rollbackReturnsToTheStoredVersion() throws Exception {
		URI uri = writeOld("Orders.tracker", "One");
		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null);

		((com.humanfactor.emf.bindery.engine.cdo.CdoDocument) doc).rollback();

		assertFalse(doc.isUpgradeNeeded());
		assertFalse(doc.isSaveNeeded());
		assertEquals(OLD, doc.getContentType());
		assertEquals(List.of("One"), Tracker.titles(doc.getRoot()));
	}
}
