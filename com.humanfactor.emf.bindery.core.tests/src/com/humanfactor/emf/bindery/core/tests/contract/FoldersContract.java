/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests.contract;

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.BLOCKED_BY;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.BLOCKS;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.RELATED;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.TITLE;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.add;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.issue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.list;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.rename;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.titles;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;

/** What holds for a project with several documents in folders, on every engine that has them (DIR-01 to DIR-04). */
public abstract class FoldersContract {

	private final List<EDocumentEngine> users = new ArrayList<>();

	// --- What a subclass provides ---

	/** @return another user's engine */
	protected abstract EDocumentEngine connect() throws Exception;

	protected abstract void disconnect(EDocumentEngine engine);

	/** @return the options to create and open documents with */
	protected abstract Map<String, Object> options();

	/** @return the address of a project no other test uses, which holds no documents in folders yet */
	protected abstract URI newProject() throws Exception;

	/** @return whether Save only writes a local copy, which Commit sends */
	protected abstract boolean hasLocalCopies();

	// ---

	@AfterEach
	void disconnectAll() {
		users.forEach(this::disconnect);
	}

	private EDocumentEngine user() throws Exception {
		EDocumentEngine engine = connect();
		users.add(engine);
		return engine;
	}

	private EDocument create(EDocumentEngine user, URI project, String path, String... titles) throws Exception {
		return user.create(project.appendSegments(path.split("/")), tracker(titles), options(), null);
	}

	private EDocument open(EDocumentEngine user, URI uri) throws Exception {
		return user.open(uri, options(), null);
	}

	private void send(EDocument document) throws Exception {
		document.save(options(), null);
		if (hasLocalCopies()) {
			document.getSynchronization().commit(options(), null);
		}
	}

	@Test
	void dir01_listsFoldersAndDocuments() throws Exception {
		URI project = newProject();
		EDocumentEngine mine = user();
		create(mine, project, "sales/Orders", "Order 1");
		create(mine, project, "shared/Products", "Product 1");
		send(create(mine, project, "shared/small parts/Bolts", "Bolt 1"));

		URI shared = project.appendSegment("shared");
		for (EDocumentEngine user : List.of(mine, user())) {
			EDocumentNamespace namespace = user.getNamespace();
			assertTrue(namespace.isContainer(project));
			assertTrue(namespace.getChildren(project).containsAll(List.of(project.appendSegment("sales"), shared)));
			assertEquals(Set.of(shared.appendSegment("Products"), shared.appendSegment("small%20parts")),
					Set.copyOf(namespace.getChildren(shared)));
			assertTrue(namespace.isContainer(shared));
			assertTrue(namespace.isContainer(shared.appendSegment("small%20parts")));
			assertFalse(namespace.isContainer(shared.appendSegment("Products")));
			assertTrue(namespace.exists(shared));
			assertTrue(namespace.exists(shared.appendSegment("small%20parts").appendSegment("Bolts")));
			assertFalse(namespace.exists(shared.appendSegment("Orders")));
		}
	}

	@Test
	void dir02_opensEachDocumentByItself() throws Exception {
		URI project = newProject();
		EDocumentEngine mine = user();
		EDocument orders = create(mine, project, "sales/Orders", "Order 1");
		EDocument products = create(mine, project, "shared/Products", "Product 1");

		assertEquals("Orders", orders.getDisplayName());
		assertEquals(project.appendSegments(new String[] { "shared", "Products" }), products.getURI());
		assertNotSame(orders.getEditingDomain(), products.getEditingDomain());
		assertSame(orders, open(mine, orders.getURI()));

		rename(orders, 0, "Order 1b");
		rename(products, 0, "Product 1b");
		orders.getEditingDomain().getCommandStack().undo();
		assertEquals(List.of("Order 1"), titles(orders));
		assertEquals(List.of("Product 1b"), titles(products));
		assertFalse(orders.getEditingDomain().getCommandStack().canUndo());
		assertTrue(products.getEditingDomain().getCommandStack().canUndo());
	}

	@Test
	void dir02_savesOneDocument() throws Exception {
		URI project = newProject();
		EDocumentEngine mine = user();
		EDocument orders = create(mine, project, "sales/Orders", "Order 1");
		EDocument products = create(mine, project, "shared/Products", "Product 1");
		send(products);
		rename(products, 0, "Unsaved");
		rename(orders, 0, "Saved");

		send(orders);

		assertFalse(orders.isSaveNeeded());
		assertTrue(products.isSaveNeeded());
		assertEquals(List.of("Unsaved"), titles(products));
		EDocumentEngine other = user();
		assertEquals(List.of("Saved"), titles(open(other, orders.getURI())));
		assertEquals(List.of("Product 1"), titles(open(other, products.getURI())));

		send(products);
		assertEquals(List.of("Unsaved"), titles(open(user(), products.getURI())));
	}

	@Test
	void dir02_discardsOneDocumentsChanges() throws Exception {
		URI project = newProject();
		EDocumentEngine mine = user();
		EDocument orders = create(mine, project, "sales/Orders", "Order 1");
		EDocument products = create(mine, project, "shared/Products", "Product 1");
		send(products);
		rename(orders, 0, "Kept");
		rename(products, 0, "Dropped");
		rename(orders, 0, "Kept 2");
		URI address = products.getURI();

		products.close(UnsavedChanges.DISCARD, null, null);

		assertEquals(List.of("Product 1"), titles(open(mine, address)));
		assertTrue(orders.isSaveNeeded());
		assertEquals(List.of("Kept 2"), titles(orders));
		orders.getEditingDomain().getCommandStack().undo();
		assertEquals(List.of("Kept"), titles(orders));
		send(orders);
		assertEquals(List.of("Kept"), titles(open(user(), orders.getURI())));
	}

	@Test
	void dir03_linksInsideTheProjectWork() throws Exception {
		URI project = newProject();
		EDocumentEngine mine = user();
		EDocument orders = create(mine, project, "sales/Orders", "Order 1");
		EDocument products = create(mine, project, "shared/Products", "Product 1", "Product 2");
		send(products);
		add(orders, issue(orders, 0), RELATED, issue(products, 1));
		add(orders, issue(orders, 0), BLOCKS, issue(products, 0));
		if (products.isSaveNeeded()) {
			send(products); // the other end of the two-way link is in Products
		}
		send(orders);

		EDocumentEngine other = user();
		EDocument theirs = open(other, orders.getURI());
		EObject product = list(issue(theirs, 0), RELATED).get(0);
		assertEquals("Product 2", product.eGet(TITLE));
		EDocument theirProducts = open(other, products.getURI());
		assertEquals(List.of("Product 1", "Product 2"), titles(theirProducts));
		assertEquals(List.of("Order 1"), titles(list(issue(theirProducts, 0), BLOCKED_BY)));
	}

	@Test
	void dir04_commitNamesTheDocumentsItSends() throws Exception {
		assumeTrue(hasLocalCopies());
		URI project = newProject();
		EDocumentEngine mine = user();
		EDocument orders = create(mine, project, "sales/Orders", "Order 1");
		EDocument products = create(mine, project, "shared/Products", "Product 1");
		EDocument bolts = create(mine, project, "shared/Bolts", "Bolt 1");
		send(bolts);
		assertEquals(List.of(), orders.getSynchronization().getPendingDocuments());

		rename(products, 0, "Saved");
		products.save(options(), null);
		rename(bolts, 0, "Unsaved");
		rename(orders, 0, "Mine");
		assertEquals(Set.of(orders.getURI(), products.getURI()),
				Set.copyOf(orders.getSynchronization().getPendingDocuments()));
		assertTrue(products.getSynchronization().isCommitNeeded());

		send(orders);

		assertEquals(List.of(), orders.getSynchronization().getPendingDocuments());
		assertFalse(orders.getSynchronization().isCommitNeeded());
		assertTrue(bolts.isSaveNeeded());
		EDocumentEngine other = user();
		assertEquals(List.of("Mine"), titles(open(other, orders.getURI())));
		assertEquals(List.of("Saved"), titles(open(other, products.getURI())));
		assertEquals(List.of("Bolt 1"), titles(open(other, bolts.getURI())));
	}

	@Test
	void dir04_updateReachesEveryOpenDocument() throws Exception {
		assumeTrue(hasLocalCopies());
		URI project = newProject();
		EDocumentEngine mine = user();
		EDocument orders = create(mine, project, "sales/Orders", "Order 1");
		EDocument products = create(mine, project, "shared/Products", "Product 1");
		send(products);
		EDocument theirs = open(user(), products.getURI());
		rename(theirs, 0, "Theirs");
		send(theirs);
		rename(orders, 0, "Mine");

		orders.getSynchronization().sync(options(), null);

		assertEquals(List.of("Theirs"), titles(products));
		assertEquals(List.of("Mine"), titles(orders));
		assertFalse(products.isSaveNeeded());
	}
}
