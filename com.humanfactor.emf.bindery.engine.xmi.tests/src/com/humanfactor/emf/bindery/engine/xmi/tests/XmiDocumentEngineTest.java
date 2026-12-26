/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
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
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentEnginesListener;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.core.EDocumentStackSupport;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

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
		EReference favorite = f.createEReference();
		favorite.setName("favorite");
		favorite.setEType(book);
		library.getEStructuralFeatures().add(favorite);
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

	/** Options with a warning handler that records each warning and gives {@code decision}. */
	Map<String, Object> answering(Decision decision, List<EDocumentDiagnostic> asked) {
		return Map.of(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			asked.add(warning);
			return decision;
		});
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
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);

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
	void spi06_theCommandStackTellsListenersAboutUnsavedChanges() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		assertSame(doc.getEditingDomain().getCommandStack(), doc.getCommandStack());
		List<Boolean> heard = new ArrayList<>();
		doc.getCommandStack().addSaveNeededListener((stack, saveNeeded) -> heard.add(saveNeeded));

		rename(doc, "Renamed");
		assertTrue(doc.isSaveNeeded());
		doc.save(Map.of(), null);
		assertFalse(doc.isSaveNeeded());
		assertEquals(List.of(true, false), heard);
	}

	@Test
	void spi06_usesTheAdapterFactoryProvider() throws Exception {
		var factory = new org.eclipse.emf.edit.provider.ComposedAdapterFactory();
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"),
				Map.of(EDocument.OPTION_ADAPTER_FACTORY_PROVIDER,
						(com.humanfactor.emf.bindery.core.AdapterFactoryProvider) () -> factory), null);
		assertSame(factory, doc.getEditingDomain().getAdapterFactory());
	}

	/** An application's own domain subclass, which keeps the engine's read-only rule (SPI-06). */
	static final class CustomDomain extends AdapterFactoryEditingDomain {
		final EDocumentEditingDomainFactory.Parts parts;

		CustomDomain(EDocumentEditingDomainFactory.Parts parts) {
			super(parts.adapterFactory(), parts.commandStack());
			this.parts = parts;
		}

		@Override
		public boolean isReadOnly(Resource resource) {
			return parts.readOnly().test(resource) || super.isReadOnly(resource);
		}
	}

	@Test
	void spi06_usesTheEditingDomainFactory() throws Exception {
		List<CustomDomain> made = new ArrayList<>();
		EDocumentEditingDomainFactory factory = parts -> {
			CustomDomain domain = new CustomDomain(parts);
			made.add(domain);
			return domain;
		};
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"),
				Map.of(EDocument.OPTION_EDITING_DOMAIN_FACTORY, factory), null);
		assertEquals(1, made.size());
		assertSame(made.get(0), doc.getEditingDomain());
		assertSame(doc.getCommandStack(), made.get(0).parts.commandStack());
		assertFalse(doc.getEditingDomain().isReadOnly(doc.getRootResource()));

		rename(doc, "Renamed");
		assertTrue(doc.isSaveNeeded());
		doc.close(UnsavedChanges.SAVE, Map.of(), null);

		EDocument reopened = engine.open(uri("Orders.xmi"),
				Map.of(EDocument.OPTION_EDITING_DOMAIN_FACTORY, factory, EDocument.OPTION_READ_ONLY, Boolean.TRUE), null);
		assertEquals(2, made.size());
		assertSame(made.get(1), reopened.getEditingDomain());
		assertTrue(reopened.getEditingDomain().isReadOnly(reopened.getRootResource()));
	}

	/**
	 * A command stack that isn't a {@code BasicEDocumentCommandStack}, as a transactional one wouldn't be: EMF's
	 * {@code BasicCommandStack} with {@link EDocumentStackSupport}'s bookkeeping (SPI-06).
	 */
	static final class SupportedCommandStack extends org.eclipse.emf.common.command.BasicCommandStack
			implements EDocumentCommandStack {
		final EDocumentStackOperation operation;
		private final EDocumentStackSupport support;

		SupportedCommandStack(EDocumentStackOperation operation) {
			this.operation = operation;
			support = new EDocumentStackSupport(this, super::isSaveNeeded, operation, this::handleError);
			addCommandStackListener(event -> support.saveNeededMayHaveChanged());
		}

		@Override
		public void execute(org.eclipse.emf.common.command.Command command) {
			support.run(Execution.EXECUTE, command, () -> super.execute(command));
		}

		@Override
		public void undo() {
			support.run(Execution.UNDO, getUndoCommand(), super::undo);
		}

		@Override
		public void redo() {
			support.run(Execution.REDO, getRedoCommand(), super::redo);
		}

		@Override
		public boolean isSaveNeeded() {
			return support.isSaveNeeded();
		}

		@Override
		public void saveIsDone() {
			super.saveIsDone();
			support.saveIsDone();
		}

		@Override
		public void markSaveNeeded() {
			support.markSaveNeeded();
		}

		@Override
		public void flush() {
			support.unmark();
			super.flush();
			support.saveNeededMayHaveChanged();
		}

		@Override
		public void addSaveNeededListener(SaveNeededListener listener) {
			support.addSaveNeededListener(listener);
		}

		@Override
		public void removeSaveNeededListener(SaveNeededListener listener) {
			support.removeSaveNeededListener(listener);
		}

		@Override
		public void addExecutionListener(ExecutionListener listener) {
			support.addExecutionListener(listener);
		}

		@Override
		public void removeExecutionListener(ExecutionListener listener) {
			support.removeExecutionListener(listener);
		}
	}

	/** A factory that supplies its own command stack, and a domain using it (SPI-06). */
	static final class StackSupplyingFactory implements EDocumentEditingDomainFactory {
		final List<SupportedCommandStack> stacks = new ArrayList<>();

		@Override
		public EDocumentCommandStack createCommandStack(EDocumentStackOperation operation) {
			SupportedCommandStack stack = new SupportedCommandStack(operation);
			stacks.add(stack);
			return stack;
		}

		@Override
		public AdapterFactoryEditingDomain createEditingDomain(Parts parts) {
			return new CustomDomain(parts);
		}
	}

	@Test
	void spi06_usesACommandStackTheFactorySupplies() throws Exception {
		StackSupplyingFactory factory = new StackSupplyingFactory();
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"),
				Map.of(EDocument.OPTION_EDITING_DOMAIN_FACTORY, factory), null);
		assertEquals(1, factory.stacks.size());
		assertSame(factory.stacks.get(0), doc.getCommandStack());
		assertSame(doc.getCommandStack(), doc.getEditingDomain().getCommandStack());
		assertSame(EDocumentStackOperation.NONE, factory.stacks.get(0).operation, "a plain file needs no operation");

		List<Boolean> heard = new ArrayList<>();
		List<String> executions = new ArrayList<>();
		doc.getCommandStack().addSaveNeededListener((stack, saveNeeded) -> heard.add(saveNeeded));
		doc.getCommandStack().addExecutionListener(new EDocumentCommandStack.ExecutionListener() {
			@Override
			public void started(EDocumentCommandStack stack, EDocumentCommandStack.Execution execution,
					org.eclipse.emf.common.command.Command command) {
				executions.add("start " + execution);
			}

			@Override
			public void ended(EDocumentCommandStack stack, EDocumentCommandStack.Execution execution,
					org.eclipse.emf.common.command.Command command) {
				executions.add("end " + execution);
			}
		});
		rename(doc, "Renamed");
		assertTrue(doc.isSaveNeeded());
		doc.getCommandStack().undo();
		assertFalse(doc.isSaveNeeded());
		doc.getCommandStack().redo();
		doc.save(Map.of(), null);
		assertFalse(doc.isSaveNeeded());
		assertEquals(List.of(true, false, true, false), heard);
		assertEquals(List.of("start EXECUTE", "end EXECUTE", "start UNDO", "end UNDO", "start REDO", "end REDO"),
				executions);
	}

	@Test
	void spi06_rejectsADomainWithAnotherCommandStack() {
		EDocumentEditingDomainFactory factory = parts -> new AdapterFactoryEditingDomain(parts.adapterFactory(),
				new org.eclipse.emf.common.command.BasicCommandStack());
		assertThrows(IllegalStateException.class, () -> engine.create(uri("Orders.xmi"), newLibrary("Main"),
				Map.of(EDocument.OPTION_EDITING_DOMAIN_FACTORY, factory), null));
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
		engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null).close(UnsavedChanges.DISCARD, Map.of(), null);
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
	void edoc105_openReturnsTheOpenDocumentAndNewRefusesItsUri() throws Exception {
		EDocument doc = engines.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		assertSame(doc, engines.getOpen(uri("Orders.xmi")).orElseThrow());
		assertSame(doc, engines.open(uri("Orders.xmi"), Map.of(), null), "the open document, as it is");

		EDocumentException create = assertThrows(EDocumentException.class,
				() -> engines.create(uri("Orders.xmi"), newLibrary("Other"), Map.of(), null));
		assertEquals(EDocumentError.ALREADY_OPEN, create.getError());
		assertEquals("Orders is already open.", create.getMessage());
		assertEquals("Main", doc.getRoot().eGet(name), "the open document is untouched");

		doc.close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
		assertTrue(engines.getOpen(uri("Orders.xmi")).isEmpty());
		EDocument again = engines.open(uri("Orders.xmi"), Map.of(), null);
		assertNotSame(doc, again, "once closed, it opens anew");
	}

	@Test
	void edoc105_saveAsMovesTheOpenDocumentToItsNewUri() throws Exception {
		EDocument doc = engines.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		doc.saveAs(uri("Renamed.xmi"), Map.of(), null);

		assertTrue(engines.getOpen(uri("Orders.xmi")).isEmpty(), "the old URI is free");
		assertSame(doc, engines.getOpen(uri("Renamed.xmi")).orElseThrow());
		assertSame(doc, engines.open(uri("Renamed.xmi"), Map.of(), null));
		engines.open(uri("Orders.xmi"), Map.of(), null).close(EDocument.UnsavedChanges.DISCARD, Map.of(), null);
	}

	@Test
	void edoc105_saveOnRefusesATargetThatIsOpen() throws Exception {
		EDocument source = engines.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		EDocument target = engines.create(uri("Target.xmi"), newLibrary("Target"), Map.of(), null);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engines.saveOn(source, uri("Target.xmi"), Map.of(), null));
		assertEquals(EDocumentError.ALREADY_OPEN, e.getError());
		assertTrue(source.isOpen(), "the source stays open");
		assertTrue(target.isOpen());
	}

	@Test
	void spi09_saveOnCopiesToTheTargetAndClosesTheOriginal() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Unsaved");
		EDocument moved = doc.saveOn(uri("Moved.xmi"), Map.of(), null);
		assertNotSame(doc, moved);
		assertEquals("Unsaved", moved.getRoot().eGet(name), "the target has the unsaved changes");
		assertFalse(doc.isOpen(), "the original closes, as after Save As...");
		assertTrue(Files.exists(dir.resolve("Moved.xmi")));
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("name=\"Main\""),
				"the original's file is left as it was");
		assertNotSame(doc, engine.open(uri("Orders.xmi"), Map.of(), null), "it opens anew");
	}

	@Test
	void spi09_aFailedSaveOnLeavesTheOriginalOpen() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		engine.create(uri("Taken.xmi"), newLibrary("Other"), Map.of(), null);
		rename(doc, "Unsaved");
		assertThrows(EDocumentException.class, () -> doc.saveOn(uri("Taken.xmi"), Map.of(), null)); // EDOC-103
		assertTrue(doc.isOpen());
		assertTrue(doc.isSaveNeeded());
	}

	@Test
	void edoc104_saveOnWithNoTargetEngine() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> doc.saveOn(URI.createURI("cdo://repo/Orders"), Map.of(), null));
		assertSame(EDocumentError.NO_ENGINE_FOR_SCHEME, e.getError());
	}

	@Test
	void edoc802_saveOnFailsWhenTheTargetEngineStopsUnexpectedly() throws Exception {
		engines.register(new com.humanfactor.emf.bindery.core.EDocumentEngine() {
			@Override
			public String getId() {
				return "broken";
			}

			@Override
			public String getName() {
				return "Broken";
			}

			@Override
			public boolean canHandle(URI target) {
				return true;
			}

			@Override
			public com.humanfactor.emf.bindery.core.EDocumentNamespace getNamespace() {
				throw new UnsupportedOperationException();
			}

			@Override
			public EDocument create(URI target, org.eclipse.emf.ecore.EObject root, Map<String, ?> options,
					org.eclipse.emf.common.util.Monitor monitor) {
				throw new IllegalStateException("the engine's store went away");
			}

			@Override
			public EDocument open(URI target, Map<String, ?> options, org.eclipse.emf.common.util.Monitor monitor) {
				throw new UnsupportedOperationException();
			}
		}, "broken");
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Unsaved");

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> doc.saveOn(URI.createURI("broken:/Orders"), Map.of(), null));

		assertSame(EDocumentError.MOVE_FAILED, e.getError());
		assertEquals("Orders could not be moved to Broken: the target engine stopped unexpectedly.", e.getMessage());
		assertTrue(doc.isOpen(), "the original is unchanged");
		assertEquals("Unsaved", doc.getRoot().eGet(name));
	}

	@Test
	void close_discardLeavesTheFile() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Discarded");
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		assertFalse(doc.isOpen());
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("Main"));
		assertThrows(IllegalStateException.class, doc::getRoot);
	}

	@Test
	void close_saveWritesThenCloses() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Saved");
		doc.close(UnsavedChanges.SAVE, Map.of(), null);
		assertFalse(doc.isOpen());
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("Saved"));
	}

	@Test
	void close_failedSaveKeepsTheDocumentOpen() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Ours");
		touch(uri("Orders.xmi"));
		assertThrows(EDocumentException.class, () -> doc.close(UnsavedChanges.SAVE, Map.of(), null));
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

	// --- Answering warnings (03-errors.md) ---

	@Test
	void edoc103_newReplacesWhenTheHandlerContinues() throws Exception {
		Files.writeString(dir.resolve("Orders.xmi"), "old");
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("New"), answering(Decision.CONTINUE, asked), null);
		assertEquals(1, asked.size());
		assertSame(EDocumentError.ALREADY_EXISTS, asked.get(0).getError());
		assertEquals("Replace it, or choose another name", asked.get(0).getRecovery());
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("New"));
		assertTrue(doc.isOpen());
	}

	@Test
	void edoc103_newCancelledByTheHandlerLeavesTheFile() throws Exception {
		Files.writeString(dir.resolve("Orders.xmi"), "keep me");
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.create(uri("Orders.xmi"), newLibrary("New"), answering(Decision.CANCEL, asked), null));
		assertSame(EDocumentError.ALREADY_EXISTS, e.getError());
		assertSame(asked.get(0), e.getDiagnostic());
		assertEquals("keep me", Files.readString(dir.resolve("Orders.xmi")));
	}

	@Test
	void edoc103_saveAsReplacesWhenTheHandlerContinues() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		Files.writeString(dir.resolve("Taken.xmi"), "old");
		doc.saveAs(uri("Taken.xmi"), answering(Decision.CONTINUE, new ArrayList<>()), null);
		assertEquals(uri("Taken.xmi"), doc.getURI());
		assertTrue(Files.readString(dir.resolve("Taken.xmi")).contains("Main"));
	}

	@Test
	void edoc403_saveOverwritesWhenTheHandlerContinues() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Ours");
		touch(uri("Orders.xmi"));
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		doc.save(answering(Decision.CONTINUE, asked), null);
		assertSame(EDocumentError.CHANGED_ELSEWHERE, asked.get(0).getError());
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("Ours"));
		assertFalse(doc.isSaveNeeded());

		// The new time stamp is recorded, so the next save does not ask again.
		rename(doc, "Again");
		doc.save(Map.of(), null);
	}

	@Test
	void edoc403_closeAsksTheHandlerToo() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		rename(doc, "Ours");
		touch(uri("Orders.xmi"));
		doc.close(UnsavedChanges.SAVE, answering(Decision.CONTINUE, new ArrayList<>()), null);
		assertFalse(doc.isOpen());
		assertTrue(Files.readString(dir.resolve("Orders.xmi")).contains("Ours"));
	}

	void writeWithBrokenReference(String file) throws IOException {
		Files.writeString(dir.resolve(file), """
				<?xml version="1.0" encoding="UTF-8"?>
				<library:Library xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI" xmlns:library="%s" name="Main">
				  <favorite href="Gone.xmi#//@books.0"/>
				</library:Library>
				""".formatted(NS_URI), StandardCharsets.UTF_8);
	}

	@Test
	void edoc303_openCancelsUnresolvedReferencesWithoutAHandler() throws Exception {
		writeWithBrokenReference("Orders.xmi");
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> engine.open(uri("Orders.xmi"), Map.of(), null));
		assertSame(EDocumentError.UNRESOLVED_REFERENCES, e.getError());
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		assertEquals("Open anyway, or cancel", e.getDiagnostic().getRecovery());
	}

	@Test
	void edoc303_openAnywayWhenTheHandlerContinues() throws Exception {
		writeWithBrokenReference("Orders.xmi");
		List<EDocumentDiagnostic> asked = new ArrayList<>();
		EDocument doc = engine.open(uri("Orders.xmi"), answering(Decision.CONTINUE, asked), null);
		assertSame(EDocumentError.UNRESOLVED_REFERENCES, asked.get(0).getError());
		assertEquals("Main", doc.getRoot().eGet(name));

		// The missing file is never written, even on Save.
		rename(doc, "Edited");
		doc.save(Map.of(), null);
		assertFalse(Files.exists(dir.resolve("Gone.xmi")));
	}

	@Test
	void closingAReplacedDocumentKeepsTheNewOneOpen() throws Exception {
		EDocument first = engine.create(uri("Orders.xmi"), newLibrary("First"), Map.of(), null);
		EDocument second = engine.create(uri("Orders.xmi"), newLibrary("Second"),
				answering(Decision.CONTINUE, new ArrayList<>()), null);
		first.close(UnsavedChanges.DISCARD, Map.of(), null);
		assertSame(second, engine.open(uri("Orders.xmi"), Map.of(), null));
	}

	/** Records SPI-11 events as "event name" strings. */
	static final class Heard implements EDocumentListener, EDocumentEnginesListener {
		final List<String> events = new ArrayList<>();

		@Override
		public void saved(EDocument document) {
			events.add("saved " + document.getDisplayName());
		}

		@Override
		public void closed(EDocument document) {
			events.add("closed " + document.getDisplayName());
		}

		@Override
		public void created(EDocument document) {
			events.add("created " + document.getDisplayName());
		}

		@Override
		public void opened(EDocument document) {
			events.add("opened " + document.getDisplayName());
		}
	}

	@Test
	void spi11_documentListenersHearSaveSaveAsAndClose() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		Heard heard = new Heard();
		doc.addListener(heard);
		doc.addListener(heard);

		rename(doc, "Renamed");
		doc.save(Map.of(), null);
		doc.saveAs(uri("Copy.xmi"), Map.of(), null);
		rename(doc, "Again");
		doc.close(UnsavedChanges.SAVE, Map.of(), null);

		assertEquals(List.of("saved Orders", "saved Copy", "saved Copy", "closed Copy"), heard.events);
	}

	@Test
	void spi11_aRemovedListenerAndARefusedSaveTellNothing() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		Heard heard = new Heard();
		doc.addListener(heard);
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		assertThrows(IllegalStateException.class, () -> doc.save(Map.of(), null));
		assertEquals(List.of("closed Orders"), heard.events);

		EDocument other = engine.open(uri("Orders.xmi"), Map.of(), null);
		Heard removed = new Heard();
		other.addListener(removed);
		other.removeListener(removed);
		other.close(UnsavedChanges.DISCARD, Map.of(), null);
		assertEquals(List.of(), removed.events);
	}

	@Test
	void spi11_aListenerThatThrowsDoesNotStopTheOthers() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		doc.addListener(new EDocumentListener() {
			@Override
			public void closed(EDocument document) {
				throw new IllegalStateException("listener failure");
			}
		});
		Heard heard = new Heard();
		doc.addListener(heard);
		doc.close(UnsavedChanges.DISCARD, Map.of(), null);
		assertFalse(doc.isOpen());
		assertEquals(List.of("closed Orders"), heard.events);
	}

	@Test
	void spi11_registryListenersHearNewOpenSaveOnAndClose() throws Exception {
		Heard heard = new Heard();
		engines.addListener(heard);

		EDocument doc = engines.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		EDocument moved = doc.saveOn(uri("Moved.xmi"), Map.of(), null);
		moved.close(UnsavedChanges.DISCARD, Map.of(), null);
		EDocument reopened = engines.open(uri("Moved.xmi"), Map.of(), null);
		engines.removeListener(heard);
		reopened.close(UnsavedChanges.DISCARD, Map.of(), null);

		assertEquals(List.of("created Orders", "created Moved", "closed Orders", "closed Moved", "opened Moved"),
				heard.events);
	}

	@Test
	void sh08_xmiTracksNoElementState() throws Exception {
		EDocument doc = engine.create(uri("Orders.xmi"), newLibrary("Main"), Map.of(), null);
		assertNull(doc.getObjectState(doc.getRoot()));
		assertNull(doc.getSynchronization(), "OFF-01: XMI has no server to share with");
	}
}
