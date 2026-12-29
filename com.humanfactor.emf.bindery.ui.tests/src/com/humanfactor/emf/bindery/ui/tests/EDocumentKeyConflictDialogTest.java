/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Difference;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentKeyConflictChoices;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentKeyConflictDialog;

/** Deciding elements that share a key in the UI (SH-10, 01-base-spi.md, Deciding duplicate keys). */
class EDocumentKeyConflictDialogTest {

	EClass person = eClass("Person");
	EAttribute name = attribute(person, "name");
	EAttribute phone = attribute(person, "phone");
	EAttribute city = attribute(person, "city");
	/** Persons in persons, so that one can be inside another. */
	EReference staff = reference(person, "staff", true);
	EReference friends = reference(person, "friends", false);
	EObject head;
	EObject myEve;
	EObject theirEve;
	EObject myAda;
	EObject myOtherAda;
	EDocumentKeyConflict eve;
	EDocumentKeyConflict ada;
	List<Difference> eveDiffers = new ArrayList<>();
	List<Object> resolved = new ArrayList<>();
	Display display;
	Shell parent;
	DialogDriver driver;

	@BeforeEach
	void setUp() {
		EPackage company = EcoreFactory.eINSTANCE.createEPackage();
		company.setName("company");
		company.getEClassifiers().add(person);
		head = person("Kim", null);
		myEve = person("Eve", "1");
		theirEve = person("Eve", "2");
		myAda = person("Ada", null);
		myOtherAda = person("Ada", null);
		list(head, staff).addAll(List.of(myEve, theirEve, myAda, myOtherAda));
		eve = duplicate(staff, List.of(myEve), List.of(theirEve), false);
		ada = duplicate(staff, List.of(myAda, myOtherAda), List.of(), false);
		display = Display.getDefault();
		parent = new Shell(display);
		driver = new DialogDriver(display, parent);
	}

	@AfterEach
	void tearDown() {
		driver.stop();
		parent.dispose();
	}

	@Test
	void sh10_nothingIsChosenForTheUser() {
		EDocumentKeyConflictChoices choices = new EDocumentKeyConflictChoices(List.of(eve, ada));

		assertNull(choices.getChoice(eve));
		assertEquals(Map.of(), choices.getChoices());
		assertTrue(choices.choose(eve, Resolution.KEEP_THEIRS));
		assertEquals(Map.of(eve, Resolution.KEEP_THEIRS), choices.getChoices(), "the other stays undecided");
	}

	@Test
	void sh10_onlyChoicesThatWorkCanBeMade() {
		EDocumentKeyConflict rejected = duplicate(staff, List.of(myEve), List.of(theirEve), true);
		EObject inner = person("Eve", null);
		list(theirEve, staff).add(inner);
		EDocumentKeyConflict nested = duplicate(staff, List.of(inner), List.of(theirEve), false);
		EDocumentKeyConflict nestedFriends = duplicate(friends, List.of(inner), List.of(theirEve), false);
		EDocumentKeyConflictChoices choices = new EDocumentKeyConflictChoices(
				List.of(ada, rejected, nested, nestedFriends));

		assertTrue(choices.canChoose(ada, Resolution.KEEP_ALL));
		assertFalse(choices.canChoose(ada, Resolution.KEEP_MINE), "all are mine");
		assertFalse(choices.canChoose(ada, Resolution.KEEP_THEIRS));
		assertFalse(choices.canChoose(rejected, Resolution.KEEP_ALL), "it could never be committed");
		assertTrue(choices.canChoose(rejected, Resolution.KEEP_MINE));
		assertFalse(choices.canChoose(nested, Resolution.KEEP_MINE), "mine is inside theirs");
		assertTrue(choices.canChoose(nested, Resolution.KEEP_THEIRS));
		assertTrue(choices.canChoose(nestedFriends, Resolution.KEEP_MINE), "taking theirs out of a list deletes nothing");
		assertTrue(choices.canChoose(ada, Resolution.COMBINE));
		assertTrue(choices.canChoose(rejected, Resolution.COMBINE));
		assertFalse(choices.canChoose(nestedFriends, Resolution.COMBINE), "the list doesn't contain them");
		assertFalse(choices.canChoose(duplicate(staff, List.of(theirEve), List.of(inner), false), Resolution.COMBINE));
		assertFalse(choices.choose(nested, Resolution.KEEP_MINE));
		assertFalse(choices.choose(eve, Resolution.KEEP_ALL), "it isn't listed");
		assertEquals(Map.of(), choices.getChoices());
	}

	@Test
	void sh10_theDialogComparesTheElementsAndResolvesTheOnesChosen() {
		Shell shell = open(document(List.of(), List.of(eve, ada)));

		assertEquals("Duplicate Keys", shell.getText());
		assertTrue(EDocumentDialogsTest.text(shell).contains("Some elements in Orders have the same key."));
		Table duplicates = control(shell, EDocumentKeyConflictDialog.DUPLICATES_ID, Table.class);
		assertEquals("Eve", duplicates.getItem(0).getText(0));
		assertEquals("Person Kim, Staff", duplicates.getItem(0).getText(1), "not a Java object, without an item provider");
		assertEquals("Undecided", duplicates.getItem(0).getText(2));
		Table differences = control(shell, EDocumentKeyConflictDialog.DIFFERENCES_ID, Table.class);
		assertEquals(List.of("Feature", "Mine", "Theirs"),
				List.of(differences.getColumns()).stream().map(c -> c.getText()).toList());
		assertEquals(1, differences.getItemCount(), "only what differs");
		assertEquals(List.of("Phone", "1", "2"), List.of(differences.getItem(0).getText(0),
				differences.getItem(0).getText(1), differences.getItem(0).getText(2)));
		assertTrue(EDocumentDialogsTest.text(shell).contains("deletes the others with everything in them"));
		Button resolve = EDocumentDialogsTest.button(shell, "Resolve");
		assertFalse(resolve.isEnabled(), "nothing is chosen");

		EDocumentDialogsTest.press(control(shell, EDocumentKeyConflictDialog.KEEP_THEIRS_ID, Button.class));
		assertEquals("Theirs", duplicates.getItem(0).getText(2));
		assertEquals("Undecided", duplicates.getItem(1).getText(2));

		select(duplicates, 1);
		assertTrue(control(shell, EDocumentKeyConflictDialog.KEEP_ALL_ID, Button.class).isEnabled());
		assertFalse(control(shell, EDocumentKeyConflictDialog.KEEP_MINE_ID, Button.class).isEnabled());
		assertTrue(EDocumentDialogsTest.text(shell).contains("All of them are yours."));
		assertEquals(0, differences.getItemCount());

		EDocumentDialogsTest.press(resolve);
		assertEquals(List.of(Map.of(eve, Resolution.KEEP_THEIRS)), resolved);
		assertTrue(shell.isDisposed(), "Resolve closes the dialog");
	}

	@Test
	void sh10_combiningAsksWhoseValueToTake() {
		Difference phones = new Difference(phone, null, List.of(theirEve, myEve), false);
		eveDiffers.addAll(List.of(phones, new Difference(city, null, List.of(theirEve, myEve), true)));
		Shell shell = open(document(List.of(), List.of(eve, ada)));
		Table duplicates = control(shell, EDocumentKeyConflictDialog.DUPLICATES_ID, Table.class);
		Table differences = control(shell, EDocumentKeyConflictDialog.DIFFERENCES_ID, Table.class);
		Button resolve = EDocumentDialogsTest.button(shell, "Resolve");

		EDocumentDialogsTest.press(control(shell, EDocumentKeyConflictDialog.COMBINE_ID, Button.class));

		assertEquals("Values undecided", duplicates.getItem(0).getText(2));
		assertFalse(resolve.isEnabled(), "a value is undecided");
		assertEquals(List.of("Feature", "Take", "Mine", "Theirs"),
				List.of(differences.getColumns()).stream().map(c -> c.getText()).toList());
		assertEquals(List.of("Phone", "Undecided", "1", "2"), row(differences, 0));
		assertEquals(List.of("City", "Can't be changed", "Oslo", "Oslo"), row(differences, 1));
		select(differences, 1);
		assertFalse(EDocumentDialogsTest.button(shell, "Take Mine").isEnabled(), "there is nothing to choose");
		select(differences, 0);
		assertTrue(EDocumentDialogsTest.button(shell, "Take Theirs").isEnabled());
		EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Take Mine"));
		assertEquals(List.of("Phone", "Mine", "1", "2"), row(differences, 0));
		assertEquals("Combined", duplicates.getItem(0).getText(2));
		assertTrue(resolve.isEnabled());

		select(duplicates, 1);
		assertEquals(0, differences.getItemCount());
		EDocumentDialogsTest.press(control(shell, EDocumentKeyConflictDialog.COMBINE_ID, Button.class));
		assertEquals("Combined", duplicates.getItem(1).getText(2), "they don't differ");
		EDocumentDialogsTest.press(resolve);
		assertEquals(List.of(Map.of(eve, Resolution.COMBINE, ada, Resolution.COMBINE),
				Map.of(eve, Map.of(phones, myEve))), resolved);
	}

	private static List<String> row(Table table, int index) {
		return java.util.stream.IntStream.range(0, table.getColumnCount()).mapToObj(table.getItem(index)::getText)
				.toList();
	}

	@Test
	void sh10_aRejectedKeyOfMineCanBeCombinedOrChanged() {
		Shell shell = open(document(List.of(), List.of(duplicate(staff, List.of(myAda, myOtherAda), List.of(), true))));

		for (String id : List.of(EDocumentKeyConflictDialog.KEEP_ALL_ID, EDocumentKeyConflictDialog.KEEP_MINE_ID,
				EDocumentKeyConflictDialog.KEEP_THEIRS_ID)) {
			assertFalse(control(shell, id, Button.class).isEnabled(), id);
		}
		assertTrue(control(shell, EDocumentKeyConflictDialog.COMBINE_ID, Button.class).isEnabled());
		assertTrue(EDocumentDialogsTest.text(shell).contains("They can't be committed with the same key. Combine makes"));
		EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Cancel"));
		assertEquals(List.of(), resolved);
	}

	@Test
	void sh10_aDuplicateKeyErrorOffersResolve() {
		EDocument document = document(List.of(), List.of(eve));
		assertTrue(EDocumentDialogs.offersResolve(failure(EDocumentError.DUPLICATE_KEY), document));
		assertTrue(EDocumentDialogs.offersResolve(failure(EDocumentError.MERGE_NEEDED), document));
		assertFalse(EDocumentDialogs.offersResolve(failure(EDocumentError.COMMIT_REFUSED), document));
		assertFalse(EDocumentDialogs.offersResolve(failure(EDocumentError.DUPLICATE_KEY), document(List.of(), List.of())));

		driver.press("Duplicate key", "Resolve...");
		driver.when("Duplicate Keys", shell -> {
			EDocumentDialogsTest.press(control(shell, EDocumentKeyConflictDialog.KEEP_ALL_ID, Button.class));
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Resolve"));
		});
		EDocumentDialogs.showError(parent, failure(EDocumentError.DUPLICATE_KEY), document);
		assertEquals(List.of(Map.of(eve, Resolution.KEEP_ALL)), resolved);
	}

	@Test
	void sh10_duplicatesTheMergeLeavesAreAskedAboutAfterTheConflicts() {
		List<EDocumentKeyConflict> duplicates = new ArrayList<>();
		EDocument document = document(List.of(new EDocumentConflict(head, false, List.of())), duplicates);
		// Resolving the conflicts merges theirs in, which brings the duplicate about.
		driver.when("Resolve Conflicts", shell -> {
			duplicates.add(eve);
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Resolve"));
		});
		driver.when("Duplicate Keys", shell -> {
			EDocumentDialogsTest.press(control(shell, EDocumentKeyConflictDialog.KEEP_MINE_ID, Button.class));
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Resolve"));
		});
		EDocumentDialogs.resolve(parent, document);
		assertEquals(List.of(Map.of(head, EDocumentConflict.Resolution.KEEP_MINE), Map.of(eve, Resolution.KEEP_MINE)),
				resolved);
	}

	@Test
	void sh10_cancelingTheConflictsAsksNothingMore() {
		EDocument document = document(List.of(new EDocumentConflict(head, false, List.of())), List.of(eve));
		driver.press("Resolve Conflicts", "Cancel");
		driver.never("Duplicate Keys");
		EDocumentDialogs.resolve(parent, document);
		assertEquals(List.of(), resolved);
	}

	Shell open(EDocument document) {
		EDocumentKeyConflictDialog dialog = new EDocumentKeyConflictDialog(parent, document);
		dialog.setBlockOnOpen(false);
		dialog.open();
		return dialog.getShell();
	}

	static void select(Table table, int index) {
		table.setSelection(index);
		table.notifyListeners(SWT.Selection, new Event());
	}

	static <T extends org.eclipse.swt.widgets.Control> T control(Shell shell, String id, Class<T> type) {
		return EDocumentConflictDialogTest.control(shell, id, type);
	}

	static com.humanfactor.emf.bindery.core.EDocumentException failure(EDocumentError error) {
		return EDocumentConflictDialogTest.failure(error);
	}

	EDocumentKeyConflict duplicate(EReference reference, List<EObject> mine, List<EObject> theirs, boolean rejected) {
		return new EDocumentKeyConflict(reference, head, List.of(name), List.of(mine.get(0).eGet(name)), mine, theirs,
				rejected);
	}

	EObject person(String called, String number) {
		EObject result = EcoreUtil.create(person);
		result.eSet(name, called);
		result.eSet(phone, number);
		result.eSet(city, "Oslo");
		return result;
	}

	@SuppressWarnings("unchecked")
	static List<EObject> list(EObject owner, EReference reference) {
		return (List<EObject>) owner.eGet(reference);
	}

	static EClass eClass(String name) {
		EClass result = EcoreFactory.eINSTANCE.createEClass();
		result.setName(name);
		return result;
	}

	static EAttribute attribute(EClass owner, String name) {
		EAttribute result = EcoreFactory.eINSTANCE.createEAttribute();
		result.setName(name);
		result.setEType(EcorePackage.Literals.ESTRING);
		owner.getEStructuralFeatures().add(result);
		return result;
	}

	static EReference reference(EClass owner, String name, boolean containment) {
		EReference result = EcoreFactory.eINSTANCE.createEReference();
		result.setName(name);
		result.setEType(owner);
		result.setUpperBound(-1);
		result.setContainment(containment);
		owner.getEStructuralFeatures().add(result);
		return result;
	}

	/** An open document named Orders listing these conflicts, which records how they are resolved. */
	EDocument document(List<EDocumentConflict> listed, List<EDocumentKeyConflict> duplicates) {
		EDocumentConflicts conflicts = new EDocumentConflicts() {
			@Override
			public List<EDocumentConflict> getConflicts() {
				return listed;
			}

			@Override
			public void resolve(Map<? extends EObject, EDocumentConflict.Resolution> choices, Monitor monitor) {
				resolved.add(Map.copyOf(choices));
			}

			@Override
			public List<EDocumentKeyConflict> getKeyConflicts() {
				return List.copyOf(duplicates);
			}

			@Override
			public List<Difference> getKeyDifferences(EDocumentKeyConflict conflict) {
				return conflict == eve ? eveDiffers : List.of();
			}

			@Override
			public void resolveKeys(Map<EDocumentKeyConflict, Resolution> choices,
					Map<EDocumentKeyConflict, ? extends Map<Difference, EObject>> values) {
				resolved.add(Map.copyOf(choices));
				if (!values.isEmpty()) {
					resolved.add(values);
				}
			}
		};
		return (EDocument) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { EDocument.class },
				(proxy, method, args) -> switch (method.getName()) {
				case "getConflicts" -> conflicts;
				case "getDisplayName" -> "Orders";
				case "isOpen" -> true;
				default -> method.getReturnType() == boolean.class ? false : null;
				});
	}
}
