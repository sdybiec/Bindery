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

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.tracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.internal.client.model.ESWorkspaceProviderImpl;
import org.eclipse.emf.emfstore.internal.client.model.connectionmanager.AdminConnectionManager;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESServerImpl;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESUsersessionImpl;
import org.eclipse.emf.emfstore.internal.server.ServerConfiguration;
import org.eclipse.emf.emfstore.internal.server.model.ModelFactory;
import org.eclipse.emf.emfstore.internal.server.model.ProjectId;
import org.eclipse.emf.emfstore.internal.server.model.SessionId;
import org.eclipse.emf.emfstore.internal.server.model.accesscontrol.ACOrgUnitId;
import org.eclipse.emf.emfstore.internal.server.model.accesscontrol.roles.RolesPackage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentAdministration.Role;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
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

	@Override
	protected String user(String account) {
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
	protected void createWriter() throws Exception {
		if (writer == null) {
			writer = createUser(WRITER);
		}
	}

	private static SessionId adminSession() throws Exception {
		return ((ESUsersessionImpl) server.superUser()).toInternalAPI().getSessionId();
	}

	private static AdminConnectionManager users() throws Exception {
		AdminConnectionManager users = ESWorkspaceProviderImpl.getInstance().getAdminConnectionManager();
		users.initConnection(((ESServerImpl) server.server()).toInternalAPI(), adminSession());
		return users;
	}

	private static ACOrgUnitId createUser(String name) throws Exception {
		AdminConnectionManager users = users();
		ACOrgUnitId id = users.createUser(adminSession(), name);
		users.changeUser(adminSession(), id, name, name);
		return id;
	}

	@Override
	protected void admitWriter(URI uri) throws Exception {
		createWriter();
		ProjectId project = ModelFactory.eINSTANCE.createProjectId();
		project.setId(uri.segment(0));
		users().addParticipant(adminSession(), project, writer, RolesPackage.Literals.WRITER_ROLE);
	}

	@Override
	protected boolean hasAdministrators() {
		return true;
	}

	@Override
	protected boolean hasAccess() {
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

	/** @return the address of a new document, closed */
	private URI create(EDocumentEngine engine) throws Exception {
		EDocument document = engine.create(newUri(), tracker("One"), options(OWNER), null);
		URI uri = document.getURI();
		document.close(UnsavedChanges.DISCARD, null, null);
		return uri;
	}

	private static void assertServerAdministratorNeeded(Executable call) {
		EDocumentException e = assertThrows(EDocumentException.class, call);
		assertEquals(EDocumentError.ACCESS_DENIED, e.getError(), e.getMessage());
		assertEquals("server administrator", e.getDiagnostic().getValues().get("permission"));
	}

	@Test
	void edoc505_aNameTheServerDoesNotKnow() throws Exception {
		EDocumentEngine engine = connect(OWNER);
		try {
			URI uri = create(engine);
			for (Executable call : List.<Executable>of(
					() -> engine.getAdministration().grant(uri, "Nobody", Role.READER, options(OWNER), null),
					() -> engine.getAdministration().revoke(uri, "Nobody", options(OWNER), null))) {
				EDocumentException e = assertThrows(EDocumentException.class, call);
				assertEquals(EDocumentError.UNKNOWN_USER, e.getError(), e.getMessage());
				assertTrue(e.getMessage().endsWith(" has no user named Nobody."), e.getMessage());
			}
		} finally {
			disconnect(engine);
		}
	}

	@Test
	void sh07_theUserIsAskedAgainOnceTheKeptPasswordIsRefused() throws Exception {
		String user = "forgetful";
		ACOrgUnitId id = createUser(user);
		AtomicInteger asked = new AtomicInteger();
		AtomicReference<String> password = new AtomicReference<>(user);
		EDocumentEngine mine = connect(OWNER);
		EDocumentEngine theirs = connect(user);
		try {
			URI uri = create(mine);
			mine.getAdministration().grant(uri, user, Role.READER, options(OWNER), null);
			EmfStoreDocument document = (EmfStoreDocument) theirs.open(uri,
					Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request -> {
						asked.incrementAndGet();
						return new EDocumentCredentialProvider.Credentials(user, password.get().toCharArray());
					}), null);
			password.set("changed");
			users().changeUser(adminSession(), id, user, "changed");
			assertTrue(server.forgetSessions() > 0);

			EDocumentException e = assertThrows(EDocumentException.class, () -> document.update(null, null));
			assertEquals(EDocumentError.SESSION_EXPIRED, e.getError(), e.getMessage());
			assertEquals(1, asked.get());
			document.update(null, null);
			assertEquals(2, asked.get());
		} finally {
			disconnect(mine);
			disconnect(theirs);
		}
	}

	@Test
	void adm04_onlyAServerAdministratorLowersAnAdministrator() throws Exception {
		createWriter();
		String third = "third";
		createUser(third);
		EDocumentEngine mine = connect(OWNER);
		EDocumentEngine theirs = connect(WRITER);
		try {
			URI uri = create(mine);
			mine.getAdministration().grant(uri, WRITER, Role.ADMINISTRATOR, options(OWNER), null);
			EDocumentAdministration project = theirs.getAdministration();

			project.grant(uri, third, Role.READER, options(WRITER), null);
			project.grant(uri, third, Role.ADMINISTRATOR, options(WRITER), null);
			for (String name : List.of(third, WRITER)) {
				assertServerAdministratorNeeded(
						() -> project.grant(uri, name, Role.WRITER, options(WRITER), null));
				assertServerAdministratorNeeded(() -> project.revoke(uri, name, options(WRITER), null));
			}
			mine.getAdministration().revoke(uri, third, options(OWNER), null);
			assertEquals(Map.of(TestServer.SUPER_USER, Role.ADMINISTRATOR, WRITER, Role.ADMINISTRATOR),
					project.getAccess(uri, options(WRITER), null));
		} finally {
			disconnect(mine);
			disconnect(theirs);
		}
	}

	@Test
	void adm04_aServerCanKeepRolesToItsAdministrators() throws Exception {
		createWriter();
		EDocumentEngine mine = connect(OWNER);
		EDocumentEngine theirs = connect(WRITER);
		Properties settings = ServerConfiguration.getProperties();
		String key = ServerConfiguration.PROJECT_ADMIN_PRIVILEGES_KEY;
		Object before = settings.get(key);
		try {
			URI uri = create(mine);
			mine.getAdministration().grant(uri, WRITER, Role.ADMINISTRATOR, options(OWNER), null);
			settings.setProperty(key, "ShareProject");

			assertEquals(Role.ADMINISTRATOR,
					theirs.getAdministration().getAccess(uri, options(WRITER), null).get(WRITER));
			assertServerAdministratorNeeded(
					() -> theirs.getAdministration().grant(uri, "anyone", Role.READER, options(WRITER), null));
		} finally {
			if (before == null) {
				settings.remove(key);
			} else {
				settings.put(key, before);
			}
			disconnect(mine);
			disconnect(theirs);
		}
	}
}
