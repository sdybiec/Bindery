/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi.tests;

import static com.humanfactor.emf.bindery.engine.xmi.tests.XmiPartitioningTest.favorite;
import static com.humanfactor.emf.bindery.engine.xmi.tests.XmiPartitioningTest.sectionName;
import static com.humanfactor.emf.bindery.engine.xmi.tests.XmiPartitioningTest.sections;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.command.CommandStack;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.MoveCommand;
import org.eclipse.emf.edit.command.RemoveCommand;
import org.eclipse.emf.edit.command.DeleteCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.edit.domain.EditingDomain;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.Execution;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/**
 * Eviction changes memory, not meaning (FS-03, Eviction; 02-engines.md, Partitioning): the same edits run through
 * {@link EDocument} with no budget and with small budgets give the same model, the same undo and redo, and the same
 * files. Each script is run once per budget, in a directory of its own, and what it saw after every step and what
 * it left on disk are compared with the run without a budget.
 */
class XmiEvictionEquivalenceTest {

	static final int SECTIONS = 6;
	/** No budget, then the smallest budgets, where eviction happens most. */
	static final List<Integer> BUDGETS = java.util.Arrays.asList(null, 1, 2, 3);
	/** Keeps the whole history (Undo across eviction), so undo means the same with every budget. */
	static final int UNDO_PARTITIONS = 64;
	static final int RANDOM_SCRIPTS = 40;
	static final int STEPS = 30;

	@TempDir
	Path dir;

	@BeforeAll
	static void registerTestModel() {
		XmiPartitioningTest.registerTestModel();
	}

	/** One thing a user does to the document. */
	enum Kind {
		BROWSE, RENAME, ADD, DELETE, REMOVE, MOVE, FAVORITE, UNDO, REDO, SAVE, REOPEN, HOLD, RENAME_HELD
	}

	record Step(Kind kind, int a, int b) {
		static Step of(Kind kind) {
			return new Step(kind, 0, 0);
		}

		static Step of(Kind kind, int a) {
			return new Step(kind, a, 0);
		}

		@Override
		public String toString() {
			return kind + "(" + a + "," + b + ")";
		}
	}

	/** One budget's run of a script: the document, the section an editor's selection would hold, and what it saw. */
	static final class Run {
		final XmiPartitioningTest files = new XmiPartitioningTest();
		final Integer budget;
		EDocument doc;
		EObject held;
		int renames;
		final List<String> seen = new ArrayList<>();
		final List<String> failures = new ArrayList<>();

		Run(Path dir, Integer budget) throws EDocumentException {
			this.budget = budget;
			files.dir = dir;
			files.setUp();
			files.engine.create(files.uri("Orders.shelf"), files.newShelf("Main", SECTIONS), Map.of(), null)
					.close(UnsavedChanges.DISCARD, Map.of(), null);
			open();
		}

		void open() throws EDocumentException {
			Map<String, Object> options = new HashMap<>();
			if (budget != null) {
				options.put(XmiDocumentEngine.OPTION_EVICTION_BUDGET, budget);
				options.put(XmiDocumentEngine.OPTION_UNDO_PARTITIONS, UNDO_PARTITIONS);
			}
			doc = files.engine.open(files.uri("Orders.shelf"), options, null);
			doc.getCommandStack().addExecutionListener(new EDocumentCommandStack.ExecutionListener() {
				@Override
				public void failed(EDocumentCommandStack stack, Execution execution, Command command,
						Exception failure) {
					failures.add(execution + " " + command.getLabel() + ": " + causes(failure));
				}
			});
			held = null;
		}

		List<EObject> sectionList() {
			return sections(doc.getRoot());
		}

		void run(Step step) throws EDocumentException {
			EditingDomain domain = doc.getEditingDomain();
			CommandStack stack = doc.getCommandStack();
			List<EObject> list = sectionList();
			int size = list.size();
			switch (step.kind()) {
			case BROWSE -> list.forEach(s -> s.eGet(sectionName));
			case RENAME -> {
				if (size > 0) {
					stack.execute(SetCommand.create(domain, list.get(step.a() % size), sectionName,
							"Renamed " + ++renames));
				}
			}
			case ADD -> stack.execute(AddCommand.create(domain, doc.getRoot(), sections,
					files.newSection("Added " + ++renames), step.a() % (size + 1)));
			case DELETE -> {
				if (size > 1) {
					stack.execute(DeleteCommand.create(domain, list.get(step.a() % size)));
					held = null; // as a viewer drops the selection of a deleted element
				}
			}
			case REMOVE -> {
				// Cut: a Remove, which leaves references to what it removes, so never the favorite.
				EObject target = size > 1 ? list.get(step.a() % size) : null;
				if (target != null && target != doc.getRoot().eGet(favorite)) {
					stack.execute(RemoveCommand.create(domain, doc.getRoot(), sections, target));
					held = null;
				}
			}
			case MOVE -> {
				if (size > 1) {
					stack.execute(MoveCommand.create(domain, doc.getRoot(), sections, list.get(step.a() % size),
							step.b() % size));
				}
			}
			case FAVORITE -> {
				if (size > 0) {
					stack.execute(SetCommand.create(domain, doc.getRoot(), favorite, list.get(step.a() % size)));
				}
			}
			case UNDO -> {
				if (stack.canUndo()) {
					stack.undo();
					held = null; // undoing an Add removes the element
				}
			}
			case REDO -> {
				if (stack.canRedo()) {
					stack.redo();
					held = null;
				}
			}
			case SAVE -> doc.save(Map.of(), null);
			case REOPEN -> {
				doc.close(UnsavedChanges.SAVE, Map.of(), null);
				open();
			}
			case HOLD -> held = size > 0 ? list.get(step.a() % size) : null;
			case RENAME_HELD -> {
				// The selection an editor kept across a Save, which unloading may have turned into a dead copy.
				if (held != null) {
					stack.execute(SetCommand.create(domain, held, sectionName, "Held " + ++renames));
				}
			}
			}
			seen.add(step + " -> " + observe());
		}

		String observe() {
			EObject fav = (EObject) doc.getRoot().eGet(favorite);
			CommandStack stack = doc.getCommandStack();
			return sectionList().stream().map(s -> (String) s.eGet(sectionName)).toList()
					+ " favorite=" + (fav == null ? null : fav.eGet(sectionName))
					+ " saveNeeded=" + doc.isSaveNeeded() + " undo=" + stack.canUndo() + " redo=" + stack.canRedo();
		}

		/** Saves, closes, and reads what is on disk with an engine that has no budget. */
		String onDisk() throws EDocumentException, IOException {
			doc.close(UnsavedChanges.SAVE, Map.of(), null);
			XmiPartitioningTest reader = new XmiPartitioningTest();
			reader.dir = files.dir;
			reader.setUp();
			EDocument read = reader.engine.open(files.uri("Orders.shelf"), Map.of(), null);
			try {
				EObject fav = (EObject) read.getRoot().eGet(favorite);
				return sections(read.getRoot()).stream().map(s -> (String) s.eGet(sectionName)).toList()
						+ " favorite=" + (fav == null ? null : fav.eGet(sectionName))
						+ " partitionFiles=" + partitionFiles();
			} finally {
				read.close(UnsavedChanges.DISCARD, Map.of(), null);
			}
		}

		long partitionFiles() throws IOException {
			Path partitions = files.dir.resolve("Orders.shelf.partitions").resolve("partitions");
			try (Stream<Path> list = Files.list(partitions)) {
				return list.filter(p -> p.toString().endsWith(".xmi")).count();
			}
		}
	}

	/**
	 * Runs the script once per budget and compares each run with the run without a budget. Every budget runs, so a
	 * failure lists each budget that differed, its first differing step and what it saw there.
	 */
	void assertSameWithEveryBudget(String name, List<Step> script) throws Exception {
		List<String> baseline = null;
		List<String> differences = new ArrayList<>();
		for (Integer budget : BUDGETS) {
			Path runDir = Files.createDirectories(dir.resolve(name + "-" + (budget == null ? "none" : budget)));
			List<String> seen;
			Run run = null;
			try {
				run = new Run(runDir, budget);
				for (Step step : script) {
					run.run(step);
				}
				run.seen.add("disk " + run.onDisk());
				if (!run.failures.isEmpty()) {
					run.seen.add("failed " + run.failures);
				}
				seen = run.seen;
			} catch (Exception | AssertionError e) {
				seen = run == null ? new ArrayList<>() : new ArrayList<>(run.seen);
				seen.add("threw " + causes(e));
			}
			if (baseline == null) {
				baseline = seen;
				continue;
			}
			for (int i = 0; i < Math.max(baseline.size(), seen.size()); i++) {
				String expected = i < baseline.size() ? baseline.get(i) : "(nothing)";
				String actual = i < seen.size() ? seen.get(i) : "(nothing)";
				if (!expected.equals(actual)) {
					differences.add("budget " + budget + ", step " + i + ":\n  expected " + expected
							+ "\n  but was  " + actual);
					break;
				}
			}
		}
		assertTrue(differences.isEmpty(), name + " " + script + "\n" + String.join("\n", differences));
	}

	/** @return the failure and its causes, so a difference says why a run stopped */
	static String causes(Throwable failure) {
		StringBuilder text = new StringBuilder();
		for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
			text.append(text.isEmpty() ? "" : " <- ").append(t);
			if (t.getCause() == null && t.getStackTrace().length > 0) {
				text.append(" at ").append(t.getStackTrace()[0]);
			}
		}
		return text.toString();
	}

	/** The cases most likely to differ, written out: a selection kept across Save, and undo after unloading. */
	@Test
	void fs03_aSelectionKeptAcrossSaveEditsTheSameElement() throws Exception {
		assertSameWithEveryBudget("held", List.of(Step.of(Kind.HOLD, 0), Step.of(Kind.SAVE),
				Step.of(Kind.BROWSE), Step.of(Kind.RENAME_HELD), Step.of(Kind.BROWSE), Step.of(Kind.SAVE),
				Step.of(Kind.BROWSE), Step.of(Kind.RENAME_HELD), Step.of(Kind.UNDO), Step.of(Kind.UNDO),
				Step.of(Kind.REDO)));
	}

	@Test
	void fs03_undoAndRedoAfterSaveAndUnloadingMeanTheSame() throws Exception {
		assertSameWithEveryBudget("undo", List.of(Step.of(Kind.RENAME, 0), Step.of(Kind.ADD, 2),
				Step.of(Kind.MOVE, 1), Step.of(Kind.FAVORITE, 4), Step.of(Kind.DELETE, 3), Step.of(Kind.SAVE),
				Step.of(Kind.BROWSE), Step.of(Kind.UNDO), Step.of(Kind.UNDO), Step.of(Kind.UNDO),
				Step.of(Kind.UNDO), Step.of(Kind.UNDO), Step.of(Kind.SAVE), Step.of(Kind.BROWSE),
				Step.of(Kind.REDO), Step.of(Kind.REDO), Step.of(Kind.REDO), Step.of(Kind.REDO),
				Step.of(Kind.REDO), Step.of(Kind.SAVE)));
	}

	/** An added section's partition is made by Save: the undo history holds it too, so Undo and Redo find it. */
	@Test
	void fs03_aRedoOfAnAddUndoneAndSavedPutsTheSectionBack() throws Exception {
		assertSameWithEveryBudget("redo", List.of(Step.of(Kind.ADD, 2), Step.of(Kind.SAVE), Step.of(Kind.UNDO),
				Step.of(Kind.SAVE), Step.of(Kind.BROWSE), Step.of(Kind.REDO), Step.of(Kind.SAVE)));
	}

	@Test
	void fs03_aReferenceToAnUnloadedSectionSurvivesSaveAndReopen() throws Exception {
		assertSameWithEveryBudget("favorite", List.of(Step.of(Kind.FAVORITE, 1), Step.of(Kind.SAVE),
				Step.of(Kind.BROWSE), Step.of(Kind.RENAME, 1), Step.of(Kind.SAVE), Step.of(Kind.REOPEN),
				Step.of(Kind.BROWSE), new Step(Kind.MOVE, 1, 5), Step.of(Kind.SAVE)));
	}

	/** Seeded scripts of every kind of step; a failure names the seed and the script, so it can be replayed. */
	@TestFactory
	Stream<DynamicTest> fs03_randomScriptsGiveTheSameResultWithEveryBudget() {
		return IntStream.range(0, RANDOM_SCRIPTS).mapToObj(seed -> DynamicTest.dynamicTest("seed " + seed,
				() -> assertSameWithEveryBudget("seed" + seed, script(new Random(seed)))));
	}

	static List<Step> script(Random random) {
		Kind[] kinds = Kind.values();
		List<Step> steps = new ArrayList<>();
		for (int i = 0; i < STEPS; i++) {
			steps.add(new Step(kinds[random.nextInt(kinds.length)], random.nextInt(16), random.nextInt(16)));
		}
		return steps;
	}
}
