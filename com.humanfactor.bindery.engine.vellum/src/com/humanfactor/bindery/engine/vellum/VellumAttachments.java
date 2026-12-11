/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.bindery.engine.vellum;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import com.humanfactor.bindery.core.EDocumentAttachment;
import com.humanfactor.bindery.core.EDocumentAttachments;
import com.humanfactor.bindery.core.EDocumentError;
import com.humanfactor.bindery.core.EDocumentException;

/**
 * Attachments of a Vellum document (SH-05). Storing content as Vellum blobs (02-engines.md, Vellum engine,
 * Attachments) is not built yet: values whose content is inline in their reference text read as usual, and storing
 * new content fails with EDOC-404.
 */
final class VellumAttachments extends EDocumentAttachments {

	private final VellumDocument document;

	VellumAttachments(VellumDocument document) {
		this.document = document;
	}

	/** @throws EDocumentException EDOC-404: storing attachment content is not built yet */
	@Override
	public EDocumentAttachment create(InputStream content, String mediaType, String name) throws EDocumentException {
		throw diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED).value("name", name == null ? "" : name).toException();
	}

	/** @throws EDocumentException EDOC-305 unless the value's content is inline */
	@Override
	public InputStream read(EDocumentAttachment value) throws EDocumentException {
		byte[] inline = inlineContent(value);
		if (inline == null) {
			throw diagnostic(EDocumentError.MISSING_ATTACHMENT).value("name", value.getDisplayName()).toException();
		}
		return new ByteArrayInputStream(inline);
	}

	@Override
	public boolean contains(EDocumentAttachment value) {
		return value != null && inlineContent(value) != null;
	}

	private com.humanfactor.bindery.core.EDocumentDiagnostic.Builder diagnostic(EDocumentError error) {
		return ((VellumDocumentEngine) document.getEngine()).diagnostic(error, document.getURI());
	}
}
