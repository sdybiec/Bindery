/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.showcase;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.eclipse.emf.cdo.server.CDOServerUtil;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.db.CDODBUtil;
import org.eclipse.emf.cdo.server.db.IDBStore;
import org.eclipse.emf.cdo.server.net4j.CDONet4jServerUtil;
import org.eclipse.emf.emfstore.internal.server.EMFStoreController;
import org.eclipse.emf.emfstore.internal.server.ServerConfiguration;
import org.eclipse.net4j.Net4jUtil;
import org.eclipse.net4j.db.DBUtil;
import org.eclipse.net4j.tcp.TCPUtil;
import org.eclipse.net4j.util.container.ContainerUtil;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.h2.jdbcx.JdbcDataSource;

import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.repository.launch.ServerLauncher;

/**
 * Starts and stops the showcase's {@link DemoServer demo servers} inside the application. Each keeps its data in its
 * own folder under {@link #folder()}, so what is shared on it is still there after the application restarts.
 */
public final class DemoServers {

	/** Hears a server start or stop. Called on the thread that started or stopped it. */
	public interface Listener {
		void changed(DemoServer server, boolean running);
	}

	/** The system property {@link EmfStoreServerLocation} reads the EMFStore server's folder from. */
	static final String EMFSTORE_FOLDER = "com.humanfactor.emf.bindery.examples.showcase.emfstore";

	private static final String KEY_ALIAS = "bindery-showcase";
	private static final String KEY_PASSWORD = "bindery-showcase";

	private final Path folder;
	private final Map<DemoServer, AutoCloseable> running = new EnumMap<>(DemoServer.class);
	private final List<Listener> listeners = new CopyOnWriteArrayList<>();
	private boolean emfStoreTrusted;

	/** @param folder the folder that holds a subfolder of data for each server */
	public DemoServers(Path folder) {
		this.folder = folder;
	}

	/** @return the folder that holds each server's data */
	public Path folder() {
		return folder;
	}

	public void addListener(Listener listener) {
		listeners.add(listener);
	}

	public void removeListener(Listener listener) {
		listeners.remove(listener);
	}

	/** @return whether {@code server} runs in this application */
	public synchronized boolean isRunning(DemoServer server) {
		return running.containsKey(server);
	}

	/**
	 * Starts {@code server}, unless it already runs. Fails if another program uses one of its ports.
	 *
	 * @throws Exception if the server can't start
	 */
	public void start(DemoServer server) throws Exception {
		synchronized (this) {
			if (running.containsKey(server)) {
				return;
			}
			for (int port : server.ports()) {
				if (!isFree(port)) {
					throw new IOException("Port " + port + " is in use, so the " + server.label()
							+ " demo server can't start. Close the program that uses it, then try again.");
				}
			}
			Path data = Files.createDirectories(folder.resolve(server.name().toLowerCase()));
			running.put(server, switch (server) {
			case VELLUM -> startVellum(data);
			case CDO -> startCdo(data);
			case EMFSTORE -> startEmfStore(data);
			});
		}
		listeners.forEach(listener -> listener.changed(server, true));
	}

	/** Stops {@code server}, if it runs. */
	public void stop(DemoServer server) {
		AutoCloseable stopping;
		synchronized (this) {
			stopping = running.remove(server);
		}
		if (stopping == null) {
			return;
		}
		try {
			stopping.close();
		} catch (Exception e) {
			ShowcasePlugin.log("The " + server.label() + " demo server did not stop cleanly", e);
		}
		listeners.forEach(listener -> listener.changed(server, false));
	}

	/** Starts every server that isn't running; one that fails doesn't stop the others. */
	public List<Exception> startAll() {
		List<Exception> failures = new ArrayList<>();
		for (DemoServer server : DemoServer.values()) {
			try {
				start(server);
			} catch (Exception e) {
				failures.add(e);
			}
		}
		return failures;
	}

	/** Stops every running server. */
	public void stopAll() {
		for (DemoServer server : DemoServer.values()) {
			stop(server);
		}
	}

	// --- Vellum ---

	/**
	 * The origins of the browser showcase (examples/showcase-web): its local dev and preview server, and its GitHub
	 * Pages site. The demo Vellum and EMFStore servers answer their requests and send them change events, so a library
	 * shared from the desktop opens in the browser and back (WEB-07, WEB-08).
	 */
	static final List<String> BROWSER_ORIGINS = List.of("http://localhost:5199", "https://sdybiec.github.io");

	private static AutoCloseable startVellum(Path data) throws Exception {
		Path blobs = Files.createDirectories(data.resolve("blobs"));
		String jdbc = "jdbc:h2:file:" + data.resolve("repository").toAbsolutePath() + ";DB_CLOSE_DELAY=0";
		JdbcDataSource source = new JdbcDataSource();
		source.setURL(jdbc);
		source.setUser("sa");
		source.setPassword("");
		// Vellum routes /blobs only with a blob store, which attachments need (SH-05), and sends change events only
		// when they're on, which the browser showcase's Out of date notice needs.
		// The JDK's web server: Vellum would pick Jetty because EMFStore's server brings parts of it, but not the
		// servlet API Vellum's Jetty server needs.
		ServerLauncher.Config.Tuning none = ServerLauncher.Config.Tuning.none();
		ServerLauncher.Config.Tuning tuning = new ServerLauncher.Config.Tuning(none.rateLimitMax(),
				none.rateLimitWindowMillis(), none.admissionMaxConcurrent(), none.logLevel(), none.tracingSampleRate(),
				"jdk", none.requestTimeoutMillis(), true, none.presenceEnabled(),
				none.presenceRelay(), none.speculationEnabled(), BROWSER_ORIGINS, none.uiDir(), blobs.toString(),
				none.region(), none.tenantRegions(), none.projectTenants(), none.operations());
		ServerLauncher.Config config = new ServerLauncher.Config(DemoServer.VELLUM.port(), 0, -1, jdbc, "sa", "",
				Map.of(DemoServer.USER, DemoServer.PASSWORD), Set.of(DemoServer.USER), ServerLauncher.Config.Auth.memory(),
				null, null, 5, 4, null, null, null, null, null, null, 10, tuning);
		return ServerLauncher.launch(config, source);
	}

	// --- CDO ---

	private static AutoCloseable startCdo(Path data) {
		IManagedContainer container = ContainerUtil.createContainer();
		Net4jUtil.prepareContainer(container);
		TCPUtil.prepareContainer(container);
		CDONet4jServerUtil.prepareContainer(container);
		LifecycleUtil.activate(container);
		JdbcDataSource source = new JdbcDataSource();
		source.setURL("jdbc:h2:file:" + data.resolve("library").toAbsolutePath());
		IDBStore store = CDODBUtil.createStore(CDODBUtil.createHorizontalMappingStrategy(true, true),
				DBUtil.getDBAdapter("h2"), DBUtil.createConnectionProvider(source));
		// History and branches, so the repository shows the CDO engine's version history (ON-06).
		IRepository repository = CDOServerUtil.createRepository("library", store,
				Map.of(IRepository.Props.OVERRIDE_UUID, "library", IRepository.Props.SUPPORTING_AUDITS, "true",
						IRepository.Props.SUPPORTING_BRANCHES, "true", IRepository.Props.ID_GENERATION_LOCATION,
						"CLIENT"));
		CDOServerUtil.addRepository(container, repository);
		TCPUtil.getAcceptor(container, "127.0.0.1:" + DemoServer.CDO.port());
		return () -> LifecycleUtil.deactivate(container);
	}

	// --- EMFStore ---

	private synchronized AutoCloseable startEmfStore(Path data) throws Exception {
		System.setProperty(EMFSTORE_FOLDER, data.toAbsolutePath().toString());
		Path keyStore = Path.of(ServerConfiguration.getServerKeyStorePath());
		Path certificate = data.resolve("server.cer");
		if (!Files.exists(keyStore) || !Files.exists(certificate)) {
			Files.createDirectories(keyStore.getParent());
			Files.deleteIfExists(keyStore);
			keytool("-genkeypair", "-alias", KEY_ALIAS, "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650",
					"-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-storetype", "JKS",
					"-keystore", keyStore.toString(), "-storepass", KEY_PASSWORD, "-keypass", KEY_PASSWORD);
			keytool("-exportcert", "-rfc", "-alias", KEY_ALIAS, "-keystore", keyStore.toString(), "-storepass",
					KEY_PASSWORD, "-file", certificate.toString());
		}
		Properties properties = new Properties();
		try (InputStream in = ServerConfiguration.class.getResourceAsStream(ServerConfiguration.ES_PROPERTIES)) {
			properties.load(in);
		}
		properties.setProperty(ServerConfiguration.PORT, Integer.toString(DemoServer.EMFSTORE.port()));
		properties.setProperty(ServerConfiguration.KEYSTORE_ALIAS, KEY_ALIAS);
		properties.setProperty(ServerConfiguration.KEYSTORE_PASSWORD, KEY_PASSWORD);
		properties.setProperty(ServerConfiguration.SUPER_USER, DemoServer.USER);
		properties.setProperty(ServerConfiguration.SUPER_USER_PASSWORD, DemoServer.PASSWORD);
		// Browsers use an interface of their own, which works on the same projects.
		properties.setProperty(ServerConfiguration.WEB_PORT, Integer.toString(DemoServer.EMFSTORE_WEB_PORT));
		properties.setProperty(ServerConfiguration.WEB_ORIGINS, String.join(",", BROWSER_ORIGINS));
		Path conf = Path.of(ServerConfiguration.getConfFile());
		Files.createDirectories(conf.getParent());
		try (OutputStream out = Files.newOutputStream(conf)) {
			properties.store(out, "The Bindery showcase's EMFStore demo server");
		}
		EMFStoreController.runAsNewThread();
		for (int port : DemoServer.EMFSTORE.ports()) {
			awaitListening(port);
		}
		if (!emfStoreTrusted) {
			// The engine trusts the server's own certificate, as an administrator would install it.
			try (InputStream in = Files.newInputStream(certificate)) {
				new EmfStoreDocumentEngine().addServer("localhost", DemoServer.EMFSTORE.port(), in);
			}
			emfStoreTrusted = true;
		}
		return () -> {
			EMFStoreController.getInstance().stopServer();
			for (int port : DemoServer.EMFSTORE.ports()) {
				awaitClosed(port);
			}
		};
	}

	private static void keytool(String... arguments) throws IOException, InterruptedException {
		Path keytool = Path.of(System.getProperty("java.home"), "bin",
				System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool");
		if (!Files.isExecutable(keytool)) {
			throw new IOException("The EMFStore demo server needs a key pair, and this Java runtime has no keytool"
					+ " to make one (" + keytool + ").");
		}
		List<String> command = new ArrayList<>();
		command.add(keytool.toString());
		command.addAll(List.of(arguments));
		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
		String output = new String(process.getInputStream().readAllBytes());
		if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
			throw new IOException("keytool failed: " + output);
		}
	}

	// --- Ports ---

	private static boolean isFree(int port) {
		try (ServerSocket socket = new ServerSocket(port)) {
			return true;
		} catch (IOException inUse) {
			return false;
		}
	}

	private static void awaitListening(int port) throws IOException, InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (System.nanoTime() < deadline) {
			try (Socket socket = new Socket("localhost", port)) {
				return;
			} catch (IOException notYet) {
				Thread.sleep(100);
			}
		}
		throw new IOException("The server did not start listening on port " + port);
	}

	private static void awaitClosed(int port) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
		while (System.nanoTime() < deadline && !isFree(port)) {
			Thread.sleep(100);
		}
	}
}
