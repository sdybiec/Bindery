/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.tests.contract.AdministrationContract;
import com.humanfactor.emf.bindery.core.tests.contract.ContractModel;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** The administration contract on CDO, online, with a repository in memory, and what is CDO's own. */
class CdoAdministrationTest extends AdministrationContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	private CdoTestServer server;

	@BeforeAll
	static void prepareModel() {
		CDOUtil.prepareDynamicEPackage(ContractModel.PACKAGE);
	}

	@BeforeEach
	void startServer() {
		server = new CdoTestServer(Map.of(OWNER, OWNER, WRITER, WRITER), "repo");
	}

	@AfterEach
	void stopServer() {
		server.close();
	}

	@Override
	protected EDocumentEngine connect(String account) {
		return CdoTestServer.engine(new EDocumentEngines());
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((CdoDocumentEngine) engine).dispose();
	}

	@Override
	protected Map<String, Object> options(String account) {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(account,
						account.toCharArray()));
	}

	@Override
	protected URI newUri() {
		return server.uri("repo/docs/Document" + COUNT.incrementAndGet() + ".tracker");
	}

	@Override
	protected URI container() {
		return server.uri("repo");
	}

	@Override
	protected URI missing() {
		return server.uri("repo/docs/Missing.tracker");
	}

	@Override
	protected URI unreachable() {
		return URI.createURI("cdo://localhost:1/repo/docs/Gone.tracker");
	}

	@Override
	protected void admitWriter(URI uri) {
		// every account may write
	}

	@Override
	protected boolean hasAdministrators() {
		return false;
	}

	@Override
	protected boolean hasAccess() {
		return false;
	}

	@Override
	protected boolean hasLocalCopies() {
		return false;
	}

	@Override
	protected String lastChangedBy() {
		return null;
	}

	@Override
	protected String metamodel() {
		return ContractModel.NS_URI;
	}

	@Override
	protected boolean hasLocalCopy(EDocumentEngine engine, URI uri) {
		return false;
	}

	@Override
	protected void commit(EDocument document) throws Exception {
		document.save(null, null);
	}

	private Map<String, Object> confirming(String account) {
		Map<String, Object> options = new HashMap<>(options(account));
		options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
		return options;
	}

	@Test
	void edoc102_foldersAndAttachmentContentAreNotDocuments() throws Exception {
		CdoDocumentEngine engine = CdoTestServer.engine(new EDocumentEngines());
		try {
			URI uri = newUri();
			engine.create(uri, Tracker.newTracker("Orders", "One"), options(OWNER), null)
					.close(UnsavedChanges.DISCARD, null, null);
			for (URI other : new URI[] { server.uri("repo/docs"), server.uri("repo/.bindery/content") }) {
				EDocumentException e = assertThrows(EDocumentException.class,
						() -> engine.getAdministration().delete(other, confirming(OWNER), null));
				assertEquals(EDocumentError.INVALID_URI, e.getError(), other.toString());
			}
			assertTrue(engine.getNamespace().exists(uri));
		} finally {
			engine.dispose();
		}
	}

	@Test
	void edoc704_aDocumentWithAnElementAnotherUserLockedIsNotDeleted() throws Exception {
		CdoDocumentEngine mine = CdoTestServer.engine(new EDocumentEngines());
		CdoDocumentEngine theirs = CdoTestServer.engine(new EDocumentEngines());
		try {
			URI uri = newUri();
			mine.create(uri, Tracker.newTracker("Orders", "One"), options(OWNER), null)
					.close(UnsavedChanges.DISCARD, null, null);
			EDocument document = theirs.open(uri, options(WRITER), null);
			CDOUtil.getCDOObject(Tracker.issues(document.getRoot()).get(0)).cdoWriteLock().lock(5000);

			long start = System.nanoTime();
			EDocumentException e = assertThrows(EDocumentException.class,
					() -> mine.getAdministration().delete(uri, confirming(OWNER), null));

			assertEquals(EDocumentError.LOCKED, e.getError(), e.getMessage());
			assertEquals(WRITER, e.getDiagnostic().getValues().get("user"));
			assertTrue(((String) e.getDiagnostic().getValues().get("element")).contains("One"), e.getMessage());
			assertTrue(System.nanoTime() - start < 5_000_000_000L, "not after CDO's lock timeout");
			assertTrue(mine.getNamespace().exists(uri));
			CDOUtil.getCDOObject(Tracker.issues(document.getRoot()).get(0)).cdoWriteLock().unlock();
			mine.getAdministration().delete(uri, confirming(OWNER), null);
			assertFalse(mine.getNamespace().exists(uri));
		} finally {
			mine.dispose();
			theirs.dispose();
		}
	}

	@Test
	void edoc111_aRepositoryThatKeepsReferencesWholeRefuses() throws Exception {
		server.close();
		server = CdoTestServer.keepingReferences(Map.of(OWNER, OWNER), "repo");
		refusedAsReferredTo(Tracker.newTracker("From", "One"), Tracker.newTracker("To", "One"), "duplicateOf");
	}

	@Test
	void edoc111_aTwoWayReferenceFromAnotherDocumentRefusesInAnyRepository() throws Exception {
		refusedAsReferredTo(tracker("From"), tracker("To"), "blocks");
	}

	@Test
	void adm02_aOneWayReferenceFromAnotherDocumentDoesNotStopIt() throws Exception {
		CdoDocumentEngine engine = CdoTestServer.engine(new EDocumentEngines());
		try {
			URI[] both = refer(engine, Tracker.newTracker("From", "One"), Tracker.newTracker("To", "One"), "duplicateOf");

			engine.getAdministration().delete(both[1], confirming(OWNER), null);

			assertFalse(engine.getNamespace().exists(both[1]));
			assertEquals(1, issues(engine.open(both[0], options(OWNER), null).getRoot()).size());
		} finally {
			engine.dispose();
		}
	}

	@Test
	void edoc111_namesAtMostFiveOfTheDocumentsThatRefer() throws Exception {
		CdoDocumentEngine engine = CdoTestServer.engine(new EDocumentEngines());
		try {
			EDocument target = engine.create(newUri(), tracker("To"), options(OWNER), null);
			CDOID id = CDOUtil.getCDOObject(first(target)).cdoID();
			target.close(UnsavedChanges.DISCARD, null, null);
			for (int i = 1; i <= 7; i++) {
				EDocument referrer = engine.create(server.uri("repo/docs/Referrer" + i), tracker("From"), options(OWNER), null);
				EObject one = first(referrer);
				referrer.getEditingDomain().getCommandStack().execute(AddCommand.create(referrer.getEditingDomain(), one,
						one.eClass().getEStructuralFeature("blocks"),
						CDOUtil.getEObject(CDOUtil.getCDOObject(one).cdoView().getObject(id))));
				referrer.save(null, null);
				referrer.close(UnsavedChanges.DISCARD, null, null);
			}

			EDocumentException e = assertThrows(EDocumentException.class,
					() -> engine.getAdministration().delete(target.getURI(), confirming(OWNER), null));

			assertTrue(e.getMessage().endsWith("could not be deleted: docs/Referrer1, docs/Referrer2, docs/Referrer3, "
					+ "docs/Referrer4, docs/Referrer5 and 2 more refer to its elements."), e.getMessage());
		} finally {
			engine.dispose();
		}
	}

	/** Creates two documents, the first issue of the first referring to that of the second, and closes them. */
	private URI[] refer(CdoDocumentEngine engine, EObject from, EObject to, String reference) throws Exception {
		EDocument target = engine.create(newUri(), to, options(OWNER), null);
		CDOID id = CDOUtil.getCDOObject(first(target)).cdoID();
		target.close(UnsavedChanges.DISCARD, null, null);
		EDocument referrer = engine.create(newUri(), from, options(OWNER), null);
		EObject one = first(referrer);
		EObject other = CDOUtil.getEObject(CDOUtil.getCDOObject(one).cdoView().getObject(id));
		EStructuralFeature feature = one.eClass().getEStructuralFeature(reference);
		referrer.getEditingDomain().getCommandStack()
				.execute(feature.isMany() ? AddCommand.create(referrer.getEditingDomain(), one, feature, other)
						: SetCommand.create(referrer.getEditingDomain(), one, feature, other));
		referrer.save(null, null);
		referrer.close(UnsavedChanges.DISCARD, null, null);
		return new URI[] { referrer.getURI(), target.getURI() };
	}

	private void refusedAsReferredTo(EObject from, EObject to, String reference) throws Exception {
		CdoDocumentEngine engine = CdoTestServer.engine(new EDocumentEngines());
		try {
			URI[] both = refer(engine, from, to, reference);
			URI target = both[1];

			EDocumentException e = assertThrows(EDocumentException.class,
					() -> engine.getAdministration().delete(target, confirming(OWNER), null));

			assertEquals(EDocumentError.NOT_DELETED, e.getError(), e.getMessage());
			assertTrue(e.getMessage().endsWith("could not be deleted: docs/" + both[0].lastSegment()
					+ " refers to its elements."),
					e.getMessage());
			assertEquals(1, issues(engine.open(target, options(OWNER), null).getRoot()).size(), "it's whole");
		} finally {
			engine.dispose();
		}
	}

	@Test
	void edoc502_aUserWhoMayOnlyReadIsRefused() throws Exception {
		CdoDocumentEngine mine = CdoTestServer.engine(new EDocumentEngines());
		CdoDocumentEngine theirs = CdoTestServer.engine(new EDocumentEngines());
		try {
			URI uri = newUri();
			mine.create(uri, tracker("One"), options(OWNER), null).close(UnsavedChanges.DISCARD, null, null);
			server.allowOnlyReading("repo", WRITER);

			EDocumentException e = assertThrows(EDocumentException.class,
					() -> theirs.getAdministration().delete(uri, confirming(WRITER), null));

			assertEquals(EDocumentError.ACCESS_DENIED, e.getError(), e.getMessage());
			assertEquals("write", e.getDiagnostic().getValues().get("permission"));
			assertTrue(mine.getNamespace().exists(uri));
		} finally {
			mine.dispose();
			theirs.dispose();
		}
	}

	private static final EStructuralFeature TITLE = ((EClass) ContractModel.PACKAGE.getEClassifier("Issue"))
			.getEStructuralFeature("title");

	private static EObject tracker(String title) {
		EPackage model = ContractModel.PACKAGE;
		EObject tracker = model.getEFactoryInstance().create((EClass) model.getEClassifier("Tracker"));
		EObject issue = model.getEFactoryInstance().create((EClass) model.getEClassifier("Issue"));
		issue.eSet(TITLE, title);
		issues(tracker).add(issue);
		return tracker;
	}

	@SuppressWarnings("unchecked")
	private static List<EObject> issues(EObject tracker) {
		return (List<EObject>) tracker.eGet(tracker.eClass().getEStructuralFeature("issues"));
	}

	private static EObject first(EDocument document) {
		return issues(document.getRoot()).get(0);
	}
}
