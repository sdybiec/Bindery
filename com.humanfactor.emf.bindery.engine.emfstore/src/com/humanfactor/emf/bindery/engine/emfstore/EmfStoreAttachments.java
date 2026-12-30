/*
 * Copyright (c) 2026 Bindery contributors.
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.eclipse.emf.common.util.TreeIterator;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.emfstore.client.ESAttachments;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.exceptions.ESServerMaintenanceException;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;

/**
 * Attachments (SH-05) through EMFStore's file transfer: content is a file of the project named by its SHA-256 digest
 * (02-engines.md, EMFStore engine, Attachments). Content created since the last Save waits in a pending folder of the
 * engine's workspace; Save hands each digest the model uses to EMFStore, which caches it with the project and queues
 * it for upload; Commit, Sync and Share upload the queue before they commit. Reading content that isn't local
 * downloads it into EMFStore's cache.
 */
final class EmfStoreAttachments extends EDocumentAttachments {

	private final EmfStoreDocumentEngine engine;
	private final Supplier<ESLocalProject> project;
	private final Supplier<URI> uri;
	private final Supplier<Boolean> readOnly;
	/** Names this document's own folder for content it hasn't saved. */
	private final String own = UUID.randomUUID().toString();
	/** New, Save As... and Save On... (SPI-09): the attachments that hold the content of the model's values. */
	private EDocumentAttachments source;

	EmfStoreAttachments(EmfStoreDocumentEngine engine, Supplier<ESLocalProject> project, Supplier<URI> uri,
			Supplier<Boolean> readOnly) {
		this.engine = engine;
		this.project = project;
		this.uri = uri;
		this.readOnly = readOnly;
	}

	void setSource(EDocumentAttachments source) {
		this.source = source;
	}

	/** @throws EDocumentException EDOC-402 if the document is read-only; EDOC-404 if the content can't be held */
	@Override
	public EDocumentAttachment create(InputStream content, String mediaType, String name) throws EDocumentException {
		if (readOnly.get()) {
			try {
				content.close();
			} catch (IOException e) {
				// nothing was read
			}
			throw engine.diagnostic(EDocumentError.READ_ONLY, uri.get()).toException();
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
			throw engine.diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED, uri.get())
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
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	/**
	 * Save, New and Save As...: hands EMFStore the content of each value in {@code root}'s tree that its cache
	 * doesn't hold yet, from content created here, the value's own {@code data:} content, or the source, so EMFStore
	 * caches it with the project and queues it for upload.
	 *
	 * @throws EDocumentException EDOC-404 if some content isn't at hand; the model isn't saved then
	 */
	void store(EObject root) throws EDocumentException {
		if (root == null) {
			return;
		}
		List<EObject> objects = new ArrayList<>();
		objects.add(root);
		for (TreeIterator<EObject> all = root.eAllContents(); all.hasNext();) {
			objects.add(all.next());
		}
		ESAttachments files = files();
		for (EDocumentAttachment value : valuesIn(objects.iterator())) {
			String id = value.getDigest();
			if (files.isLocal(id) || files.getPendingUploads().contains(id)) {
				continue;
			}
			try {
				Path file = pendingFile(value);
				if (file == null) {
					file = hold(value);
				}
				files.add(id, file.toFile());
				Files.deleteIfExists(file);
			} catch (IOException | ESException | RuntimeException | EDocumentException e) {
				throw engine.diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED, uri.get())
						.value("name", value.getDisplayName()).cause(e).toException();
			}
		}
	}

	/**
	 * Commit, Sync and Share, before they commit: uploads the content EMFStore has queued. Content that didn't upload
	 * fails the action, and nothing is committed.
	 *
	 * @throws EDocumentException EDOC-604 if the server is in maintenance; EDOC-404 naming the first content that
	 *                            didn't upload otherwise
	 */
	void upload() throws EDocumentException {
		ESAttachments files = files();
		try {
			files.upload(null);
		} catch (ESException | RuntimeException e) {
			List<String> pending = files.getPendingUploads();
			throw notUploaded(pending.isEmpty() ? "" : pending.get(0), e);
		}
	}

	private EDocumentException notUploaded(String id, Exception cause) {
		for (Throwable t = cause; t != null; t = t.getCause()) {
			if (t instanceof ESServerMaintenanceException) {
				return engine.failure(cause, EmfStoreAddress.parse(uri.get()), EDocumentError.ATTACHMENT_NOT_SAVED, "write");
			}
		}
		return engine.diagnostic(EDocumentError.ATTACHMENT_NOT_SAVED, uri.get()).value("name", id)
				.cause(cause).toException();
	}

	/** Discard and Close: content created since the last Save is dropped with the changes. */
	void forgetPending() {
		try {
			if (Files.isDirectory(pending())) {
				try (var listed = Files.list(pending())) {
					listed.forEach(EmfStoreAttachments::deleteQuietly);
				}
				deleteQuietly(pending());
			}
		} catch (IOException | RuntimeException e) {
			// leftovers are replaced by the next content with the same digest
		}
	}

	// --- Internals ---

	private ESAttachments files() {
		return project.get().getAttachments();
	}

	private Path pending() {
		return pending(project.get()).resolve(own);
	}

	private static Path pending(ESLocalProject project) {
		return EmfStoreDocumentEngine.workspaceFolder().resolve("bindery-attachments")
				.resolve(project.getLocalProjectId().getId()).resolve("pending");
	}

	/** Deletes the content that documents hadn't saved when the application ended without closing them. */
	static void deleteLeftovers(ESLocalProject project) {
		if (!Files.isDirectory(pending(project))) {
			return;
		}
		try (var files = Files.walk(pending(project))) {
			files.sorted(Comparator.reverseOrder()).forEach(EmfStoreAttachments::deleteQuietly);
		} catch (IOException | RuntimeException e) {
			// they take up space and nothing reads them
		}
	}

	/** @return the pending file holding {@code value}'s content, if its size is the value's, or null */
	private Path pendingFile(EDocumentAttachment value) throws IOException {
		Path file = pending().resolve(value.getDigest());
		return Files.isRegularFile(file) && Files.size(file) == value.getSize() ? file : null;
	}

	/** @return the local file holding {@code value}'s content, pending or in EMFStore's cache, or null */
	private Path local(EDocumentAttachment value) throws IOException {
		Path file = pendingFile(value);
		if (file != null) {
			return file;
		}
		try {
			if (files().isLocal(value.getDigest())) {
				File cached = files().getFile(value.getDigest(), null);
				if (cached.length() == value.getSize()) {
					return cached.toPath();
				}
			}
		} catch (ESException e) {
			// not cached
		}
		return null;
	}

	/** Copies {@code value}'s inline or source content into the pending folder. */
	private Path hold(EDocumentAttachment value) throws IOException, EDocumentException {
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
			Path file = pending().resolve(value.getDigest());
			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
			return file;
		} finally {
			deleteQuietly(temporary);
		}
	}

	/**
	 * Downloads {@code value}'s content into EMFStore's cache, waiting for it; null if the project isn't shared, has
	 * no session, or the server doesn't have the content.
	 */
	private Path fetch(EDocumentAttachment value) {
		ESLocalProject local = project.get();
		if (!local.isShared() || local.getUsersession() == null || !local.getUsersession().isLoggedIn()) {
			return null;
		}
		try {
			File file = files().getFile(value.getDigest(), null);
			return file.length() == value.getSize() ? file.toPath() : null;
		} catch (ESException | RuntimeException e) {
			return null;
		}
	}

	private EDocumentException missing(EDocumentAttachment value, Exception cause) {
		var builder = engine.diagnostic(EDocumentError.MISSING_ATTACHMENT, uri.get()).value("name",
				value.getDisplayName());
		if (cause != null) {
			builder.cause(cause);
		}
		return builder.toException();
	}

	private static void deleteQuietly(Path file) {
		if (file == null) {
			return;
		}
		try {
			Files.deleteIfExists(file);
		} catch (IOException e) {
			// a leftover temporary file
		}
	}
}
