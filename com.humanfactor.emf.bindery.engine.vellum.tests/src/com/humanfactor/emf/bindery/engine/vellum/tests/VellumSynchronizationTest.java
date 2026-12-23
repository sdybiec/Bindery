/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum.tests;

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.addIssue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.rename;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.titles;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.tests.contract.SynchronizationContract;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.repository.api.LockToken;
import com.humanfactor.emf.repository.launch.ServerLauncher;
import com.humanfactor.emf.repository.security.Role;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;

/** The synchronization contract on Vellum, with a server in this Java runtime and an account for each user. */
class VellumSynchronizationTest extends SynchronizationContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private static ServerLauncher.Node server;

	@TempDir
	Path folder;

	private final Map<EDocumentEngine, FaultyClient> connections = new HashMap<>();

	@BeforeAll
	static void startServer() throws Exception {
		Map<String, String> accounts = new HashMap<>(Map.of("admin", "admin"));
		for (int i = 1; i <= 10; i++) {
			accounts.put("u" + i, "u" + i);
		}
		ServerLauncher.Config.Tuning none = ServerLauncher.Config.Tuning.none();
		ServerLauncher.Config.Tuning withBlobs = new ServerLauncher.Config.Tuning(none.rateLimitMax(),
				none.rateLimitWindowMillis(), none.admissionMaxConcurrent(), none.logLevel(), none.tracingSampleRate(),
				none.httpProvider(), none.requestTimeoutMillis(), none.eventsEnabled(), none.presenceEnabled(),
				none.presenceRelay(), none.speculationEnabled(), none.allowedOrigins(), none.uiDir(),
				Files.createTempDirectory("vellum-blobs").toString(), none.region(), none.tenantRegions(),
				none.projectTenants(), none.operations());
		server = ServerLauncher.launch(new ServerLauncher.Config(0, 0, -1, null, null, null, accounts, Set.of("admin", "u1"),
				ServerLauncher.Config.Auth.memory(), null, null, 5, 4, null, null, null, null, null, null, 10, withBlobs));
	}

	@AfterAll
	static void stopServer() throws Exception {
		if (server != null) {
			server.close();
		}
	}

	@Override
	protected Map<String, String> knownGaps() {
		return Map.of("off01_aNewCopyAfterManyVersionsKeepsTheOrderOfTwoWayReferences",
				"a new copy returns a two-way reference's lists in another order than the copies that made the changes");
	}

	/**
	 * Two clients of one account share its lock, so one can commit between the Update and the Commit of the other's
	 * Sync. {@code theirs} does so once; the change it made before is then in {@code mine} already.
	 */
	private List<Client> raceOfOneAccount() throws Exception {
		List<Client> clients = share(new String[] { "One", "Two" }, "u1", "u1");
		Client theirs = clients.get(1);
		rename(theirs.document, 1, "Theirs");
		theirs.actions.commit(null, null);
		rename(clients.get(0).document, 0, "Mine");
		connections.get(clients.get(0).engine).beforeCommit = () -> {
			addIssue(theirs.document, "Three");
			try {
				theirs.actions.commit(null, null);
			} catch (EDocumentException e) {
				throw new AssertionError(e);
			}
		};
		return clients;
	}

	private static AtomicInteger countUpdated(EDocument document) {
		AtomicInteger updated = new AtomicInteger();
		document.addListener(new EDocumentListener() {
			@Override
			public void updated(EDocument changed) {
				updated.incrementAndGet();
			}
		});
		return updated;
	}

	@Test
	void off01_syncTriesAgainWhenTheHeadMovesBeforeItsCommit() throws Exception {
		Client mine = raceOfOneAccount().get(0);
		AtomicInteger updated = countUpdated(mine.document);

		mine.actions.sync(null, null);

		assertEquals(List.of("Mine", "Theirs", "Three"), titles(mine.document));
		assertFalse(mine.actions.isCommitNeeded());
		assertEquals(1, updated.get(), "SPI-11: updated");
	}

	@Test
	void edoc703_syncOutOfTimeKeepsAndAnnouncesWhatItBroughtIn() throws Exception {
		Client mine = raceOfOneAccount().get(0);
		AtomicInteger updated = countUpdated(mine.document);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> mine.actions.sync(Map.of(EDocument.OPTION_SYNC_TIMEOUT, Duration.ZERO), null));

		assertEquals(EDocumentError.OUT_OF_DATE, e.getError());
		assertEquals(List.of("Mine", "Theirs"), titles(mine.document));
		assertTrue(mine.actions.isCommitNeeded(), "my change stays pending");
		assertEquals(1, updated.get(), "SPI-11: updated");
	}

	@Test
	void edoc707_commitWhileAnotherUserHoldsTheProjectIsRefused() throws Exception {
		Client mine = share(new String[] { "One" }, "u1").get(0);
		rename(mine.document, 0, "Mine");
		try (AutoCloseable held = hold(mine.document)) {
			EDocumentException e = assertThrows(EDocumentException.class, () -> mine.actions.commit(null, null));
			assertEquals(EDocumentError.BUSY, e.getError());
			assertTrue(mine.actions.isCommitNeeded());
		}
		mine.actions.commit(null, null);
		assertFalse(mine.actions.isCommitNeeded());
	}

	private static String host() {
		return "localhost:" + server.repositoryPort();
	}

	@Override
	protected EDocumentEngine connect(String account) {
		EDocumentEngines engines = new EDocumentEngines();
		FaultyClient http = new FaultyClient();
		Path workspace = folder.resolve("client" + connections.size());
		VellumDocumentEngine engine = new VellumDocumentEngine(() -> engines,
				name -> new RepositoryHttpClient(java.net.URI.create("http://" + name), http)
						.withRequestTimeout(Duration.ofSeconds(30)),
				() -> workspace);
		engines.register(engine, "vellum");
		connections.put(engine, http);
		return engine;
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((VellumDocumentEngine) engine).dispose();
	}

	@Override
	protected Map<String, Object> options(String account) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(account,
						account.toCharArray()));
	}

	@Override
	protected URI newUri() {
		String name = "contract-" + COUNT.incrementAndGet();
		return URI.createURI("vellum://" + host() + "/" + name + "/" + name);
	}

	/** Every test's document is created by u1, who so administers its project. */
	@Override
	protected void admit(EDocument document, Collection<String> accounts) {
		RepositoryHttpClient owner = signIn("u1");
		for (String account : new HashSet<>(accounts)) {
			if (!account.equals("u1")) {
				owner.grantRole(document.getURI().segment(0), account, Role.WRITER);
			}
		}
	}

	private static RepositoryHttpClient signIn(String account) {
		RepositoryHttpClient client = new RepositoryHttpClient(java.net.URI.create("http://" + host()),
				HttpClient.newHttpClient());
		client.login(account, account);
		return client;
	}

	@Override
	protected AutoCloseable hold(EDocument document) {
		admit(document, List.of("u10"));
		RepositoryHttpClient other = signIn("u10");
		String project = document.getURI().segment(0);
		LockToken lock = other.acquireLock(project, "u10");
		return () -> other.releaseLock(project, lock);
	}

	@Override
	protected boolean loseNextCommitAnswer(EDocumentEngine engine) {
		connections.get(engine).loseAnswer = "/commit";
		return true;
	}

	@Override
	protected boolean breakNextUpdate(EDocumentEngine engine) {
		connections.get(engine).refuse = "/update";
		return true;
	}

	@Override
	protected Synchronization synchronization(EDocument document) {
		VellumDocument vellum = (VellumDocument) document;
		return new Synchronization() {
			@Override
			public boolean isCommitNeeded() {
				return vellum.isCommitNeeded();
			}

			@Override
			public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				vellum.commit(options, monitor);
			}

			@Override
			public void update(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				vellum.update(options, monitor);
			}

			@Override
			public void sync(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				vellum.sync(options, monitor);
			}
		};
	}

	/**
	 * An HTTP client that fails the next request to a path, before it is sent or once it is answered, or runs something
	 * before the next commit.
	 */
	private static final class FaultyClient extends HttpClient {
		private final HttpClient http = HttpClient.newHttpClient();
		volatile String refuse;
		volatile String loseAnswer;
		volatile Runnable beforeCommit;

		@Override
		public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
				throws IOException, InterruptedException {
			String path = request.uri().getPath();
			if (refuse != null && path.contains(refuse)) {
				refuse = null;
				throw new IOException("connection broken by the test");
			}
			Runnable first = beforeCommit;
			if (first != null && path.contains("/commit")) {
				beforeCommit = null;
				first.run();
			}
			HttpResponse<T> response = http.send(request, handler);
			if (loseAnswer != null && path.contains(loseAnswer)) {
				loseAnswer = null;
				throw new IOException("answer lost by the test");
			}
			return response;
		}

		@Override
		public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
				HttpResponse.BodyHandler<T> handler) {
			return http.sendAsync(request, handler);
		}

		@Override
		public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
				HttpResponse.BodyHandler<T> handler, HttpResponse.PushPromiseHandler<T> pushes) {
			return http.sendAsync(request, handler, pushes);
		}

		@Override
		public Optional<CookieHandler> cookieHandler() {
			return http.cookieHandler();
		}

		@Override
		public Optional<Duration> connectTimeout() {
			return http.connectTimeout();
		}

		@Override
		public Redirect followRedirects() {
			return http.followRedirects();
		}

		@Override
		public Optional<ProxySelector> proxy() {
			return http.proxy();
		}

		@Override
		public SSLContext sslContext() {
			return http.sslContext();
		}

		@Override
		public SSLParameters sslParameters() {
			return http.sslParameters();
		}

		@Override
		public Optional<Authenticator> authenticator() {
			return http.authenticator();
		}

		@Override
		public Version version() {
			return http.version();
		}

		@Override
		public Optional<Executor> executor() {
			return http.executor();
		}
	}
}
