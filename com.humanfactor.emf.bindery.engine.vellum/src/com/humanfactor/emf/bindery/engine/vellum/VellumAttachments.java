/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.repository.api.BlobRef;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspaceProject;
import com.humanfactor.emf.repository.clientkit.files.Attachment;
import com.humanfactor.emf.repository.clientkit.files.FileNodeStore;
import com.humanfactor.emf.repository.security.AuthenticationException;
import com.humanfactor.emf.repository.transport.http.PayloadTooLargeException;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;

/**
 * Attachments of a Vellum document (SH-05; 02-engines.md, Vellum engine, Attachments). Content is a Vellum blob
 * named by its SHA-256 digest, and each digest the model uses is named by a {@code File} node beside the model
 * ({@link EmfWorkspaceProject#files()}), which keeps the blob through the server's blob collection.
 * <p>
 * The content lives in the project's folder of the local workspace: {@code attachments/pending} holds content the
 * server hasn't received, {@code attachments/cache} content it has. Save names each new digest with a File node and
 * needs no server; Commit and Sync upload the pending content, then commit, then move it to the cache.
 */
final class VellumAttachments extends EDocumentAttachments {

	private final VellumDocument document;
	/** New and Save On... (SPI-09): the original document's attachments, which hold the model's content. */
	private EDocumentAttachments source;

	VellumAttachments(VellumDocument document) {
		this.document = document;
	}

	void setSource(EDocumentAttachments source) {
		this.source = source;
	}

	/** @throws EDocumentException EDOC-402 if the document is read-only; EDOC-404 if the content can't be held */
	@Override
	public EDocumentAttachment create(InputStream content, String mediaType, String name) throws EDocumentException {
		if (document.isReadOnly()) {
			throw diagnostic(EDocumentError.READ_ONLY).toException();
		}
		Path temporary = null;
		try {
			Files.createDirectories(pending());
			temporary = Files.createTempFile(pending(), "created", ".tmp");
			EDocumentAttachment value;
			try (OutputStream out = Files.newOutputStream(temporary)) {
				value = copy(content, out, mediaType, name);
			}
			Files.move(temporary, pending().resolve(value.getDigest()), StandardCopyOption.REPLACE_EXISTING);
			return value;
		} catch (IOException | RuntimeException e) {
			deleteQuietly(temporary);
			throw diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED).value("name", name == null ? "" : name).cause(e)
					.toException();
		}
	}

	/**
	 * @throws EDocumentException EDOC-305 if the content is gone or its size differs from the value's; EDOC-503 if the
	 *                            session expired before the content was fetched
	 */
	@Override
	public InputStream read(EDocumentAttachment value) throws EDocumentException {
		byte[] inline = inlineContent(value);
		if (inline != null) {
			return new ByteArrayInputStream(inline);
		}
		try {
			Path file = local(value);
			if (file == null) {
				file = fetch(value);
			}
			if (file != null) {
				return Files.newInputStream(file);
			}
			if (source != null && source.contains(value)) {
				return source.read(value);
			}
		} catch (AuthenticationException e) {
			throw document.unreadable(e); // the content may well be there
		} catch (IOException | RuntimeException e) {
			throw missing(value, e);
		}
		throw missing(value, null);
	}

	@Override
	public boolean contains(EDocumentAttachment value) {
		try {
			return value != null && (inlineContent(value) != null || local(value) != null || fetch(value) != null
					|| source != null && source.contains(value));
		} catch (AuthenticationException e) {
			document.unreadable(e); // so that the next call signs in again
			return false;
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	/**
	 * Save: names each value's digest that no File node names yet with a new one, after making sure its content
	 * is at hand in the local workspace, from content created here, the value's own {@code data:} content, or the
	 * New source.
	 *
	 * @throws EDocumentException EDOC-404 if some content is not at hand; no node is added for it
	 */
	void name(EmfWorkspaceProject handle) throws EDocumentException {
		FileNodeStore files = handle.files();
		Set<String> named = new HashSet<>(files.referencedHashes());
		for (EDocumentAttachment value : valuesIn(handle.resource().getAllContents())) {
			if (!named.add(value.getDigest())) {
				continue;
			}
			try {
				if (local(value) == null) {
					hold(value);
				}
			} catch (IOException | RuntimeException e) {
				throw diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED).value("name", value.getDisplayName()).cause(e)
						.toException();
			}
			files.addFile("", value.getDigest(), value.getDigest(), value.getSize(), value.getMediaType());
		}
	}

	/** Removing unused content (FS-04): offered on an open, writable document. */
	@Override
	public boolean canRemoveUnused() {
		return document.isOpen() && !document.isReadOnly();
	}

	/**
	 * Removing unused content (FS-04, SH-05): removes the File nodes of content no value uses, drops that content
	 * from the local workspace and writes the local copy, so the next Commit sends the removal.
	 *
	 * @throws IllegalStateException if the document is closed, read-only or has unsaved changes
	 * @throws EDocumentException    EDOC-401 if the local copy cannot be written
	 */
	@Override
	public Removed removeUnused() throws EDocumentException {
		return document.removeUnused();
	}

	/** {@link #removeUnused()}: removes the nodes and local content of the digests no value uses. */
	Removed removeUnused(EmfWorkspaceProject handle) {
		Set<String> used = new HashSet<>();
		for (EDocumentAttachment value : valuesIn(handle.resource().getAllContents())) {
			used.add(value.getDigest());
		}
		FileNodeStore files = handle.files();
		Map<String, Long> removed = new LinkedHashMap<>();
		for (Attachment node : files.list("")) {
			if (!used.contains(node.blobHash())) {
				files.remove(node.id());
				removed.putIfAbsent(node.blobHash(), node.size());
			}
		}
		long bytes = 0;
		for (Map.Entry<String, Long> entry : removed.entrySet()) {
			bytes += entry.getValue();
		}
		// Content created or cached here that no value uses: dropped, uploaded or not.
		for (Path folder : new Path[] { pending(), cache() }) {
			if (!Files.isDirectory(folder)) {
				continue;
			}
			try (Stream<Path> listed = Files.list(folder)) {
				listed.filter(p -> !used.contains(p.getFileName().toString())).forEach(VellumAttachments::deleteQuietly);
			} catch (IOException e) {
				// Local content only: leaving it costs space, not correctness.
			}
		}
		return new Removed(removed.size(), bytes);
	}

	/**
	 * Commit and Sync, before committing: uploads the content the server hasn't received that a File node names.
	 * Each is streamed from its file, never held whole in memory.
	 *
	 * @throws IOException if some content can't be read; the server's other failures are thrown as they come
	 * @throws EDocumentException EDOC-404 if the server refuses content as larger than it accepts
	 */
	void upload(EmfWorkspaceProject handle, RepositoryHttpClient client) throws IOException, EDocumentException {
		Set<String> named = handle.files().referencedHashes();
		for (Path file : pendingFiles()) {
			String digest = file.getFileName().toString();
			if (!named.contains(digest)) {
				continue;
			}
			// Signs in again if the session expired. The client does so during an upload too, but then sends the
			// content again from a stream it has already read, and the upload fails.
			client.listProjects();
			BlobRef ref;
			try (InputStream in = Files.newInputStream(file)) {
				ref = client.putBlob(in);
			} catch (PayloadTooLargeException e) {
				VellumDocumentEngine engine = (VellumDocumentEngine) document.getEngine();
				throw engine.diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED, document.getURI())
						.value("name", displayName(handle, digest)).cause(e).toException();
			}
			if (!digest.equals(ref.hash())) {
				throw new IOException("the server stored the content of " + digest + " as " + ref.hash());
			}
		}
	}

	/** Commit and Sync, once committed: the server has the content uploaded, so it moves to the cache. */
	void sent(EmfWorkspaceProject handle) throws IOException {
		Set<String> named = handle.files().referencedHashes();
		for (Path file : pendingFiles()) {
			String digest = file.getFileName().toString();
			if (named.contains(digest)) {
				Files.createDirectories(cache());
				Files.move(file, cache().resolve(digest), StandardCopyOption.REPLACE_EXISTING);
			}
		}
	}

	// --- Internals ---

	/** The name of the value in {@code handle}'s model whose content is {@code digest}, for EDOC-404. */
	private static String displayName(EmfWorkspaceProject handle, String digest) {
		for (EDocumentAttachment value : valuesIn(handle.resource().getAllContents())) {
			if (value.getDigest().equals(digest)) {
				return value.getDisplayName();
			}
		}
		return digest.substring(0, 12);
	}

	private Path folder() {
		VellumDocumentEngine engine = (VellumDocumentEngine) document.getEngine();
		return engine.workspace().folder(document.address()).resolve("attachments");
	}

	private Path pending() {
		return folder().resolve("pending");
	}

	private Path cache() {
		return folder().resolve("cache");
	}

	private Set<Path> pendingFiles() throws IOException {
		Set<Path> files = new LinkedHashSet<>();
		if (!Files.isDirectory(pending())) {
			return files;
		}
		try (Stream<Path> listed = Files.list(pending())) {
			listed.filter(p -> !p.getFileName().toString().endsWith(".tmp")).forEach(files::add);
		}
		return files;
	}

	/** @return the local file holding {@code value}'s content, if its size is the value's, or null */
	private Path local(EDocumentAttachment value) throws IOException {
		for (Path folder : new Path[] { pending(), cache() }) {
			Path file = folder.resolve(value.getDigest());
			if (Files.isRegularFile(file) && Files.size(file) == value.getSize()) {
				return file;
			}
		}
		return null;
	}

	/** Copies {@code value}'s inline or New-source content into the pending folder. */
	private void hold(EDocumentAttachment value) throws IOException, EDocumentException {
		byte[] inline = inlineContent(value);
		InputStream content = inline != null ? new ByteArrayInputStream(inline)
				: source != null && source.contains(value) ? source.read(value) : null;
		if (content == null) {
			throw new IOException("the content of " + value.getDisplayName() + " is not at hand");
		}
		Files.createDirectories(pending());
		Path temporary = Files.createTempFile(pending(), "held", ".tmp");
		try (InputStream in = content) {
			Files.copy(in, temporary, StandardCopyOption.REPLACE_EXISTING);
			Files.move(temporary, pending().resolve(value.getDigest()), StandardCopyOption.REPLACE_EXISTING);
		} finally {
			deleteQuietly(temporary);
		}
	}

	/**
	 * Fetches {@code value}'s content from the server into the cache; null if the server can't be asked.
	 *
	 * @throws AuthenticationException if the session expired
	 */
	private Path fetch(EDocumentAttachment value) throws IOException {
		RepositoryHttpClient client = document.client();
		if (client == null) {
			return null;
		}
		Files.createDirectories(cache());
		Path temporary = Files.createTempFile(cache(), "fetched", ".tmp");
		try {
			try (OutputStream out = Files.newOutputStream(temporary)) {
				client.getBlob(new BlobRef(value.getDigest()), out);
			}
			if (Files.size(temporary) != value.getSize()) {
				return null;
			}
			Path file = cache().resolve(value.getDigest());
			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
			return file;
		} catch (AuthenticationException e) {
			throw e;
		} catch (RuntimeException e) {
			return null;
		} finally {
			deleteQuietly(temporary);
		}
	}

	private EDocumentException missing(EDocumentAttachment value, Exception cause) {
		EDocumentDiagnostic.Builder builder = diagnostic(EDocumentError.MISSING_ATTACHMENT).value("name",
				value.getDisplayName());
		if (cause != null) {
			builder.cause(cause);
		}
		return builder.toException();
	}

	private EDocumentDiagnostic.Builder diagnostic(EDocumentError error) {
		return ((VellumDocumentEngine) document.getEngine()).diagnostic(error, document.getURI());
	}

	private static void deleteQuietly(Path file) {
		if (file != null) {
			try {
				Files.deleteIfExists(file);
			} catch (IOException e) {
				// best effort
			}
		}
	}
}
