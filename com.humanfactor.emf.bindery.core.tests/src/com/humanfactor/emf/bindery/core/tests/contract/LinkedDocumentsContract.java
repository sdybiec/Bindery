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
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.ISSUES;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.RELATED;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.SCREENSHOT;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.TITLE;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.add;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.issue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.list;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.set;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.titles;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.tracker;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.Decision;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.LinkedDocument;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;

/**
 * What every engine with a server must do when a document it stores links to documents outside the project (DIR-05,
 * EDOC-804). The documents come from XMI files: Orders links to Products in a folder beside its own, Products to Parts,
 * and both back to Orders.
 */
@Timeout(180)
public abstract class LinkedDocumentsContract {

	@TempDir
	Path files;

	private final List<EDocumentEngines> clients = new ArrayList<>();

	/** Answers EDOC-804 and keeps what was asked. */
	private static final class Answer implements EDocumentLinkHandler {
		final Decision decision;
		final List<String> questions = new ArrayList<>();
		List<LinkedDocument> documents = List.of();

		Answer(Decision decision) {
			this.decision = decision;
		}

		@Override
		public Decision handle(com.humanfactor.emf.bindery.core.EDocumentDiagnostic question,
				List<LinkedDocument> linked) {
			questions.add(question.getMessage());
			documents = linked;
			return decision;
		}
	}

	// --- What a subclass provides ---

	/** @return a new user's engines: the one under test, and the XMI engine for {@code file:} */
	protected abstract EDocumentEngines connect() throws Exception;

	/** Closes what {@link #connect()} made. */
	protected abstract void disconnect(EDocumentEngines engines);

	/** @return the options to create and open documents with */
	protected abstract Map<String, Object> options();

	/** @return the address of a new document no other test uses, in a folder of its own if the engine has folders */
	protected abstract URI newUri();

	/** @return whether the engine can add documents to a project */
	protected boolean addsDocuments() {
		return true;
	}

	/** Sends the document to the server, if saving it doesn't. */
	protected void send(EDocument document) throws Exception {
		if (document.getSynchronization() != null && document.getSynchronization().isCommitNeeded()) {
			document.getSynchronization().commit(null, null);
		}
	}

	// --- Tests ---

	@AfterEach
	void disconnectAll() {
		clients.forEach(this::disconnect);
	}

	/** Whether Save itself meets other users' commits, rather than a later Commit. */
	protected boolean savesToServer() {
		return false;
	}

	@Test
	void dir05_aRefusedSaveTakesEverythingBack() throws Exception {
		assumeTrue(addsDocuments() && savesToServer());
		writeFiles();
		EDocument mine = user().create(newUri(), tracker("Order 1", "Order 2"), options(null), null);
		EDocument theirs = user().open(mine.getURI(), options(null), null);
		set(mine, issue(mine, 1), TITLE, "Mine");
		link(mine);
		set(theirs, issue(theirs, 1), TITLE, "Theirs");
		theirs.save(options(null), null);

		Answer add = new Answer(Decision.ADD);
		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.save(options(add), null));

		assertEquals(EDocumentError.COMMIT_REFUSED, e.getError());
		assertStoredNothing(add.documents.get(0).target());
		assertTrue(EcoreUtil.getURI(list(issue(mine, 0), RELATED).get(0)).isFile(), "still links to the file");
		assertTrue(mine.isSaveNeeded());
	}

	private EDocumentEngines user() throws Exception {
		EDocumentEngines engines = connect();
		clients.add(engines);
		return engines;
	}

	private Map<String, Object> options(Answer answer) {
		Map<String, Object> options = new HashMap<>(options());
		if (answer != null) {
			options.put(EDocumentLinkHandler.OPTION_LINK_HANDLER, answer);
		}
		options.put(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			if (warning.getError() == EDocumentError.LINKED_DOCUMENTS && answer != null) {
				throw new AssertionError("the link handler answers");
			}
			return warning.getError() == EDocumentError.LINKED_DOCUMENTS ? EDocumentWarningHandler.Decision.CANCEL
					: EDocumentWarningHandler.Decision.CONTINUE;
		});
		return options;
	}

	private URI file(String path) {
		return URI.createFileURI(files.resolve(path).toString());
	}

	/** Writes the linked files: sales/Orders, shared/Products and shared/Parts. */
	private void writeFiles() throws Exception {
		Files.createDirectories(files.resolve("sales"));
		Files.createDirectories(files.resolve("shared"));
		ResourceSet resources = new ResourceSetImpl();
		EObject orders = write(resources, "sales/Orders.tracker", "Order 1", "Order 2");
		EObject products = write(resources, "shared/Products.tracker", "Product 1", "Product 2");
		EObject parts = write(resources, "shared/Parts.tracker", "Part 1");
		EObject order = list(orders, ISSUES).get(0);
		list(order, RELATED).addAll(List.of(list(products, ISSUES).get(1), list(orders, ISSUES).get(1),
				list(products, ISSUES).get(0)));
		list(order, BLOCKS).addAll(List.of(list(products, ISSUES).get(1), list(products, ISSUES).get(0)));
		list(list(products, ISSUES).get(0), RELATED).add(list(parts, ISSUES).get(0));
		list(list(parts, ISSUES).get(0), RELATED).add(order);
		for (Resource resource : resources.getResources()) {
			resource.save(null);
		}
	}

	private EObject write(ResourceSet resources, String path, String... titles) {
		EObject root = tracker(titles);
		resources.createResource(file(path)).getContents().add(root);
		return root;
	}

	private EDocument saveOn(EDocumentEngines user, URI target, Answer answer) throws Exception {
		EDocument orders = user.open(file("sales/Orders.tracker"), null, null);
		return user.saveOn(orders, target, options(answer), null);
	}

	private static void close(EDocument document) throws Exception {
		document.close(UnsavedChanges.DISCARD, null, null);
	}

	private void assertOnlyOwnLinks(EDocument document) {
		EObject order = issue(document, 0);
		assertEquals(List.of("Order 2"), titles(list(order, RELATED)));
		assertEquals(List.of(), titles(list(order, BLOCKS)));
	}

	@Test
	void dir05_addsLinkedDocuments() throws Exception {
		assumeTrue(addsDocuments());
		writeFiles();
		EDocumentEngines user = user();
		Answer add = new Answer(Decision.ADD);
		EDocument mine = saveOn(user, newUri(), add);

		assertEquals(1, add.questions.size(), "asks once");
		assertTrue(add.questions.get(0).contains(" links to 2 documents outside "), add.questions.get(0));
		assertEquals(List.of(file("shared/Products.tracker"), file("shared/Parts.tracker")),
				add.documents.stream().map(LinkedDocument::source).toList());
		URI products = add.documents.get(0).target();
		assertEquals("Products", URI.decode(products.lastSegment()));
		assertEquals("shared", products.segment(products.segmentCount() - 2));
		assertOrdersLinkedToCopies(mine);
		send(mine);
		URI address = mine.getURI();
		close(mine);

		EDocumentEngines other = user();
		EDocument theirs = other.open(address, options(null), null);
		assertOrdersLinkedToCopies(theirs);
		EDocument theirProducts = other.open(products, options(null), null);
		assertEquals(List.of("Product 1", "Product 2"), titles(theirProducts));
		assertEquals(List.of("Order 1"), titles(list(issue(theirProducts, 0), BLOCKED_BY)));

		// The files are as they were, and still link to each other.
		EDocument original = user.open(file("sales/Orders.tracker"), null, null);
		EObject linked = list(issue(original, 0), RELATED).get(0);
		assertEquals(file("shared/Products.tracker"), linked.eResource().getURI());
		assertFalse(original.isSaveNeeded());
	}

	private static void assertOrdersLinkedToCopies(EDocument orders) {
		EObject order = issue(orders, 0);
		List<EObject> related = list(order, RELATED);
		assertEquals(List.of("Product 2", "Order 2", "Product 1"), titles(related), "in the same order");
		assertEquals(List.of("Product 2", "Product 1"), titles(list(order, BLOCKS)));
		assertSame(issue(orders, 1), related.get(1));
		assertFalse(EcoreUtil.getURI(related.get(0)).isFile());
		EObject part = list(related.get(2), RELATED).get(0);
		assertEquals("Part 1", part.eGet(TITLE));
		assertSame(order, list(part, RELATED).get(0), "the circle closes");
	}

	@Test
	void dir05_savesWithoutTheLinks() throws Exception {
		writeFiles();
		Answer leaveOut = new Answer(Decision.LEAVE_OUT);
		EDocument mine = saveOn(user(), newUri(), leaveOut);

		assertEquals(1, leaveOut.questions.size());
		assertEquals(addsDocuments(), leaveOut.documents.stream().allMatch(LinkedDocument::canBeAdded));
		assertOnlyOwnLinks(mine);
		send(mine);
		URI address = mine.getURI();
		close(mine);
		assertOnlyOwnLinks(user().open(address, options(null), null));
	}

	@Test
	void edoc804_cancelStoresNothing() throws Exception {
		writeFiles();
		for (Answer answer : new Answer[] { new Answer(Decision.CANCEL), null }) {
			URI target = newUri();
			EDocumentEngines user = user();
			EDocument orders = user.open(file("sales/Orders.tracker"), null, null);

			EDocumentException e = assertThrows(EDocumentException.class,
					() -> user.saveOn(orders, target, options(answer), null));

			assertEquals(EDocumentError.LINKED_DOCUMENTS, e.getError());
			assertTrue(orders.isOpen());
			assertStoredNothing(target);
		}
	}

	/** Checks that the server has nothing at {@code target}. */
	protected void assertStoredNothing(URI target) throws Exception {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> user().open(target, options(null), null));
		assertEquals(EDocumentError.NOT_FOUND, e.getError());
	}

	@Test
	void dir05_newAsksToo() throws Exception {
		writeFiles();
		EObject products = new ResourceSetImpl().getResource(file("shared/Products.tracker"), true).getContents()
				.get(0);
		EObject orders = tracker("Order 1");
		list(list(orders, ISSUES).get(0), RELATED).add(list(products, ISSUES).get(0));
		Answer leaveOut = new Answer(Decision.LEAVE_OUT);

		EDocument mine = user().create(newUri(), orders, options(leaveOut), null);

		assertEquals(3, leaveOut.documents.size(), "Products, Parts and the file Orders");
		assertEquals(List.of(), list(issue(mine, 0), RELATED));
	}

	@Test
	void dir05_noLinksNoQuestion() throws Exception {
		Answer cancel = new Answer(Decision.CANCEL);
		EObject orders = tracker("Order 1", "Order 2");
		list(list(orders, ISSUES).get(0), RELATED).add(list(orders, ISSUES).get(1));

		EDocument mine = user().create(newUri(), orders, options(cancel), null);

		assertEquals(List.of("Order 2"), titles(list(issue(mine, 0), RELATED)));
		assertEquals(List.of(), cancel.questions);
	}

	/** An engine may store a model with attachments in two steps. */
	@Test
	void dir05_saveOnKeepsItsOwnLinksBesideAttachments() throws Exception {
		EDocumentEngines user = user();
		EDocument orders = user.create(file("Orders.tracker"), tracker("Order 1", "Order 2"), null, null);
		set(orders, issue(orders, 0), SCREENSHOT, orders.getAttachments()
				.create(new ByteArrayInputStream(new byte[] { 1, 2 }), "image/png", "picture.png"));
		add(orders, issue(orders, 0), RELATED, issue(orders, 1));

		EDocument mine = user.saveOn(orders, newUri(), options(new Answer(Decision.CANCEL)), null);
		send(mine);

		assertEquals(List.of("Order 2"), titles(list(issue(mine, 0), RELATED)));
		EDocument theirs = user().open(mine.getURI(), options(null), null);
		assertEquals(List.of("Order 2"), titles(list(issue(theirs, 0), RELATED)));
	}

	@Test
	void dir05_warningHandlerContinuesWithoutTheLinks() throws Exception {
		writeFiles();
		EDocumentEngines user = user();
		Map<String, Object> options = new HashMap<>(options());
		options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);

		assertOnlyOwnLinks(user.saveOn(user.open(file("sales/Orders.tracker"), null, null), newUri(), options, null));
	}

	@Test
	void dir05_aMissingDocumentIsShownWithTheReason() throws Exception {
		writeFiles();
		Files.delete(files.resolve("shared/Parts.tracker"));
		EDocumentEngines user = user();
		Answer answer = new Answer(addsDocuments() ? Decision.ADD : Decision.LEAVE_OUT);
		Map<String, Object> open = Map.of(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);

		EDocument mine = user.saveOn(user.open(file("sales/Orders.tracker"), open, null), newUri(), options(answer),
				null);

		LinkedDocument parts = answer.documents.get(1);
		assertEquals(file("shared/Parts.tracker"), parts.source());
		assertNull(parts.target());
		assertEquals("It was not found.", parts.problem());
		if (addsDocuments()) {
			EObject product = list(issue(mine, 0), RELATED).get(2);
			assertEquals("Product 1", product.eGet(TITLE));
			assertEquals(List.of(), list(product, RELATED));
		}
	}

	@Test
	void dir05_saveAsksAboutANewLink() throws Exception {
		writeFiles();
		EDocumentEngines user = user();
		EDocument mine = user.create(newUri(), tracker("Order 1", "Order 2"), options(new Answer(Decision.CANCEL)),
				null);
		link(mine);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> mine.save(options(new Answer(Decision.CANCEL)), null));
		assertEquals(EDocumentError.LINKED_DOCUMENTS, e.getError());
		assertTrue(mine.isSaveNeeded());
		assertEquals(List.of("Product 1"), titles(list(issue(mine, 0), RELATED)), "the document is as it was");

		Answer leaveOut = new Answer(Decision.LEAVE_OUT);
		mine.save(options(leaveOut), null);
		assertEquals(1, leaveOut.questions.size());
		assertFalse(mine.isSaveNeeded());
		assertEquals(List.of(), titles(list(issue(mine, 0), RELATED)));

		mine.save(options(new Answer(Decision.CANCEL)), null); // nothing left to ask
		set(mine, issue(mine, 1), TITLE, "Order 2b");
		mine.save(options(new Answer(Decision.CANCEL)), null);
	}

	/** Links the first issue to a product in a file, as dragging it into the editor does. */
	private void link(EDocument document) {
		EObject products = new ResourceSetImpl().getResource(file("shared/Products.tracker"), true).getContents()
				.get(0);
		add(document, issue(document, 0), RELATED, list(products, ISSUES).get(0));
	}

	@Test
	void dir05_saveAddsANewlyLinkedDocument() throws Exception {
		assumeTrue(addsDocuments());
		writeFiles();
		EDocument mine = user().create(newUri(), tracker("Order 1", "Order 2"), options(null), null);
		link(mine);
		EObject order = issue(mine, 0);

		Answer add = new Answer(Decision.ADD);
		mine.save(options(add), null);

		assertFalse(mine.isSaveNeeded());
		assertSame(order, issue(mine, 0));
		EObject product = list(order, RELATED).get(0);
		assertEquals("Product 1", product.eGet(TITLE));
		assertFalse(EcoreUtil.getURI(product).isFile());
		send(mine);

		EDocument theirs = user().open(mine.getURI(), options(null), null);
		EObject theirProduct = list(issue(theirs, 0), RELATED).get(0);
		assertEquals("Product 1", theirProduct.eGet(TITLE));
		assertEquals("Part 1", list(theirProduct, RELATED).get(0).eGet(TITLE));

		// Undo brings the link to the file back, and the next Save asks again.
		mine.getEditingDomain().getCommandStack().undo();
		assertTrue(EcoreUtil.getURI(list(order, RELATED).get(0)).isFile());
		assertTrue(mine.isSaveNeeded());
		mine.getEditingDomain().getCommandStack().redo();
		assertSame(product, list(order, RELATED).get(0));
	}

	@Test
	void dir05_aNameInUseGetsANumber() throws Exception {
		assumeTrue(addsDocuments());
		writeFiles();
		URI first = newUri();
		Answer add = new Answer(Decision.ADD);
		send(saveOn(user(), first, add));
		assertEquals("Products", URI.decode(add.documents.get(0).target().lastSegment()));

		saveOn(user(), first.trimSegments(1).appendSegment("Second"), add);

		assertEquals("Products (2)", URI.decode(add.documents.get(0).target().lastSegment()));
	}

	@Test
	void dir05_copiesAnOpenDocumentAsItIsOnScreen() throws Exception {
		assumeTrue(addsDocuments());
		writeFiles();
		EDocumentEngines user = user();
		EDocument products = user.open(file("shared/Products.tracker"), null, null);
		add(products, products.getRoot(), ISSUES, issue("Unsaved"));

		EDocument mine = saveOn(user, newUri(), new Answer(Decision.ADD));

		EObject copy = list(issue(mine, 0), RELATED).get(0).eContainer();
		assertEquals(List.of("Product 1", "Product 2", "Unsaved"), titles(list(copy, ISSUES)));
		assertTrue(products.isSaveNeeded());
	}

	@Test
	void dir05_neverGuessesAnElementThatUnsavedChangesMoved() throws Exception {
		assumeTrue(addsDocuments());
		writeFiles();
		EDocumentEngines user = user();
		EDocument products = user.open(file("shared/Products.tracker"), null, null);
		products.getEditingDomain().getCommandStack().execute(org.eclipse.emf.edit.command.AddCommand
				.create(products.getEditingDomain(), products.getRoot(), ISSUES, issue("Unsaved"), 0));
		Answer add = new Answer(Decision.ADD);

		EDocumentException e = assertThrows(EDocumentException.class, () -> saveOn(user, newUri(), add));

		assertEquals(EDocumentError.LINKED_DOCUMENTS, e.getError(), "nothing can be added");
		assertTrue(add.documents.get(0).problem().contains("unsaved changes"), add.documents.get(0).problem());
	}

	@Test
	void dir05_addsAttachments() throws Exception {
		assumeTrue(addsDocuments());
		writeFiles();
		EDocumentEngines user = user();
		byte[] content = { 1, 2, 3, 4 };
		EDocument products = user.open(file("shared/Products.tracker"), null, null);
		EDocumentAttachment picture = products.getAttachments().create(new ByteArrayInputStream(content), "image/png",
				"picture.png");
		set(products, issue(products, 0), SCREENSHOT, picture);
		products.save(null, null);
		close(products);

		Answer add = new Answer(Decision.ADD);
		send(saveOn(user, newUri(), add));

		EDocument theirs = user().open(add.documents.get(0).target(), options(null), null);
		EDocumentAttachment stored = (EDocumentAttachment) issue(theirs, 0).eGet(SCREENSHOT);
		try (InputStream in = theirs.getAttachments().read(stored)) {
			assertArrayEquals(content, in.readAllBytes());
		}
	}

	@Test
	void dir05_saveAsKeepsLinksInTheProject() throws Exception {
		assumeTrue(addsDocuments());
		writeFiles();
		EDocument mine = saveOn(user(), newUri(), new Answer(Decision.ADD));

		Answer cancel = new Answer(Decision.CANCEL);
		mine.saveAs(mine.getURI().trimSegments(1).appendSegment("Copy"), options(cancel), null);

		assertEquals(List.of(), cancel.questions, "the linked documents are in the project");
		assertEquals(List.of("Product 2", "Order 2", "Product 1"), titles(list(issue(mine, 0), RELATED)));
	}
}
