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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.examples.library.Book;
import com.humanfactor.emf.bindery.examples.library.Library;
import com.humanfactor.emf.bindery.examples.showcase.CreateSamplesHandler;
import com.humanfactor.emf.bindery.examples.showcase.DemoServer;
import com.humanfactor.emf.bindery.examples.showcase.DemoServers;
import com.humanfactor.emf.bindery.examples.showcase.ShowcasePlugin;

/**
 * The showcase as a user tries it: the demo servers start inside the application, the sample libraries are created,
 * and the classics, covers included, move to every server with Save On... (SPI-09, FS-04, SH-05).
 */
class ShowcaseTest {

	static EDocumentEngines engines = EDocumentEngines.getDefault();

	@BeforeAll
	static void startServers() throws Exception {
		DemoServers servers = ShowcasePlugin.servers();
		List<Exception> failures = servers.startAll();
		assertTrue(failures.isEmpty(), () -> failures.toString());
		for (DemoServer server : DemoServer.values()) {
			assertTrue(servers.isRunning(server), server.label());
		}
		// The test run sets StartDemoServers.CREATE_SAMPLES to false, so the samples are made here, once.
		CreateSamplesHandler.create();
	}

	@AfterAll
	static void stopServers() {
		ShowcasePlugin.servers().stopAll();
	}

	static Map<String, Object> signedIn() {
		Map<String, Object> options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
				DemoServer.USER, DemoServer.PASSWORD.toCharArray()));
		options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
		return options;
	}

	static URI classics() {
		return URI.createPlatformResourceURI("/" + CreateSamplesHandler.PROJECT + "/" + CreateSamplesHandler.CLASSICS, true);
	}

	static byte[] read(EDocument document, Book book) throws Exception {
		try (InputStream in = document.getAttachments().read(book.getCover())) {
			return in.readAllBytes();
		}
	}

	static byte[] cover(String file) throws IOException {
		try (InputStream in = DemoServer.class.getResourceAsStream("/samples/covers/" + file)) {
			return in.readAllBytes();
		}
	}

	@Test
	void theClassicsHaveEightBooksWithTheirCovers() throws Exception {
		EDocument document = engines.open(classics(), Map.of(), new BasicMonitor());
		try {
			Library library = (Library) document.getRoot();
			assertEquals(8, library.getBooks().size());
			assertEquals(7, library.getAuthors().size(), "Jane Austen wrote two");
			assertEquals("Moby-Dick", library.getFeatured().getTitle());
			assertArrayEquals(cover("dracula.png"), read(document, library.getBooks().get(7)));
			assertFalse(ResourcesPlugin.getWorkspace().getRoot().getProject(CreateSamplesHandler.PROJECT)
					.getFolder(CreateSamplesHandler.CLASSICS + ".partitions").exists(), "the classics are one file");
		} finally {
			document.close(UnsavedChanges.DISCARD, Map.of(), new BasicMonitor());
		}
	}

	@Test
	void spi09_theClassicsMoveToEveryDemoServerWithTheirCovers() throws Exception {
		for (DemoServer server : DemoServer.values()) {
			EDocument source = engines.open(classics(), Map.of(), new BasicMonitor());
			EDocument target;
			try {
				target = source.saveOn(server.newDocument("classics-" + System.nanoTime()), signedIn(), new BasicMonitor());
			} finally {
				source.close(UnsavedChanges.DISCARD, Map.of(), new BasicMonitor());
			}
			URI uri = target.getURI();
			target.close(UnsavedChanges.SAVE, signedIn(), new BasicMonitor());

			EDocument reopened = engines.open(uri, signedIn(), new BasicMonitor());
			try {
				Library library = (Library) reopened.getRoot();
				assertEquals(8, library.getBooks().size(), server.label());
				assertEquals("Moby-Dick", library.getFeatured().getTitle(), server.label());
				assertArrayEquals(cover("pride-and-prejudice.png"), read(reopened, library.getBooks().get(0)),
						server.label());
			} finally {
				reopened.close(UnsavedChanges.DISCARD, signedIn(), new BasicMonitor());
			}
		}
	}

	@Test
	void web07_theDemoVellumServerAnswersTheBrowserShowcase() throws Exception {
		HttpClient http = HttpClient.newHttpClient();
		for (String origin : List.of("http://localhost:5199", "https://sdybiec.github.io")) {
			HttpResponse<Void> answer = http.send(preflight(origin), HttpResponse.BodyHandlers.discarding());
			assertEquals(origin, answer.headers().firstValue("Access-Control-Allow-Origin").orElse(null),
					"WEB-07: the browser showcase at " + origin + " may call the demo Vellum server");
		}
		HttpResponse<Void> other = http.send(preflight("https://elsewhere.example.com"),
				HttpResponse.BodyHandlers.discarding());
		assertFalse(other.headers().firstValue("Access-Control-Allow-Origin").isPresent(),
				"no other site may call the demo Vellum server");
	}

	private static HttpRequest preflight(String origin) {
		return HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + DemoServer.VELLUM.port() + "/projects"))
				.method("OPTIONS", HttpRequest.BodyPublishers.noBody()).header("Origin", origin)
				.header("Access-Control-Request-Method", "GET").build();
	}

	@Test
	void fs03_theLargeLibraryIsPartitionedAndOpensWithAnEvictionBudget() throws Exception {
		IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(CreateSamplesHandler.PROJECT);
		assertTrue(project.getFolder(CreateSamplesHandler.LARGE + ".partitions").exists(), "written partitioned");
		URI uri = URI.createPlatformResourceURI("/" + CreateSamplesHandler.PROJECT + "/" + CreateSamplesHandler.LARGE, true);
		EDocument document = engines.open(uri, Map.of(XmiDocumentEngine.OPTION_EVICTION_BUDGET, 50), new BasicMonitor());
		try {
			Library library = (Library) document.getRoot();
			assertEquals(CreateSamplesHandler.LARGE_BOOKS, library.getBooks().size());
			assertNotNull(library.getBooks().get(CreateSamplesHandler.LARGE_BOOKS - 1).getTitle());
		} finally {
			document.close(UnsavedChanges.DISCARD, Map.of(), new BasicMonitor());
		}
	}
}
