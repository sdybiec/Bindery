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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLConnection;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;

/**
 * A document's attachments (FS-04): creates attachment values and reads their content. Each engine stores
 * the content its own way (02-engines.md, Attachments); {@link EDocument#getAttachments()} returns the
 * document's.
 * <p>
 * Content is never changed in place. To add or replace an attachment, {@link #create} a value and set the
 * attribute with an ordinary command; to remove one, unset the attribute.
 */
public abstract class EDocumentAttachments {

	/**
	 * Option key for New: the {@link EDocumentAttachments} that holds the content of the attachment values in
	 * the new document's model. New stores that content with the document. Save On... (SPI-09) sets it to the
	 * original document's attachments, so the target gets every value's content (FS-04).
	 */
	public static final String OPTION_CONTENT_SOURCE = "com.humanfactor.emf.bindery.core.attachmentContent";

	protected EDocumentAttachments() {
	}

	/**
	 * Reads {@code content} to the end and returns a value for it. The engine holds the content until the
	 * next Save stores it. Creating a value does not change the model.
	 *
	 * @param content   the content; this closes it
	 * @param mediaType the media type, such as {@code image/png}, or {@code null} to guess it from
	 *                  {@code name}'s extension, else {@link EDocumentAttachment#DEFAULT_MEDIA_TYPE}
	 * @param name      the suggested file name, or {@code null}
	 * @throws EDocumentException EDOC-402 if the document is read-only; EDOC-404 if the content could not be
	 *                            held
	 */
	public abstract EDocumentAttachment create(InputStream content, String mediaType, String name)
			throws EDocumentException;

	/**
	 * @return {@code value}'s content, from the engine's store or from content created since the last Save;
	 *         the caller closes it
	 * @throws EDocumentException EDOC-305 if the content is gone or its size differs from the value's
	 */
	public abstract InputStream read(EDocumentAttachment value) throws EDocumentException;

	/** @return whether the engine has {@code value}'s content */
	public abstract boolean contains(EDocumentAttachment value);

	/**
	 * @return whether this engine offers {@link #removeUnused()} for the document (FS-04, Removing unused
	 *         content); false unless an engine says otherwise
	 */
	public boolean canRemoveUnused() {
		return false;
	}

	/**
	 * Deletes the content no value of the document uses any more (FS-04, Removing unused content). Save deletes
	 * nothing, because the undo history can bring back a value whose content was removed; this is the explicit
	 * step. It finds the content in use from the stored document, keeping content whenever in doubt, and then
	 * empties the command stack, so Undo can never bring back a value whose content is gone.
	 *
	 * @return how many contents were removed, and their total size
	 * @throws IllegalStateException         if the document is closed, read-only, or has unsaved changes
	 * @throws UnsupportedOperationException if {@link #canRemoveUnused()} is false
	 * @throws EDocumentException            EDOC-406 if some unused content could not be removed; the rest is
	 */
	public Removed removeUnused() throws EDocumentException {
		throw new UnsupportedOperationException("This document's engine does not remove unused attachment content");
	}

	/**
	 * What {@link #removeUnused()} removed (FS-04).
	 *
	 * @param count how many contents were removed
	 * @param bytes their total size in bytes
	 */
	public record Removed(int count, long bytes) {
	}

	// --- For engines ---

	/**
	 * @return {@code mediaType}, or if that is {@code null}, a guess from {@code name}'s extension, or
	 *         {@link EDocumentAttachment#DEFAULT_MEDIA_TYPE}
	 */
	protected static String mediaTypeFor(String mediaType, String name) {
		if (mediaType != null && !mediaType.isEmpty()) {
			return mediaType;
		}
		String guess = name == null ? null : URLConnection.guessContentTypeFromName(name);
		return guess != null ? guess : EDocumentAttachment.DEFAULT_MEDIA_TYPE;
	}

	/**
	 * Copies {@code content} to the end into {@code target}, computing its digest, and returns its value. Closes
	 * {@code content} but not {@code target}.
	 *
	 * @throws IllegalArgumentException if {@code mediaType} is not a media type without parameters
	 */
	protected static EDocumentAttachment copy(InputStream content, OutputStream target, String mediaType,
			String name) throws IOException {
		// Checked first, so a bad media type fails before the content is read.
		String type = EDocumentAttachment.checkMediaType(mediaTypeFor(mediaType, name));
		MessageDigest digest = EDocumentAttachment.sha256();
		long size;
		try (InputStream in = content) {
			DigestOutputStream out = new DigestOutputStream(OutputStream.nullOutputStream(), digest);
			size = 0;
			byte[] buffer = new byte[64 * 1024];
			for (int n; (n = in.read(buffer)) >= 0;) {
				out.write(buffer, 0, n);
				target.write(buffer, 0, n);
				size += n;
			}
		}
		return new EDocumentAttachment(HexFormat.of().formatHex(digest.digest()), size, type, name);
	}

	/**
	 * @return the content {@code value} carries because it was read in the {@code data:} form (FS-04, Text
	 *         form), or {@code null}; callers must not change it
	 */
	protected static byte[] inlineContent(EDocumentAttachment value) {
		return value.inlineContent();
	}

	/** @return whether {@code attribute} holds attachment values (FS-04) and is saved with the model */
	public static boolean isAttachmentAttribute(EAttribute attribute) {
		return attribute.getEAttributeType().getInstanceClass() == EDocumentAttachment.class
				&& !attribute.isTransient() && !attribute.isDerived();
	}

	/** @return the attachment values in the saved attributes of {@code objects}, each once, in order */
	public static Set<EDocumentAttachment> valuesIn(Iterator<? extends EObject> objects) {
		Set<EDocumentAttachment> values = new LinkedHashSet<>();
		while (objects.hasNext()) {
			EObject object = objects.next();
			for (EAttribute attribute : object.eClass().getEAllAttributes()) {
				if (!isAttachmentAttribute(attribute) || !object.eIsSet(attribute)) {
					continue;
				}
				Object value = object.eGet(attribute);
				if (value instanceof EDocumentAttachment attachment) {
					values.add(attachment);
				} else if (value instanceof Collection<?> many) {
					for (Object each : many) {
						if (each instanceof EDocumentAttachment attachment) {
							values.add(attachment);
						}
					}
				}
			}
		}
		return values;
	}
}
