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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.examples.library.Library;
import com.humanfactor.emf.bindery.examples.library.LibraryPackage;
import com.humanfactor.emf.bindery.examples.showcase.DemoServer;
import com.humanfactor.emf.bindery.examples.showcase.ShowcasePlugin;

/**
 * WEB-08, WEB-09: the browser showcase, {@code examples/showcase-web}, edits a library on the desktop showcase's
 * EMFStore server, offline too. Chromium runs {@code test/offline}, which asks for a commit from the desktop meanwhile.
 */
class BrowserShowcaseTest {

	@TempDir
	private Path folder;

	@Test
	@DisabledOnOs(value = OS.WINDOWS, disabledReason = "CI runs the browser showcase on Linux only")
	void web09_theBrowserShowcaseWorksOfflineWithTheDemoServer() throws Exception {
		Path site = showcase();
		if (!Files.isRegularFile(site.resolve("dist/sw.js"))) {
			assertTrue(System.getenv("CI") == null, "Build examples/showcase-web before the tests");
			assumeTrue(false, "Run npm ci and npm run build in examples/showcase-web for this test");
		}
		ShowcaseTest.startServers();
		EmfStoreDocument document = null;
		try {
			String name = "offline-" + System.nanoTime();
			EDocument classics = ShowcaseTest.engines.open(ShowcaseTest.classics(), Map.of(), new BasicMonitor());
			try {
				document = (EmfStoreDocument) classics.saveOn(DemoServer.EMFSTORE.newDocument(name),
						ShowcaseTest.signedIn(), new BasicMonitor());
			} finally {
				classics.close(UnsavedChanges.DISCARD, Map.of(), new BasicMonitor());
			}
			Path ask = folder.resolve("ask");
			Path done = folder.resolve("done");
			Path output = folder.resolve("output.txt");
			ProcessBuilder builder = new ProcessBuilder("npm", "run", "test:offline").directory(site.toFile())
					.redirectErrorStream(true).redirectOutput(output.toFile());
			builder.environment().putAll(Map.of("SHOWCASE_PROJECT", name, "SHOWCASE_ASK", ask.toString(),
					"SHOWCASE_DONE", done.toString()));
			Process process = builder.start();
			try {
				long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2);
				while (!Files.exists(ask) && process.isAlive()) {
					assertTrue(System.nanoTime() < deadline, () -> "The browser doesn't get offline:\n" + read(output));
					Thread.sleep(50);
				}
				assertTrue(Files.exists(ask), () -> read(output));
				commitFromTheDesktop(document);
				Files.createFile(done);
				assertTrue(process.waitFor(2, TimeUnit.MINUTES), () -> "The browser test doesn't end:\n" + read(output));
				assertEquals(0, process.exitValue(), () -> read(output));
			} finally {
				process.descendants().forEach(ProcessHandle::destroy);
				process.destroy();
			}
			document.update(ShowcaseTest.signedIn(), new BasicMonitor());
			assertTrue(((Library) document.getRoot()).getBooks().stream()
					.anyMatch(book -> "Written offline".equals(book.getTitle())), "the desktop gets what was written offline");
		} finally {
			if (document != null) {
				document.close(UnsavedChanges.DISCARD, ShowcaseTest.signedIn(), new BasicMonitor());
			}
			ShowcaseTest.stopServers();
		}
	}

	@Test
	void theEmfStoreServerSaysWhichPortIsInUse() throws Exception {
		try (ServerSocket taken = new ServerSocket(DemoServer.EMFSTORE_WEB_PORT)) {
			IOException failure = assertThrows(IOException.class, () -> ShowcasePlugin.servers().start(DemoServer.EMFSTORE));
			assertTrue(failure.getMessage().startsWith("Port " + taken.getLocalPort() + " is in use"), failure::getMessage);
			assertFalse(ShowcasePlugin.servers().isRunning(DemoServer.EMFSTORE));
		}
	}

	private static void commitFromTheDesktop(EmfStoreDocument document) throws Exception {
		document.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(document.getEditingDomain(),
						((Library) document.getRoot()).getBooks().get(7), LibraryPackage.Literals.BOOK__TITLE,
						"Written on the desktop"));
		document.commit(ShowcaseTest.signedIn(), new BasicMonitor());
	}

	/** @return examples/showcase-web, in the checkout this test runs from */
	private static Path showcase() {
		for (Path at = Path.of("").toAbsolutePath(); at != null; at = at.getParent()) {
			if (Files.isRegularFile(at.resolve("examples/showcase-web/package.json"))) {
				return at.resolve("examples/showcase-web");
			}
		}
		throw new AssertionError("No examples/showcase-web above " + Path.of("").toAbsolutePath());
	}

	private static String read(Path file) {
		try {
			return Files.readString(file);
		} catch (IOException e) {
			return e.toString();
		}
	}
}
