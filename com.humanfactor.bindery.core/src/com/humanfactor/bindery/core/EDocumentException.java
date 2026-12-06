package com.humanfactor.bindery.core;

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
