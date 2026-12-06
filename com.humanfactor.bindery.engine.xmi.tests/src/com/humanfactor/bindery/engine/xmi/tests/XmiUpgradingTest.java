package com.humanfactor.bindery.engine.xmi.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.bindery.core.EDocument;
import com.humanfactor.bindery.core.EDocumentDiagnostic;
import com.humanfactor.bindery.core.EDocumentEngines;
import com.humanfactor.bindery.core.EDocumentError;
import com.humanfactor.bindery.core.EDocumentException;
import com.humanfactor.bindery.core.EDocumentWarningHandler;
import com.humanfactor.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.bindery.engine.xmi.XmiPartitioning;
import com.humanfactor.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.IModelUpgrader;
import com.humanfactor.emf.upgrade.ModelEvolutionException;

/**
 * Cambium upgrades on Open in the XMI engine (SPI-05, EDOC-202, EDOC-203), as 02-engines.md, Upgrading,
 * describes them. A fake upgrader stands in for Cambium: version 2.0.0 of the note metamodel renamed the
 * attribute {@code body} to {@code text}, and only 2.0.0 is installed.
 */
class XmiUpgradingTest {

	static final String OLD = "http://bindery.test/note/1.0.0";
	static final String NEW = "http://bindery.test/note/2.0.0";
	static EClass note;
	static EAttribute text;
	static EReference see;

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine engine;
	FakeUpgrader upgrader;

	/** Upgrades 1.0.0 notes to 2.0.0 by rewriting the XMI text, as Cambium would for a rename. */
	static final class FakeUpgrader implements IModelUpgrader {
		int upgrades;
		boolean fail;
		Monitor monitor;

		@Override
		public InputStream upgradeModel(InputStream in, String source, String target, Monitor monitor)
				throws IOException, ModelEvolutionException {
			upgrades++;
			this.monitor = monitor;
			assertEquals(OLD, source);
			assertEquals(NEW, target);
			if (fail) {
				throw new ModelEvolutionException("renaming body to text failed");
			}
			String xmi = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			return new ByteArrayInputStream(
					xmi.replace(OLD, NEW).replace(" body=", " text=").getBytes(StandardCharsets.UTF_8));
		}

		@Override
		public boolean needsUpgrade(String contentType) throws ModelEvolutionException {
			if (OLD.equals(contentType)) {
				return true;
			}
			if (NEW.equals(contentType)) {
				return false;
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

	@BeforeAll
	static void registerCurrentVersion() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName("note");
		pkg.setNsPrefix("note");
		pkg.setNsURI(NEW);
		note = f.createEClass();
		note.setName("Note");
		text = f.createEAttribute();
		text.setName("text");
		text.setEType(EcorePackage.Literals.ESTRING);
		note.getEStructuralFeatures().add(text);
		see = f.createEReference();
		see.setName("see");
		see.setEType(note);
		note.getEStructuralFeatures().add(see);
		pkg.getEClassifiers().add(note);
		EPackage.Registry.INSTANCE.put(NEW, pkg);
	}

	@BeforeEach
	void setUp() {
		engines = new EDocumentEngines();
		upgrader = new FakeUpgrader();
		XmiUpgrading upgrading = new XmiUpgrading();
		upgrading.register(upgrader);
		XmiPartitioning none = new XmiPartitioning();
		engine = new XmiDocumentEngine(() -> engines, () -> none, () -> upgrading);
		engines.register(engine, "file", "platform");
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	/** Writes a note by hand, in the version {@code nsUri} names. */
	URI writeNote(String file, String nsUri, String attribute, String value, String seeHref) throws IOException {
		String reference = seeHref == null ? "" : "\n  <see href=\"" + seeHref + "\"/>";
		String xmi = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
				+ "<note:Note xmi:version=\"2.0\" xmlns:xmi=\"http://www.omg.org/XMI\" xmlns:note=\"" + nsUri
				+ "\" " + attribute + "=\"" + value + "\"" + (seeHref == null ? "/>\n" : ">" + reference + "\n</note:Note>\n");
		Files.writeString(dir.resolve(file), xmi);
		return uri(file);
	}

	String read(String file) throws IOException {
		return Files.readString(dir.resolve(file));
	}

	static Map<String, Object> answering(Decision decision, List<EDocumentDiagnostic> asked) {
		return Map.of(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			asked.add(warning);
			return decision;
		});
	}

	@Test
	void spi05_currentDocumentOpensWithoutAsking() throws Exception {
		URI uri = writeNote("Current.xmi", NEW, "text", "Hello", null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, answering(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty());
		assertEquals(0, upgrader.upgrades);
		assertFalse(doc.isSaveNeeded());
		assertEquals("Hello", doc.getRoot().eGet(text));
	}

	@Test
	void edoc202_oldDocumentAsksAndCancelFailsOpen() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		String before = read("Old.xmi");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CANCEL, asked), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals(1, asked.size());
		assertEquals("1.0.0", asked.get(0).getValues().get("from"));
		assertEquals("2.0.0", asked.get(0).getValues().get("to"));
		assertEquals(0, upgrader.upgrades, "Cambium runs only after the user agrees");
		assertEquals(before, read("Old.xmi"));
		// Cancelled, so not open: a later Open asks again.
		assertThrows(EDocumentException.class, () -> engine.open(uri, null, null));
	}

	@Test
	void edoc202_continueUpgradesInMemoryAndSaveWritesTheNewVersion() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		String before = read("Old.xmi");
		Monitor monitor = new BasicMonitor();

		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), monitor);

		assertEquals(1, upgrader.upgrades);
		assertSame(monitor, upgrader.monitor, "Cambium reports progress to Open's monitor");
		assertEquals(NEW, doc.getContentType());
		assertEquals("Hello", doc.getRoot().eGet(text));
		assertTrue(doc.isSaveNeeded(), "an upgraded document needs a save");
		assertEquals(before, read("Old.xmi"), "Open does not write the upgraded file");

		doc.save(null, null);

		assertFalse(doc.isSaveNeeded());
		assertTrue(read("Old.xmi").contains(NEW), read("Old.xmi"));
		assertTrue(read("Old.xmi").contains("text=\"Hello\""), read("Old.xmi"));
	}

	@Test
	void edoc202_closeWithSaveWritesTheUpgrade() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		EDocument doc = engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null);

		doc.close(EDocument.UnsavedChanges.SAVE, null, null);

		assertTrue(read("Old.xmi").contains(NEW), read("Old.xmi"));
	}

	@Test
	void spi05_referencedOldDocumentIsUpgradedInMemoryReadOnlyAndNeverSaved() throws Exception {
		writeNote("Other.xmi", OLD, "body", "Elsewhere", null);
		String other = read("Other.xmi");
		URI uri = writeNote("Main.xmi", NEW, "text", "Main", "Other.xmi#/");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocument doc = engine.open(uri, answering(Decision.CANCEL, asked), null);

		assertTrue(asked.isEmpty(), "only the document itself is asked about");
		EObject target = (EObject) doc.getRoot().eGet(see);
		assertFalse(target.eIsProxy());
		assertEquals("Elsewhere", target.eGet(text));
		Resource otherResource = target.eResource();
		assertTrue(doc.getEditingDomain().isReadOnly(otherResource));
		assertFalse(doc.getEditingDomain().isReadOnly(doc.getRootResource()));
		assertFalse(doc.isSaveNeeded(), "the document itself was not upgraded");

		doc.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(doc.getEditingDomain(), doc.getRoot(), text, "Changed"));
		otherResource.setModified(true);
		doc.save(null, null);

		assertTrue(read("Main.xmi").contains("Changed"));
		assertEquals(other, read("Other.xmi"), "a referenced document is never written");
	}

	@Test
	void edoc203_failedUpgradeFailsOpen() throws Exception {
		URI uri = writeNote("Old.xmi", OLD, "body", "Hello", null);
		upgrader.fail = true;

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri, answering(Decision.CONTINUE, new ArrayList<>()), null));

		assertEquals(EDocumentError.UPGRADE_FAILED, e.getError());
		assertEquals("1.0.0", e.getDiagnostic().getValues().get("from"));
		assertEquals("2.0.0", e.getDiagnostic().getValues().get("to"));
		assertTrue(String.valueOf(e.getDiagnostic().getValues().get("step")).contains("renaming body"));
	}

	@Test
	void edoc202_partitionedDocumentThatNeedsAnUpgradeDoesNotOpen() throws Exception {
		Files.writeString(dir.resolve("Old.notes"), """
				<?xml version="1.0" encoding="UTF-8"?>
				<partitioned:PartitionedDocument xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI"
				    xmlns:partitioned="http://www.humanfactor.com/bindery/partitioned/1.0.0"
				    contentType="http://bindery.test/note/1.0.0" partitions="Old.notes.partitions" rootPartition="p0"/>
				""");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri("Old.notes"), answering(Decision.CONTINUE, asked), null));

		assertEquals(EDocumentError.UPGRADE_NEEDED, e.getError());
		assertEquals(0, upgrader.upgrades);
	}
}
