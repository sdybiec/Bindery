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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESSyncOptions;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.eclipse.emf.emfstore.client.directory.Directory;
import org.eclipse.emf.emfstore.client.directory.Element;
import org.eclipse.emf.emfstore.client.directory.ProjectDirectories;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.eclipse.emf.emfstore.internal.client.model.impl.ProjectSpaceBase;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESLocalProjectImpl;
import org.eclipse.emf.emfstore.internal.server.model.versioning.AbstractChangePackage;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.AbstractOperation;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Whether the changes of one document in an EMFStore project can be sent or dropped without another's, and what
 * filing documents in the project's folders does to them (09-model-folders.md, What the prototypes found).
 */
class EmfStoreFoldersPrototypeTest {

	private static final String NS_URI = "http://bindery.test/shelves/emfstore";
	private static final NullProgressMonitor MONITOR = new NullProgressMonitor();

	private static EClass shelf;
	private static EClass item;
	private static EAttribute shelfName;
	private static EAttribute itemName;
	private static EReference items;
	private static EReference other;

	private static TestServer server;

	private ESLocalProject project;
	private EObject a;
	private EObject b;
	private final List<AbstractOperation> changesOfA = new ArrayList<>();
	private final List<AbstractOperation> changesOfB = new ArrayList<>();
	private final List<ESLocalProject> copies = new ArrayList<>();

	@BeforeAll
	static void createMetamodel() throws Exception {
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
		server = TestServer.start();
	}

	@BeforeEach
	void shareTwoDocuments() throws Exception {
		a = shelf("A", "a1");
		b = shelf("B", "b1");
		project = ESWorkspaceProvider.INSTANCE.getWorkspace().createLocalProject("Shelves");
		copies.add(project);
		run(() -> project.getModelElements().addAll(List.of(a, b)));
		project.shareProject(server.superUser(), MONITOR);
	}

	@AfterEach
	void deleteCopies() throws Exception {
		for (ESLocalProject each : copies) {
			each.delete(MONITOR);
		}
	}

	@Test
	void oneDocumentsChangesAreCommittedWithoutTheOthers() throws Exception {
		edit(0);
		EObject changed = items(b).get(0);
		EObject added = items(b).get(1);

		// The client compares its whole model with the server's checksum, so B's changes have to be undone meanwhile.
		undo(changesOfB);
		pending(changesOfA);
		project.commit("A only", null, MONITOR);
		run(() -> space().applyOperations(EcoreUtil.copyAll(changesOfB), true));

		assertEquals(List.of("A[a1x, a2->b1]", "B[b1]"), onServer());
		assertEquals("B[b1x, b2]", show(b));
		assertSame(changed, items(b).get(0));
		assertNotSame(added, items(b).get(1), "an element B added is another object afterward");
		project.commit("B", null, MONITOR);
		assertEquals(List.of("A[a1x, a2->b1x]", "B[b1x, b2]"), onServer());
	}

	@Test
	void oneDocumentsChangesAreDiscardedWithoutTheOthers() throws Exception {
		edit(0);
		EObject added = items(b).get(1);

		undo(changesOfA);
		pending(changesOfB);

		assertEquals("A[a1]", show(a));
		assertEquals("B[b1x, b2]", show(b));
		assertSame(added, items(b).get(1), "B's editor keeps its elements");
		project.commit("B", null, MONITOR);
		assertEquals(List.of("A[a1]", "B[b1x, b2]"), onServer());
	}

	@Test
	void aChangeThatLinksToAnUnsentElementIsRefused() throws Exception {
		edit(1);

		undo(changesOfB);
		pending(changesOfA);

		assertThrows(ESException.class, () -> project.commit("A only", null, MONITOR));
	}

	@Test
	void filedDocumentsKeepTheirIdsAndLinksWhenOneMovesAndTheOtherUserEdits() throws Exception {
		run(() -> items(a).get(0).eSet(other, items(b).get(0)));
		String id = project.getModelElementId(items(b).get(0)).getId();
		Directory sales = ProjectDirectories.mkdirs(project, "/sales");
		ProjectDirectories.add(project, sales, "A", a);
		ProjectDirectories.add(project, ProjectDirectories.mkdirs(project, "/shared"), "B", b);
		assertEquals(id, project.getModelElementId(items(b).get(0)).getId());
		project.commit("Filed", null, MONITOR);
		ESLocalProject theirs = checkout();

		ProjectDirectories.move(project, ProjectDirectories.find(project, "/shared/B"), sales, "B moved");
		run(() -> items(filed(theirs, "/shared/B")).get(0).eSet(itemName, "edited"));
		theirs.commit("Edited", null, MONITOR);
		project.sync(new ESSyncOptions(), MONITOR);

		assertEquals("A[a1->edited]", show(filed(project, "/sales/A")));
		assertNotNull(ProjectDirectories.find(project, "/sales/B moved"));
	}

	private static EObject filed(ESLocalProject project, String path) {
		return ((Element) ProjectDirectories.find(project, path)).getContent();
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
		AbstractChangePackage pending = space().getLocalChangePackage();
		int before = pending.size();
		run(change);
		for (int i = before; i < pending.size(); i++) {
			changes.add(EcoreUtil.copy(pending.get(i)));
		}
	}

	private void undo(List<AbstractOperation> changes) {
		run(() -> {
			for (AbstractOperation each : changes.reversed()) {
				space().applyOperations(List.of(each.reverse()), false);
			}
		});
	}

	private void pending(List<AbstractOperation> changes) {
		run(() -> {
			space().getLocalChangePackage().clear();
			space().getLocalChangePackage().addAll(new ArrayList<>(EcoreUtil.copyAll(changes)));
		});
	}

	private ProjectSpaceBase space() {
		return (ProjectSpaceBase) ((ESLocalProjectImpl) project).toInternalAPI();
	}

	private List<String> onServer() throws ESException {
		return checkout().getModelElements().stream().map(EmfStoreFoldersPrototypeTest::show).toList();
	}

	private ESLocalProject checkout() throws ESException {
		ESLocalProject copy = project.getRemoteProject().checkout("theirs", server.superUser(), MONITOR);
		copies.add(copy);
		return copy;
	}

	private static void run(Runnable change) {
		RunESCommand.run(() -> {
			change.run();
			return null;
		});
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
