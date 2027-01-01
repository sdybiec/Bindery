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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.ChangeCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.cdo.tests.CdoRecoveryTest.Tree;

/**
 * Resolving a conflict keeps each element that the user moved, and what it contains, whichever side is kept for the
 * elements it was moved between and for itself (SH-09).
 */
class CdoKeepTheirsMovesTest {

	/** The random cases: the same ones every time, with those that have found a fault. */
	private static final int[] SEEDS = IntStream
			.concat(IntStream.range(0, 60), IntStream.of(128, 143, 187, 261, 323, 386, 486, 523, 551)).distinct().toArray();

	@TempDir
	Path folder;
	private CdoTestServer server;
	private CdoDocumentEngine sam;
	private CdoDocumentEngine ann;
	private EDocument anns;
	private CdoDocument mine;
	/** Keeps the local copy open. */
	private CdoDocument keeper;

	@BeforeEach
	void setUp() throws Exception {
		server = new CdoTestServer(Map.of("sam", "secret", "ann", "secret"), true, true, true, "repo");
		sam = CdoTestServer.engine(new EDocumentEngines());
		sam.setOfflineFolder(folder.toFile());
		ann = CdoTestServer.engine(new EDocumentEngines());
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

	private void open(String name, EObject root, boolean offline) throws Exception {
		URI uri = server.uri("repo/" + name);
		anns = ann.create(uri, root, as("ann"), null);
		Map<String, Object> options = as("sam");
		options.put(CdoDocumentEngine.OPTION_OFFLINE, offline);
		if (offline && keeper != null) {
			keeper.update(null, null); // the local copy learns of the new document
		}
		mine = (CdoDocument) sam.open(uri, options, null);
		Tree.text(mine.getRoot());
	}

	private static void edit(EDocument document, Consumer<Map<String, EObject>> change) {
		document.getEditingDomain().getCommandStack().execute(new ChangeCommand(document.getRoot()) {
			@Override
			protected void doExecute() {
				change.accept(nodes(document.getRoot()));
			}
		});
	}

	/** The nodes by the letter that starts their names, which no edit here changes, in a tree that is whole. */
	private static Map<String, EObject> nodes(EObject root) {
		Map<String, EObject> nodes = new LinkedHashMap<>();
		add(root, nodes);
		return nodes;
	}

	private static void add(EObject node, Map<String, EObject> nodes) {
		String key = ((String) node.eGet(Tree.NAME)).substring(0, 1);
		assertEquals(null, nodes.put(key, node), key + " is there twice");
		for (EObject each : Tree.children(node)) {
			assertTrue(each != null && each.eContainer() == node, () -> "a child of " + key + " isn't in it");
			add(each, nodes);
		}
	}

	private void conflict(boolean offline) throws Exception {
		anns.save(null, null);
		if (offline) {
			mine.save(null, null);
		}
		EDocumentException e = assertThrows(EDocumentException.class, () -> {
			if (offline) {
				mine.update(null, null);
			} else {
				mine.save(null, null);
			}
		});
		assertEquals(offline ? EDocumentError.MERGE_NEEDED : EDocumentError.COMMIT_REFUSED, e.getError());
		assertFalse(mine.getConflicts().getConflicts().isEmpty());
	}

	private void resolve(Map<String, Resolution> choices) throws Exception {
		Map<EObject, Resolution> byElement = new HashMap<>();
		for (EDocumentConflict each : mine.getConflicts().getConflicts()) {
			Resolution choice = choices.get(((String) each.element().eGet(Tree.NAME)).substring(0, 1));
			if (choice != null && !each.deleted()) {
				byElement.put(each.element(), choice);
			}
		}
		mine.getConflicts().resolve(byElement, null);
	}

	private String finish(boolean offline) throws Exception {
		String shown = Tree.text(mine.getRoot());
		nodes(mine.getRoot());
		if (offline) {
			mine.commit(null, null);
		} else {
			mine.save(null, null);
		}
		CdoDocumentEngine reader = CdoTestServer.engine(new EDocumentEngines());
		try {
			EObject root = reader.open(anns.getURI(), as("ann"), null).getRoot();
			nodes(root);
			assertEquals(shown, Tree.text(root));
		} finally {
			reader.dispose();
		}
		return shown;
	}

	private static EObject tree() {
		return Tree.node("r", Tree.node("o", Tree.node("l", Tree.node("s"))), Tree.node("n"));
	}

	private static void moveAndDelete(Map<String, EObject> nodes) {
		Tree.children(nodes.get("n")).add(nodes.get("l"));
		EcoreUtil.remove(nodes.get("o"));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void sh09_theirsIsKeptForWhatItWasMovedInto(boolean offline) throws Exception {
		open("Into.tree", tree(), offline);
		edit(mine, nodes -> {
			moveAndDelete(nodes);
			nodes.get("n").eSet(Tree.NAME, "n-mine");
		});
		edit(anns, nodes -> nodes.get("n").eSet(Tree.NAME, "n-anns"));
		conflict(offline);

		resolve(Map.of("n", Resolution.KEEP_THEIRS));

		assertEquals("r(n-anns(l(s)))", finish(offline));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void sh09_theirsIsKeptForTheMovedElement(boolean offline) throws Exception {
		open("Itself.tree", tree(), offline);
		edit(mine, nodes -> {
			moveAndDelete(nodes);
			nodes.get("l").eSet(Tree.NAME, "l-mine");
		});
		edit(anns, nodes -> nodes.get("l").eSet(Tree.NAME, "l-anns"));
		conflict(offline);

		resolve(Map.of("l", Resolution.KEEP_THEIRS));

		assertEquals("r(n(l-anns(s)))", finish(offline));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void sh09_whatItWasMovedIntoIsDeletedByTheOther(boolean offline) throws Exception {
		open("Gone.tree", tree(), offline);
		edit(mine, CdoKeepTheirsMovesTest::moveAndDelete);
		edit(anns, nodes -> EcoreUtil.remove(nodes.get("n")));
		conflict(offline);

		resolve(Map.of());

		assertEquals("r(o(l(s)))", finish(offline));
	}

	/** Both change {@link #tree()}, the other user on the branch "b", which is then merged. */
	private void merge(String name, Consumer<Map<String, EObject>> mineChange,
			Consumer<Map<String, EObject>> theirChange) throws Exception {
		open(name, tree(), false);
		String branch = anns.getBranches().createBranch("b" + name, null, null);
		anns.getBranches().switchTo(branch, null);
		edit(mine, mineChange);
		edit(anns, theirChange);
		mine.save(null, null);
		anns.save(null, null);
		mine.getBranches().merge(branch, null);
	}

	private String finishMerge() throws Exception {
		anns.getBranches().switchTo("MAIN", null);
		return finish(false);
	}

	@Test
	void on06_editsSinceTheMergeStayWhenTheirsIsKept() throws Exception {
		merge("Edits.tree", nodes -> nodes.get("l").eSet(Tree.NAME, "l-mine"), nodes -> {
			moveAndDelete(nodes);
			nodes.get("l").eSet(Tree.NAME, "l-anns");
		});
		assertEquals("r(n(l-mine(s)))", Tree.text(mine.getRoot()));
		EObject merged = nodes(mine.getRoot()).get("l");
		edit(mine, nodes -> {
			nodes.get("s").eSet(Tree.NAME, "s-later");
			Tree.children(nodes.get("n")).add(0, Tree.node("x", Tree.node("y")));
		});
		EObject later = nodes(mine.getRoot()).get("x");

		resolve(Map.of("l", Resolution.KEEP_THEIRS));

		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		assertSame(merged, nodes(mine.getRoot()).get("l"));
		assertSame(later, nodes(mine.getRoot()).get("x"));
		assertEquals("r(n(x(y),l-anns(s-later)))", finishMerge());
	}

	@Test
	void on06_aCommitSinceTheMergeStaysWhenTheirsIsKept() throws Exception {
		merge("Commit.tree", nodes -> nodes.get("l").eSet(Tree.NAME, "l-mine"), nodes -> {
			moveAndDelete(nodes);
			nodes.get("l").eSet(Tree.NAME, "l-anns");
		});
		anns.getBranches().switchTo("MAIN", null);
		edit(anns, nodes -> nodes.get("s").eSet(Tree.NAME, "s-main"));
		anns.save(null, null);
		for (int i = 0; i < 500 && !Tree.text(mine.getRoot()).contains("s-main"); i++) {
			Thread.sleep(10);
		}

		resolve(Map.of("l", Resolution.KEEP_THEIRS));

		assertEquals("r(n(l-anns(s-main)))", finish(false));
	}

	@Test
	void on06_anElementMovedIntoOneTheBranchDeletedIsNotLost() throws Exception {
		merge("Into.branch", CdoKeepTheirsMovesTest::moveAndDelete, nodes -> EcoreUtil.remove(nodes.get("n")));
		assertEquals("r(n(l(s)))", Tree.text(mine.getRoot()));

		mine.getConflicts().resolve(mine.getConflicts().getConflicts().stream().collect(
				Collectors.toMap(EDocumentConflict::element, each -> Resolution.KEEP_THEIRS)), null);

		assertEquals("r(o(l(s)))", finishMerge());
	}

	@Test
	void on06_aBranchIsMergedAgainAfterAChoice() throws Exception {
		merge("Twice.tree", nodes -> nodes.get("l").eSet(Tree.NAME, "l-mine"), nodes -> {
			moveAndDelete(nodes);
			nodes.get("l").eSet(Tree.NAME, "l-anns");
		});
		resolve(Map.of("l", Resolution.KEEP_MINE));
		mine.save(null, null);
		edit(anns, nodes -> Tree.children(nodes.get("r")).add(0, nodes.get("s")));
		anns.save(null, null);

		mine.getBranches().merge("MAIN/bTwice.tree", null);

		assertTrue(mine.getConflicts().getConflicts().isEmpty());
		assertEquals("r(s,n(l-mine))", finishMerge());
	}

	private enum Way {
		ONLINE, OFFLINE, BRANCH
	}

	/** Random moves, renames, deletions and additions of both users, and random choices. */
	@ParameterizedTest
	@EnumSource(Way.class)
	void sh09_noMovedElementIsLost(Way way) throws Exception {
		boolean offline = way == Way.OFFLINE;
		int conflicts = 0;
		if (offline) {
			open("Keeper.tree", tree(), true);
			keeper = mine;
		}
		List<String> failures = new ArrayList<>();
		for (int seed : SEEDS) {
			Random random = new Random(seed);
			open("Random" + seed + ".tree",
					Tree.node("r", Tree.node("a", Tree.node("b", Tree.node("c"))), Tree.node("d", Tree.node("e")),
							Tree.node("f", Tree.node("g"), Tree.node("h"))),
					offline);
			String branch = null;
			if (way == Way.BRANCH) {
				branch = anns.getBranches().createBranch("branch" + seed, null, null);
				anns.getBranches().switchTo(branch, null);
			}
			Map<String, String> before = parents(mine.getRoot());
			edit(mine, nodes -> change(nodes, random, "mine", "xyz"));
			edit(anns, nodes -> change(nodes, random, "anns", "uvw"));
			Map<String, String> byMe = parents(mine.getRoot());
			Map<String, String> byAnn = parents(anns.getRoot());
			String story = seed + ": mine " + Tree.text(mine.getRoot()) + " anns " + Tree.text(anns.getRoot());
			try {
				anns.save(null, null);
				if (way != Way.ONLINE) {
					mine.save(null, null);
				}
				try {
					if (offline) {
						mine.update(null, null);
					} else if (branch != null) {
						mine.getBranches().merge(branch, null);
					} else {
						mine.save(null, null);
					}
				} catch (EDocumentException e) {
					assertTrue(!offline || !mine.getConflicts().getConflicts().isEmpty(), e::toString);
				}
				if (!mine.getConflicts().getConflicts().isEmpty()) {
					conflicts++;
					Map<String, Resolution> choices = new HashMap<>();
					for (String key : before.keySet()) {
						choices.put(key, random.nextBoolean() ? Resolution.KEEP_THEIRS : Resolution.KEEP_MINE);
					}
					story += " " + choices;
					resolve(choices);
				} else if (way == Way.ONLINE) {
					mine.close(EDocument.UnsavedChanges.DISCARD, null, null);
					continue;
				}
				story += " -> " + Tree.text(mine.getRoot());
				Set<String> lost = new LinkedHashSet<>(byMe.keySet()); // what both still have
				lost.retainAll(byAnn.keySet());
				lost.removeAll(nodes(mine.getRoot()).keySet());
				assertEquals(Set.of(), lost, "lost");
				if (branch != null) {
					anns.getBranches().switchTo("MAIN", null);
				}
				finish(offline);
			} catch (Exception | AssertionError e) {
				failures.add(story + "\n    " + e);
			}
			if (mine.isOpen()) {
				mine.close(EDocument.UnsavedChanges.DISCARD, null, null);
			}
		}
		assertEquals("", String.join("\n", failures), () -> failures.size() + " failures");
		assertTrue(conflicts > SEEDS.length / 4, "only " + conflicts + " conflicts");
	}

	/** Two branches go on, and are merged into each other by turns, or at the same time. */
	@Test
	void on06_noMovedElementIsLostWhenBranchesAreMergedAgainAndAgain() throws Exception {
		List<String> failures = new ArrayList<>();
		String[][] added = { { "xyz", "uvw" }, { "mno", "ijk" }, { "123", "456" }, { "789", "pqt" } };
		for (int seed : SEEDS) {
			Random random = new Random(seed);
			open("Again" + seed + ".tree",
					Tree.node("r", Tree.node("a", Tree.node("b", Tree.node("c"))), Tree.node("d", Tree.node("e")),
							Tree.node("f", Tree.node("g"), Tree.node("h"))),
					false);
			String branch = anns.getBranches().createBranch("again" + seed, null, null);
			anns.getBranches().switchTo(branch, null);
			String story = seed + ":";
			try {
				for (int round = 0; round < added.length; round++) {
					String[] names = added[round];
					edit(mine, nodes -> change(nodes, random, "mine", names[0]));
					edit(anns, nodes -> change(nodes, random, "anns", names[1]));
					story += " mine " + Tree.text(mine.getRoot()) + " anns " + Tree.text(anns.getRoot());
					mine.save(null, null);
					anns.save(null, null);
					Set<String> both = new LinkedHashSet<>(parents(mine.getRoot()).keySet());
					both.retainAll(parents(anns.getRoot()).keySet());
					// Sometimes each merges the other before either saves.
					List<EDocument> merging = random.nextInt(4) == 0 ? List.of(mine, anns)
							: List.of(round % 2 == 0 ? mine : anns);
					for (EDocument into : merging) {
						into.getBranches().merge(into == mine ? branch : "MAIN", null);
						Map<EObject, Resolution> choices = new HashMap<>();
						for (EDocumentConflict each : into.getConflicts().getConflicts()) {
							choices.put(each.element(),
									random.nextBoolean() ? Resolution.KEEP_THEIRS : Resolution.KEEP_MINE);
						}
						if (!choices.isEmpty()) {
							into.getConflicts().resolve(choices, null);
						}
						story += " -> " + Tree.text(into.getRoot());
						Set<String> lost = new LinkedHashSet<>(both);
						lost.removeAll(nodes(into.getRoot()).keySet());
						assertEquals(Set.of(), lost, "lost");
					}
					for (EDocument into : merging) {
						into.save(null, null);
					}
				}
				anns.getBranches().switchTo("MAIN", null);
				finish(false);
			} catch (Exception | AssertionError e) {
				failures.add(story + "\n    " + e);
			}
			mine.close(EDocument.UnsavedChanges.DISCARD, null, null);
		}
		assertEquals("", String.join("\n", failures), () -> failures.size() + " failures");
	}

	private static Map<String, String> parents(EObject root) {
		Map<String, String> parents = new LinkedHashMap<>();
		nodes(root).forEach((key, node) -> parents.put(key,
				node == root ? "" : ((String) node.eContainer().eGet(Tree.NAME)).substring(0, 1)));
		return parents;
	}

	private static void change(Map<String, EObject> nodes, Random random, String user, String added) {
		for (int i = 0; i < 4; i++) {
			List<String> there = new ArrayList<>(nodes(nodes.get("r")).keySet());
			EObject node = nodes.get(there.get(random.nextInt(there.size())));
			EObject to = nodes.get(there.get(random.nextInt(there.size())));
			int kind = random.nextInt(7);
			if (kind == 6 && i < added.length()) {
				EObject element = Tree.node(added.substring(i, i + 1));
				nodes.put(added.substring(i, i + 1), element);
				Tree.children(to).add(random.nextInt(Tree.children(to).size() + 1), element);
				continue;
			}
			if (kind < 2 || node.eContainer() == null) {
				node.eSet(Tree.NAME, ((String) node.eGet(Tree.NAME)).substring(0, 1) + "-" + user);
			} else if (kind < 5) {
				if (node != to && !EcoreUtil.isAncestor(node, to)) {
					int at = random.nextInt(Tree.children(to).size() + 1);
					if (node.eContainer() != to) {
						Tree.children(to).add(at, node);
					} else if (at < Tree.children(to).size()) {
						((EList<EObject>) Tree.children(to)).move(at, node);
					}
				}
			} else {
				EcoreUtil.remove(node);
			}
		}
	}
}
