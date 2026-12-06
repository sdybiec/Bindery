package com.humanfactor.bindery.engine.xmi.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.bindery.core.EDocument;
import com.humanfactor.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.bindery.core.EDocumentEngines;
import com.humanfactor.bindery.core.EDocumentError;
import com.humanfactor.bindery.core.EDocumentException;
import com.humanfactor.bindery.engine.xmi.XmiDocumentEngine;

/** The XMI engine against the base SPI (SPI-01 to SPI-04, SPI-06 to SPI-09) and FS-01, FS-02. */
class XmiDocumentEngineTest {

	static final String NS_URI = "http://bindery.test/library/1.0.0";
	static EClass library;
	static EAttribute name;

	@TempDir
	Path dir;
	EDocumentEngines engines;
	XmiDocumentEngine engine;

	@BeforeAll
	static void registerTestModel() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName("library");
		pkg.setNsPrefix("library");
		pkg.setNsURI(NS_URI);
		library = f.createEClass();
		library.setName("Library");
		name = f.createEAttribute();
		name.setName("name");
		name.setEType(EcorePackage.Literals.ESTRING);
		library.getEStructuralFeatures().add(name);
		EClass book = f.createEClass();
		book.setName("Book");
		EReference books = f.createEReference();
		books.setName("books");
		books.setEType(book);
		books.setContainment(true);
		books.setUpperBound(-1);
		library.getEStructuralFeatures().add(books);
		pkg.getEClassifiers().add(library);
		pkg.getEClassifiers().add(book);
		EPackage.Registry.INSTANCE.put(NS_URI, pkg);
	}

	@BeforeEach
	void setUp() {
		engines = new EDocumentEngines();
		engine = new XmiDocumentEngine(() -> engines);
		engines.register(engine, "file", "platform");
	}

	EObject newLibrary(String value) {
		EObject root = EcoreUtil.create(library);
		root.eSet(name, value);
		return root;
	}

	URI uri(String file) {
		return URI.createFileURI(dir.resolve(file).toString());
	}

	void rename(EDocument doc, String value) {
		doc.getEditingDomain().getCommandStack()
				.execute(new SetCommand(doc.getEditingDomain(), doc.getRoot(), name, value));
	}

	/** Moves a file's time stamp forward, as an edit by another program would. */
	void touch(URI uri) throws IOException {
		Path path = Path.of(uri.toFileString());
		Files.setLastModifiedTime(path, FileTime.fromMillis(Files.getLastModifiedTime(path).toMillis() + 10_000));
	}

	@Test
	void spi02_takesFileAndPlatformResourceOnly() {
		assertTrue(engine.canHandle(uri("Orders.xmi")));
		assertTrue(engine.canHandle(URI.createPlatformResourceURI("/project/Orders.xmi", true)));
		assertFalse(engine.canHandle(URI.createPlatformPluginURI("/bundle/Orders.xmi", true)));
		assertFalse(engine.canHandle(URI.createURI("cdo://repo/Orders")));
		assertFalse(engine.canHandle(URI.createFileURI("relative/Orders.xmi")));
	}

	@Test
	void fs01_newWritesXmiThatOpensAgain() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("library:Library"));
		assertFalse(doc.isSaveNeeded());
		doc.close(UnsavedChanges.DISCARD, null);

		EDocument reopened = engine.open(uri("Orders.xmi"), Map.of(), null);
		assertEquals("Main", reopened.getRoot().eGet(name));
		assertEquals("Orders", reopened.getDisplayName());
	}

	@Test
	void spi04_spi06_spi08_rootEditingDomainAndContentType() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		assertSame(doc.getRootResource(), doc.getRoot().eResource());
		assertSame(doc.getEditingDomain().getResourceSet(), doc.getRootResource().getResourceSet());
		assertEquals(NS_URI, doc.getContentType());
	}

	@Test
	void spi06_usesTheAdapterFactoryProvider() throws Exception {
		var factory = new org.eclipse.emf.edit.provider.ComposedAdapterFactory();
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"),
				Map.of(EDocument.OPTION_ADAPTER_FACTORY_PROVIDER,
						(com.humanfactor.bindery.core.AdapterFactoryProvider) () -> factory), null);
		assertSame(factory, doc.getEditingDomain().getAdapterFactory());
	}

	@Test
	void edoc103_newDoesNotReplaceAnExistingDocument() throws Exception {
		Files.writeString(dir.resolve("Orders.xmi"), "keep me");
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null));
		assertSame(EDocumentError.ALREADY_EXISTS, e.getError());
		assertEquals("A document already exists at Orders.", e.getMessage());
		assertEquals("keep me", Files.readString(dir.resolve("Orders.xmi")));
	}

	@Test
	void edoc101_openMissing() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri("Missing.xmi"), Map.of(), null));
		assertSame(EDocumentError.NOT_FOUND, e.getError());
		assertEquals("Missing was not found.", e.getMessage());
	}

	@Test
	void edoc102_rejectsAnotherEnginesAddress() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(URI.createURI("cdo://repo/Orders"), Map.of(), null));
		assertSame(EDocumentError.INVALID_URI, e.getError());
		assertEquals("Orders is not a valid XMI document address.", e.getMessage());
	}

	@Test
	void edoc105_openTwiceGivesTheOpenDocument() throws Exception {
		engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null).close(UnsavedChanges.DISCARD, null);
		EDocument first = engine.open(uri("Orders.xmi"), Map.of(), null);
		assertSame(first, engine.open(uri("Orders.xmi"), Map.of(), null));
	}

	@Test
	void edoc201_unknownMetamodel() throws Exception {
		Files.writeString(dir.resolve("Other.xmi"), """
				<?xml version="1.0" encoding="UTF-8"?>
				<other:Thing xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI" xmlns:other="http://bindery.test/unknown/1.0.0"/>
				""", StandardCharsets.UTF_8);
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri("Other.xmi"), Map.of(), null));
		assertSame(EDocumentError.UNKNOWN_CONTENT_TYPE, e.getError());
		assertEquals("Other uses metamodel http://bindery.test/unknown/1.0.0, which is not installed.", e.getMessage());
	}

	@Test
	void edoc301_unreadable() throws Exception {
		Files.writeString(dir.resolve("Broken.xmi"), "<?xml version=\"1.0\"?>\n<library:Library\n", StandardCharsets.UTF_8);
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri("Broken.xmi"), Map.of(), null));
		assertSame(EDocumentError.UNREADABLE, e.getError());
		assertTrue(e.getMessage().startsWith("Broken could not be read: "), e.getMessage());
		assertFalse(e.getMessage().contains("Exception"), e.getMessage());
	}

	@Test
	void edoc302_missingRoot() throws Exception {
		Files.writeString(dir.resolve("Empty.xmi"), """
				<?xml version="1.0" encoding="UTF-8"?>
				<xmi:XMI xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI"/>
				""", StandardCharsets.UTF_8);
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri("Empty.xmi"), Map.of(), null));
		assertSame(EDocumentError.MISSING_ROOT, e.getError());
		assertEquals("Empty has no root element.", e.getMessage());
	}

	@Test
	void spi03_saveWritesChangesAndClearsSaveNeeded() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Branch");
		assertTrue(doc.isSaveNeeded());
		doc.save(Map.of(), null);
		assertFalse(doc.isSaveNeeded());
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("Branch"));
	}

	@Test
	void edoc403_saveRefusesWhenTheFileChangedOnDisk() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Ours");
		touch(uri("Orders.xmi"));
		String onDisk = Files.readString(dir.resolve("Orders.xmi"));

		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(Map.of(), null));
		assertSame(EDocumentError.CHANGED_ELSEWHERE, e.getError());
		assertEquals("Orders changed on disk after it was opened.", e.getMessage());
		assertEquals(onDisk, Files.readString(dir.resolve("Orders.xmi")));
		assertTrue(doc.isSaveNeeded());
	}

	@Test
	void edoc402_saveToAReadOnlyFile() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Ours");
		Path file = dir.resolve("Orders.xmi");
		assumeFalse(!file.toFile().setReadOnly() || Files.isWritable(file), "file permissions are not enforced here");
		try {
			EDocumentException e = assertThrows(EDocumentException.class, () -> doc.save(Map.of(), null));
			assertSame(EDocumentError.READ_ONLY, e.getError());
			assertEquals("Orders is read-only.", e.getMessage());
		} finally {
			file.toFile().setWritable(true);
		}
	}

	@Test
	void spi03_saveAsTakesTheNewUriAndLeavesTheOldFile() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Copy");
		doc.saveAs(uri("Copy.xmi"), Map.of(), null);
		assertEquals(uri("Copy.xmi"), doc.getURI());
		assertTrue(Files.readString(dir.resolve("Copy.xmi")).contains("Copy"));
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("Main"));
		assertSame(doc, engine.open(uri("Copy.xmi"), Map.of(), null));
	}

	@Test
	void edoc103_saveAsDoesNotReplaceAnExistingDocument() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		Files.writeString(dir.resolve("Taken.xmi"), "keep me");
		EDocumentException e = assertThrows(EDocumentException.class, () -> doc.saveAs(uri("Taken.xmi"), Map.of(), null));
		assertSame(EDocumentError.ALREADY_EXISTS, e.getError());
		assertEquals(uri("Orders.xmi"), doc.getURI());
	}

	@Test
	void spi09_saveOnCopiesToTheTargetAndLeavesTheOriginal() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		EDocument moved = doc.saveOn(uri("Moved.xmi"), Map.of(), null);
		assertNotSame(doc, moved);
		assertEquals("Main", moved.getRoot().eGet(name));
		assertTrue(doc.isOpen());
		assertTrue(Files.exists(dir.resolve("Moved.xmi")));
	}

	@Test
	void edoc104_saveOnWithNoTargetEngine() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> doc.saveOn(URI.createURI("cdo://repo/Orders"), Map.of(), null));
		assertSame(EDocumentError.NO_ENGINE_FOR_SCHEME, e.getError());
	}

	@Test
	void close_discardLeavesTheFile() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Discarded");
		doc.close(UnsavedChanges.DISCARD, null);
		assertFalse(doc.isOpen());
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("Main"));
		assertThrows(IllegalStateException.class, doc::getRoot);
	}

	@Test
	void close_saveWritesThenCloses() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Saved");
		doc.close(UnsavedChanges.SAVE, null);
		assertFalse(doc.isOpen());
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("Saved"));
	}

	@Test
	void close_failedSaveKeepsTheDocumentOpen() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Ours");
		touch(uri("Orders.xmi"));
		assertThrows(EDocumentException.class, () -> doc.close(UnsavedChanges.SAVE, null));
		assertTrue(doc.isOpen());
		assertTrue(doc.isSaveNeeded());
	}

	@Test
	void spi01_namespaceIsTheDirectoryTree() throws Exception {
		Files.createDirectory(dir.resolve("models"));
		engine.create(uri("models/Orders.xmi"), newLibrary("Main"), Map.of(), null);
		URI folder = URI.createFileURI(dir.resolve("models").toString());

		assertTrue(engine.getNamespace().isContainer(folder));
		assertEquals(List.of(uri("models/Orders.xmi")), engine.getNamespace().getChildren(folder));
		assertTrue(engine.getNamespace().exists(uri("models/Orders.xmi")));
		assertFalse(engine.getNamespace().getRoots().isEmpty());
	}
}
