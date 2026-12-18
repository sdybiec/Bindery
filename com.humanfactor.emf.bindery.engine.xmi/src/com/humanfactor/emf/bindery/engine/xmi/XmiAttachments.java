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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;

/**
 * An XMI document's attachments (FS-04, XMI storage). Content is kept in the folder beside the document,
 * {@code Orders.library.attachments/}, one file per digest, named by the digest. Content created since the
 * last Save is held in a temporary folder of this document's until Save writes it to that folder.
 */
final class XmiAttachments extends EDocumentAttachments {

	static final String FOLDER_SUFFIX = ".attachments";
	private static final String TEMPORARY_SUFFIX = ".tmp";

	private final XmiDocument document;
	private final XmiDocumentEngine engine;
	/** Content created or carried in since the last Save, one file per digest; created when first needed. */
	private Path pending;
	/** The digests the Save in progress wrote, whose pending copies it drops once it is done. */
	private final Set<String> storedBySave = new HashSet<>();

	XmiAttachments(XmiDocument document, XmiDocumentEngine engine) {
		this.document = document;
		this.engine = engine;
	}

	/** @return the folder that holds the attachments of the document at {@code document} */
	static URI folderFor(URI document) {
		return document.trimSegments(1).appendSegment(URI.decode(document.lastSegment()) + FOLDER_SUFFIX);
	}

	/** @return whether a folder of this name holds a document's attachments, which the namespace hides */
	static boolean isFolderName(String name) {
		return name.length() > FOLDER_SUFFIX.length() && name.endsWith(FOLDER_SUFFIX);
	}

	// --- API ---

	@Override
	public EDocumentAttachment create(InputStream content, String mediaType, String name) throws EDocumentException {
		document.checkOpen();
		if (document.isReadOnly()) {
			throw engine.diagnostic(EDocumentError.READ_ONLY, document.getURI()).toException();
		}
		Path temporary = null;
		try {
			temporary = Files.createTempFile(pendingFolder(), "created", TEMPORARY_SUFFIX);
			EDocumentAttachment value;
			try (OutputStream out = Files.newOutputStream(temporary)) {
				value = copy(content, out, mediaType, name);
			}
			Files.move(temporary, pendingFolder().resolve(value.getDigest()), StandardCopyOption.REPLACE_EXISTING);
			return value;
		} catch (IOException e) {
			deleteQuietly(temporary);
			throw notSaved(name != null ? name : "content", document.getURI(), e);
		} catch (RuntimeException e) {
			deleteQuietly(temporary);
			throw e;
		}
	}

	@Override
	public InputStream read(EDocumentAttachment value) throws EDocumentException {
		document.checkOpen();
		try {
			Path file = find(value);
			if (file != null) {
				return Files.newInputStream(file);
			}
		} catch (IOException e) {
			throw missing(value, e);
		}
		byte[] inline = inlineContent(value);
		if (inline != null) {
			return new ByteArrayInputStream(inline);
		}
		throw missing(value, null);
	}

	@Override
	public boolean contains(EDocumentAttachment value) {
		return find(value) != null || inlineContent(value) != null;
	}

	/** @return the file that holds {@code value}'s content, pending or in the document's folder, or {@code null} */
	private Path find(EDocumentAttachment value) {
		if (pending != null) {
			Path file = pending.resolve(value.getDigest());
			if (hasSize(file, value)) {
				return file;
			}
		}
		for (URI owner : document.attachmentOwners()) {
			Path folder = XmiDocumentEngine.path(folderFor(owner));
			if (folder != null) {
				Path file = folder.resolve(value.getDigest());
				if (hasSize(file, value)) {
					return file;
				}
			}
		}
		return null;
	}

	private static boolean hasSize(Path file, EDocumentAttachment value) {
		try {
			return file != null && Files.isRegularFile(file) && Files.size(file) == value.getSize();
		} catch (IOException e) {
			return false;
		}
	}

	// --- For the document ---

	/** @return the attachment values in the resources' own objects (FS-04) */
	static Set<EDocumentAttachment> valuesIn(Collection<Resource> resources) {
		Set<EDocumentAttachment> values = new LinkedHashSet<>();
		for (Resource resource : resources) {
			values.addAll(EDocumentAttachments.valuesIn(EcoreUtil.<EObject> getAllProperContents(resource, false)));
		}
		return values;
	}

	/** @return whether a value carries its content because it was read in the {@code data:} form */
	static boolean anyInline(Collection<EDocumentAttachment> values) {
		for (EDocumentAttachment value : values) {
			if (inlineContent(value) != null) {
				return true;
			}
		}
		return false;
	}

	/** @return the attachment values in {@code root} and everything it contains (FS-04) */
	static Set<EDocumentAttachment> valuesIn(EObject root) {
		Set<EDocumentAttachment> values = new LinkedHashSet<>(
				EDocumentAttachments.valuesIn(List.of(root).iterator()));
		values.addAll(EDocumentAttachments.valuesIn(root.eAllContents()));
		return values;
	}

	/**
	 * Save, before the model is written (FS-04, XMI storage): writes the content of {@code values} that the
	 * folder of {@code documentUri} lacks, each to a temporary file renamed to its digest once complete.
	 *
	 * @throws EDocumentException EDOC-404 if content is not at hand or cannot be written
	 */
	void store(Collection<EDocumentAttachment> values, URI documentUri) throws EDocumentException {
		if (values.isEmpty()) {
			return;
		}
		Path folder = XmiDocumentEngine.path(folderFor(documentUri));
		for (EDocumentAttachment value : values) {
			if (folder == null) {
				throw notSaved(value.getDisplayName(), documentUri, null);
			}
			Path target = folder.resolve(value.getDigest());
			if (hasSize(target, value)) {
				continue;
			}
			Path source = pending == null ? null : pending.resolve(value.getDigest());
			byte[] inline = inlineContent(value);
			if (!hasSize(source, value) && inline == null) {
				// Content no Save or create gave this document, such as a value copied from another.
				throw notSaved(value.getDisplayName(), documentUri, null);
			}
			Path temporary = null;
			try {
				Files.createDirectories(folder);
				temporary = Files.createTempFile(folder, value.getDigest(), TEMPORARY_SUFFIX);
				if (inline != null && !hasSize(source, value)) {
					Files.write(temporary, inline);
				} else {
					Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING);
				}
				move(temporary, target);
			} catch (IOException e) {
				deleteQuietly(temporary);
				throw notSaved(value.getDisplayName(), documentUri, e);
			}
			storedBySave.add(value.getDigest());
		}
	}

	private static void move(Path temporary, Path target) throws IOException {
		try {
			Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	/** A Save begins: {@link #saved} then drops only the pending content this Save stores. */
	void beginStore() {
		storedBySave.clear();
	}

	/** Save is done: content it stored in the folder is no longer held apart. */
	void saved() {
		if (pending != null) {
			for (String digest : storedBySave) {
				deleteQuietly(pending.resolve(digest));
			}
		}
		storedBySave.clear();
	}

	/**
	 * Holds the content of every value that this document does not hold apart already, reading it from
	 * {@code source}: for New with {@link EDocumentAttachments#OPTION_CONTENT_SOURCE} (Save On..., SPI-09), and
	 * before writing values in the {@code data:} form (FS-04, Export).
	 *
	 * @param documentUri the document EDOC-404 names
	 * @throws EDocumentException EDOC-404 if content cannot be read from {@code source} or held
	 */
	void hold(Collection<EDocumentAttachment> values, EDocumentAttachments source, URI documentUri)
			throws EDocumentException {
		storedBySave.clear();
		for (EDocumentAttachment value : values) {
			if (inlineContent(value) != null || pending != null && hasSize(pending.resolve(value.getDigest()), value)) {
				continue;
			}
			Path temporary = null;
			try (InputStream in = source.read(value)) {
				temporary = Files.createTempFile(pendingFolder(), "held", TEMPORARY_SUFFIX);
				EDocumentAttachment read;
				try (OutputStream out = Files.newOutputStream(temporary)) {
					read = copy(in, out, value.getMediaType(), null);
				}
				if (!read.getDigest().equals(value.getDigest()) || read.getSize() != value.getSize()) {
					throw new IOException("The content of " + value + " does not match its digest");
				}
				Files.move(temporary, pendingFolder().resolve(value.getDigest()), StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException | EDocumentException e) {
				deleteQuietly(temporary);
				throw notSaved(value.getDisplayName(), documentUri, e);
			}
		}
	}

	/** @return {@code value}'s content, which {@link #hold} made sure of, for the {@code data:} form */
	byte[] contentForExport(EDocumentAttachment value) {
		byte[] inline = inlineContent(value);
		if (inline != null) {
			return inline;
		}
		try (InputStream in = read(value)) {
			return in.readAllBytes();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		} catch (EDocumentException e) {
			throw new IllegalStateException(e.getMessage(), e);
		}
	}

	/**
	 * Save As... (FS-04): copies the content in the folder of {@code from}, as last saved, to the folder of
	 * {@code to}, leaving files the target already has.
	 *
	 * @return whether the target folder was created, so a failed Save As... can remove it
	 * @throws IOException if copying failed
	 */
	boolean copyFolder(URI from, URI to) throws IOException {
		Path source = XmiDocumentEngine.path(folderFor(from));
		Path target = XmiDocumentEngine.path(folderFor(to));
		if (source == null || target == null || !Files.isDirectory(source) || source.equals(target)) {
			return false;
		}
		boolean created = !Files.exists(target);
		Files.createDirectories(target);
		try (DirectoryStream<Path> files = Files.newDirectoryStream(source)) {
			for (Path file : files) {
				String name = file.getFileName().toString();
				Path copy = target.resolve(name);
				if (name.endsWith(TEMPORARY_SUFFIX) || !Files.isRegularFile(file) || Files.exists(copy)) {
					continue;
				}
				Path temporary = Files.createTempFile(target, name, TEMPORARY_SUFFIX);
				try {
					Files.copy(file, temporary, StandardCopyOption.REPLACE_EXISTING);
					move(temporary, copy);
				} finally {
					deleteQuietly(temporary);
				}
			}
		}
		return created;
	}

	/** Close: drops the content held apart. */
	void dispose() {
		if (pending != null) {
			engine.deleteFolderQuietly(URI.createFileURI(pending.toString()));
			pending = null;
		}
		storedBySave.clear();
	}

	private Path pendingFolder() throws IOException {
		if (pending == null) {
			pending = Files.createTempDirectory("bindery-attachments");
		}
		return pending;
	}

	private EDocumentException missing(EDocumentAttachment value, Exception cause) {
		return engine.diagnostic(EDocumentError.MISSING_ATTACHMENT, document.getURI())
				.value("name", value.getDisplayName()).cause(cause).toException();
	}

	private EDocumentException notSaved(String name, URI documentUri, Exception cause) {
		return engine.diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED, documentUri).value("name", name).cause(cause)
				.toException();
	}

	private static void deleteQuietly(Path file) {
		if (file != null) {
			try {
				Files.deleteIfExists(file);
			} catch (IOException e) {
				// A temporary file: nothing refers to it.
			}
		}
	}
}
