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

import java.util.Objects;

import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IPersistableElement;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentNames;

/**
 * The input of an {@link EDocumentEditor} (01-base-spi.md, Editors): a document's URI on any engine, and
 * the document if it is already open, such as after Open From.... Two inputs are equal when their URIs
 * are, so the workbench reuses an editor that already shows the document.
 */
public class EDocumentEditorInput implements IEditorInput {

	private final URI uri;
	private final EDocument document;

	/** An input for the open {@code document}. */
	public EDocumentEditorInput(EDocument document) {
		this.uri = document.getURI();
		this.document = document;
	}

	/** An input for the document at {@code uri}, which the editor opens. */
	public EDocumentEditorInput(URI uri) {
		this.uri = Objects.requireNonNull(uri, "uri");
		this.document = null;
	}

	/** @return the document's URI */
	public URI getURI() {
		return uri;
	}

	/** @return the open document this input was made for, or {@code null} if the editor opens it */
	public EDocument getDocument() {
		return document;
	}

	@Override
	public boolean exists() {
		return document != null && document.isOpen();
	}

	@Override
	public ImageDescriptor getImageDescriptor() {
		// The engine's icon (04-icons.md, Engine icons); the editor tab shows the editor's own image.
		if (document != null) {
			return EDocumentImages.getDefault().getEngineImage(document);
		}
		return EDocumentEngines.getDefault().findEngine(uri.scheme())
				.map(engine -> EDocumentImages.getDefault().getEngineImage(engine.getId()))
				.orElseGet(() -> EDocumentImages.getDefault().get(EDocumentImages.PRODUCT));
	}

	@Override
	public String getName() {
		return document != null ? document.getDisplayName() : EDocumentNames.displayName(uri);
	}

	@Override
	public IPersistableElement getPersistable() {
		return null;
	}

	@Override
	public String getToolTipText() {
		return uri.toString();
	}

	@Override
	public <T> T getAdapter(Class<T> adapter) {
		if (adapter == EDocument.class && document != null) {
			return adapter.cast(document);
		}
		return null;
	}

	@Override
	public boolean equals(Object obj) {
		return obj instanceof EDocumentEditorInput other && uri.equals(other.uri);
	}

	@Override
	public int hashCode() {
		return uri.hashCode();
	}
}
