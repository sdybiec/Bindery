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

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESUsersession;
import org.eclipse.emf.emfstore.internal.client.model.ESWorkspaceProviderImpl;
import org.eclipse.emf.emfstore.internal.client.model.connectionmanager.AdminConnectionManager;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESServerImpl;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESUsersessionImpl;
import org.eclipse.emf.emfstore.internal.server.model.ModelFactory;
import org.eclipse.emf.emfstore.internal.server.model.ProjectId;
import org.eclipse.emf.emfstore.internal.server.model.SessionId;
import org.eclipse.emf.emfstore.internal.server.model.accesscontrol.ACOrgUnitId;
import org.eclipse.emf.emfstore.internal.server.model.accesscontrol.roles.RolesPackage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.AdministrationContract;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiPartitioning;

/**
 * The administration contract on EMFStore. One Java runtime holds one EMFStore client workspace, so a test's users
 * share its local copy of a project; the owner is the server's super user.
 */
class EmfStoreAdministrationTest extends AdministrationContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	@TempDir
	Path folder;

	private static TestServer server;
	private static ACOrgUnitId writer;

	@BeforeAll
	static void startServer() throws Exception {
		server = TestServer.start();
	}

	@AfterEach
	void removeCopies() throws Exception {
		for (ESLocalProject local : ESWorkspaceProviderImpl.getInstance().getWorkspace().getLocalProjects()) {
			local.delete(new NullProgressMonitor());
		}
	}

	private static String user(String account) {
		return OWNER.equals(account) ? TestServer.SUPER_USER : account;
	}

	@Override
	protected EDocumentEngine connect(String account) {
		EDocumentEngines engines = new EDocumentEngines();
		EmfStoreDocumentEngine engine = new EmfStoreDocumentEngine(() -> engines);
		engine.setPollInterval(Duration.ZERO);
		engines.register(engine, "emfstore");
		engines.register(new XmiDocumentEngine(() -> engines, XmiPartitioning::new), "file");
		return engine;
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((EmfStoreDocumentEngine) engine).dispose();
	}

	@Override
	protected Map<String, Object> options(String account) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user(account),
						user(account).toCharArray()));
	}

	@Override
	protected URI newUri() {
		return server.uri().appendSegment("new").appendSegment("Administration " + COUNT.incrementAndGet());
	}

	/** EMFStore lets only some users create projects, so the writer's work goes to a file. */
	@Override
	protected URI elsewhere() {
		return URI.createFileURI(folder.resolve("rescued.tracker").toString());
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
	protected void admitWriter(URI uri) throws Exception {
		ESUsersession session = server.superUser();
		SessionId admin = ((ESUsersessionImpl) session).toInternalAPI().getSessionId();
		AdminConnectionManager users = ESWorkspaceProviderImpl.getInstance().getAdminConnectionManager();
		users.initConnection(((ESServerImpl) server.server()).toInternalAPI(), admin);
		if (writer == null) {
			writer = users.createUser(admin, WRITER);
			users.changeUser(admin, writer, WRITER, WRITER);
		}
		ProjectId project = ModelFactory.eINSTANCE.createProjectId();
		project.setId(uri.segment(0));
		users.addParticipant(admin, project, writer, RolesPackage.Literals.WRITER_ROLE);
	}

	@Override
	protected boolean hasAdministrators() {
		return true;
	}

	@Override
	protected boolean hasLocalCopies() {
		return true;
	}

	@Override
	protected String lastChangedBy() {
		return TestServer.SUPER_USER;
	}

	@Override
	protected String metamodel() {
		return null;
	}

	@Override
	protected boolean hasLocalCopy(EDocumentEngine engine, URI uri) {
		return ESWorkspaceProviderImpl.getInstance().getWorkspace().getLocalProjects().stream()
				.anyMatch(local -> local.isShared() && local.getGlobalProjectId().getId().equals(uri.segment(0)));
	}

	@Override
	protected void commit(EDocument document) throws Exception {
		((EmfStoreDocument) document).commit(null, null);
	}
}
