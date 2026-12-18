/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui;

import java.util.List;

import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngine;

/**
 * Chooses where a document is created, opened or saved, for {@link EDocumentActions} (01-base-spi.md,
 * Prompts). The Eclipse version browses the engines' namespaces (SPI-01); tests and headless code give a
 * fixed answer.
 */
@FunctionalInterface
public interface EDocumentLocationChooser {

	/** The action a location is chosen for. */
	enum Purpose {
		/** New (SPI-03): a URI where no document is yet. */
		NEW,
		/** Open (SPI-03). */
		OPEN,
		/** Save As... (SPI-03): a URI on the document's own engine. */
		SAVE_AS,
		/** Save On... (SPI-09): a URI on another engine. */
		SAVE_ON,
		/** Open From... (SPI-10): a URI on any configured engine. */
		OPEN_FROM
	}

	/**
	 * What to choose.
	 *
	 * @param purpose  the action
	 * @param document the document being saved, or {@code null} for New, Open and Open From...
	 * @param engines  the engines whose URIs are acceptable, in the order to offer them
	 */
	record Request(Purpose purpose, EDocument document, List<EDocumentEngine> engines) {

		public Request {
			engines = List.copyOf(engines);
		}
	}

	/** @return the chosen URI, or {@code null} if the user cancelled */
	URI choose(Request request);
}
