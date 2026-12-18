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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.http.HttpClient;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.XMIResource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.repository.client.workspace.ServerConnection;
import com.humanfactor.emf.repository.clientkit.emf.EmfModelMapper;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspace;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspaceProject;
import com.humanfactor.emf.repository.launch.ServerLauncher;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;

/**
 * The EMFStore-NG client and server bundles the Vellum engine builds on resolve and run under OSGi
 * (02-engines.md, Vellum engine, Client library): a server started in process takes a shared model, and a second
 * workspace checks it out.
 */
class VellumClientTest {

	static ServerLauncher.Node server;
	static EPackage notes;
	static EClass note;
	static EAttribute text;

	@BeforeAll
	static void startServer() throws Exception {
		server = ServerLauncher.launch(new ServerLauncher.Config(0, 0, -1, null, null, null, Map.of("admin", "admin"),
				Set.of("admin"), ServerLauncher.Config.Auth.memory(), null, null, 5, 4, null, null, null, null, null,
				null, 10, null));
		notes = EcoreFactory.eINSTANCE.createEPackage();
		notes.setName("notes");
		notes.setNsPrefix("notes");
		notes.setNsURI("http://humanfactor.com/bindery/tests/vellum/notes");
		note = EcoreFactory.eINSTANCE.createEClass();
		note.setName("Note");
		text = EcoreFactory.eINSTANCE.createEAttribute();
		text.setName("text");
		text.setEType(EcorePackage.Literals.ESTRING);
		note.getEStructuralFeatures().add(text);
		notes.getEClassifiers().add(note);
	}

	@AfterAll
	static void stopServer() throws Exception {
		if (server != null) {
			server.close();
		}
	}

	static ServerConnection connect() {
		RepositoryHttpClient client = new RepositoryHttpClient(
				java.net.URI.create("http://localhost:" + server.repositoryPort()), HttpClient.newHttpClient());
		client.login("admin", "admin");
		return ServerConnection.http(client);
	}

	@Test
	void aSharedModelChecksOutInAnotherWorkspace() throws Exception {
		EmfModelMapper mapper = new EmfModelMapper();
		ResourceSet resources = mapper.newResourceSet(notes);
		XMIResource resource = (XMIResource) resources.createResource(URI.createURI("notes.xmi"));
		EObject root = EcoreUtil.create(note);
		root.eSet(text, "Hello");
		resource.getContents().add(root);
		try (EmfWorkspaceProject shared = EmfWorkspace.of(connect()).share("notes", mapper.toProject(resource), notes,
				"first")) {
			shared.edit(model -> model.getContents().get(0).eSet(text, "Hello, Vellum"));
			shared.push("edit");
		}

		try (EmfWorkspaceProject checkedOut = EmfWorkspace.of(connect()).checkout("notes", notes)) {
			assertEquals("Hello, Vellum", checkedOut.resource().getContents().get(0).eGet(text));
		}
	}
}
