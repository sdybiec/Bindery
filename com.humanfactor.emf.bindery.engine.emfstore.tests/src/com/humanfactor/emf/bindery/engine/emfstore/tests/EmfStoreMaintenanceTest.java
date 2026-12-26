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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.internal.client.model.ESWorkspaceProviderImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentAdministration.Role;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/** The EMFStore engine against a server in maintenance, which refuses changes and still answers reads (EDOC-604). */
class EmfStoreMaintenanceTest {

	private static final String REASON = "The server is being backed up. Back at 5 pm.";
	private static final EPackage PACKAGE;
	private static final EClass PAGE;
	private static final EAttribute TITLE;
	private static final EAttribute PICTURE;

	static {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		PACKAGE = f.createEPackage();
		PACKAGE.setName("maintenance");
		PACKAGE.setNsPrefix("maintenance");
		PACKAGE.setNsURI("http://bindery.humanfactor.com/test/emfstore/maintenance");
		PAGE = f.createEClass();
		PAGE.setName("Page");
		TITLE = attribute("title", EcorePackage.Literals.ESTRING);
		PICTURE = attribute("picture", BinderyTypes.ATTACHMENT);
		PAGE.getEStructuralFeatures().addAll(List.of(TITLE, PICTURE));
		PACKAGE.getEClassifiers().add(PAGE);
		EPackage.Registry.INSTANCE.put(PACKAGE.getNsURI(), PACKAGE);
	}

	private static EAttribute attribute(String name, EDataType type) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(type);
		return attribute;
	}

	private static TestServer server;

	private EmfStoreDocumentEngine engine;
	private Map<String, Object> options;

	@BeforeAll
	static void startServer() throws Exception {
		server = TestServer.start();
	}

	@BeforeEach
	void createEngine() {
		engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(Duration.ZERO);
		options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
		options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
	}

	@AfterEach
	void endMaintenance() throws Exception {
		TestServer.maintenance(null);
		engine.dispose();
		for (ESLocalProject local : ESWorkspaceProviderImpl.getInstance().getWorkspace().getLocalProjects()) {
			local.delete(new NullProgressMonitor());
		}
	}

	private static URI newUri(String name) {
		return server.uri().appendSegment("new").appendSegment(name);
	}

	private EmfStoreDocument create(String name) throws Exception {
		EObject page = EcoreUtil.create(PAGE);
		page.eSet(TITLE, name);
		return (EmfStoreDocument) engine.create(newUri(name), page, options, null);
	}

	private static void set(EDocument document, EAttribute attribute, Object value) {
		document.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(document.getEditingDomain(), document.getRoot(), attribute, value));
	}

	private static void assertRefused(Executable action) {
		EDocumentException e = assertThrows(EDocumentException.class, action);
		assertEquals(EDocumentError.IN_MAINTENANCE, e.getError(), e.getMessage());
		assertTrue(e.getMessage().matches("(?s).+ isn't accepting changes to .+ right now: \\Q" + REASON + "\\E"),
				e.getMessage());
	}

	@Test
	void edoc604_commitAndSyncKeepTheChangesForLater() throws Exception {
		EmfStoreDocument document = create("Commit");
		set(document, TITLE, "Changed");
		TestServer.maintenance(REASON);

		assertRefused(() -> document.commit(options, null));
		assertRefused(() -> document.sync(options, null));
		assertEquals("Changed", document.getRoot().eGet(TITLE));
		assertFalse(document.isSaveNeeded(), "saved in the local copy");
		assertTrue(document.isCommitNeeded());
		assertFalse(document.isOutOfDate());

		TestServer.maintenance(null);
		document.commit(options, null);
		assertFalse(document.isCommitNeeded());
	}

	@Test
	void edoc604_anAttachmentIsNotToBlame() throws Exception {
		EmfStoreDocument document = create("Attachment");
		byte[] content = { 1, 2, 3 };
		EDocumentAttachment value = document.getAttachments().create(new ByteArrayInputStream(content), "image/png",
				"cover.png");
		set(document, PICTURE, value);
		TestServer.maintenance(REASON);

		assertRefused(() -> document.commit(options, null));
		assertRefused(() -> document.sync(options, null));

		TestServer.maintenance(null);
		document.commit(options, null);
		URI uri = document.getURI();
		document.close(UnsavedChanges.DISCARD, null, null);
		EDocument checkedOut = engine.checkout(uri, options, null);
		assertEquals(3, checkedOut.getAttachments().read(value).readAllBytes().length, "it was uploaded");
	}

	@Test
	void edoc604_newAndShareWaitForTheServer() throws Exception {
		Map<String, Object> alone = new HashMap<>(options);
		alone.put(EmfStoreDocumentEngine.OPTION_SHARE_ON_NEW, false);
		EObject page = EcoreUtil.create(PAGE);
		EmfStoreDocument document = (EmfStoreDocument) engine.create(newUri("Share"), page, alone, null);
		TestServer.maintenance(REASON);

		assertRefused(() -> create("New"));
		assertRefused(() -> document.share(options, null));
		assertRefused(() -> document.saveAs(newUri("Save As"), options, null));

		TestServer.maintenance(null);
		document.share(options, null);
		set(document, TITLE, "Shared");
		document.commit(options, null);
		assertFalse(document.isCommitNeeded());
	}

	@Test
	void edoc604_administrationWaitsToo() throws Exception {
		EmfStoreDocument document = create("Administration");
		URI uri = document.getURI();
		document.close(UnsavedChanges.DISCARD, null, null);
		EDocumentAdministration administration = engine.getAdministration();
		TestServer.maintenance(REASON);

		assertRefused(() -> administration.delete(uri, options, null));
		assertRefused(() -> administration.grant(uri, TestServer.SUPER_USER, Role.ADMINISTRATOR, options, null));
		assertEquals(uri, administration.getDetails(uri, options, null).uri());
		assertEquals(1, administration.getAccess(uri, options, null).size());
	}

	@Test
	void off01_readingGoesOnInMaintenance() throws Exception {
		EmfStoreDocument document = create("Reading");
		URI uri = document.getURI();
		TestServer.maintenance(REASON);

		document.update(options, null);
		document.close(UnsavedChanges.DISCARD, null, null);
		engine.dispose(); // signs in again
		createEngine();
		assertEquals("Reading", engine.checkout(uri, options, null).getRoot().eGet(TITLE));
	}
}
