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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.BasicDiagnostic;
import org.eclipse.emf.common.util.Diagnostic;
import org.eclipse.emf.common.util.URI;

/**
 * A persistence failure as every engine reports it (SPI-07): its catalog code, severity, document
 * URI, engine, message, cause and recovery, wrapped in an EMF {@link Diagnostic}.
 * <p>
 * The diagnostic's {@linkplain #getSource() source} is {@value #SOURCE} and its {@linkplain #getCode()
 * code} is the catalog number, such as 101 for EDOC-101. The message names the document by its display
 * name; the full URI and the cause are kept for Details and never put in the message (03-errors.md,
 * Message voice rules 2 and 4).
 */
public final class EDocumentDiagnostic extends BasicDiagnostic {

	/** The {@link Diagnostic#getSource() source} of every Bindery diagnostic. */
	public static final String SOURCE = "com.humanfactor.emf.bindery.core";

	private final EDocumentError error;
	private final URI uri;
	private final String engineId;
	private final Throwable cause;
	private final String recovery;
	private final Map<String, Object> values;

	private EDocumentDiagnostic(Builder builder, Map<String, Object> values) {
		super(toDiagnosticSeverity(builder.error.getSeverity()), SOURCE, builder.error.getNumber(),
				EDocumentMessages.message(builder.error, values), data(builder));
		this.error = builder.error;
		this.uri = builder.uri;
		this.engineId = builder.engineId;
		this.cause = builder.cause;
		this.recovery = EDocumentMessages.recovery(builder.error, values);
		this.values = Collections.unmodifiableMap(values);
	}

	/** Starts a diagnostic for {@code error}. */
	public static Builder of(EDocumentError error) {
		return new Builder(error);
	}

	public EDocumentError getError() {
		return error;
	}

	/** @return the full URI of the document, for Details; {@code null} if the error concerns no document */
	public URI getURI() {
		return uri;
	}

	/** @return the short ID of the engine that reported the error, such as {@code xmi}; may be {@code null} */
	public String getEngineId() {
		return engineId;
	}

	/** @return the engine's own exception, for Details; {@code null} if there is none */
	@Override
	public Throwable getException() {
		return cause;
	}

	/** @return the recovery on offer, with its placeholders filled, such as "Choose another document" */
	public String getRecovery() {
		return recovery;
	}

	/** @return the values that filled the message and recovery placeholders */
	public Map<String, Object> getValues() {
		return values;
	}

	/** Maps a catalog severity to the matching {@link Diagnostic} severity. */
	public static int toDiagnosticSeverity(EDocumentError.Severity severity) {
		return switch (severity) {
			case ERROR -> Diagnostic.ERROR;
			case WARNING -> Diagnostic.WARNING;
			case INFO -> Diagnostic.INFO;
		};
	}

	private static Object[] data(Builder builder) {
		// EMF convention: a Throwable, if any, comes first in the data.
		List<Object> data = new ArrayList<>();
		if (builder.cause != null) {
			data.add(builder.cause);
		}
		data.add(builder.error);
		if (builder.uri != null) {
			data.add(builder.uri);
		}
		return data.toArray();
	}

	/** Collects the parts of an {@link EDocumentDiagnostic}. */
	public static final class Builder {

		private final EDocumentError error;
		private URI uri;
		private String displayName;
		private String engineId;
		private Throwable cause;
		private final Map<String, Object> values = new LinkedHashMap<>();

		private Builder(EDocumentError error) {
			if (error == null) {
				throw new IllegalArgumentException("error is null");
			}
			this.error = error;
		}

		/**
		 * Sets the document. Its display name fills {@code {uri}}; if {@code displayName} is
		 * {@code null}, {@link EDocumentNames#displayName(URI)} derives one.
		 */
		public Builder document(URI uri, String displayName) {
			this.uri = uri;
			this.displayName = displayName;
			return this;
		}

		/** Sets the document and derives its display name from the URI. */
		public Builder document(URI uri) {
			return document(uri, null);
		}

		/** Sets the short ID of the reporting engine, such as {@code cdo}. */
		public Builder engine(String engineId) {
			this.engineId = engineId;
			return this;
		}

		/** Sets a placeholder value, such as {@code value("server", "models.example.com")}. */
		public Builder value(String name, Object value) {
			values.put(name, value);
			return this;
		}

		/** Sets the engine's own exception, which travels as the cause and never as the message. */
		public Builder cause(Throwable cause) {
			this.cause = cause;
			return this;
		}

		public EDocumentDiagnostic build() {
			Map<String, Object> filled = new LinkedHashMap<>(values);
			if (uri != null && !filled.containsKey("uri")) {
				filled.put("uri", displayName != null ? displayName : EDocumentNames.displayName(uri));
			}
			return new EDocumentDiagnostic(this, filled);
		}

		/** @return an exception carrying the built diagnostic */
		public EDocumentException toException() {
			return new EDocumentException(build());
		}
	}
}
