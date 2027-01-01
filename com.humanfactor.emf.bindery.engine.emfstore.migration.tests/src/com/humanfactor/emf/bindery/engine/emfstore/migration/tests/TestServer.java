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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.emfstore.client.ESServer;
import org.eclipse.emf.emfstore.client.ESUsersession;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.eclipse.emf.emfstore.internal.client.model.ModelFactory;
import org.eclipse.emf.emfstore.internal.server.EMFStoreController;
import org.eclipse.emf.emfstore.internal.server.ServerConfiguration;
import org.eclipse.emf.emfstore.server.exceptions.ESException;

import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/**
 * One EMFStore server for every test in this bundle, started in this JVM on a free port, and the client
 * workspace in a temporary folder. EMFStore has one client workspace per runtime, so the tests share it.
 *
 * <p>This makes the server's keystore with the JDK's keytool, and gives the client its certificate through
 * {@link EmfStoreDocumentEngine#addServer}.</p>
 */
final class TestServer {

	static final String SUPER_USER = "super";
	static final String SUPER_PASSWORD = "super";

	private static final String ALIAS = "bindery-test";
	private static final String PASSWORD = "bindery-test";

	/** The system property that starts EMFStore's server in its migration mode. */
	private static final String MIGRATION_MODE = "emfstore.migration";

	private static TestServer started;
	private static Path clientFolder;
	private static EDocumentException openWithBrokenCopy;

	private final int port;
	private final int webPort;
	private final Path certificate;
	private final URI uri;
	private ESUsersession superUser;

	private TestServer(int port, int webPort, Path certificate, URI uri) {
		this.port = port;
		this.webPort = webPort;
		this.certificate = certificate;
		this.uri = uri;
	}

	/** @return the server, started on first call */
	static synchronized TestServer start() throws Exception {
		if (started != null) {
			return started;
		}
		Path folder = Files.createTempDirectory("bindery-emfstore-");
		Path serverHome = Files.createDirectories(folder.resolve("server"));
		System.setProperty(ServerLocation.PROPERTY, serverHome.toString());
		clientFolder = Files.createDirectories(folder.resolve("client"));
		EmfStoreDocumentEngine.setWorkspaceFolder(clientFolder);
		int port = freePort();

		Path keyStore = Path.of(ServerConfiguration.getServerKeyStorePath());
		Files.createDirectories(keyStore.getParent());
		keytool("-genkeypair", "-alias", ALIAS, "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname",
				"CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-storetype", "JKS", "-keystore",
				keyStore.toString(), "-storepass", PASSWORD, "-keypass", PASSWORD);
		Path certificate = folder.resolve("server.cer");
		keytool("-exportcert", "-rfc", "-alias", ALIAS, "-keystore", keyStore.toString(), "-storepass", PASSWORD,
				"-file", certificate.toString());

		// Start from the server's own defaults, which it reads but does not fill in where a setting is missing.
		Properties properties = new Properties();
		try (InputStream in = ServerConfiguration.class.getResourceAsStream(ServerConfiguration.ES_PROPERTIES)) {
			properties.load(in);
		}
		properties.setProperty(ServerConfiguration.PORT, Integer.toString(port));
		// The interface for browsers, on a port that stays the same when the server starts again.
		int webPort = freePort();
		properties.setProperty(ServerConfiguration.WEB_PORT, Integer.toString(webPort));
		properties.setProperty(ServerConfiguration.KEYSTORE_ALIAS, ALIAS);
		properties.setProperty(ServerConfiguration.KEYSTORE_PASSWORD, PASSWORD);
		// Without a super user password the server makes one up.
		properties.setProperty(ServerConfiguration.SUPER_USER_PASSWORD, SUPER_PASSWORD);
		Path conf = Path.of(ServerConfiguration.getConfFile());
		Files.createDirectories(conf.getParent());
		try (OutputStream out = Files.newOutputStream(conf)) {
			properties.store(out, "Bindery's EMFStore tests");
		}

		EMFStoreController.runAsNewThread(); // stops with the test runtime
		awaitListening(port);

		openWithBrokenCopy = openWithBrokenCopy(port);
		URI uri = new EmfStoreDocumentEngine().addServer("localhost", port, Files.newInputStream(certificate));
		started = new TestServer(port, webPort, certificate, uri);
		return started;
	}

	/**
	 * Opens a document before EMFStore's workspace has started, while the workspace has a local copy of an
	 * older version that can't be read. The workspace starts once per runtime, so this can't be a test of its own.
	 */
	private static EDocumentException openWithBrokenCopy(int port) throws Exception {
		Resource workspace = new XMIResourceImpl(
				URI.createFileURI(clientFolder.resolve("workspace.ucw").toString()));
		workspace.getContents().add(ModelFactory.eINSTANCE.createWorkspace());
		workspace.save(null);
		Path copy = Files.createDirectories(clientFolder.resolve("ps-broken"));
		Path model = Files.writeString(copy.resolve("project.ecp"),
				"<?xml version=\"1.0\"?>\n<Tracker:Board xmlns:Tracker=\"" + TrackerEvolution.OLD + "\"");
		EDocumentException refused = assertThrows(EDocumentException.class,
				() -> new EmfStoreDocumentEngine().open(URI.createURI("emfstore://localhost:" + port + "/any"), null, null));
		Files.delete(model);
		Files.delete(copy);
		return refused;
	}

	/** @return how Open failed while a local copy in the workspace couldn't be upgraded */
	static EDocumentException openWithBrokenCopy() {
		return openWithBrokenCopy;
	}

	/** @return the folder of the client workspace, which holds a {@code ps-*} folder for each local copy */
	static Path clientFolder() {
		return clientFolder;
	}

	int port() {
		return port;
	}

	/** @return the address of the interface for browsers */
	String webUrl() {
		return "https://localhost:" + webPort;
	}

	Path certificate() {
		return certificate;
	}

	/** @return {@code emfstore://localhost:<port>} */
	URI uri() {
		return uri;
	}

	/** @return EMFStore's client entry for the server */
	ESServer server() {
		for (ESServer server : ESWorkspaceProvider.INSTANCE.getWorkspace().getServers()) {
			if ("localhost".equals(server.getURL()) && server.getPort() == port) {
				return server;
			}
		}
		throw new AssertionError("The client doesn't know the test server");
	}

	/** @return a session of the super user, signed in on first call */
	synchronized ESUsersession superUser() throws ESException {
		if (superUser == null || !superUser.isLoggedIn()) {
			superUser = server().login(SUPER_USER, SUPER_PASSWORD);
		}
		return superUser;
	}

	/**
	 * Upgrades the server's projects as an administrator does after installing a new version of the application: stops
	 * the server, runs it once in EMFStore's migration mode ({@code -Demfstore.migration=true}), which runs the
	 * installed migrator over the stored projects and then ends without serving, and starts it again.
	 */
	synchronized void migrate() throws Exception {
		EMFStoreController.getInstance().stopServer();
		awaitClosed(port);
		superUser = null;
		System.setProperty(MIGRATION_MODE, "true");
		try {
			EMFStoreController.runAsNewThread();
			// The migration run ends without serving, but leaves itself as the running server.
			if (EMFStoreController.getInstance() != null) {
				EMFStoreController.getInstance().stopServer();
			}
		} finally {
			System.clearProperty(MIGRATION_MODE);
		}
		EMFStoreController.runAsNewThread();
		awaitListening(port);
	}

	private static void awaitClosed(int port) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (System.nanoTime() < deadline) {
			try (ServerSocket socket = new ServerSocket(port)) {
				return;
			} catch (IOException stillOpen) {
				Thread.sleep(100);
			}
		}
		throw new AssertionError("The EMFStore server did not stop listening on port " + port);
	}

	private static void awaitListening(int port) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (System.nanoTime() < deadline) {
			try (Socket socket = new Socket("localhost", port)) {
				return;
			} catch (IOException notYet) {
				Thread.sleep(100);
			}
		}
		throw new AssertionError("The EMFStore server did not start listening on port " + port);
	}

	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	private static void keytool(String... arguments) throws Exception {
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
		command.addAll(List.of(arguments));
		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
		String output = new String(process.getInputStream().readAllBytes());
		assertTrue(process.waitFor(60, TimeUnit.SECONDS), "keytool did not finish");
		assertEquals(0, process.exitValue(), () -> "keytool failed: " + output);
	}
}
