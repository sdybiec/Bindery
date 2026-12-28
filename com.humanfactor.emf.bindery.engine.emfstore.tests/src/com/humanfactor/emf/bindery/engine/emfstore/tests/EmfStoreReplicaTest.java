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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.internal.client.model.ESWorkspaceProviderImpl;
import org.eclipse.emf.emfstore.internal.client.model.connectionmanager.AdminConnectionManager;
import org.eclipse.emf.emfstore.internal.client.model.connectionmanager.ConnectionManager;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESServerImpl;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESUsersessionImpl;
import org.eclipse.emf.emfstore.internal.server.EMFStoreController;
import org.eclipse.emf.emfstore.internal.server.model.ProjectId;
import org.eclipse.emf.emfstore.internal.server.model.SessionId;
import org.eclipse.emf.emfstore.internal.server.model.accesscontrol.ACOrgUnitId;
import org.eclipse.emf.emfstore.internal.server.model.versioning.HeadVersionSpec;
import org.eclipse.emf.emfstore.internal.server.model.versioning.PrimaryVersionSpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.tests.contract.ReplicaContract;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/** The replica contract on EMFStore. The owner is the server's super user. */
class EmfStoreReplicaTest extends ReplicaContract {

	/**
	 * How often a replica asks for the newest version when it has no connection for events, in milliseconds. By default
	 * that is 5 minutes, and EMFStore 2.9.0 waits that long if it connects again while a server is stopping, because the
	 * server then says it has no events (08-replicas.md, What building it on EMFStore found).
	 */
	private static final String POLL_INTERVAL = "emfstore.watch.pollInterval";

	private static final AtomicInteger COUNT = new AtomicInteger();

	/** The newest versions the server named, by project and number. */
	private static final Map<String, PrimaryVersionSpec> HEADS = new ConcurrentHashMap<>();
	/** The newest version of each project that was "restored", by project. */
	private static final Map<String, PrimaryVersionSpec> RESTORED = new ConcurrentHashMap<>();

	private static TestServer server;
	private static ConnectionManager connection;
	private static ACOrgUnitId reader;

	@BeforeAll
	static void startTestServer() throws Exception {
		System.setProperty(POLL_INTERVAL, "1000");
		server = TestServer.start();
		connection = ESWorkspaceProviderImpl.getInstance().getConnectionManager();
		ESWorkspaceProviderImpl.getInstance().setConnectionManager((ConnectionManager) Proxy.newProxyInstance(
				EmfStoreReplicaTest.class.getClassLoader(), new Class<?>[] { ConnectionManager.class },
				(proxy, method, arguments) -> {
					try {
						Object result = method.invoke(connection, arguments);
						return "resolveVersionSpec".equals(method.getName()) && arguments[2] instanceof HeadVersionSpec
								? head(((ProjectId) arguments[1]).getId(), (PrimaryVersionSpec) result)
								: result;
					} catch (InvocationTargetException e) {
						throw e.getCause();
					}
				}));
	}

	private static PrimaryVersionSpec head(String project, PrimaryVersionSpec real) {
		HEADS.put(project + "/" + real.getIdentifier(), EcoreUtil.copy(real));
		PrimaryVersionSpec restored = RESTORED.get(project);
		return restored == null ? real : EcoreUtil.copy(restored);
	}

	@AfterAll
	static void removeProxy() {
		System.clearProperty(POLL_INTERVAL);
		ESWorkspaceProviderImpl.getInstance().setConnectionManager(connection);
	}

	@AfterEach
	void removeCopies() throws Exception {
		for (ESLocalProject local : List.copyOf(
				ESWorkspaceProviderImpl.getInstance().getWorkspace().getLocalProjects())) {
			local.delete(new NullProgressMonitor());
		}
	}

	@Override
	protected EDocumentEngine connect(String account) {
		EmfStoreDocumentEngine engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(Duration.ZERO);
		return engine;
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((EmfStoreDocumentEngine) engine).dispose();
	}

	@Override
	protected String user(String account) {
		return OWNER.equals(account) ? TestServer.SUPER_USER : account;
	}

	@Override
	protected Map<String, Object> options(String account) {
		return signIn(user(account), user(account));
	}

	@Override
	protected Map<String, Object> wrongPassword(String account) {
		return signIn(user(account), "wrong");
	}

	private static Map<String, Object> signIn(String user, String password) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user,
						password.toCharArray()));
	}

	@Override
	protected void createReader() throws Exception {
		if (reader == null) {
			reader = users().createUser(adminSession(), READER);
			changePassword(READER, true);
		}
	}

	@Override
	protected void changePassword(String account, boolean back) throws Exception {
		users().changeUser(adminSession(), reader, READER, back ? READER : "changed");
	}

	private static SessionId adminSession() throws Exception {
		return ((ESUsersessionImpl) server.superUser()).toInternalAPI().getSessionId();
	}

	private static AdminConnectionManager users() throws Exception {
		AdminConnectionManager users = ESWorkspaceProviderImpl.getInstance().getAdminConnectionManager();
		users.initConnection(((ESServerImpl) server.server()).toInternalAPI(), adminSession());
		return users;
	}

	@Override
	protected void endSessions(String account) {
		EMFStoreController.getInstance().getAccessControl().getLoginService().endSessions(reader);
	}

	@Override
	protected URI newUri() {
		return server.uri().appendSegment("new").appendSegment("Replicated " + COUNT.incrementAndGet());
	}

	@Override
	protected URI container() {
		return server.uri();
	}

	@Override
	protected URI missing() {
		return server.uri().appendSegment("_missing");
	}

	@Override
	protected URI unreachable() {
		return URI.createURI("emfstore://localhost:1/_gone");
	}

	@Override
	protected void stopServer() throws Exception {
		server.stop();
	}

	@Override
	protected void startServer() throws Exception {
		server.startAgain();
	}

	/** What a replica learns from a restored server is that the newest version is an older one. */
	@Override
	protected AutoCloseable restore(URI uri, String version) {
		String project = uri.segment(0);
		RESTORED.put(project, HEADS.get(project + "/" + version));
		return () -> RESTORED.remove(project);
	}

	@Override
	protected void damage(Path folder) throws Exception {
		// not its first bytes: EMFStore 2.9.0 leaves such a file open, and Windows can't delete it then
		Path file = folder.resolve("replica.bin");
		byte[] bytes = Files.readAllBytes(file);
		bytes[bytes.length / 2] ^= 1;
		Files.write(file, bytes);
	}
}
