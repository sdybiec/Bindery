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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.EcoreResourceFactoryImpl;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.emfstore.migration.cambium.CambiumUpgraders;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/**
 * SPI-05, EDOC-206: the browser's engine, {@code web-emfstore/}, has local copies with changes while the server
 * upgrades its projects (05-browser.md, Working offline, Model upgrades). Node.js runs {@code upgrade-test/}, which
 * says when its copies are ready and waits for the upgrade.
 */
class EmfStoreBrowserUpgradingTest {

	@TempDir
	private Path folder;

	@Test
	@DisabledOnOs(value = OS.WINDOWS, disabledReason = "CI runs the browser packages' tests on Linux only")
	void edoc206_changesInTheBrowserFromBeforeTheUpgradeAreKeptReadOnly() throws Exception {
		Path tests = browserEngine();
		if (!Files.isDirectory(tests.resolve("node_modules/vitest"))) {
			assertTrue(System.getenv("CI") == null, "Run npm ci in web-emfstore before the build");
			assumeTrue(false, "Run npm ci in web-emfstore for this test");
		}
		TrackerEvolution tracker = TrackerEvolution.get();
		CambiumUpgraders.getDefault().register(tracker.upgrader());
		TestServer server = TestServer.start();
		TrackerEvolution.Version old = tracker.version(TrackerEvolution.OLD);
		EmfStoreDocumentEngine desktop = new EmfStoreDocumentEngine();
		desktop.setPollInterval(Duration.ZERO);
		try {
			// EMFStore keeps no checksum for a project's first version, so the server refuses the copies differently.
			String first = project(desktop, server, old, "First version", false);
			String second = project(desktop, server, old, "Second version", true);
			String unchanged = project(desktop, server, old, "No changes", true);
			Path ready = folder.resolve("ready");
			Path upgraded = folder.resolve("upgraded");
			Path setup = folder.resolve("setup.json");
			Files.writeString(setup, """
					{"url": "%s", "server": "localhost:%d", "user": "%s", "password": "%s", "model": "%s",
					"newer": "%s", "projects": ["%s", "%s"], "unchanged": "%s", "ready": "%s", "upgraded": "%s"}"""
					.formatted(server.webUrl(), server.port(), TestServer.SUPER_USER, TestServer.SUPER_PASSWORD,
							save(old, "old.ecore"), save(tracker.version(TrackerEvolution.NEW), "new.ecore"), first,
							second, unchanged, ready, upgraded));

			Path output = folder.resolve("output.txt");
			ProcessBuilder builder = new ProcessBuilder("npm", "run", "test:upgrade").directory(tests.toFile())
					.redirectErrorStream(true).redirectOutput(output.toFile());
			builder.environment().put("BINDERY_EMFSTORE_SETUP", setup.toString());
			builder.environment().put("NODE_EXTRA_CA_CERTS", server.certificate().toString());
			builder.environment().put("NO_COLOR", "1");
			Process process = builder.start();
			try {
				long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2);
				while (!Files.exists(ready) && process.isAlive()) {
					assertTrue(System.nanoTime() < deadline, () -> "The browser's copies aren't ready:\n" + read(output));
					Thread.sleep(50);
				}
				assertTrue(Files.exists(ready), () -> read(output));
				server.migrate();
				Files.createFile(upgraded);
				assertTrue(process.waitFor(2, TimeUnit.MINUTES), () -> "The browser tests don't end:\n" + read(output));
				assertEquals(0, process.exitValue(), () -> read(output));
			} finally {
				process.descendants().forEach(ProcessHandle::destroy);
				process.destroy();
			}
		} finally {
			desktop.dispose();
		}
	}

	/** Shares a project with the issues One and Two. @return its ID */
	private static String project(EmfStoreDocumentEngine desktop, TestServer server, TrackerEvolution.Version old,
			String name, boolean isChanged) throws Exception {
		Map<String, Object> options = Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
		EmfStoreDocument document = (EmfStoreDocument) desktop.create(
				server.uri().appendSegment("new").appendSegment(name), old.newBoard(name, "One", "Two"), options, null);
		if (isChanged) {
			document.getEditingDomain().getCommandStack().execute(SetCommand.create(document.getEditingDomain(),
					document.getRoot(), old.boardName(), name + " of the board"));
			document.commit(options, null);
		}
		String project = document.getURI().segment(0);
		document.close(EDocument.UnsavedChanges.DISCARD, options, null);
		return project;
	}

	private Path save(TrackerEvolution.Version version, String name) throws IOException {
		Path file = folder.resolve(name);
		Resource resource = new EcoreResourceFactoryImpl().createResource(URI.createFileURI(file.toString()));
		EPackage ePackage = version.board().getEPackage();
		resource.getContents().add(EcoreUtil.copy(ePackage));
		resource.save(null);
		return file;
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

	private static String read(Path file) {
		try {
			return Files.readString(file);
		} catch (IOException e) {
			return e.toString();
		}
	}
}
