package com.humanfactor.bindery.engine.xmi.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.bindery.core.EDocument;
import com.humanfactor.bindery.core.EDocumentDiagnostic;
import com.humanfactor.bindery.core.EDocumentEngines;
import com.humanfactor.bindery.core.EDocumentError;
import com.humanfactor.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.bindery.engine.xmi.XmiPartitioning;
import com.humanfactor.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.emodel.upgrade.copier.MigrationLocality.Locality;

/**
 * Upgrading partitioned documents with a real Cambium evolution (FS-03, SPI-05), as 02-engines.md,
 * Partitioning, describes it: out-of-core, one partition at a time, when Cambium's driver accepts every step,
 * and the whole model in memory otherwise.
 */
class XmiOutOfCoreUpgradeTest {

	static ShelfEvolution shelf;
	static ShelfEvolution album;
	static ShelfEvolution.Version oldShelf;
	static ShelfEvolution.Version newShelf;
	static ShelfEvolution.Version oldAlbum;
	static ShelfEvolution.Version newAlbum;

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine engine;
	XmiUpgrading upgrading;

	@BeforeAll
	static void buildEvolution() throws Exception {
		shelf = ShelfEvolution.shelf();
		album = ShelfEvolution.album();
		oldShelf = shelf.version(ShelfEvolution.SHELF_OLD);
		newShelf = shelf.version(ShelfEvolution.SHELF_NEW);
		oldAlbum = album.version(ShelfEvolution.ALBUM_OLD);
		newAlbum = album.version(ShelfEvolution.ALBUM_NEW);
	}

	@BeforeEach
	void setUp() {
		engines = new EDocumentEngines();
		upgrading = new XmiUpgrading();
		upgrading.register(shelf.upgrader());
		upgrading.register(album.upgrader());
		XmiPartitioning partitioning = new XmiPartitioning();
		for (ShelfEvolution.Version version : List.of(oldShelf, newShelf, oldAlbum, newAlbum)) {
			partitioning.register(version.nsUri(), version.items());
		}
		engine = new XmiDocumentEngine(() -> engines, () -> partitioning, () -> upgrading);
		engines.register(engine, "file", "platform");
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	URI writeOld(String file, ShelfEvolution.Version version, String... titles) throws Exception {
		URI uri = uri(file);
		engine.create(uri, version.newContainer(titles), null, null).close(EDocument.UnsavedChanges.DISCARD, null,
				null);
		assertTrue(Files.isDirectory(dir.resolve(file + ".partitions")));
		return uri;
	}

	String read(String file) throws IOException {
		return Files.readString(dir.resolve(file));
	}

	/** @return the text of every file under {@code folder} */
	String contentsOf(String folder) throws IOException {
		StringBuilder all = new StringBuilder();
		try (var files = Files.walk(dir.resolve(folder))) {
			for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
				all.append(Files.readString(file));
			}
		}
		return all.toString();
	}

	EDocument openContinuing(URI uri, List<EDocumentDiagnostic> asked) throws Exception {
		return engine.open(uri, XmiUpgradingTest.answering(Decision.CONTINUE, asked), null);
	}

	@Test
	void spi05_aStepDeclaredL0UpgradesOutOfCoreAndSaveKeepsThePartitions() throws Exception {
		URI uri = writeOld("Old.shelf", oldShelf, "One", "Two", "Three");
		String descriptor = read("Old.shelf");
		String oldPartitions = contentsOf("Old.shelf.partitions");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = openContinuing(uri, asked);

		assertEquals(1, asked.size());
		assertEquals(EDocumentError.UPGRADE_NEEDED, asked.get(0).getError());
		assertEquals(ShelfEvolution.SHELF_NEW, doc.getContentType());
		assertEquals(List.of("One", "Two", "Three"), newShelf.titlesOf(doc.getRoot()));
		assertTrue(doc.isSaveNeeded());
		assertEquals(descriptor, read("Old.shelf"), "Open leaves the document as it was");
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions"));
		assertTrue(contentsOf("Old.shelf.partitions.upgrading").contains(ShelfEvolution.SHELF_NEW),
				"the partitions were upgraded on disk, one at a time, in the upgrade folder");
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading.work")));

		EObject first = newShelf.itemsOf(doc.getRoot()).get(0);
		doc.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(doc.getEditingDomain(), first, newShelf.title(), "Uno"));
		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertTrue(read("Old.shelf").contains(ShelfEvolution.SHELF_NEW), read("Old.shelf"));
		assertTrue(read("Old.shelf").contains("partitions=\"Old.shelf.partitions\""), read("Old.shelf"));
		assertTrue(contentsOf("Old.shelf.partitions").contains(ShelfEvolution.SHELF_NEW));
		assertFalse(contentsOf("Old.shelf.partitions").contains(ShelfEvolution.SHELF_OLD));
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions.1.0.0"), "the old version is kept as a backup");
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading")));
		assertEquals(List.of(uri), engine.getNamespace().getChildren(URI.createFileURI(dir.toString())));

		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		List<EDocumentDiagnostic> again = new ArrayList<>();
		EDocument reopened = engine.open(uri, XmiUpgradingTest.answering(Decision.CANCEL, again), null);
		assertTrue(again.isEmpty());
		assertEquals(List.of("Uno", "Two", "Three"), newShelf.titlesOf(reopened.getRoot()));
		reopened.close(EDocument.UnsavedChanges.DISCARD, null, null);
	}

	@Test
	void spi05_closingAnOutOfCoreUpgradeWithoutSavingLeavesTheDocumentAsItWas() throws Exception {
		URI uri = writeOld("Old.shelf", oldShelf, "One", "Two");
		String descriptor = read("Old.shelf");
		String oldPartitions = contentsOf("Old.shelf.partitions");

		openContinuing(uri, new ArrayList<>()).close(EDocument.UnsavedChanges.DISCARD, null, null);

		assertEquals(descriptor, read("Old.shelf"));
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions"));
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading")));
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.1.0.0")));
	}

	@Test
	void spi05_saveAsOfAnOutOfCoreUpgradeLeavesTheOriginal() throws Exception {
		URI uri = writeOld("Old.shelf", oldShelf, "One", "Two");
		String descriptor = read("Old.shelf");
		String oldPartitions = contentsOf("Old.shelf.partitions");
		EDocument doc = openContinuing(uri, new ArrayList<>());

		doc.saveAs(uri("New.shelf"), null, null);

		assertEquals(descriptor, read("Old.shelf"));
		assertEquals(oldPartitions, contentsOf("Old.shelf.partitions"));
		assertFalse(Files.exists(dir.resolve("Old.shelf.partitions.upgrading")));
		assertTrue(read("New.shelf").contains(ShelfEvolution.SHELF_NEW));
		assertTrue(contentsOf("New.shelf.partitions").contains(ShelfEvolution.SHELF_NEW));
		assertFalse(doc.isSaveNeeded());
		doc.close(EDocument.UnsavedChanges.DISCARD, null, null);
		assertEquals(List.of("One", "Two"),
				newShelf.titlesOf(engine.open(uri("New.shelf"), null, null).getRoot()));
	}

	@Test
	void spi05_aStepWithoutDeclaredLocalityIsUpgradedWholeInMemory() throws Exception {
		URI uri = writeOld("Old.album", oldAlbum, "One", "Two");
		String oldPartitions = contentsOf("Old.album.partitions");

		EDocument doc = openContinuing(uri, new ArrayList<>());

		assertEquals(ShelfEvolution.ALBUM_NEW, doc.getContentType());
		assertEquals(List.of("One", "Two"), newAlbum.titlesOf(doc.getRoot()));
		assertFalse(Files.exists(dir.resolve("Old.album.partitions.upgrading")),
				"Cambium's driver refused the step, so nothing is written before Save");

		doc.save(null, null);

		assertTrue(contentsOf("Old.album.partitions").contains(ShelfEvolution.ALBUM_NEW));
		assertEquals(oldPartitions, contentsOf("Old.album.partitions.1.0.0"));
	}

	@Test
	void spi05_anApplicationCanRunStepsWithoutDeclaredLocalityOutOfCore() throws Exception {
		upgrading.setUndeclaredSteps(ShelfEvolution.ALBUM_NEW, Locality.L0);
		URI uri = writeOld("Old.album", oldAlbum, "One", "Two");

		EDocument doc = openContinuing(uri, new ArrayList<>());

		assertEquals(List.of("One", "Two"), newAlbum.titlesOf(doc.getRoot()));
		assertTrue(contentsOf("Old.album.partitions.upgrading").contains(ShelfEvolution.ALBUM_NEW));

		doc.save(null, null);

		assertTrue(contentsOf("Old.album.partitions").contains(ShelfEvolution.ALBUM_NEW));
		assertFalse(Files.exists(dir.resolve("Old.album.partitions.upgrading")));
	}

	@Test
	void spi05_undeclaredStepsRunAtL0OrL1Only() {
		assertThrows(IllegalArgumentException.class,
				() -> upgrading.setUndeclaredSteps(ShelfEvolution.ALBUM_NEW, Locality.L2));
		assertThrows(IllegalArgumentException.class,
				() -> upgrading.setUndeclaredSteps(ShelfEvolution.ALBUM_NEW, Locality.L3));
	}
}
