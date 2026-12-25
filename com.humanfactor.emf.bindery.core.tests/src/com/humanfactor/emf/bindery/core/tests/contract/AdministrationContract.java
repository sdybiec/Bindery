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

import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.addIssue;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.titles;
import static com.humanfactor.emf.bindery.core.tests.contract.ContractModel.tracker;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.function.Executable;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentAdministration.Role;
import com.humanfactor.emf.bindery.core.EDocumentDetails;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;

/**
 * What every engine that administers stored documents must do (ADM-01 to ADM-04). Each engine's test bundle has
 * a subclass that says how to connect a client. A test an engine's storage gives no meaning to is skipped.
 */
@Timeout(180)
public abstract class AdministrationContract {

	/** The account that creates every document, and so administers it. */
	protected static final String OWNER = "owner";

	/** An account that may change the documents it is admitted to, and not administer them. */
	protected static final String WRITER = "writer";

	private final List<EDocumentEngine> engines = new ArrayList<>();

	// --- What a subclass provides ---

	/** @return a new engine for {@code account}, registered in an {@code EDocumentEngines} of its own */
	protected abstract EDocumentEngine connect(String account) throws Exception;

	/** Closes an engine's documents and connections. */
	protected abstract void disconnect(EDocumentEngine engine) throws Exception;

	/** @return the options to work as {@code account} with */
	protected abstract Map<String, Object> options(String account);

	/** @return the address of a new document no other test uses */
	protected abstract URI newUri();

	/** @return an address {@link #WRITER} may save a document on */
	protected URI elsewhere() {
		return newUri();
	}

	/** @return an address of this engine that names no document: a server or a repository */
	protected abstract URI container();

	/** @return the address of a document the server doesn't have */
	protected abstract URI missing();

	/** @return the address of a document on a server that doesn't run */
	protected abstract URI unreachable();

	/** Lets {@link #WRITER} change the document. */
	protected abstract void admitWriter(URI uri) throws Exception;

	/** @return whether the server lets only a document's administrators delete it, so {@link #WRITER} may not */
	protected abstract boolean hasAdministrators();

	/** @return whether users have roles on a document */
	protected abstract boolean hasAccess();

	/** @return the name the server knows {@code account} by */
	protected String user(String account) {
		return account;
	}

	/** Makes sure the server has {@link #WRITER}, without giving it access to anything. */
	protected void createWriter() throws Exception {
		// most servers in these tests start with it
	}

	/** @return whether the engine keeps local copies, which hold changes the server doesn't have */
	protected abstract boolean hasLocalCopies();

	/** @return the user the server names as the last to change {@link #OWNER}'s documents, or null if it can't tell */
	protected abstract String lastChangedBy();

	/** @return the metamodel the details name, or null if the engine can't tell */
	protected abstract String metamodel();

	/** @return whether {@code engine} has a local copy of the document */
	protected abstract boolean hasLocalCopy(EDocumentEngine engine, URI uri) throws Exception;

	/** Commits the open document's changes to the server. */
	protected abstract void commit(EDocument document) throws Exception;

	// ---

	private EDocumentEngine client(String account) throws Exception {
		EDocumentEngine engine = connect(account);
		engines.add(engine);
		return engine;
	}

	@AfterEach
	void disconnectAll() throws Exception {
		for (EDocumentEngine engine : engines) {
			disconnect(engine);
		}
	}

	private Map<String, Object> answering(String account, Decision answer, List<EDocumentDiagnostic> asked) {
		Map<String, Object> options = new HashMap<>(options(account));
		options.put(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			asked.add(warning);
			return answer;
		});
		return options;
	}

	private Map<String, Object> confirming(String account) {
		return answering(account, Decision.CONTINUE, new ArrayList<>());
	}

	private URI create(EDocumentEngine engine, String... titles) throws Exception {
		EDocument document = engine.create(newUri(), tracker(titles), options(OWNER), null);
		URI uri = document.getURI();
		document.close(UnsavedChanges.DISCARD, null, null);
		return uri;
	}

	private static EDocumentError error(Executable action) {
		return assertThrows(EDocumentException.class, action).getError();
	}

	// --- Details ---

	@Test
	void adm01_detailsComeFromTheServerWithoutOpeningTheDocument() throws Exception {
		Instant before = Instant.now().minus(Duration.ofMinutes(1));
		URI uri = create(client(OWNER), "One");
		EDocumentEngine fresh = client(OWNER);

		EDocumentDetails details = fresh.getAdministration().getDetails(uri, options(OWNER), null);

		assertEquals(uri, details.uri());
		assertEquals(lastChangedBy(), details.lastChangedBy());
		assertEquals(metamodel(), details.metamodel());
		if (lastChangedBy() == null) {
			assertNull(details.lastChanged());
		} else {
			assertTrue(details.lastChanged().isAfter(before), "" + details.lastChanged());
		}
	}

	@Test
	void adm01_detailsNameTheUserWhoCommittedLast() throws Exception {
		assumeTrue(lastChangedBy() != null, "the engine can't tell who changed a document last");
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		EDocumentDetails first = mine.getAdministration().getDetails(uri, options(OWNER), null);
		admitWriter(uri);
		EDocumentEngine theirs = client(WRITER);
		EDocument document = theirs.open(uri, options(WRITER), null);
		addIssue(document, "Two");
		commit(document);

		EDocumentDetails second = mine.getAdministration().getDetails(uri, options(OWNER), null);

		assertEquals(WRITER, second.lastChangedBy());
		assertFalse(second.lastChanged().isBefore(first.lastChanged()));
	}

	@Test
	void edoc101_aDocumentTheServerDoesNotHave() throws Exception {
		EDocumentEngine engine = client(OWNER);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		assertEquals(EDocumentError.NOT_FOUND,
				error(() -> engine.getAdministration().getDetails(missing(), options(OWNER), null)));
		assertEquals(EDocumentError.NOT_FOUND, error(() -> engine.getAdministration().delete(missing(),
				answering(OWNER, Decision.CONTINUE, asked), null)));
		assertTrue(asked.isEmpty(), "nothing to ask about");
	}

	@Test
	void edoc102_anAddressThatNamesNoDocument() throws Exception {
		EDocumentEngine engine = client(OWNER);

		assertEquals(EDocumentError.INVALID_URI,
				error(() -> engine.getAdministration().getDetails(container(), options(OWNER), null)));
		assertEquals(EDocumentError.INVALID_URI,
				error(() -> engine.getAdministration().delete(container(), confirming(OWNER), null)));
	}

	@Test
	void edoc601_withoutTheServerNothingIsAskedOrQueued() throws Exception {
		EDocumentEngine engine = client(OWNER);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		assertEquals(EDocumentError.SERVER_UNREACHABLE,
				error(() -> engine.getAdministration().getDetails(unreachable(), options(OWNER), null)));
		assertEquals(EDocumentError.SERVER_UNREACHABLE, error(() -> engine.getAdministration().delete(unreachable(),
				answering(OWNER, Decision.CONTINUE, asked), null)));
		assertTrue(asked.isEmpty());
	}

	// --- Deleting ---

	@Test
	void adm02_deletingRemovesTheDocumentForEveryone() throws Exception {
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		URI other = create(mine, "Two");
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		mine.getAdministration().delete(uri, answering(OWNER, Decision.CONTINUE, asked), null);

		assertEquals(List.of(EDocumentError.DELETE_DOCUMENT), asked.stream().map(EDocumentDiagnostic::getError).toList());
		assertNotNull(asked.get(0).getValues().get("server"));
		assertFalse(asked.get(0).getMessage().contains("{"), asked.get(0).getMessage());
		assertFalse(mine.getNamespace().exists(uri));
		assertFalse(hasLocalCopy(mine, uri), "my copy has nothing the server didn't have");
		assertEquals(EDocumentError.NOT_FOUND, error(() -> mine.open(uri, options(OWNER), null)));
		assertEquals(EDocumentError.NOT_FOUND, error(() -> client(OWNER).open(uri, options(OWNER), null)));
		assertEquals(List.of("Two"), titles(mine.open(other, options(OWNER), null)), "only that document");
	}

	@Test
	void edoc110_nothingIsDeletedWithoutAnAnswer() throws Exception {
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");

		assertEquals(EDocumentError.DELETE_DOCUMENT,
				error(() -> mine.getAdministration().delete(uri, options(OWNER), null)), "no handler");
		assertEquals(EDocumentError.DELETE_DOCUMENT, error(() -> mine.getAdministration().delete(uri,
				answering(OWNER, Decision.CANCEL, new ArrayList<>()), null)));

		assertTrue(mine.getNamespace().exists(uri));
		assertEquals(List.of("One"), titles(mine.open(uri, options(OWNER), null)));
	}

	@Test
	void edoc105_anOpenDocumentIsNotDeleted() throws Exception {
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		mine.open(uri, options(OWNER), null);
		List<EDocumentDiagnostic> asked = new ArrayList<>();

		assertEquals(EDocumentError.ALREADY_OPEN, error(() -> mine.getAdministration().delete(uri,
				answering(OWNER, Decision.CONTINUE, asked), null)));

		assertTrue(asked.isEmpty());
		assertTrue(mine.getNamespace().exists(uri));
	}

	@Test
	void edoc105_aDocumentOpenedWhileAskingIsNotDeleted() throws Exception {
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		Map<String, Object> options = new HashMap<>(options(OWNER));
		options.put(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
			try {
				mine.open(uri, options(OWNER), null);
			} catch (EDocumentException e) {
				throw new AssertionError(e);
			}
			return Decision.CONTINUE;
		});

		assertEquals(EDocumentError.ALREADY_OPEN, error(() -> mine.getAdministration().delete(uri, options, null)));

		assertTrue(mine.getNamespace().exists(uri));
	}

	@Test
	void adm02_myCopyStaysIfItHasUncommittedChanges() throws Exception {
		assumeTrue(hasLocalCopies(), "the engine keeps no local copies");
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		EDocument document = mine.open(uri, options(OWNER), null);
		addIssue(document, "Saved");
		document.save(null, null);
		document.close(UnsavedChanges.DISCARD, null, null);

		mine.getAdministration().delete(uri, confirming(OWNER), null);

		assertFalse(mine.getNamespace().exists(uri));
		assertTrue(hasLocalCopy(mine, uri));
		assertEquals(List.of("One", "Saved"), titles(mine.open(uri, options(OWNER), null)));
	}

	@Test
	void adm02_anotherUsersOpenDocumentKeepsItsChanges() throws Exception {
		assumeTrue(hasLocalCopies(), "the engine keeps no local copies");
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		admitWriter(uri);
		EDocumentEngine theirs = client(WRITER);
		EDocument document = theirs.open(uri, options(WRITER), null);
		addIssue(document, "Theirs");
		document.save(null, null);

		mine.getAdministration().delete(uri, confirming(OWNER), null);

		assertEquals(EDocumentError.NOT_FOUND, error(() -> commit(document)));
		assertEquals(List.of("One", "Theirs"), titles(document));
		EDocument kept = document.saveOn(elsewhere(), confirming(WRITER), null);
		assertEquals(List.of("One", "Theirs"), titles(kept), "Save On... keeps their work");
	}

	@Test
	void adm04_onlyAnAdministratorMayDelete() throws Exception {
		assumeTrue(hasAdministrators(), "anyone who may write a document may delete it");
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		admitWriter(uri);
		EDocumentEngine theirs = client(WRITER);
		theirs.open(uri, options(WRITER), null).close(UnsavedChanges.DISCARD, null, null);

		EDocumentException e = assertThrows(EDocumentException.class,
				() -> theirs.getAdministration().delete(uri, confirming(WRITER), null));

		assertEquals(EDocumentError.ACCESS_DENIED, e.getError());
		assertEquals("administrator", e.getDiagnostic().getValues().get("permission"));
		assertTrue(mine.getNamespace().exists(uri));
		assertTrue(hasLocalCopy(theirs, uri), "a refused deletion removes no copy");
	}

	// --- Access ---

	private Map<String, Role> access(EDocumentEngine engine, URI uri) throws EDocumentException {
		return engine.getAdministration().getAccess(uri, options(OWNER), null);
	}

	private void grant(EDocumentEngine engine, URI uri, String user, Role role) throws EDocumentException {
		engine.getAdministration().grant(uri, user, role, options(OWNER), null);
	}

	@Test
	void adm03_rolesDecideWhatAUserMayDo() throws Exception {
		assumeTrue(hasAccess(), "the engine's documents have no roles");
		createWriter();
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		URI other = create(mine, "Other");
		Map<String, Role> alone = Map.of(user(OWNER), Role.ADMINISTRATOR);
		assertEquals(alone, access(mine, uri));

		grant(mine, uri, WRITER, Role.READER);
		assertEquals(Map.of(user(OWNER), Role.ADMINISTRATOR, WRITER, Role.READER), access(mine, uri));
		assertEquals(alone, access(mine, other), "only that document");
		EDocument document = client(WRITER).open(uri, options(WRITER), null);
		addIssue(document, "Two");
		assertEquals(EDocumentError.ACCESS_DENIED, error(() -> commit(document)), "a reader");

		grant(mine, uri, WRITER, Role.WRITER);
		assertEquals(Role.WRITER, access(mine, uri).get(WRITER));
		commit(document);
		assertEquals(List.of("One", "Two"), titles(client(OWNER).open(uri, options(OWNER), null)));

		mine.getAdministration().revoke(uri, WRITER, options(OWNER), null);
		assertEquals(alone, access(mine, uri));
		addIssue(document, "Three");
		// EMFStore doesn't list a project to a user without a role on it, so there it's "not found".
		EDocumentError refused = error(() -> commit(document));
		assertTrue(Set.of(EDocumentError.ACCESS_DENIED, EDocumentError.NOT_FOUND).contains(refused), refused.toString());
		mine.getAdministration().revoke(uri, WRITER, options(OWNER), null);
		assertEquals(alone, access(mine, uri), "nothing left to take away");
	}

	@Test
	void edoc504_aDocumentKeepsAnAdministrator() throws Exception {
		assumeTrue(hasAccess(), "the engine's documents have no roles");
		createWriter();
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		grant(mine, uri, WRITER, Role.WRITER);

		for (Executable change : List.<Executable>of(() -> grant(mine, uri, user(OWNER), Role.WRITER),
				() -> mine.getAdministration().revoke(uri, user(OWNER), options(OWNER), null))) {
			EDocumentException e = assertThrows(EDocumentException.class, change);
			assertEquals(EDocumentError.LAST_ADMINISTRATOR, e.getError(), e.getMessage());
			assertTrue(e.getMessage().startsWith(user(OWNER) + " is the only administrator of "), e.getMessage());
		}
		grant(mine, uri, user(OWNER), Role.ADMINISTRATOR);
		assertEquals(Map.of(user(OWNER), Role.ADMINISTRATOR, WRITER, Role.WRITER), access(mine, uri));

		grant(mine, uri, WRITER, Role.ADMINISTRATOR);
		grant(mine, uri, user(OWNER), Role.READER);
		EDocumentEngine theirs = client(WRITER);
		assertEquals(Map.of(user(OWNER), Role.READER, WRITER, Role.ADMINISTRATOR),
				theirs.getAdministration().getAccess(uri, options(WRITER), null));
	}

	@Test
	void adm04_onlyAnAdministratorMaySeeOrChangeAccess() throws Exception {
		assumeTrue(hasAccess(), "the engine's documents have no roles");
		createWriter();
		EDocumentEngine mine = client(OWNER);
		URI uri = create(mine, "One");
		grant(mine, uri, WRITER, Role.WRITER);
		EDocumentAdministration theirs = client(WRITER).getAdministration();

		for (Executable call : List.<Executable>of(() -> theirs.getAccess(uri, options(WRITER), null),
				() -> theirs.grant(uri, WRITER, Role.ADMINISTRATOR, options(WRITER), null),
				() -> theirs.revoke(uri, user(OWNER), options(WRITER), null))) {
			EDocumentException e = assertThrows(EDocumentException.class, call);
			assertEquals(EDocumentError.ACCESS_DENIED, e.getError(), e.getMessage());
			assertEquals("administrator", e.getDiagnostic().getValues().get("permission"));
		}
		assertEquals(Map.of(user(OWNER), Role.ADMINISTRATOR, WRITER, Role.WRITER), access(mine, uri));
	}

	@Test
	void adm03_accessNeedsADocumentAServerAndAName() throws Exception {
		assumeTrue(hasAccess(), "the engine's documents have no roles");
		EDocumentEngine engine = client(OWNER);
		Map<URI, EDocumentError> expected = Map.of(missing(), EDocumentError.NOT_FOUND, container(),
				EDocumentError.INVALID_URI, unreachable(), EDocumentError.SERVER_UNREACHABLE);
		for (Map.Entry<URI, EDocumentError> entry : expected.entrySet()) {
			URI uri = entry.getKey();
			assertEquals(entry.getValue(), error(() -> access(engine, uri)));
			assertEquals(entry.getValue(), error(() -> grant(engine, uri, WRITER, Role.READER)));
			assertEquals(entry.getValue(),
					error(() -> engine.getAdministration().revoke(uri, WRITER, options(OWNER), null)));
		}
		assertThrows(IllegalArgumentException.class, () -> grant(engine, missing(), " ", Role.READER));
		assertThrows(IllegalArgumentException.class,
				() -> engine.getAdministration().revoke(missing(), "", options(OWNER), null));
	}

	@Test
	void adm03_anEngineWithoutRolesSaysSo() throws Exception {
		EDocumentEngine engine = client(OWNER);
		assertEquals(hasAccess(), engine.getAdministration().hasAccess());
		assumeTrue(!hasAccess(), "the engine's documents have roles");
		URI uri = missing();
		assertThrows(UnsupportedOperationException.class, () -> access(engine, uri));
		assertThrows(UnsupportedOperationException.class, () -> grant(engine, uri, WRITER, Role.READER));
		assertThrows(UnsupportedOperationException.class,
				() -> engine.getAdministration().revoke(uri, WRITER, options(OWNER), null));
	}
}
