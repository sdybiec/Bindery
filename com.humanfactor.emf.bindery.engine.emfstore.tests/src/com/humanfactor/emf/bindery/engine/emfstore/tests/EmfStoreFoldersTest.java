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

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.RELATED;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.add;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.addIssue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.issue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.list;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.rename;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.titles;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;
import com.humanfactor.emf.bindery.core.tests.contract.FoldersContract;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/** Folders of documents on EMFStore, whose project shares one local copy and one list of changes. */
class EmfStoreFoldersTest extends FoldersContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private static TestServer server;

	/** What the warning handler was asked, and its answer. */
	private final List<String> questions = new ArrayList<>();
	private Decision answer = Decision.CANCEL;

	private EDocumentEngine mine;
	private URI project;
	private EDocument orders;
	private EDocument products;

	@BeforeAll
	static void startServer() throws Exception {
		server = TestServer.start();
		TestServer.deleteLocalCopies(); // those of other tests, whose metamodels may be gone
	}

	@AfterEach
	void removeCopies() throws Exception {
		if (mine != null) {
			disconnect(mine);
		}
		TestServer.deleteLocalCopies();
	}

	@Override
	protected EDocumentEngine connect() throws Exception {
		server.newUser();
		return engine();
	}

	private static EDocumentEngine engine() {
		EmfStoreDocumentEngine engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(Duration.ZERO);
		return engine;
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((EmfStoreDocumentEngine) engine).dispose();
	}

	@Override
	protected Map<String, Object> options() {
		Map<String, Object> options = new HashMap<>();
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
		options.put(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			questions.add(warning.getMessage());
			return answer;
		});
		return options;
	}

	@Override
	protected boolean hasLocalCopies() {
		return true;
	}

	@Override
	protected URI newProject() throws Exception {
		return server.newProject("Folders " + COUNT.incrementAndGet());
	}

	private void openTwo() throws Exception {
		project = newProject();
		mine = engine();
		orders = mine.create(address("sales/Orders"), tracker("Order 1"), options(), null);
		products = mine.create(address("shared/Products"), tracker("Product 1"), options(), null);
		orders.getSynchronization().commit(options(), null);
	}

	private URI address(String path) {
		return project.appendSegments(path.split("/"));
	}

	private List<String> onServer(String path) throws Exception {
		EDocumentEngine other = connect();
		try {
			return titles(other.open(address(path), options(), null));
		} finally {
			disconnect(other);
		}
	}

	private static EDocumentException assertFails(EDocumentError error, Executable action) {
		EDocumentException e = assertThrows(EDocumentException.class, action);
		assertEquals(error, e.getError(), e.getMessage());
		return e;
	}

	@Test
	void aProjectWithoutFoldersOpensByItsOldAddressUntilItHoldsMore() throws Exception {
		mine = engine();
		EDocument first = mine.create(server.uri().appendSegments(new String[] { "new", "Old" }), tracker("One"),
				options(), null);
		project = first.getURI().trimSegments(1);
		assertSame(first, mine.open(project, options(), null));
		assertEquals("Old", first.getDisplayName());

		EDocument second = mine.create(address("sales/Orders"), tracker("Order 1"), options(), null);

		assertEquals(address("Old"), first.getURI(), "it keeps its address");
		assertEquals("Old", first.getDisplayName());
		assertFalse(first.isSaveNeeded());
		assertFails(EDocumentError.INVALID_URI, () -> mine.open(project, options(), null));
		second.getSynchronization().commit(options(), null);
		assertEquals(List.of("One"), onServer("Old"));
	}

	@Test
	void eachElementNamesTheDomainOfItsDocument() throws Exception {
		openTwo();
		AdapterFactoryEditingDomain domain = (AdapterFactoryEditingDomain) orders.getEditingDomain();
		assertNull(AdapterFactoryEditingDomain.getEditingDomainFor(issue(orders, 0)),
				"the elements share a resource, so each editor's adapter factory names its domain");
		assertSame(domain, ((org.eclipse.emf.edit.domain.IEditingDomainProvider) domain.getAdapterFactory())
				.getEditingDomain());
	}

	@Test
	void edoc407_savingALinkToAnUnsavedElementAsksToSaveBoth() throws Exception {
		openTwo();
		addIssue(products, "Product 2");
		add(orders, issue(orders, 0), RELATED, issue(products, 1));

		assertFails(EDocumentError.OTHER_UNSAVED_CHANGES, () -> orders.save(options(), null));
		assertEquals(List.of("Products has unsaved changes that must be saved too."), questions);
		assertTrue(orders.isSaveNeeded());
		assertTrue(products.isSaveNeeded());

		answer = Decision.CONTINUE;
		orders.save(options(), null);
		assertFalse(orders.isSaveNeeded());
		assertFalse(products.isSaveNeeded());
		orders.getSynchronization().commit(options(), null);
		assertEquals(List.of("Product 1", "Product 2"), onServer("shared/Products"));
	}

	@Test
	void savingDoesNotAskAboutChangesItDoesNotNeed() throws Exception {
		openTwo();
		addIssue(products, "Product 2");
		add(orders, issue(orders, 0), RELATED, issue(products, 0));
		orders.save(options(), null);
		assertEquals(List.of(), questions);
		assertTrue(products.isSaveNeeded());
	}

	@Test
	void edoc407_updateAndSyncAskToSaveTheOthers() throws Exception {
		openTwo();
		rename(products, 0, "Mine");
		assertFails(EDocumentError.OTHER_UNSAVED_CHANGES,
				() -> orders.getSynchronization().update(options(), null));
		assertFails(EDocumentError.OTHER_UNSAVED_CHANGES, () -> orders.getSynchronization().sync(options(), null));
		assertEquals(2, questions.size());
		assertTrue(products.isSaveNeeded());
		assertEquals(List.of("Product 1"), onServer("shared/Products"));

		answer = Decision.CONTINUE;
		orders.getSynchronization().sync(options(), null);
		assertFalse(products.isSaveNeeded());
		assertEquals(List.of("Mine"), onServer("shared/Products"));
	}

	@Test
	void edoc407_discardingWhatAnotherDocumentLinksToAsks() throws Exception {
		openTwo();
		addIssue(products, "Product 2");
		add(orders, issue(orders, 0), RELATED, issue(products, 1));

		assertFails(EDocumentError.OTHER_UNSAVED_CHANGES,
				() -> products.close(UnsavedChanges.DISCARD, options(), null));
		assertEquals(List.of("Orders has unsaved changes that must be discarded too."), questions);
		assertTrue(products.isOpen());

		answer = Decision.CONTINUE;
		products.close(UnsavedChanges.DISCARD, options(), null);
		assertFalse(orders.isSaveNeeded());
		assertEquals(List.of(), list(issue(orders, 0), RELATED));
		assertEquals(List.of("Product 1"), titles(mine.open(address("shared/Products"), options(), null)));
	}

	@Test
	void unsavedChangesAreGoneAfterACrashAndSavedOnesStay() throws Exception {
		openTwo();
		rename(products, 0, "Unsaved");
		rename(orders, 0, "Saved");
		orders.save(options(), null);

		EDocumentEngine restarted = engine(); // the first one never closed its documents
		try {
			assertEquals(List.of("Saved"), titles(restarted.open(address("sales/Orders"), options(), null)));
			EDocument again = restarted.open(address("shared/Products"), options(), null);
			assertEquals(List.of("Product 1"), titles(again));
			assertFalse(again.isSaveNeeded());
			again.getSynchronization().commit(options(), null);
			assertEquals(List.of("Saved"), onServer("sales/Orders"));
			assertEquals(List.of("Product 1"), onServer("shared/Products"));
		} finally {
			disconnect(restarted);
		}
	}

	@Test
	void aLinkToAFileInAnotherDocumentStaysOutOfWhatIsSent() throws Exception {
		openTwo();
		EObject linked = tracker("In a file");
		Resource file = new XMIResourceImpl(URI.createURI("file:/linked.tracker"));
		file.getContents().add(linked);
		EObject target = linked.eContents().get(0);
		add(products, issue(products, 0), RELATED, target);
		rename(orders, 0, "Order 1b");

		orders.getSynchronization().commit(options(), null);

		assertSame(file, target.eResource(), "it is still in its file");
		assertEquals(List.of(target), list(issue(products, 0), RELATED));
		assertTrue(products.isSaveNeeded());
		assertEquals(List.of("Order 1b"), onServer("sales/Orders"));

		products.close(UnsavedChanges.DISCARD, options(), null);
		products = mine.open(address("shared/Products"), options(), null);
		assertEquals(List.of(), list(issue(products, 0), RELATED));
	}

	@Test
	void twoDocumentsMadeUnderOneNameAreBothKept() throws Exception {
		openTwo();
		EDocument created = mine.create(address("sales/New"), tracker("Mine"), options(), null);
		EDocumentEngine other = connect();
		other.create(address("sales/New"), tracker("Theirs"), options(), null).getSynchronization()
				.commit(options(), null);
		disconnect(other);
		TestServer.deleteNewestCopy();
		answer = Decision.CONTINUE;

		created.getSynchronization().sync(options(), null);

		List<URI> children = mine.getNamespace().getChildren(address("sales"));
		assertEquals(3, children.size(), children.toString());
		assertTrue(children.contains(address("sales/New")) && children.contains(address("sales").appendSegment("New%20(2)")),
				children.toString());
		assertEquals(List.of("Mine"), titles(created));
		assertTrue(children.contains(created.getURI()));
		assertSame(created, mine.open(created.getURI(), options(), null));
	}

	@Test
	void anUpdateRenamesMyDocumentWhoseNameAnotherUserTook() throws Exception {
		openTwo();
		EDocument created = mine.create(address("sales/New"), tracker("Mine"), options(), null);
		created.save(options(), null);
		EDocumentEngine other = connect();
		other.create(address("sales/New"), tracker("Theirs"), options(), null).getSynchronization()
				.commit(options(), null);
		disconnect(other);
		TestServer.deleteNewestCopy();

		created.getSynchronization().update(options(), null);

		URI second = address("sales").appendSegment("New%20(2)");
		assertEquals(second, created.getURI());
		assertEquals(List.of("Mine"), titles(created));
		assertFalse(created.isSaveNeeded());
		assertEquals(List.of("Theirs"), titles(mine.open(address("sales/New"), options(), null)));

		created.getSynchronization().commit(options(), null);
		assertEquals(List.of("Mine"), onServer("sales/New (2)".replace(" ", "%20")));
		assertEquals(List.of("Theirs"), onServer("sales/New"));
	}

	@Test
	void edoc111_aDocumentThatOthersLinkToStays() throws Exception {
		openTwo();
		add(orders, issue(orders, 0), RELATED, issue(products, 0));
		orders.getSynchronization().commit(options(), null);
		orders.close(UnsavedChanges.DISCARD, null, null);
		products.close(UnsavedChanges.DISCARD, null, null);
		answer = Decision.CONTINUE;

		assertFails(EDocumentError.NOT_DELETED,
				() -> mine.getAdministration().delete(address("shared/Products"), options(), null));

		mine.getAdministration().delete(address("sales/Orders"), options(), null);
		mine.getAdministration().delete(address("shared/Products"), options(), null);
		TestServer.deleteLocalCopies(); // so the server answers
		assertFalse(mine.getNamespace().exists(address("sales/Orders")));
		assertFalse(mine.getNamespace().exists(address("shared/Products")));
		assertTrue(mine.getNamespace().exists(project));
	}

	private void deleteElsewhere(String path) throws Exception {
		EDocumentEngine other = connect();
		answer = Decision.CONTINUE;
		try {
			other.open(address("sales/Orders"), options(), null).close(UnsavedChanges.DISCARD, null, null); // signs in
			other.getAdministration().delete(address(path), options(), null);
		} finally {
			disconnect(other);
		}
	}

	@Test
	void anotherUsersDeletionReachesTheOpenDocumentWithAnUpdate() throws Exception {
		openTwo();
		List<String> heard = new ArrayList<>();
		products.addListener(new EDocumentListener() {
			@Override
			public void deleted(EDocument document) {
				heard.add("deleted");
			}
		});
		deleteElsewhere("shared/Products");
		assertEquals(List.of("Product 1"), titles(products), "until an update");

		orders.getSynchronization().update(options(), null);

		assertEquals(List.of("deleted"), heard);
		assertTrue(products.isOpen());
		assertEquals(List.of(), products.getRootResource().getContents());
		assertFails(EDocumentError.NOT_FOUND, () -> products.save(options(), null));
		assertFalse(mine.getNamespace().exists(address("shared/Products")));
		rename(orders, 0, "Order 1b");
		orders.getSynchronization().sync(options(), null);
		products.close(UnsavedChanges.DISCARD, options(), null);
		assertEquals(List.of("Order 1b"), onServer("sales/Orders"));
	}

	@Test
	void deletingADocumentAnotherUserChangedIsAConflict() throws Exception {
		openTwo();
		rename(products, 0, "Mine");
		products.save(options(), null);
		deleteElsewhere("shared/Products");

		assertFails(EDocumentError.MERGE_NEEDED, () -> orders.getSynchronization().update(options(), null));

		assertTrue(products.getSynchronization().hasConflicts());
		assertEquals(List.of("Mine"), titles(products));
	}

	@Test
	void edoc407_shareAsksToSaveTheOthers() throws Exception {
		mine = engine();
		Map<String, Object> options = options();
		options.put(EmfStoreDocumentEngine.OPTION_SHARE_ON_NEW, false);
		EDocument first = mine.create(server.uri().appendSegments(new String[] { "new", "Shop", "Orders" }),
				tracker("Order 1"), options, null);
		project = first.getURI().trimSegments(1);
		EDocument second = mine.create(address("shared/Products"), tracker("Product 1"), options, null);
		rename(second, 0, "Unsaved");

		assertFails(EDocumentError.OTHER_UNSAVED_CHANGES, () -> first.getSynchronization().share(options(), null));
		assertFalse(first.getSynchronization().isShared());

		answer = Decision.CONTINUE;
		first.getSynchronization().share(options(), null);
		project = first.getURI().trimSegments(1);
		assertEquals(address("shared/Products"), second.getURI());
		assertEquals(List.of("Unsaved"), onServer("shared/Products"));
	}

	@Test
	void historyIsTheDocumentsOwn() throws Exception {
		openTwo();
		rename(products, 0, "Product 1b");
		products.getSynchronization().commit(comment("Products only"), null);
		rename(orders, 0, "Order 1b");
		orders.getSynchronization().commit(comment("Orders only"), null);

		List<String> comments = orders.getHistory().getCommits(null).stream().map(commit -> commit.comment()).toList();
		assertTrue(comments.contains("Orders only") && !comments.contains("Products only"), comments.toString());
		comments = products.getHistory().getCommits(null).stream().map(commit -> commit.comment()).toList();
		assertTrue(comments.contains("Products only") && !comments.contains("Orders only"), comments.toString());

		EDocument past = orders.getHistory().open(orders.getHistory().getCommits(null).get(1), options(), null);
		assertEquals(List.of("Order 1"), titles(past));
		past.close(UnsavedChanges.DISCARD, null, null);
	}

	private Map<String, Object> comment(String comment) {
		Map<String, Object> options = options();
		options.put(EDocument.OPTION_COMMIT_COMMENT, comment);
		return options;
	}

	@Test
	void listsAProjectWithNoLocalCopyWithoutCheckingItOut() throws Exception {
		openTwo();
		disconnect(mine);
		TestServer.deleteLocalCopies();
		mine = engine();
		mine.open(address("sales/Orders"), options(), null).close(UnsavedChanges.DISCARD, null, null); // signs in
		TestServer.deleteLocalCopies();
		assertEquals(List.of(address("sales/Orders")), mine.getNamespace().getChildren(address("sales")));
		assertTrue(mine.getNamespace().exists(address("shared/Products")));
		assertEquals(List.of(), ESWorkspaceProvider.INSTANCE.getWorkspace().getLocalProjects());
	}

	@Test
	void anotherUsersNewDocumentOpensWithoutAnUpdate() throws Exception {
		openTwo();
		orders.close(UnsavedChanges.DISCARD, null, null);
		products.close(UnsavedChanges.DISCARD, null, null);
		EDocumentEngine other = connect();
		other.create(address("sales/Later"), tracker("Later"), options(), null).getSynchronization()
				.commit(options(), null);
		disconnect(other);
		assertEquals(List.of("Later"), titles(mine.open(address("sales/Later"), options(), null)));
	}

	@Test
	void aReplicaFollowsOneDocument() throws Exception {
		openTwo();
		EDocumentReplica replica = mine.getReplicas().open(address("sales/Orders"), options(), null, null);
		try {
			rename(orders, 0, "Order 1b");
			orders.getSynchronization().commit(options(), null);
			replica.refresh(null);
			assertEquals(List.of("Order 1b"), replica.read(model -> titles(model.getRoot())));
		} finally {
			replica.close();
		}
	}
}
