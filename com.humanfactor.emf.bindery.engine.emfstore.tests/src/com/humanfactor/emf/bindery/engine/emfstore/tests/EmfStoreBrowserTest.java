/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.tests;

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.titles;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.EcoreResourceFactoryImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.tests.contract.ContractModel;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/**
 * WEB-08: the EMFStore engine for browsers, {@code web-emfstore/}, works on the projects of the desktop engine. The
 * desktop makes the projects, Node.js or Chromium runs the browser engine's tests on them, and the desktop then opens
 * what they left.
 */
class EmfStoreBrowserTest {

	private static final int PROJECTS = 45;

	@TempDir
	private Path folder;

	@Test
	@DisabledOnOs(value = OS.WINDOWS, disabledReason = "CI runs the browser packages' tests on Linux only")
	void nodeAndTheDesktopWorkOnTheSameProjects() throws Exception {
		workOnTheSameProjects("test:server", "node_modules/vitest", "npm ci");
	}

	/** A page differs from Node.js: the server has to allow its origin, and it can keep few connections open. */
	@Test
	@DisabledOnOs(value = OS.WINDOWS, disabledReason = "CI runs the browser packages' tests on Linux only")
	void chromiumAndTheDesktopWorkOnTheSameProjects() throws Exception {
		workOnTheSameProjects("test:chromium", "node_modules/playwright",
				"npm install --no-save playwright@1 and npx playwright install chromium");
	}

	private void workOnTheSameProjects(String script, String needed, String install) throws Exception {
		Path tests = browserEngine();
		if (!Files.isDirectory(tests.resolve(needed))) {
			assertTrue(System.getenv("CI") == null, "Run " + install + " in web-emfstore before the build");
			assumeTrue(false, "Run " + install + " in web-emfstore for this test");
		}
		TestServer server = TestServer.start();
		TestServer.deleteLocalCopies();
		EmfStoreDocumentEngine desktop = engine();
		try {
			List<String> projects = new ArrayList<>();
			for (int i = 0; i < PROJECTS; i++) {
				URI project = server.newProject("Browser " + i);
				EDocument orders = desktop.create(project.appendSegments(new String[] { "sales", "Orders" }),
						tracker("Order 1", "Order 2"), options(), null);
				desktop.create(project.appendSegments(new String[] { "shared", "Products" }), tracker("Product 1"),
						options(), null);
				orders.getSynchronization().commit(options(), null);
				projects.add(project.segment(0));
			}
			EDocument old = desktop.create(server.uri().appendSegments(new String[] { "new", "Old" }), tracker("One"),
					options(), null);

			Path setup = folder.resolve("setup.json");
			Files.writeString(setup, """
					{"url": "%s", "server": "localhost:%d", "user": "%s", "password": "%s", "model": "%s",
					"projects": ["%s"], "old": "%s"}""".formatted(server.webUrl(), server.port(), TestServer.SUPER_USER,
					TestServer.SUPER_PASSWORD, saveModel(), String.join("\", \"", projects), old.getURI().segment(0)));
			run(tests, script, setup, server.certificate());

			old.getSynchronization().update(options(), null);
			assertEquals(List.of("One"), titles(old));
			EDocument second = desktop.open(old.getURI().trimSegments(1).appendSegments(new String[] { "sales", "Second" }),
					options(), null);
			assertEquals(List.of("Two"), titles(second), "a document and a folder the browser made");
		} finally {
			desktop.dispose();
			TestServer.deleteLocalCopies();
		}
	}

	private static EmfStoreDocumentEngine engine() {
		EmfStoreDocumentEngine engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(Duration.ZERO);
		return engine;
	}

	private static Map<String, Object> options() {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	/** @return web-emfstore, in the checkout this test runs from */
	private static Path browserEngine() {
		for (Path at = Path.of("").toAbsolutePath(); at != null; at = at.getParent()) {
			if (Files.isRegularFile(at.resolve("web-emfstore/package.json"))) {
				return at.resolve("web-emfstore");
			}
		}
		throw new AssertionError("No web-emfstore above " + Path.of("").toAbsolutePath());
	}

	private Path saveModel() throws Exception {
		Path file = folder.resolve("tracker.ecore");
		Resource resource = new EcoreResourceFactoryImpl().createResource(URI.createFileURI(file.toString()));
		resource.getContents().add(EcoreUtil.copy(ContractModel.PACKAGE));
		resource.save(null);
		return file;
	}

	private void run(Path tests, String script, Path setup, Path certificate) throws Exception {
		Path output = folder.resolve("output.txt");
		ProcessBuilder builder = new ProcessBuilder("npm", "run", script).directory(tests.toFile())
				.redirectErrorStream(true).redirectOutput(output.toFile());
		builder.environment().put("BINDERY_EMFSTORE_SETUP", setup.toString());
		builder.environment().put("NODE_EXTRA_CA_CERTS", certificate.toString());
		builder.environment().put("NO_COLOR", "1");
		Process process = builder.start();
		try {
			assertTrue(process.waitFor(5, TimeUnit.MINUTES), () -> "The browser tests don't end:\n" + read(output));
			assertEquals(0, process.exitValue(), () -> read(output));
		} finally {
			process.descendants().forEach(ProcessHandle::destroy);
			process.destroy();
		}
	}

	private static String read(Path file) {
		try {
			return Files.readString(file);
		} catch (java.io.IOException e) {
			return e.toString();
		}
	}
}
