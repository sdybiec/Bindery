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

import org.eclipse.emf.common.util.URI;

/** Display names for documents (03-errors.md, Message voice rule 2). */
public final class EDocumentNames {

	private EDocumentNames() {
	}

	/**
	 * Derives a display name from a document URI: its last segment, decoded, without a file
	 * extension. {@code file:/models/Orders.xmi} becomes "Orders". A URI with no segments gives its
	 * full text. Engines with better names, such as a title stored on the server, override
	 * {@link EDocumentEngine#getDisplayName(URI)}.
	 */
	public static String displayName(URI uri) {
		if (uri == null) {
			return "";
		}
		String segment = uri.lastSegment();
		if (segment == null || segment.isEmpty()) {
			return uri.toString();
		}
		String name = URI.decode(segment);
		int dot = name.lastIndexOf('.');
		return dot > 0 ? name.substring(0, dot) : name;
	}
}
