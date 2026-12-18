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

import com.humanfactor.emf.bindery.core.EDocument;

/**
 * An editor of a Bindery document (01-base-spi.md, Editors). Generated editors implement it, so the
 * Save On... and Open From... commands work with them: Save On... finds the document with
 * {@link #getDocument()}, and the editor goes on with the new document through {@link #setDocument}.
 */
public interface EDocumentEditor {

	/** @return the document the editor shows */
	EDocument getDocument();

	/**
	 * The editor goes on with {@code document} in place of the one it showed, which Save On... (SPI-09) has
	 * closed: it shows the new document's model, editing domain and name.
	 */
	void setDocument(EDocument document);
}
