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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.repository.api.ValidationException;
import com.humanfactor.emf.repository.client.workspace.ServerConnection;
import com.humanfactor.emf.repository.clientkit.emf.EmfModelMapper;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspace;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspaceProject;
import com.humanfactor.emf.repository.operation.AbstractOperation;
import com.humanfactor.emf.repository.security.AclAuthorizationStrategy;
import com.humanfactor.emf.repository.security.InMemoryAuthenticationStrategy;
import com.humanfactor.emf.repository.security.SessionManager;
import com.humanfactor.emf.repository.server.RepositoryService;
import com.humanfactor.emf.repository.server.SecuredRepositoryService;
import com.humanfactor.emf.repository.server.persistence.InMemoryPersistenceProvider;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;
import com.humanfactor.emf.repository.transport.http.server.RepositoryHttpServer;

/**
 * Whether the changes of one document in a Vellum project can be sent or dropped without another's
 * (09-model-folders.md, What the prototypes found). Two root elements stand for the two documents.
 */
class VellumFoldersPrototypeTest {

	private static final String NS_URI = "http://bindery.test/shelves/vellum";

	private static EClass shelf;
	private static EClass item;
	private static EAttribute shelfName;
	private static EAttribute itemName;
	private static EReference items;
	private static EReference other;

	private RepositoryHttpServer server;
	private RepositoryHttpClient client;
	private EmfWorkspaceProject project;
	private EObject a;
	private EObject b;
	private final List<AbstractOperation> changesOfA = new ArrayList<>();
	private final List<AbstractOperation> changesOfB = new ArrayList<>();

	@BeforeAll
	static void createMetamodel() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage shelves = f.createEPackage();
		shelves.setName("shelves");
		shelves.setNsPrefix("shelves");
		shelves.setNsURI(NS_URI);
		shelfName = attribute("name");
		itemName = attribute("name");
		item = f.createEClass();
		item.setName("Item");
		other = f.createEReference();
		other.setName("other");
		other.setEType(item);
		item.getEStructuralFeatures().addAll(List.of(itemName, other));
		items = f.createEReference();
		items.setName("items");
		items.setEType(item);
		items.setContainment(true);
		items.setUpperBound(-1);
		shelf = f.createEClass();
		shelf.setName("Shelf");
		shelf.getEStructuralFeatures().addAll(List.of(shelfName, items));
		shelves.getEClassifiers().addAll(List.of(shelf, item));
		EPackage.Registry.INSTANCE.put(NS_URI, shelves);
	}

	@BeforeEach
	void shareTwoDocuments() throws Exception {
		SessionManager sessions = new SessionManager(new InMemoryAuthenticationStrategy().addUser("me", "secret"));
		server = new RepositoryHttpServer(new SecuredRepositoryService(
				new RepositoryService(new InMemoryPersistenceProvider()), sessions, new AclAuthorizationStrategy()),
				sessions, 0).start();
		client = new RepositoryHttpClient(URI.create("http://localhost:" + server.port()), HttpClient.newHttpClient());
		client.login("me", "secret");
		XMIResourceImpl seed = new XMIResourceImpl(org.eclipse.emf.common.util.URI.createURI("seed.xmi"));
		seed.getContents().addAll(List.of(shelf("A", "a1"), shelf("B", "b1")));
		project = workspace().share("shelves", new EmfModelMapper().toProject(seed), shelf.getEPackage(), "Shared");
		a = project.resource().getContents().get(0);
		b = project.resource().getContents().get(1);
	}

	@AfterEach
	void stop() {
		project.close();
		server.stop();
	}

	@Test
	void oneDocumentsChangesAreCommittedWithoutTheOthers() {
		edit(0);

		project.space().replacePending(changesOfA);
		project.commit("A only");

		assertEquals(List.of("A[a1x, a2->b1]", "B[b1]"), onServer());
		assertEquals("B[b1x, b2]", show(b), "B still shows its changes");
		project.space().replacePending(changesOfB);
		project.commit("B");
		assertEquals(List.of("A[a1x, a2->b1x]", "B[b1x, b2]"), onServer());
	}

	@Test
	void oneDocumentsChangesAreDiscardedWithoutTheOthers() {
		edit(0);
		EObject added = items(b).get(1);

		discard(changesOfA, changesOfB);

		assertEquals("A[a1]", show(a));
		assertEquals("B[b1x, b2]", show(b));
		assertSame(added, items(b).get(1), "B's editor keeps its elements");
		project.commit("B");
		assertEquals(List.of("A[a1]", "B[b1x, b2]"), onServer());
	}

	@Test
	void aChangeThatLinksToAnUnsentElementIsRefused() {
		edit(1);

		project.space().replacePending(changesOfA);

		assertThrows(ValidationException.class, () -> project.commit("A only"));
	}

	private void discard(List<AbstractOperation> dropped, List<AbstractOperation> kept) {
		project.space().runOnModelThread(() -> {
			for (AbstractOperation each : dropped.reversed()) {
				each.reverse().apply(project.space().project());
			}
		});
		project.space().replacePending(kept);
	}

	/** Edits both documents by turns. A's new item links to B's {@code linked}th item; B's second is new. */
	private void edit(int linked) {
		inA(() -> items(a).get(0).eSet(itemName, "a1x"));
		inB(() -> items(b).add(item("b2")));
		inA(() -> items(a).add(item("a2")));
		inB(() -> items(b).get(0).eSet(itemName, "b1x"));
		inA(() -> items(a).get(1).eSet(other, items(b).get(linked)));
	}

	private void inA(Runnable change) {
		record(changesOfA, change);
	}

	private void inB(Runnable change) {
		record(changesOfB, change);
	}

	private void record(List<AbstractOperation> changes, Runnable change) {
		int before = project.space().pendingOperations().size();
		project.edit(resource -> change.run());
		List<AbstractOperation> pending = project.space().pendingOperations();
		changes.addAll(pending.subList(before, pending.size()));
	}

	private List<String> onServer() {
		EmfWorkspaceProject theirs = workspace().checkout("shelves", shelf.getEPackage());
		try {
			return theirs.resource().getContents().stream().map(VellumFoldersPrototypeTest::show).toList();
		} finally {
			theirs.close();
		}
	}

	private EmfWorkspace workspace() {
		return EmfWorkspace.of(ServerConnection.http(client), "me", Clock.systemUTC()).declaring(NS_URI);
	}

	private static EAttribute attribute(String name) {
		EAttribute created = EcoreFactory.eINSTANCE.createEAttribute();
		created.setName(name);
		created.setEType(EcorePackage.Literals.ESTRING);
		return created;
	}

	private static EObject shelf(String name, String... contents) {
		EObject created = EcoreUtil.create(shelf);
		created.eSet(shelfName, name);
		for (String each : contents) {
			items(created).add(item(each));
		}
		return created;
	}

	private static EObject item(String name) {
		EObject created = EcoreUtil.create(item);
		created.eSet(itemName, name);
		return created;
	}

	@SuppressWarnings("unchecked")
	private static List<EObject> items(EObject shelf) {
		return (List<EObject>) shelf.eGet(items);
	}

	/** For example {@code A[a1, a2->b1]}: a shelf, its items, and what they link to. */
	private static String show(EObject shelf) {
		return shelf.eGet(shelfName) + items(shelf).stream().map(each -> {
			EObject linked = (EObject) each.eGet(other);
			return each.eGet(itemName) + (linked == null ? "" : "->" + linked.eGet(itemName));
		}).toList().toString();
	}
}
