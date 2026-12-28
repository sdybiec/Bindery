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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.examples.catalog.CatalogApplication;
import com.humanfactor.emf.bindery.examples.catalog.CatalogServer;
import com.humanfactor.emf.bindery.examples.catalog.LibraryCatalog;
import com.humanfactor.emf.bindery.examples.library.Author;
import com.humanfactor.emf.bindery.examples.library.Book;
import com.humanfactor.emf.bindery.examples.library.Library;
import com.humanfactor.emf.bindery.examples.library.LibraryFactory;
import com.humanfactor.emf.bindery.examples.library.LibraryPackage;
import com.humanfactor.emf.bindery.examples.showcase.DemoServer;
import com.humanfactor.emf.bindery.examples.showcase.DemoServers;
import com.humanfactor.emf.bindery.examples.showcase.ShowcasePlugin;

/** The web catalog, a web application on a replica (REP-01 to REP-05), against the showcase's demo servers. */
class CatalogTest {

	static final HttpClient http = HttpClient.newHttpClient();

	@BeforeAll
	static void startServers() {
		List<Exception> failures = ShowcasePlugin.servers().startAll();
		assertTrue(failures.isEmpty(), () -> failures.toString());
	}

	@AfterAll
	static void stopServers() {
		ShowcasePlugin.servers().stopAll();
	}

	/** Shares a library with one book, and leaves it open. */
	static EDocument share(DemoServer server) throws Exception {
		Library library = LibraryFactory.eINSTANCE.createLibrary();
		library.setName("Sea \"stories\"");
		Author author = LibraryFactory.eINSTANCE.createAuthor();
		author.setName("Herman Melville");
		library.getAuthors().add(author);
		Book book = LibraryFactory.eINSTANCE.createBook();
		book.setTitle("Moby-Dick");
		book.setYear(1851);
		book.setSummary("A captain hunts the whale that maimed him.");
		book.getAuthors().add(author);
		library.getBooks().add(book);
		return EDocumentEngines.getDefault().create(server.newDocument("catalog-" + System.nanoTime()), library,
				ShowcaseTest.signedIn(), new BasicMonitor());
	}

	static void retitle(EDocument document, String title) throws Exception {
		Book book = ((Library) document.getRoot()).getBooks().get(0);
		document.getCommandStack().execute(SetCommand.create(document.getEditingDomain(), book,
				LibraryPackage.Literals.BOOK__TITLE, title));
		document.save(Map.of(), new BasicMonitor());
		document.getSynchronization().commit(ShowcaseTest.signedIn(), new BasicMonitor());
	}

	static LibraryCatalog catalog(URI uri, Path folder) throws Exception {
		return new LibraryCatalog(uri, CatalogApplication.options(DemoServer.USER, DemoServer.PASSWORD,
				folder == null ? null : folder.toString()));
	}

	static HttpResponse<String> get(CatalogServer server, String path, String... headers) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(java.net.URI.create(server.getAddress() + path))
				.timeout(Duration.ofSeconds(30));
		if (headers.length > 0) {
			request.headers(headers);
		}
		return http.send(request.build(), BodyHandlers.ofString());
	}

	static void await(String what, BooleanSupplier condition) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (!condition.getAsBoolean()) {
			assertTrue(System.nanoTime() < deadline, what);
			Thread.sleep(50);
		}
	}

	@Test
	void rep03_thePageHearsOfACommitAndGetsTheNewContent() throws Exception {
		for (DemoServer engine : List.of(DemoServer.VELLUM, DemoServer.EMFSTORE)) {
			EDocument document = share(engine);
			try (LibraryCatalog catalog = catalog(document.getURI(), null);
					CatalogServer server = new CatalogServer(catalog, 0)) {
				HttpResponse<String> first = get(server, "api/library");
				assertEquals(200, first.statusCode());
				assertTrue(first.body().startsWith("{\"name\":\"Sea \\\"stories\\\"\",\"books\":[{\"id\":"), first.body());
				assertTrue(first.body().endsWith("\"title\":\"Moby-Dick\",\"year\":1851,\"authors\":[\"Herman Melville\"]}]}"),
						first.body());
				String tag = first.headers().firstValue("ETag").orElseThrow();
				assertEquals(304, get(server, "api/library", "If-None-Match", tag).statusCode(), engine.label());

				HttpResponse<InputStream> events = http.send(
						HttpRequest.newBuilder(java.net.URI.create(server.getAddress() + "api/events")).build(),
						BodyHandlers.ofInputStream());
				try (BufferedReader lines = new BufferedReader(
						new InputStreamReader(events.body(), StandardCharsets.UTF_8))) {
					assertEquals("retry: 2000", lines.readLine()); // the page listens from here on
					CompletableFuture<Boolean> heard = CompletableFuture
							.supplyAsync(() -> lines.lines().anyMatch("event: changed"::equals));
					retitle(document, "The Whale");
					assertTrue(heard.get(60, TimeUnit.SECONDS), engine.label());
				}
				HttpResponse<String> second = get(server, "api/library", "If-None-Match", tag);
				assertEquals(200, second.statusCode(), engine.label());
				assertTrue(second.body().contains("\"The Whale\""), second.body());
				assertNotEquals(tag, second.headers().firstValue("ETag").orElseThrow());
			} finally {
				document.close(UnsavedChanges.DISCARD, ShowcaseTest.signedIn(), new BasicMonitor());
			}
		}
	}

	@Test
	void rep02_aBookIsFoundByItsId() throws Exception {
		EDocument document = share(DemoServer.VELLUM);
		try (LibraryCatalog catalog = catalog(document.getURI(), null);
				CatalogServer server = new CatalogServer(catalog, 0)) {
			String id = get(server, "api/library").body().replaceAll(".*\"id\":\"([^\"]*)\".*", "$1");
			String book = get(server, "api/books/" + URI.encodeSegment(id, false)).body();
			assertTrue(book.contains("A captain hunts the whale"), book);
			assertTrue(book.endsWith("\"cover\":null}"), book);
			assertEquals(404, get(server, "api/books/none").statusCode());
			assertEquals(404, get(server, "elsewhere").statusCode());
			HttpResponse<String> page = get(server, "");
			assertTrue(page.body().contains("<title>Library catalog</title>"), page.body());
		} finally {
			document.close(UnsavedChanges.DISCARD, ShowcaseTest.signedIn(), new BasicMonitor());
		}
	}

	@Test
	void rep04_rep05_theCatalogGoesOnAndStartsWithoutItsServer() throws Exception {
		DemoServers servers = ShowcasePlugin.servers();
		EDocument document = share(DemoServer.VELLUM);
		URI uri = document.getURI();
		document.close(UnsavedChanges.DISCARD, ShowcaseTest.signedIn(), new BasicMonitor());
		Path folder = Files.createTempDirectory("bindery-catalog").resolve("library");
		try {
			try (LibraryCatalog catalog = catalog(uri, folder)) {
				assertTrue(catalog.status().json().contains("\"problem\":null"), catalog.status().json());
				servers.stop(DemoServer.VELLUM);
				await("the catalog notices", () -> catalog.status().json().contains("\"problem\":\"EDOC-601\""));
				assertTrue(catalog.overview().json().contains("Moby-Dick"));
			}
			try (LibraryCatalog restarted = catalog(uri, folder)) {
				assertTrue(restarted.overview().json().contains("Moby-Dick"));
				assertTrue(restarted.status().json().contains("\"lastCurrent\":null"), restarted.status().json());
				servers.start(DemoServer.VELLUM);
				await("the catalog catches up", () -> !restarted.status().json().contains("\"lastCurrent\":null"));
				assertTrue(restarted.status().json().contains("\"problem\":null"), restarted.status().json());
			}
		} finally {
			servers.start(DemoServer.VELLUM);
		}
	}

	@Test
	void rep01_anEngineWithoutReplicasIsRefused() throws Exception {
		URI uri = GuideTourTest.file("orders.library"); // an absolute path on Windows too
		assertThrows(IllegalArgumentException.class, () -> catalog(uri, null));
	}

	@Test
	void theShowcaseOffersTheCatalogForASharedVellumLibrary() throws Exception {
		String command = "com.humanfactor.emf.bindery.examples.showcase.showCatalog";
		assertTrue(ShowcaseTest.isEnabled(command, ShowcaseTest.newLibrary(DemoServer.VELLUM)));
		assertFalse(ShowcaseTest.isEnabled(command, ShowcaseTest.newLibrary(DemoServer.CDO)));

		EDocument document = share(DemoServer.VELLUM);
		try {
			String address = ShowcasePlugin.catalog().show(document.getURI());
			assertEquals("http://localhost:47804/", address);
			assertEquals(address, ShowcasePlugin.catalog().show(document.getURI()));
			HttpResponse<String> library = http.send(
					HttpRequest.newBuilder(java.net.URI.create(address + "api/library")).build(), BodyHandlers.ofString());
			assertTrue(library.body().contains("Moby-Dick"), library.body());
		} finally {
			ShowcasePlugin.catalog().close();
			document.close(UnsavedChanges.DISCARD, ShowcaseTest.signedIn(), new BasicMonitor());
		}
	}
}
