/*******************************************************************************
 * Copyright (c) 2026 Human Factor.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package com.humanfactor.emf.bindery.engine.emfstore.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESUsersession;
import org.eclipse.emf.emfstore.client.ESWorkspace;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.eclipse.emf.emfstore.client.callbacks.ESCommitCallback;
import org.eclipse.emf.emfstore.client.callbacks.ESUpdateCallback;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdToEObjectMapping;
import org.eclipse.emf.emfstore.server.ESConflict;
import org.eclipse.emf.emfstore.server.ESConflictSet;
import org.eclipse.emf.emfstore.server.exceptions.ESUpdateRequiredException;
import org.eclipse.emf.emfstore.server.model.ESChangePackage;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The prototype that answers the open question on EMFStore 1.9.0 (open-questions.md; 02-engines.md, EMFStore engine):
 * does its server and client run on Java 21 in Eclipse 2025-09? It starts an EMFStore server in this JVM, then
 * shares a project, commits, checks out a second copy, updates it, and resolves a conflict through the client API, the
 * operations the EMFStore engine would map Share, Commit, Checkout, Update and Resolve to.
 *
 * <p>{@link TestServer} starts the server.</p>
 */
class EmfStorePrototypeTest {

	private static final NullProgressMonitor MONITOR = new NullProgressMonitor();

	private static ESUsersession session;

	@BeforeAll
	static void startServer() throws Exception {
		session = TestServer.start().superUser();
	}

	@Test
	void sharesCommitsChecksOutUpdatesAndResolvesAConflict() throws Exception {
		ESWorkspace workspace = ESWorkspaceProvider.INSTANCE.getWorkspace();

		// Share: a new local project with one object goes to the server.
		ESLocalProject mine = workspace.createLocalProject("library");
		EPackage model = EcoreFactory.eINSTANCE.createEPackage();
		EClass book = EcoreFactory.eINSTANCE.createEClass();
		RunESCommand.run(() -> {
			model.setName("library");
			book.setName("Book");
			model.getEClassifiers().add(book);
			mine.getModelElements().add(model);
			return null;
		});
		mine.shareProject(session, MONITOR);
		assertTrue(mine.isShared());
		assertFalse(mine.hasUncommitedChanges());

		// Checkout: a second local copy of the same project.
		ESLocalProject theirs = mine.getRemoteProject().checkout("library (second copy)", session, MONITOR);
		EClass theirBook = onlyClass(theirs);
		assertEquals("Book", theirBook.getName());

		// Commit, then Update: the second copy sees the change.
		RunESCommand.run(() -> {
			book.setName("Volume");
			return null;
		});
		mine.commit("Rename Book", ESCommitCallback.NOCALLBACK, MONITOR);
		assertFalse(theirs.isUpdated());
		theirs.update(ESVersionSpec.FACTORY.createHEAD(), ESUpdateCallback.NOCALLBACK, MONITOR);
		assertEquals("Volume", onlyClass(theirs).getName());
		assertTrue(theirs.isUpdated());

		// A conflict: both copies rename the class. The second copy must update before it commits, and keeps its
		// own name when it resolves the conflict.
		RunESCommand.run(() -> {
			book.setName("Title");
			return null;
		});
		mine.commit("Rename Volume to Title", ESCommitCallback.NOCALLBACK, MONITOR);
		RunESCommand.run(() -> {
			onlyClass(theirs).setName("Work");
			return null;
		});
		assertThrows(ESUpdateRequiredException.class,
				() -> theirs.commit("Rename Volume to Work", ESCommitCallback.NOCALLBACK, MONITOR));

		List<ESConflict> conflicts = new ArrayList<>();
		theirs.update(ESVersionSpec.FACTORY.createHEAD(), new ESUpdateCallback() {
			@Override
			public boolean inspectChanges(ESLocalProject project, List<ESChangePackage> changes,
					ESModelElementIdToEObjectMapping mapping) {
				return true;
			}

			@Override
			public void noChangesOnServer() {
				// There are changes.
			}

			@Override
			public boolean conflictOccurred(ESConflictSet conflictSet, org.eclipse.core.runtime.IProgressMonitor monitor) {
				for (ESConflict conflict : conflictSet.getConflicts()) {
					conflicts.add(conflict);
					conflict.resolveConflict(conflict.getLocalOperations(), conflict.getRemoteOperations());
				}
				return true;
			}
		}, MONITOR);
		assertEquals(1, conflicts.size());
		assertEquals("Work", onlyClass(theirs).getName());
		theirs.commit("Rename to Work after the conflict", ESCommitCallback.NOCALLBACK, MONITOR);

		mine.update(ESVersionSpec.FACTORY.createHEAD(), ESUpdateCallback.NOCALLBACK, MONITOR);
		assertEquals("Work", book.getName());
	}

	private static EClass onlyClass(ESLocalProject project) {
		EPackage model = (EPackage) project.getModelElements().get(0);
		return (EClass) model.getEClassifiers().get(0);
	}
}
