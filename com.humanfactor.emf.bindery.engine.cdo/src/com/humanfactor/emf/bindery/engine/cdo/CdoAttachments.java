/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.emf.cdo.common.lob.CDOBlob;
import org.eclipse.emf.cdo.eresource.CDOBinaryResource;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.view.CDOView;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;

/**
 * A CDO document's attachments (SH-05; 02-engines.md, CDO engine): each value's content is a CDO binary resource
 * named by its SHA-256 digest in the repository's reserved folder {@value #FOLDER}. Content created since the last
 * Save waits in a temporary folder, and Save adds the binary resources the repository doesn't have to the commit.
 */
final class CdoAttachments extends EDocumentAttachments {

	/** The reserved folder, which the namespace hides. */
	static final String FOLDER = "/.bindery/attachments";

	private final CdoDocument document;
	private final CdoDocumentEngine engine;
	/** Content created since the last Save, one file per digest; {@code null} until there is some. */
	private Path pending;
	/** Whether {@link #pending} goes with the document; otherwise it is the recovery file's (EDOC-409). */
	private boolean temporary;
	/** The digests the last commit stored, whose pending copies it drops. */
	private final Set<String> storing = new HashSet<>();
	/** New and Save On... (SPI-09): the original document's attachments, which hold the model's content. */
	private EDocumentAttachments source;

	CdoAttachments(CdoDocument document, CdoDocumentEngine engine) {
		this.document = document;
		this.engine = engine;
	}

	void setSource(EDocumentAttachments source) {
		this.source = source;
	}

	/**
	 * @throws EDocumentException EDOC-402 if the document is read-only; EDOC-404 if the content can't be held
	 */
	@Override
	public EDocumentAttachment create(InputStream content, String mediaType, String name) throws EDocumentException {
		if (document.isReadOnly()) {
			throw engine.diagnostic(EDocumentError.READ_ONLY, document.getURI()).toException();
		}
		Path temporary = null;
		try {
			temporary = Files.createTempFile(pendingFolder(), "created", ".tmp");
			EDocumentAttachment value;
			try (OutputStream out = Files.newOutputStream(temporary)) {
				value = copy(content, out, mediaType, name);
			}
			Files.move(temporary, pending.resolve(value.getDigest()), StandardCopyOption.REPLACE_EXISTING);
			return value;
		} catch (IOException e) {
			deleteQuietly(temporary);
			throw engine.diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED, document.getURI())
					.value("name", name == null ? "" : name).cause(e).toException();
		}
	}

	/** @throws EDocumentException EDOC-305 if the content is gone or its size differs from the value's */
	@Override
	public InputStream read(EDocumentAttachment value) throws EDocumentException {
		byte[] inline = inlineContent(value);
		if (inline != null) {
			return new ByteArrayInputStream(inline);
		}
		try {
			Path file = pendingFile(value);
			if (file != null) {
				return Files.newInputStream(file);
			}
			CDOBlob blob = blob(document.view(), value);
			if (blob != null) {
				return blob.getContents();
			}
		} catch (IOException | RuntimeException e) {
			throw missing(value, e);
		}
		throw missing(value, null);
	}

	@Override
	public boolean contains(EDocumentAttachment value) {
		try {
			return inlineContent(value) != null || pendingFile(value) != null || blob(document.view(), value) != null;
		} catch (RuntimeException e) {
			return false;
		}
	}

	/**
	 * Save: adds to {@code transaction} a binary resource for each value whose content the repository doesn't
	 * have, from content created here, the value's own {@code data:} content, or the New source.
	 *
	 * @return the binary resources added, which the caller takes out again if the commit fails
	 * @throws EDocumentException EDOC-404 if some content is not at hand; nothing is then added
	 */
	List<CDOResourceNode> store(Collection<EDocumentAttachment> values, CDOTransaction transaction)
			throws EDocumentException {
		List<CDOResourceNode> added = new ArrayList<>();
		storing.clear();
		try {
			for (EDocumentAttachment value : values) {
				String path = path(value);
				if (CdoDocument.node(transaction, path) != null) {
					continue;
				}
				try (InputStream content = content(value)) {
					if (content == null) {
						throw engine.diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED, document.getURI())
								.value("name", value.getDisplayName()).toException();
					}
					CDOBinaryResource resource = transaction.createBinaryResource(path);
					added.add(resource);
					resource.setContents(new CDOBlob(content));
					storing.add(value.getDigest());
				} catch (IOException e) {
					throw engine.diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED, document.getURI())
							.value("name", value.getDisplayName()).cause(e).toException();
				}
			}
		} catch (EDocumentException | RuntimeException e) {
			for (CDOResourceNode node : added) {
				org.eclipse.emf.ecore.util.EcoreUtil.remove(node);
			}
			storing.clear();
			throw e;
		}
		return added;
	}

	/** The commit stored the content: its pending copies are no longer needed. */
	void saved() {
		if (pending != null) {
			for (String digest : storing) {
				deleteQuietly(pending.resolve(digest));
			}
		}
		storing.clear();
	}

	void dispose() {
		if (pending != null && temporary) {
			try (Stream<Path> files = Files.walk(pending)) {
				for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(file);
				}
			} catch (IOException e) {
				// Best effort: temporary files.
			}
		}
		pending = null;
	}

	private InputStream content(EDocumentAttachment value) throws IOException, EDocumentException {
		byte[] inline = inlineContent(value);
		if (inline != null) {
			return new ByteArrayInputStream(inline);
		}
		Path file = pendingFile(value);
		if (file != null) {
			return Files.newInputStream(file);
		}
		if (source != null && source != this && source.contains(value)) {
			return source.read(value);
		}
		return null;
	}

	static String path(EDocumentAttachment value) {
		return FOLDER + "/" + value.getDigest();
	}

	/** @return the stored content of {@code value} in {@code view}, or {@code null} if it is not there in full */
	private static CDOBlob blob(CDOView view, EDocumentAttachment value) {
		if (CdoDocument.node(view, path(value)) instanceof CDOBinaryResource resource) {
			CDOBlob blob = resource.getContents();
			return blob != null && blob.getSize() == value.getSize() ? blob : null;
		}
		return null;
	}

	private Path pendingFile(EDocumentAttachment value) {
		if (pending == null) {
			return null;
		}
		Path file = pending.resolve(value.getDigest());
		try {
			return Files.isRegularFile(file) && Files.size(file) == value.getSize() ? file : null;
		} catch (IOException e) {
			return null;
		}
	}

	private Path pendingFolder() throws IOException {
		if (pending == null) {
			pending = document.recoveryAttachments();
			temporary = pending == null;
			if (temporary) {
				pending = Files.createTempDirectory("bindery-cdo-attachments");
			}
		}
		return pending;
	}

	/** The content of restored edits is in {@code folder} (EDOC-409). */
	void restored(Path folder) {
		pending = folder;
		temporary = false;
	}

	private EDocumentException missing(EDocumentAttachment value, Throwable cause) {
		var builder = engine.diagnostic(EDocumentError.MISSING_ATTACHMENT, document.getURI()).value("name",
				value.getDisplayName());
		return (cause == null ? builder : builder.cause(cause)).toException();
	}

	private static void deleteQuietly(Path file) {
		if (file != null) {
			try {
				Files.deleteIfExists(file);
			} catch (IOException e) {
				// Best effort: a temporary file.
			}
		}
	}
}
