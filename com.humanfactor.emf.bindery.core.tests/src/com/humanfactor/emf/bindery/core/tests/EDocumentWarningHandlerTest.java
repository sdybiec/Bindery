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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler.Decision;

/** 03-errors.md, Answering warnings: the caller's handler answers Continue or Cancel. */
class EDocumentWarningHandlerTest {

	private static final EDocumentDiagnostic EXISTS = EDocumentDiagnostic.of(EDocumentError.ALREADY_EXISTS)
			.document(URI.createURI("file:/models/Orders.xmi")).build();

	private static Map<String, Object> with(EDocumentWarningHandler handler) {
		return Map.of(EDocument.OPTION_WARNING_HANDLER, handler);
	}

	@Test
	void withoutAHandlerEveryWarningCancels() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> EDocumentWarningHandler.confirm(Map.of(), EXISTS));
		assertSame(EXISTS, e.getDiagnostic());
		assertThrows(EDocumentException.class, () -> EDocumentWarningHandler.confirm(null, EXISTS));
	}

	@Test
	void continueLetsTheActionGoOn() {
		assertDoesNotThrow(() -> EDocumentWarningHandler.confirm(with(EDocumentWarningHandler.CONTINUE_ALL), EXISTS));
	}

	@Test
	void cancelFailsWithTheWarningsCode() {
		EDocumentException e = assertThrows(EDocumentException.class,
				() -> EDocumentWarningHandler.confirm(with(EDocumentWarningHandler.CANCEL_ALL), EXISTS));
		assertSame(EDocumentError.ALREADY_EXISTS, e.getError());
	}

	@Test
	void theHandlerSeesTheWarning() throws EDocumentException {
		AtomicReference<EDocumentDiagnostic> seen = new AtomicReference<>();
		EDocumentWarningHandler.confirm(with(warning -> {
			seen.set(warning);
			return Decision.CONTINUE;
		}), EXISTS);
		assertSame(EXISTS, seen.get());
	}

	@Test
	void errorsAndInfoNeverReachTheHandler() {
		EDocumentDiagnostic error = EDocumentDiagnostic.of(EDocumentError.NOT_FOUND).build();
		EDocumentDiagnostic info = EDocumentDiagnostic.of(EDocumentError.ALREADY_OPEN).build();
		assertThrows(IllegalArgumentException.class,
				() -> EDocumentWarningHandler.confirm(with(EDocumentWarningHandler.CONTINUE_ALL), error));
		assertThrows(IllegalArgumentException.class,
				() -> EDocumentWarningHandler.confirm(with(EDocumentWarningHandler.CONTINUE_ALL), info));
	}
}
