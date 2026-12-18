/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.util.Map;

import org.eclipse.emf.common.util.Diagnostic;
import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentMessages;

/** SPI-07: diagnostics carry the catalog code and structured detail, and messages follow the voice rules. */
class EDocumentDiagnosticTest {

	private static final URI ORDERS = URI.createURI("file:/models/Orders.xmi");

	@Test
	void edoc101_namesTheDocumentByDisplayName() {
		EDocumentDiagnostic diagnostic = EDocumentDiagnostic.of(EDocumentError.NOT_FOUND).document(ORDERS)
				.engine("xmi").build();

		assertEquals("Orders was not found.", diagnostic.getMessage());
		assertEquals("Choose another document", diagnostic.getRecovery());
		assertEquals(Diagnostic.ERROR, diagnostic.getSeverity());
		assertEquals(EDocumentDiagnostic.SOURCE, diagnostic.getSource());
		assertEquals(101, diagnostic.getCode());
		assertEquals(ORDERS, diagnostic.getURI());
		assertEquals("xmi", diagnostic.getEngineId());
		assertSame(EDocumentError.NOT_FOUND, diagnostic.getError());
	}

	@Test
	void edoc401_keepsTheCauseOutOfTheMessage() {
		IOException cause = new IOException("No space left on device");
		EDocumentException exception = EDocumentDiagnostic.of(EDocumentError.SAVE_FAILED).document(ORDERS)
				.value("detail", "the disk is full").cause(cause).toException();

		assertEquals("Orders could not be saved: the disk is full.", exception.getMessage());
		assertFalse(exception.getMessage().contains("IOException"));
		assertSame(cause, exception.getCause());
		assertSame(cause, exception.getDiagnostic().getException());
		assertSame(cause, exception.getDiagnostic().getData().get(0));
		assertSame(EDocumentError.SAVE_FAILED, exception.getError());
	}

	@Test
	void edoc103_isAWarning() {
		EDocumentDiagnostic diagnostic = EDocumentDiagnostic.of(EDocumentError.ALREADY_EXISTS).document(ORDERS)
				.build();
		assertEquals(Diagnostic.WARNING, diagnostic.getSeverity());
		assertEquals("A document already exists at Orders.", diagnostic.getMessage());
	}

	@Test
	void edoc105_isInfo() {
		assertEquals(Diagnostic.INFO,
				EDocumentDiagnostic.of(EDocumentError.ALREADY_OPEN).document(ORDERS).build().getSeverity());
	}

	@Test
	void edoc704_fillsPlaceholdersInTheRecoveryToo() {
		EDocumentDiagnostic diagnostic = EDocumentDiagnostic.of(EDocumentError.LOCKED).document(ORDERS, "Orders")
				.value("element", "Customer 12").value("user", "Dana").build();
		assertEquals("Customer 12 in Orders is locked by Dana.", diagnostic.getMessage());
		assertEquals("Wait, or ask Dana to release it", diagnostic.getRecovery());
	}

	@Test
	void spi07_explicitDisplayNameWins() {
		EDocumentDiagnostic diagnostic = EDocumentDiagnostic.of(EDocumentError.READ_ONLY)
				.document(URI.createURI("cdo://repo/orders/7f3a"), "Orders 2026").build();
		assertEquals("Orders 2026 is read-only.", diagnostic.getMessage());
	}

	@Test
	void fill_leavesMissingPlaceholdersVisible() {
		assertEquals("{uri} was not found.", EDocumentMessages.fill("{uri} was not found.", Map.of()));
	}

	@Test
	void edoc303_oneReferenceIsSingular() {
		assertEquals("1 reference in Orders could not be resolved.",
				EDocumentDiagnostic.of(EDocumentError.UNRESOLVED_REFERENCES).document(ORDERS).value("count", 1).build()
						.getMessage());
	}

	@Test
	void edoc303_manyReferencesArePlural() {
		assertEquals("12 references in Orders could not be resolved.",
				EDocumentDiagnostic.of(EDocumentError.UNRESOLVED_REFERENCES).document(ORDERS).value("count", 12)
						.build().getMessage());
	}

	@Test
	void fill_choosesTheFormByNumber() {
		String template = "{n} {n:file/files}";
		assertEquals("0 files", EDocumentMessages.fill(template, Map.of("n", 0)));
		assertEquals("1 file", EDocumentMessages.fill(template, Map.of("n", 1)));
		assertEquals("1 file", EDocumentMessages.fill(template, Map.of("n", "1")));
		assertEquals("2 files", EDocumentMessages.fill(template, Map.of("n", 2L)));
		assertEquals("{n} {n:file/files}", EDocumentMessages.fill(template, Map.of()));
	}

	@Test
	void edoc405_oneValidationErrorIsSingular() {
		assertEquals("Orders has 1 validation error and was not saved.",
				EDocumentDiagnostic.of(EDocumentError.INVALID_MODEL).document(ORDERS).value("count", 1).build()
						.getMessage());
		assertEquals("Orders has 3 validation errors and was not saved.",
				EDocumentDiagnostic.of(EDocumentError.INVALID_MODEL).document(ORDERS).value("count", 3).build()
						.getMessage());
	}

	@Test
	void edoc702_oneConflictIsSingular() {
		assertEquals("Update found 1 conflict in Orders.",
				EDocumentDiagnostic.of(EDocumentError.MERGE_NEEDED).document(ORDERS).value("count", 1).build()
						.getMessage());
		assertEquals("Update found 4 conflicts in Orders.",
				EDocumentDiagnostic.of(EDocumentError.MERGE_NEEDED).document(ORDERS).value("count", 4).build()
						.getMessage());
	}
}
