/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.showcase.tests;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.edit.domain.EditingDomain;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentDetails;
import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentAdministration.Role;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.examples.library.Book;
import com.humanfactor.emf.bindery.examples.library.Library;
import com.humanfactor.emf.bindery.examples.library.LibraryFactory;
import com.humanfactor.emf.bindery.examples.library.LibraryPackage;
import com.humanfactor.emf.bindery.examples.showcase.DemoServer;
import com.humanfactor.emf.bindery.examples.showcase.ShowcasePlugin;

/**
 * The code the doc site's guides show (docs-site/pages), run against the showcase's Library model and its demo servers,
 * so every snippet a guide quotes is code that compiles and works. Each snippet sits between {@code docs:start} and
 * {@code docs:end} comments; docs-site/hooks.py fails the site build when a page's copy no longer matches.
 */
class GuideTourTest {

	static final Monitor monitor = new BasicMonitor();

	@BeforeAll
	static void startServers() {
		List<Exception> failures = ShowcasePlugin.servers().startAll();
		assertTrue(failures.isEmpty(), () -> failures.toString());
	}

	@AfterAll
	static void stopServers() {
		ShowcasePlugin.servers().stopAll();
	}

	static URI file(String name) throws Exception {
		Path dir = Files.createTempDirectory("bindery-guide");
		return URI.createFileURI(dir.resolve(name).toString());
	}

	static Map<String, Object> demoSignIn() {
		Map<String, Object> options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
				DemoServer.USER, DemoServer.PASSWORD.toCharArray()));
		return options;
	}

	/** SPI-03: New creates a document from a root element and stores it at once. */
	static EDocument createLibrary(URI uri) throws EDocumentException {
		// docs:start create
		Library library = LibraryFactory.eINSTANCE.createLibrary();
		library.setName("Orders");

		EDocumentEngines engines = EDocumentEngines.getDefault();
		EDocument document = engines.create(uri, library, Map.of(), monitor);
		// docs:end create
		return document;
	}

	@Test
	void spi03_openEditSaveAndClose() throws Exception {
		URI uri = file("orders.library");
		createLibrary(uri).close(UnsavedChanges.DISCARD, Map.of(), monitor);

		// docs:start open-edit-save
		EDocument document = EDocumentEngines.getDefault().open(uri, Map.of(), monitor);
		try {
			Library library = (Library) document.getRoot();

			// Edit through the editing domain, so Undo and the unsaved-changes state follow.
			EditingDomain domain = document.getEditingDomain();
			Command rename = SetCommand.create(domain, library, LibraryPackage.Literals.LIBRARY__NAME, "Orders 2027");
			domain.getCommandStack().execute(rename);

			if (document.isSaveNeeded()) {
				document.save(Map.of(), monitor);
			}
		} finally {
			document.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		}
		// docs:end open-edit-save

		EDocument reopened = EDocumentEngines.getDefault().open(uri, Map.of(), monitor);
		try {
			assertEquals("Orders 2027", ((Library) reopened.getRoot()).getName());
			assertEquals("orders", reopened.getDisplayName());
		} finally {
			reopened.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		}
	}

	@Test
	void spi07_aMissingDocumentIsNotFound() throws Exception {
		URI uri = file("missing.library");
		List<String> shown = new ArrayList<>();
		Consumer<String> show = shown::add;
		// docs:start errors
		try {
			EDocument document = EDocumentEngines.getDefault().open(uri, Map.of(), monitor);
			document.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		} catch (EDocumentException e) {
			EDocumentDiagnostic diagnostic = e.getDiagnostic();
			switch (e.getError()) {
			case NOT_FOUND -> show.accept(diagnostic.getMessage()); // "missing was not found."
			case UNREADABLE -> show.accept(diagnostic.getMessage() + " " + diagnostic.getRecovery());
			default -> throw e;
			}
		}
		// docs:end errors
		assertEquals(List.of("missing was not found."), shown);
		assertEquals("EDOC-101", EDocumentError.NOT_FOUND.getCode());
	}

	@Test
	void spi07_aWarningHandlerAnswersTheWarningsOfAnAction() throws Exception {
		URI uri = file("orders.library");
		createLibrary(uri).close(UnsavedChanges.DISCARD, Map.of(), monitor);
		List<String> asked = new ArrayList<>();

		// docs:start warnings
		EDocumentWarningHandler replaceExisting = warning -> {
			asked.add(warning.getError().getCode()); // EDOC-103 Already exists
			return warning.getError() == EDocumentError.ALREADY_EXISTS
					? EDocumentWarningHandler.Decision.CONTINUE
					: EDocumentWarningHandler.Decision.CANCEL;
		};
		Library library = LibraryFactory.eINSTANCE.createLibrary();
		EDocument document = EDocumentEngines.getDefault().create(uri, library,
				Map.of(EDocument.OPTION_WARNING_HANDLER, replaceExisting), monitor);
		// docs:end warnings
		document.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		assertEquals(List.of("EDOC-103"), asked);
	}

	@Test
	void fs04_attachmentsKeepTheirContentWithTheDocument() throws Exception {
		URI uri = file("covers.library");
		EDocument document = createLibrary(uri);
		byte[] png = "not really a png".getBytes(StandardCharsets.UTF_8);
		try {
			Library library = (Library) document.getRoot();
			Book book = LibraryFactory.eINSTANCE.createBook();
			book.setTitle("Moby-Dick");
			EditingDomain domain = document.getEditingDomain();
			domain.getCommandStack().execute(org.eclipse.emf.edit.command.AddCommand.create(domain, library,
					LibraryPackage.Literals.LIBRARY__BOOKS, book));
			InputStream coverFile = new ByteArrayInputStream(png);

			// docs:start attachments
			// Store the content with the document, and set the value it returns like any other.
			EDocumentAttachment cover = document.getAttachments().create(coverFile, "image/png", "moby-dick.png");
			domain.getCommandStack().execute(SetCommand.create(domain, book, LibraryPackage.Literals.BOOK__COVER, cover));
			document.save(Map.of(), monitor);

			// Read it back later, on any engine the document moves to.
			try (InputStream content = document.getAttachments().read(book.getCover())) {
				byte[] bytes = content.readAllBytes();
				// docs:end attachments
				assertArrayEquals(png, bytes);
			}
			assertEquals("image/png", cover.getMediaType());
		} finally {
			document.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		}
	}

	@Test
	void spi11_listenersHearSaves() throws Exception {
		EDocument document = createLibrary(file("heard.library"));
		List<String> heard = new ArrayList<>();
		try {
			// docs:start listeners
			document.addListener(new EDocumentListener() {
				@Override
				public void saved(EDocument saved) {
					heard.add("saved " + saved.getDisplayName());
				}

				@Override
				public void closed(EDocument closed) {
					heard.add("closed " + closed.getDisplayName());
				}
			});
			// docs:end listeners
			EditingDomain domain = document.getEditingDomain();
			domain.getCommandStack().execute(SetCommand.create(domain, document.getRoot(),
					LibraryPackage.Literals.LIBRARY__NAME, "Heard"));
			document.save(Map.of(), monitor);
		} finally {
			document.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		}
		assertEquals(List.of("saved heard", "closed heard"), heard);
	}

	@Test
	void spi09_saveOnMovesADocumentToAServerAndItsCommitsStayThere() throws Exception {
		EDocument local = createLibrary(file("orders.library"));
		URI vellum = DemoServer.VELLUM.newDocument("orders-" + System.nanoTime());

		// docs:start save-on
		Map<String, Object> options = new HashMap<>(demoSignIn()); // signs in as the server asks (SH-07)
		options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
		EDocument shared = local.saveOn(vellum, options, monitor);
		// local is closed now; go on with shared, which lives on the Vellum server.
		// docs:end save-on
		assertFalse(local.isOpen());

		try {
			EditingDomain domain = shared.getEditingDomain();
			domain.getCommandStack().execute(SetCommand.create(domain, shared.getRoot(),
					LibraryPackage.Literals.LIBRARY__NAME, "Shared orders"));

			// docs:start vellum-commit
			shared.save(Map.of(), monitor); // keeps the change on this computer; works offline
			EDocumentSynchronization synchronization = shared.getSynchronization(); // null on XMI
			if (synchronization != null && synchronization.isCommitNeeded()) {
				synchronization.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Rename the library"), monitor);
			}
			// docs:end vellum-commit
			assertFalse(((VellumDocument) shared).isCommitNeeded());
		} finally {
			shared.close(UnsavedChanges.DISCARD, demoSignIn(), monitor);
		}
	}

	@Test
	void spi09_saveOnAsksBeforeLeavingTheHistoryBehind() throws Exception {
		EDocument onCdo = createLibrary(DemoServer.CDO.newDocument("history-" + System.nanoTime()));
		URI target = file("history.library");
		List<String> asked = new ArrayList<>();
		// docs:start save-on-feature
		EDocumentWarningHandler askUser = warning -> {
			// EDOC-801: "XMI can't keep the version history of history-..."
			asked.add(warning.getMessage());
			return EDocumentWarningHandler.Decision.CONTINUE;
		};
		EDocument copy = onCdo.saveOn(target, Map.of(EDocument.OPTION_WARNING_HANDLER, askUser), monitor);
		// docs:end save-on-feature
		copy.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		assertEquals(1, asked.size());
		assertTrue(asked.get(0).startsWith("XMI can't keep the version history of "), asked.get(0));
	}

	@Test
	void adm02_aStoredDocumentIsDeletedAfterAsking() throws Exception {
		URI uri = DemoServer.VELLUM.newDocument("retired-" + System.nanoTime());
		EDocumentEngines.getDefault().create(uri, LibraryFactory.eINSTANCE.createLibrary(), demoSignIn(), monitor)
				.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		List<String> shown = new ArrayList<>();

		// docs:start administration
		EDocumentEngine engine = EDocumentEngines.getDefault().getEngine(uri);
		EDocumentAdministration administration = engine.getAdministration();
		if (administration != null) { // null on XMI
			Map<String, Object> options = new HashMap<>(demoSignIn());
			EDocumentDetails details = administration.getDetails(uri, options, monitor);
			options.put(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
				// EDOC-110. Ask the user here: without this handler nothing is deleted.
				shown.add(warning.getMessage() + " Last changed by " + details.lastChangedBy());
				return EDocumentWarningHandler.Decision.CONTINUE;
			});
			administration.delete(uri, options, monitor);
		}
		// docs:end administration
		assertEquals(1, shown.size());
		assertFalse(engine.getNamespace().exists(uri));
	}

	@Test
	void adm03_anAdministratorGivesAndTakesAccess() throws Exception {
		URI uri = DemoServer.VELLUM.newDocument("shared-" + System.nanoTime());
		EDocumentEngines.getDefault().create(uri, LibraryFactory.eINSTANCE.createLibrary(), demoSignIn(), monitor)
				.close(UnsavedChanges.DISCARD, Map.of(), monitor);
		EDocumentAdministration administration = EDocumentEngines.getDefault().getEngine(uri).getAdministration();
		Map<String, Object> options = demoSignIn();
		List<String> shown = new ArrayList<>();

		// docs:start access
		if (administration != null && administration.hasAccess()) { // Vellum and EMFStore
			administration.grant(uri, "ana", Role.WRITER, options, monitor);
			for (Map.Entry<String, Role> entry : administration.getAccess(uri, options, monitor).entrySet()) {
				shown.add(entry.getKey() + ": " + entry.getValue());
			}
			administration.revoke(uri, "ana", options, monitor);
		}
		// docs:end access
		assertEquals(2, shown.size(), shown.toString());
		assertEquals("ana: WRITER", shown.get(0));
		assertEquals(1, administration.getAccess(uri, options, monitor).size());
	}
}
