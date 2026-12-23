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
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.eclipse.emf.emfstore.internal.client.model.ESWorkspaceProviderImpl;
import org.eclipse.emf.emfstore.internal.client.model.ProjectSpace;
import org.eclipse.emf.emfstore.internal.client.model.connectionmanager.ConnectionManager;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESLocalProjectImpl;
import org.eclipse.emf.emfstore.internal.server.exceptions.ConnectionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.tests.contract.SynchronizationContract;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/**
 * The synchronization contract on EMFStore. One Java runtime holds one EMFStore client workspace, so each user is an
 * engine with a local copy of its own in the same workspace, and all sign in as the super user. EMFStore's client
 * doesn't let threads work in one workspace at the same time, so the tests that need it are skipped;
 * {@code off01_syncSucceedsWhenAnotherUserCommitsMeanwhile} covers their case one step at a time.
 */
class EmfStoreSynchronizationTest extends SynchronizationContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private static TestServer server;

	private final List<ESLocalProject> copies = new ArrayList<>();
	private ConnectionManager connection;

	@BeforeAll
	static void startServer() throws Exception {
		server = TestServer.start();
	}

	@Override
	protected Map<String, String> knownGaps() {
		return Map.of("off01_syncSucceedsWhenAnotherUserCommitsMeanwhile",
				"Sync is an Update and then a Commit, which fails with EDOC-703 if another user commits in between");
	}

	@Override
	protected boolean hasConcurrentClients() {
		return false;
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

	@AfterEach
	void restore() throws Exception {
		if (connection != null) {
			ESWorkspaceProviderImpl.getInstance().setConnectionManager(connection);
		}
		for (ESLocalProject copy : copies) {
			copy.delete(new NullProgressMonitor());
		}
	}

	@Override
	protected Map<String, Object> options(String account) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	@Override
	protected URI newUri() {
		return server.uri().appendSegment("new").appendSegment("Contract " + COUNT.incrementAndGet());
	}

	/** Checks out another copy, and puts it first: the engine opens the first copy of the project it finds. */
	@Override
	protected EDocument open(EDocumentEngine engine, URI uri, Map<String, Object> options) throws Exception {
		for (ESRemoteProject remote : server.server().getRemoteProjects(server.superUser())) {
			if (uri.segment(0).equals(remote.getGlobalProjectId().getId())) {
				ESLocalProject copy = remote.checkout("copy", server.superUser(), new NullProgressMonitor());
				copies.add(copy);
				ProjectSpace space = ((ESLocalProjectImpl) copy).toInternalAPI();
				RunESCommand.run(() -> {
					ESWorkspaceProviderImpl.getInstance().getInternalWorkspace().getProjectSpaces().move(0, space);
					return null;
				});
				return engine.open(uri, options, null);
			}
		}
		throw new AssertionError("No project " + uri);
	}

	@Override
	protected boolean loseNextCommitAnswer(EDocumentEngine engine) {
		failNext("createVersion", true);
		return true;
	}

	@Override
	protected boolean breakNextUpdate(EDocumentEngine engine) {
		failNext("getChanges", false);
		return true;
	}

	/** Fails the workspace's next call of {@code name}, before it is sent or once it is answered. */
	private void failNext(String name, boolean answered) {
		ESWorkspaceProviderImpl workspaces = ESWorkspaceProviderImpl.getInstance();
		connection = workspaces.getConnectionManager();
		ConnectionManager real = connection;
		workspaces.setConnectionManager((ConnectionManager) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { ConnectionManager.class }, (proxy, method, arguments) -> {
					boolean fails = method.getName().equals(name);
					if (fails) {
						workspaces.setConnectionManager(real);
					}
					Object result = null;
					if (!fails || answered) {
						try {
							result = method.invoke(real, arguments);
						} catch (InvocationTargetException e) {
							throw e.getCause();
						}
					}
					if (fails) {
						throw new ConnectionException("connection broken by the test");
					}
					return result;
				}));
	}

	@Override
	protected Synchronization synchronization(EDocument document) {
		EmfStoreDocument emfstore = (EmfStoreDocument) document;
		return new Synchronization() {
			@Override
			public boolean isCommitNeeded() {
				return emfstore.isCommitNeeded();
			}

			@Override
			public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				emfstore.commit(options, monitor);
			}

			@Override
			public void update(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				emfstore.update(options, monitor);
			}

			@Override
			public void sync(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				emfstore.sync(options, monitor);
			}
		};
	}
}
