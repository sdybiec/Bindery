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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.FeatureConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentConflictChoices;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentConflictDialog;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/** Resolving conflicts in the UI (SH-09, 01-base-spi.md, Resolving conflicts). */
class EDocumentConflictDialogTest {

	EClass orders = named("Orders");
	EClass invoice = named("Invoice");
	EClass customer = named("Customer");
	EClass archived = named("Archived");
	/** Orders alone, in its name; Invoice and Customer linked, the way one change of theirs ties them. */
	List<EDocumentConflict> conflicts = List.of(
			new EDocumentConflict(orders, false,
					List.of(new FeatureConflict(EcorePackage.Literals.ENAMED_ELEMENT__NAME, "Mine", "Theirs"))),
			new EDocumentConflict(invoice, false, List.of(), Set.of(customer)),
			new EDocumentConflict(customer, false, List.of(), Set.of()));
	List<Map<? extends EObject, Resolution>> resolved = new ArrayList<>();
	Display display;
	Shell parent;
	DialogDriver driver;

	@BeforeEach
	void setUp() {
		display = Display.getDefault();
		parent = new Shell(display);
		driver = new DialogDriver(display, parent);
	}

	@AfterEach
	void tearDown() {
		driver.stop();
		parent.dispose();
	}

	static EClass named(String name) {
		EClass eClass = EcoreFactory.eINSTANCE.createEClass();
		eClass.setName(name);
		return eClass;
	}

	@Test
	void sh09_mineIsKeptUntilChosenOtherwise() {
		EDocumentConflictChoices choices = new EDocumentConflictChoices(conflicts);

		assertEquals(Map.of(orders, Resolution.KEEP_MINE, invoice, Resolution.KEEP_MINE, customer, Resolution.KEEP_MINE),
				choices.getChoices());
		assertTrue(choices.choose(orders, Resolution.KEEP_THEIRS));
		assertEquals(Resolution.KEEP_THEIRS, choices.getChoice(orders));
		assertEquals(Resolution.KEEP_MINE, choices.getChoice(invoice), "an element chosen alone changes nothing else");
	}

	@Test
	void sh09_linkedElementsShareOneChoiceEvenIfOnlyOneNamesTheOther() {
		EDocumentConflictChoices choices = new EDocumentConflictChoices(conflicts);

		assertEquals(List.of(invoice), choices.getTogether(customer), "the link holds both ways");
		choices.choose(customer, Resolution.KEEP_THEIRS);
		assertEquals(Resolution.KEEP_THEIRS, choices.getChoice(invoice));
		choices.choose(invoice, Resolution.KEEP_MINE);
		assertEquals(Resolution.KEEP_MINE, choices.getChoice(customer));
		assertEquals(List.of(), choices.getTogether(orders));
	}

	@Test
	void sh09_aDeletedElementAndThoseLinkedToItCanOnlyBeTheirs() {
		List<EDocumentConflict> withDeletion = List.of(new EDocumentConflict(archived, true, List.of(), Set.of(invoice)),
				new EDocumentConflict(invoice, false, List.of()), new EDocumentConflict(orders, false, List.of()));
		EDocumentConflictChoices choices = new EDocumentConflictChoices(withDeletion);

		assertEquals(Resolution.KEEP_THEIRS, choices.getChoice(archived));
		assertEquals(Resolution.KEEP_THEIRS, choices.getChoice(invoice), "linked to what they deleted");
		assertFalse(choices.canKeepMine(invoice));
		assertFalse(choices.choose(invoice, Resolution.KEEP_MINE));
		choices.chooseAll(Resolution.KEEP_MINE);
		assertEquals(Map.of(archived, Resolution.KEEP_THEIRS, invoice, Resolution.KEEP_THEIRS, orders,
				Resolution.KEEP_MINE), choices.getChoices(), "Keep All Mine keeps mine where it can");
	}

	@Test
	void sh09_theDialogListsTheConflictsAndResolvesWithTheChoices() {
		EDocumentConflictDialog dialog = new EDocumentConflictDialog(parent, document(conflicts));
		dialog.setBlockOnOpen(false);
		dialog.open();
		Shell shell = dialog.getShell();
		assertEquals("Resolve Conflicts", shell.getText());
		assertTrue(EDocumentDialogsTest.text(shell).contains(
				"Your changes to Orders conflict with another user's. Choose whose changes to keep for each element."));
		Table table = control(shell, EDocumentConflictDialog.CONFLICTS_ID, Table.class);
		assertEquals(3, table.getItemCount());
		Table features = control(shell, EDocumentConflictDialog.FEATURES_ID, Table.class);
		assertEquals(1, features.getItemCount(), "the first element is shown");
		assertEquals("Mine", features.getItem(0).getText(1));
		assertEquals("Theirs", features.getItem(0).getText(2));

		table.setSelection(2);
		table.notifyListeners(org.eclipse.swt.SWT.Selection, new org.eclipse.swt.widgets.Event());
		assertTrue(EDocumentDialogsTest.text(shell).contains("so they are kept or dropped together"),
				EDocumentDialogsTest.text(shell));
		EDocumentDialogsTest.press(control(shell, EDocumentConflictDialog.KEEP_THEIRS_ID, Button.class));
		assertEquals("Theirs", table.getItem(1).getText(1), "choosing Customer chose Invoice too");
		assertEquals("Mine", table.getItem(0).getText(1));

		EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Resolve"));
		assertEquals(List.of(Map.of(orders, Resolution.KEEP_MINE, invoice, Resolution.KEEP_THEIRS, customer,
				Resolution.KEEP_THEIRS)), resolved);
		assertTrue(shell.isDisposed(), "Resolve closes the dialog");
	}

	@Test
	void sh09_cancelResolvesNothing() {
		EDocumentConflictDialog dialog = new EDocumentConflictDialog(parent, document(conflicts));
		dialog.setBlockOnOpen(false);
		dialog.open();
		EDocumentDialogsTest.press(control(dialog.getShell(), EDocumentConflictDialog.KEEP_ALL_THEIRS_ID, Button.class));
		EDocumentDialogsTest.press(EDocumentDialogsTest.button(dialog.getShell(), "Cancel"));
		assertEquals(List.of(), resolved);
	}

	@Test
	void sh09_aMergeNeededErrorOffersResolveWhereThereAreConflicts() {
		EDocument document = document(conflicts);
		EDocumentException merge = failure(EDocumentError.MERGE_NEEDED);
		assertTrue(EDocumentDialogs.offersResolve(merge, document));
		assertTrue(EDocumentDialogs.offersResolve(failure(EDocumentError.COMMIT_REFUSED), document));
		assertFalse(EDocumentDialogs.offersResolve(failure(EDocumentError.OUT_OF_DATE), document));
		assertFalse(EDocumentDialogs.offersResolve(merge, document(List.of())), "nothing to resolve");
		assertFalse(EDocumentDialogs.offersResolve(merge, null));

		driver.when("Merge needed", shell -> {
			assertNull(EDocumentDialogsTest.button(shell, "OK"), "buttons are verbs");
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Resolve..."));
		});
		driver.when("Resolve Conflicts", shell -> {
			EDocumentDialogsTest.press(control(shell, EDocumentConflictDialog.KEEP_ALL_THEIRS_ID, Button.class));
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Resolve"));
		});
		EDocumentDialogs.showError(parent, merge, document);
		assertEquals(List.of(Map.of(orders, Resolution.KEEP_THEIRS, invoice, Resolution.KEEP_THEIRS, customer,
				Resolution.KEEP_THEIRS)), resolved);
	}

	static <T extends Control> T control(Shell shell, String id, Class<T> type) {
		T found = EDocumentDialogsTest.control(shell, id, type);
		assertNotNull(found, id);
		return found;
	}

	static EDocumentException failure(EDocumentError error) {
		return EDocumentDiagnostic.of(error).document(URI.createURI("vellum://server/orders/orders"), "Orders")
				.engine("vellum").value("count", 3).toException();
	}

	/** An open document named Orders listing {@code listed}, whose resolve records its choices. */
	EDocument document(List<EDocumentConflict> listed) {
		EDocumentConflicts conflicts = new EDocumentConflicts() {
			@Override
			public List<EDocumentConflict> getConflicts() {
				return listed;
			}

			@Override
			public void resolve(Map<? extends EObject, Resolution> choices, Monitor monitor) {
				resolved.add(Map.copyOf(choices));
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
