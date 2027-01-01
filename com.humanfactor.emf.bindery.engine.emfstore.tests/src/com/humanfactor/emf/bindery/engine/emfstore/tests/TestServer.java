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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.ESServer;
import org.eclipse.emf.emfstore.client.ESUsersession;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.eclipse.emf.emfstore.internal.client.model.ESWorkspaceProviderImpl;
import org.eclipse.emf.emfstore.internal.client.model.ProjectSpace;
import org.eclipse.emf.emfstore.internal.client.model.Usersession;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESLocalProjectImpl;
import org.eclipse.emf.emfstore.internal.server.EMFStoreController;
import org.eclipse.emf.emfstore.internal.server.ServerConfiguration;
import org.eclipse.emf.emfstore.internal.server.admin.ServerCalls;
import org.eclipse.emf.emfstore.server.exceptions.ESException;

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

	private static TestServer started;

	private final int port;
	private final Path certificate;
	private final URI uri;
	private ESUsersession superUser;

	private TestServer(int port, Path certificate, URI uri) {
		this.port = port;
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
		EmfStoreDocumentEngine.setWorkspaceFolder(Files.createDirectories(folder.resolve("client")));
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
		// Accounts, whose passwords the server then keeps itself.
		properties.setProperty(ServerConfiguration.AUTHENTICATION_POLICY, "model");
		properties.setProperty(ServerConfiguration.KEYSTORE_ALIAS, ALIAS);
		properties.setProperty(ServerConfiguration.KEYSTORE_PASSWORD, PASSWORD);
		// The interface for browsers, on a free port, for the pages of web-emfstore's tests (vitest.config.mjs).
		properties.setProperty(ServerConfiguration.WEB_PORT, "0");
		properties.setProperty(ServerConfiguration.WEB_ORIGINS, "http://localhost:47804");
		// Without a super user password the server makes one up.
		properties.setProperty(ServerConfiguration.SUPER_USER_PASSWORD, SUPER_PASSWORD);
		Path conf = Path.of(ServerConfiguration.getConfFile());
		Files.createDirectories(conf.getParent());
		try (OutputStream out = Files.newOutputStream(conf)) {
			properties.store(out, "Bindery's EMFStore tests");
		}

		EMFStoreController.runAsNewThread(); // stops with the test runtime
		awaitListening(port);

		URI uri = new EmfStoreDocumentEngine().addServer("localhost", port, Files.newInputStream(certificate));
		started = new TestServer(port, certificate, uri);
		return started;
	}

	int port() {
		return port;
	}

	Path certificate() {
		return certificate;
	}

	/** @return the address of the interface for browsers */
	String webUrl() {
		return "https://localhost:" + EMFStoreController.getInstance().getWebServer().getPort();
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

	/**
	 * Makes the server forget every session this client holds, as when it restarts.
	 *
	 * @return how many there were
	 */
	int forgetSessions() {
		int forgotten = 0;
		for (Usersession session : ESWorkspaceProviderImpl.getInstance().getInternalWorkspace().getUsersessions()) {
			if (session.getSessionId() != null) {
				EMFStoreController.getInstance().getAccessControl().getSessions().remove(session.getSessionId().toAPI());
				forgotten++;
			}
		}
		return forgotten;
	}

	/**
	 * Makes the next engine work on local copies of its own, as another user's does: checks every shared project out
	 * again and puts the new copies first, where an engine finds them. Open documents keep theirs.
	 */
	void newUser() throws Exception {
		ESWorkspaceProviderImpl workspaces = ESWorkspaceProviderImpl.getInstance();
		Set<String> projects = new HashSet<>();
		for (ESLocalProject local : workspaces.getWorkspace().getLocalProjects()) {
			if (local.isShared()) {
				projects.add(local.getGlobalProjectId().getId());
			}
		}
		for (ESRemoteProject remote : server().getRemoteProjects(superUser())) {
			if (projects.contains(remote.getGlobalProjectId().getId())) {
				ESLocalProject copy = remote.checkout(remote.getProjectName(), superUser(), new NullProgressMonitor());
				ProjectSpace space = ((ESLocalProjectImpl) copy).toInternalAPI();
				RunESCommand.run(() -> {
					workspaces.getInternalWorkspace().getProjectSpaces().move(0, space);
					return null;
				});
			}
		}
	}

	/** Shares a project that holds a small Ecore model and no folders. @return its address */
	URI newProject(String name) throws Exception {
		ESLocalProject project = ESWorkspaceProvider.INSTANCE.getWorkspace().createLocalProject(name);
		RunESCommand.run(() -> {
			project.getModelElements().add(EcoreFactory.eINSTANCE.createEPackage());
			return null;
		});
		project.shareProject(superUser(), new NullProgressMonitor());
		URI address = uri.appendSegment(project.getGlobalProjectId().getId());
		project.delete(new NullProgressMonitor());
		return address;
	}

	/** Deletes the copy that {@link #newUser} put first. */
	static void deleteNewestCopy() throws Exception {
		ESWorkspaceProvider.INSTANCE.getWorkspace().getLocalProjects().get(0).delete(new NullProgressMonitor());
	}

	static void deleteLocalCopies() throws Exception {
		for (ESLocalProject local : List.copyOf(ESWorkspaceProvider.INSTANCE.getWorkspace().getLocalProjects())) {
			local.delete(new NullProgressMonitor());
		}
	}

	/** Puts the server in maintenance, as its operator does, or ends it if {@code reason} is null. */
	static void maintenance(String reason) {
		ServerCalls.getInstance().setMaintenance(reason);
	}

	/** @return a session of the super user, signed in on first call */
	synchronized ESUsersession superUser() throws ESException {
		if (superUser == null || !superUser.isLoggedIn() || !knows(superUser)) {
			superUser = server().login(SUPER_USER, SUPER_PASSWORD);
		}
		return superUser;
	}

	/** @return whether the server still has the session, which another test may have ended; the client can't tell */
	private static boolean knows(ESUsersession session) {
		try {
			EMFStoreController.getInstance().getAccessControl().getSessions().isValid(session.getSessionId());
			return true;
		} catch (ESException ended) {
			return false;
		}
	}

	/** Stops the server, until {@link #startAgain}. */
	synchronized void stop() throws Exception {
		EMFStoreController.getInstance().stopServer();
		superUser = null;
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (true) {
			try (ServerSocket socket = new ServerSocket(port)) {
				return;
			} catch (IOException stillOpen) {
				assertTrue(System.nanoTime() < deadline, "the server did not stop listening");
				Thread.sleep(100);
			}
		}
	}

	/** Starts the stopped server with the projects and accounts it had, and no sessions. */
	void startAgain() throws Exception {
		EMFStoreController.runAsNewThread();
		awaitListening(port);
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
