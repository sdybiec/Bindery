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

import java.io.ByteArrayOutputStream;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * An attachment value (FS-04): the digest, size, media type and suggested name of content an engine stores
 * apart from the model. A metamodel holds one as the value of an attribute of the {@code Attachment} data type
 * ({@link com.humanfactor.emf.bindery.core.types.BinderyTypes#ATTACHMENT}); the document's
 * {@link EDocumentAttachments} creates values and reads their content.
 * <p>
 * A value is immutable. Two values with the same digest and size have the same content. Values are equal when
 * all four parts are.
 * <p>
 * The text form is a reference, {@code sha256:<digest>;size=<bytes>;type=<media type>;name=<name>}, or a
 * {@code data:} URI that carries the content itself; {@link #parse} reads both, and {@link #toString} writes
 * the reference.
 * <p>
 * A value is {@link Serializable}, as its reference text, so engines that keep attribute values with Java
 * serialization, as EMFStore's change operations do, can carry it. Content held in the {@code data:} form isn't
 * serialized; engines store it before they record a value.
 */
public final class EDocumentAttachment implements Serializable {

	private static final long serialVersionUID = 1L;

	/** The media type used when none is given and the name's extension says nothing. */
	public static final String DEFAULT_MEDIA_TYPE = "application/octet-stream";

	private static final String REFERENCE_PREFIX = "sha256:";
	private static final String DATA_PREFIX = "data:";
	private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
	private static final Pattern MEDIA_TYPE = Pattern.compile("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+");

	private final String digest;
	private final long size;
	private final String mediaType;
	private final String name;
	/** The content of a value read in the {@code data:} form, until an engine stores it; else {@code null}. */
	private final byte[] inlineContent;

	/**
	 * @param digest    the content's SHA-256 digest, as 64 hex digits
	 * @param size      the content's size in bytes
	 * @param mediaType the media type, such as {@code image/png}, without parameters
	 * @param name      the suggested file name, or {@code null}
	 * @throws IllegalArgumentException if a part is not valid
	 */
	public EDocumentAttachment(String digest, long size, String mediaType, String name) {
		this(digest, size, mediaType, name, null);
	}

	private EDocumentAttachment(String digest, long size, String mediaType, String name, byte[] inlineContent) {
		Objects.requireNonNull(digest, "digest");
		Objects.requireNonNull(mediaType, "mediaType");
		String lowerDigest = digest.toLowerCase(Locale.ROOT);
		if (!DIGEST.matcher(lowerDigest).matches()) {
			throw new IllegalArgumentException("Not a SHA-256 digest: " + digest);
		}
		if (size < 0) {
			throw new IllegalArgumentException("Negative size: " + size);
		}
		String lowerType = checkMediaType(mediaType);
		this.digest = lowerDigest;
		this.size = size;
		this.mediaType = lowerType;
		this.name = name == null || name.isEmpty() ? null : name;
		this.inlineContent = inlineContent;
	}

	/**
	 * @return {@code mediaType} in lowercase
	 * @throws IllegalArgumentException if it is not a media type without parameters, such as {@code image/png}
	 */
	static String checkMediaType(String mediaType) {
		String lower = mediaType.toLowerCase(Locale.ROOT);
		if (!MEDIA_TYPE.matcher(lower).matches()) {
			throw new IllegalArgumentException("Not a media type without parameters: " + mediaType);
		}
		return lower;
	}

	/** @return a value for {@code content}, whose digest and size it computes */
	static EDocumentAttachment of(byte[] content, String mediaType, String name, boolean keepContent) {
		return new EDocumentAttachment(HexFormat.of().formatHex(sha256().digest(content)), content.length, mediaType,
				name, keepContent ? content : null);
	}

	/** @return a new SHA-256 digest, as FS-04 identifies content */
	static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("Every Java runtime has SHA-256", e);
		}
	}

	/** @return the content's SHA-256 digest, as 64 lowercase hex digits */
	public String getDigest() {
		return digest;
	}

	/** @return the content's size in bytes */
	public long getSize() {
		return size;
	}

	/** @return the media type, such as {@code image/png} */
	public String getMediaType() {
		return mediaType;
	}

	/** @return the suggested file name, or {@code null} if there is none */
	public String getName() {
		return name;
	}

	/** @return a name for messages (EDOC-305, EDOC-404): the suggested name, or the start of the digest */
	public String getDisplayName() {
		return name != null ? name : REFERENCE_PREFIX + digest.substring(0, 12);
	}

	/**
	 * @return whether the value was read in the {@code data:} form, so it carries its content until an engine
	 *         stores it
	 */
	boolean hasInlineContent() {
		return inlineContent != null;
	}

	/** @return the content a {@code data:} value carries, or {@code null}; callers must not change it */
	byte[] inlineContent() {
		return inlineContent;
	}

	/**
	 * Reads a value in either text form (FS-04, Text form).
	 *
	 * @throws IllegalArgumentException if {@code text} is in neither form
	 */
	public static EDocumentAttachment parse(String text) {
		Objects.requireNonNull(text, "text");
		if (text.startsWith(DATA_PREFIX)) {
			return parseData(text);
		}
		if (!text.startsWith(REFERENCE_PREFIX)) {
			throw new IllegalArgumentException("Not an attachment: " + text);
		}
		String[] parts = text.substring(REFERENCE_PREFIX.length()).split(";", -1);
		Long size = null;
		String type = null;
		String fileName = null;
		for (int i = 1; i < parts.length; i++) {
			int equals = parts[i].indexOf('=');
			if (equals <= 0) {
				throw new IllegalArgumentException("Not an attachment: " + text);
			}
			String value = parts[i].substring(equals + 1);
			switch (parts[i].substring(0, equals)) {
			case "size" -> size = parseSize(value, text);
			case "type" -> type = value;
			case "name" -> fileName = percentDecode(value);
			default -> {
				// Parameters a later version adds are ignored.
			}
			}
		}
		if (size == null || type == null) {
			throw new IllegalArgumentException("Not an attachment: " + text);
		}
		return new EDocumentAttachment(parts[0], size, type, fileName);
	}

	private static long parseSize(String value, String text) {
		try {
			return Long.parseLong(value);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("Not an attachment: " + text, e);
		}
	}

	private static EDocumentAttachment parseData(String text) {
		int comma = text.indexOf(',');
		if (comma < 0) {
			throw new IllegalArgumentException("Not a data: URI: " + text);
		}
		String[] header = text.substring(DATA_PREFIX.length(), comma).split(";", -1);
		if (header.length < 2 || !"base64".equals(header[header.length - 1])) {
			throw new IllegalArgumentException("Not a base64 data: URI: " + text);
		}
		String type = header[0].isEmpty() ? DEFAULT_MEDIA_TYPE : header[0];
		String fileName = null;
		for (int i = 1; i < header.length - 1; i++) {
			if (header[i].startsWith("name=")) {
				fileName = percentDecode(header[i].substring("name=".length()));
			}
		}
		byte[] content = Base64.getDecoder().decode(text.substring(comma + 1));
		return of(content, type, fileName, true);
	}

	/** @return the reference form, {@code sha256:<digest>;size=<bytes>;type=<media type>;name=<name>} */
	@Override
	public String toString() {
		StringBuilder text = new StringBuilder(REFERENCE_PREFIX).append(digest).append(";size=").append(size)
				.append(";type=").append(mediaType);
		if (name != null) {
			text.append(";name=").append(percentEncode(name));
		}
		return text.toString();
	}

	/**
	 * @param content this value's content
	 * @return the {@code data:} form, {@code data:<media type>;name=<name>;base64,<content>}
	 */
	public String toDataUri(byte[] content) {
		StringBuilder text = new StringBuilder(DATA_PREFIX).append(mediaType);
		if (name != null) {
			text.append(";name=").append(percentEncode(name));
		}
		return text.append(";base64,").append(Base64.getEncoder().encodeToString(content)).toString();
	}

	@Override
	public boolean equals(Object obj) {
		return obj instanceof EDocumentAttachment other && size == other.size && digest.equals(other.digest)
				&& mediaType.equals(other.mediaType) && Objects.equals(name, other.name);
	}

	@Override
	public int hashCode() {
		return Objects.hash(digest, size, mediaType, name);
	}

	/** Percent-encodes every byte of the UTF-8 form outside RFC 3986's unreserved characters. */
	private static String percentEncode(String text) {
		StringBuilder encoded = new StringBuilder();
		for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
			int c = b & 0xff;
			if (c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-' || c == '.'
					|| c == '_' || c == '~') {
				encoded.append((char) c);
			} else {
				encoded.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
						.append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
			}
		}
		return encoded.toString();
	}

	private static String percentDecode(String text) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '%' && i + 2 < text.length()) {
				bytes.write(Integer.parseInt(text.substring(i + 1, i + 3), 16));
				i += 2;
			} else {
				bytes.writeBytes(String.valueOf(c).getBytes(StandardCharsets.UTF_8));
			}
		}
		return bytes.toString(StandardCharsets.UTF_8);
	}

	// --- Serialization: as the reference text, read back through parse ---

	private Object writeReplace() {
		return new SerializedForm(toString());
	}

	private void readObject(ObjectInputStream in) throws InvalidObjectException {
		throw new InvalidObjectException("An attachment value is serialized as its reference text");
	}

	private record SerializedForm(String reference) implements Serializable {

		private Object readResolve() throws InvalidObjectException {
			try {
				return parse(reference);
			} catch (IllegalArgumentException e) {
				InvalidObjectException invalid = new InvalidObjectException("Not an attachment reference: " + reference);
				invalid.initCause(e);
				throw invalid;
			}
		}
	}
}
