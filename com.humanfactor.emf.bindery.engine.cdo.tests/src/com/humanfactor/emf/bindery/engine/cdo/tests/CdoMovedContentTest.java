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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.ChangeCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.cdo.tests.CdoRecoveryTest.Tree;

/**
 * An element moved out of another, which is then deleted, keeps what it contains when the changes are put on top of
 * others: in a branch merge (ON-06), and in offline Update and Commit (OFF-01). {@link CdoRecoveryTest} has the same
 * for resolving conflicts (SH-09).
 */
class CdoMovedContentTest {

	@TempDir
	Path folder;
	private CdoTestServer server;
	private CdoDocumentEngine sam;
	private CdoDocumentEngine ann;
	private URI uri;
	private EDocument anns;

	@BeforeEach
	void setUp() throws Exception {
		server = new CdoTestServer(Map.of("sam", "secret", "ann", "secret"), true, true, true, "repo");
		sam = CdoTestServer.engine(new EDocumentEngines());
		sam.setOfflineFolder(folder.toFile());
		ann = CdoTestServer.engine(new EDocumentEngines());
		uri = server.uri("repo/Nested.tree");
		anns = ann.create(uri, Tree.node("root", Tree.node("old", Tree.node("leaf", Tree.node("sub"))),
				Tree.node("new")), as("ann"), null);
	}

	@AfterEach
	void tearDown() {
		sam.dispose();
		ann.dispose();
		server.close();
	}

	private static Map<String, Object> as(String user) {
		return new HashMap<>(Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(user,
						"secret".toCharArray())));
	}

	private CdoDocument openOffline() throws Exception {
		Map<String, Object> options = as("sam");
		options.put(CdoDocumentEngine.OPTION_OFFLINE, true);
		return (CdoDocument) sam.open(uri, options, null);
	}

	private static void edit(EDocument document, Runnable change) throws Exception {
		document.getEditingDomain().getCommandStack().execute(new ChangeCommand(document.getRoot()) {
			@Override
			protected void doExecute() {
				change.run();
			}
		});
		document.save(null, null);
	}

	/** Moves "leaf" from "old" to "new", and deletes "old". */
	private static void moveAndDelete(EDocument document) throws Exception {
		edit(document, () -> {
			List<EObject> top = Tree.children(document.getRoot());
			EObject old = top.get(0);
			Tree.children(top.get(1)).add(Tree.children(old).get(0));
			EcoreUtil.remove(old);
		});
	}

	private String stored() throws Exception {
		CdoDocumentEngine reader = CdoTestServer.engine(new EDocumentEngines());
		try {
			return Tree.text(reader.open(uri, as("ann"), null).getRoot());
		} finally {
			reader.dispose();
		}
	}

	@Test
	void on06_inABranchMerge() throws Exception {
		String feature = anns.getBranches().createBranch("feature", null, null);
		anns.getBranches().switchTo(feature, null);
		moveAndDelete(anns);
		anns.getBranches().switchTo("MAIN", null);
		edit(anns, () -> Tree.children(Tree.children(anns.getRoot()).get(1)).add(Tree.node("more")));

		anns.getBranches().merge(feature, null);

		assertEquals("root(new(leaf(sub),more))", Tree.text(anns.getRoot()));
		anns.save(null, null);
		assertEquals("root(new(leaf(sub),more))", stored());
	}

	@Test
	void off01_inAnUpdateThatBringsItIn() throws Exception {
		CdoDocument mine = openOffline();
		moveAndDelete(anns);

		mine.update(null, null);

		assertEquals("root(new(leaf(sub)))", Tree.text(mine.getRoot()));
	}

	@Test
	void off01_inACommit() throws Exception {
		CdoDocument mine = openOffline();
		moveAndDelete(mine);

		mine.commit(null, null);

		assertEquals("root(new(leaf(sub)))", Tree.text(mine.getRoot()));
		assertEquals("root(new(leaf(sub)))", stored());
	}

	@Test
	void off02_inResolvingAConflict() throws Exception {
		CdoDocument mine = openOffline();
		moveAndDelete(mine);
		edit(mine, () -> Tree.children(mine.getRoot()).get(0).eSet(Tree.NAME, "mine"));
		edit(anns, () -> Tree.children(anns.getRoot()).get(1).eSet(Tree.NAME, "anns"));
		assertThrows(EDocumentException.class, () -> mine.update(null, null));

		mine.getConflicts().resolve(
				Map.of(Tree.children(mine.getRoot()).get(0), EDocumentConflict.Resolution.KEEP_MINE), null);

		assertEquals("root(mine(leaf(sub)))", Tree.text(mine.getRoot()));
		mine.commit(null, null);
		assertEquals("root(mine(leaf(sub)))", stored());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void on03_inAnotherUsersCommit(boolean loaded) throws Exception {
		EDocument mine = sam.open(uri, as("sam"), null);
		if (loaded) {
			Tree.text(mine.getRoot());
		}

		moveAndDelete(anns);

		long end = System.nanoTime() + 10_000_000_000L;
		while (Tree.children(mine.getRoot()).size() > 1 && System.nanoTime() < end) {
			Thread.sleep(10);
		}
		assertEquals("root(new(leaf(sub)))", Tree.text(mine.getRoot()));
	}

	@Test
	void off01_inACommitAfterAnUpdate() throws Exception {
		CdoDocument mine = openOffline();
		moveAndDelete(mine);
		edit(anns, () -> Tree.children(anns.getRoot()).get(1).eSet(Tree.NAME, "newer"));

		mine.update(null, null);
		assertEquals("root(newer(leaf(sub)))", Tree.text(mine.getRoot()));
		mine.commit(null, null);

		assertEquals("root(newer(leaf(sub)))", stored());
	}
}
