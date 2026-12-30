/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;

/** Reads the attachment content in the folder of an XMI document that isn't open (FS-04), for copying it (DIR-05). */
final class XmiStoredAttachments extends EDocumentAttachments {

	private final XmiDocumentEngine engine;
	private final URI document;

	XmiStoredAttachments(XmiDocumentEngine engine, URI document) {
		this.engine = engine;
		this.document = document;
	}

	@Override
	public EDocumentAttachment create(InputStream content, String mediaType, String name) {
		throw new UnsupportedOperationException("This only reads content");
	}

	@Override
	public InputStream read(EDocumentAttachment value) throws EDocumentException {
		Path file = find(value);
		try {
			if (file != null) {
				return Files.newInputStream(file);
			}
		} catch (IOException e) {
			throw missing(value, e);
		}
		throw missing(value, null);
	}

	@Override
	public boolean contains(EDocumentAttachment value) {
		return find(value) != null;
	}

	private Path find(EDocumentAttachment value) {
		Path folder = XmiDocumentEngine.path(XmiAttachments.folderFor(document));
		Path file = folder == null ? null : folder.resolve(value.getDigest());
		return XmiAttachments.hasSize(file, value) ? file : null;
	}

	private EDocumentException missing(EDocumentAttachment value, Exception cause) {
		return engine.diagnostic(EDocumentError.MISSING_ATTACHMENT, document).value("name", value.getDisplayName())
				.cause(cause).toException();
	}
}
