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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.eclipse.emf.common.util.URI;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.Decision;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.LinkedDocument;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/** The question about linked documents (DIR-05, EDOC-804). */
class LinkedDocumentsDialogTest {

	private static final String TITLE = "Linked documents";
	private static final URI ORDERS = URI.createURI("cdo://server/repo/sales/Orders");
	private static final URI PRODUCTS = URI.createURI("platform:/resource/shop/shared/Products.library");
	private static final URI PARTS = URI.createURI("platform:/resource/shop/shared/Parts.library");

	private Shell parent;
	private DialogDriver driver;

	@BeforeEach
	void setUp() {
		parent = new Shell(Display.getDefault());
		driver = new DialogDriver(Display.getDefault(), parent);
	}

	@AfterEach
	void tearDown() {
		driver.stop();
		parent.dispose();
	}

	private Decision ask(LinkedDocument... documents) {
		EDocumentDiagnostic question = EDocumentDiagnostic.of(EDocumentError.LINKED_DOCUMENTS).document(ORDERS, "Orders")
				.engine("cdo").value("count", documents.length).value("target", "repo").build();
		return EDocumentDialogs.linkHandler(() -> parent).handle(question, List.of(documents));
	}

	private static Table table(Composite parent) {
		for (Control child : parent.getChildren()) {
			Table found = child instanceof Table table ? table : child instanceof Composite c ? table(c) : null;
			if (found != null) {
				return found;
			}
		}
		return null;
	}

	@Test
	void edoc804_listsTheDocumentsAndWhereTheyGo() {
		String[] rows = new String[2];
		driver.when(TITLE, shell -> {
			Table table = table(shell);
			for (int i = 0; i < rows.length; i++) {
				rows[i] = table.getItem(i).getText(0) + " | " + table.getItem(i).getText(2);
			}
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Add Documents"));
		});

		Decision decision = ask(
				new LinkedDocument(PRODUCTS, URI.createURI("cdo://server/repo/shared/Products%20(2)"), null),
				new LinkedDocument(PARTS, null, "It was not found."));

		assertEquals(Decision.ADD, decision);
		assertEquals(2, Arrays.stream(rows).filter(java.util.Objects::nonNull).count());
		assertTrue(rows[0].endsWith(" | cdo://server/repo/shared/Products (2)"), rows[0]);
		assertTrue(rows[1].endsWith(" | Not added: It was not found."), rows[1]);
	}

	@Test
	void edoc804_savesWithoutLinksOrCancels() {
		LinkedDocument products = new LinkedDocument(PRODUCTS, URI.createURI("cdo://server/repo/Products"), null);
		driver.press(TITLE, "Save Without Links");
		assertEquals(Decision.LEAVE_OUT, ask(products));
		driver.press(TITLE, "Cancel");
		assertEquals(Decision.CANCEL, ask(products));
	}

	@Test
	void edoc804_offersNoAddingWhereTheEngineCannot() {
		driver.when(TITLE, shell -> {
			assertNull(EDocumentDialogsTest.button(shell, "Add Documents"));
			EDocumentDialogsTest.press(EDocumentDialogsTest.button(shell, "Save Without Links"));
		});

		assertEquals(Decision.LEAVE_OUT, ask(new LinkedDocument(PRODUCTS, null, null)));
	}
}
