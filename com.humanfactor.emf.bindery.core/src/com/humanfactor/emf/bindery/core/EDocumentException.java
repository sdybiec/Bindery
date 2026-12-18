/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core;

/**
 * Thrown when a persistence action fails (SPI-07). It carries an {@link EDocumentDiagnostic} with the
 * catalog code; the engine's own exception, if any, is the cause.
 */
public class EDocumentException extends Exception {

	private static final long serialVersionUID = 1L;

	private final EDocumentDiagnostic diagnostic;

	public EDocumentException(EDocumentDiagnostic diagnostic) {
		super(diagnostic.getMessage(), diagnostic.getException());
		this.diagnostic = diagnostic;
	}

	public EDocumentDiagnostic getDiagnostic() {
		return diagnostic;
	}

	public EDocumentError getError() {
		return diagnostic.getError();
	}
}
