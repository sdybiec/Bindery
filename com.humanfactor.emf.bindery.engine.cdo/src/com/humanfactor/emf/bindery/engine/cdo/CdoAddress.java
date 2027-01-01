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

import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.common.util.URI;

/**
 * A CDO address (SPI-02, 02-engines.md, CDO engine): {@code cdo://<server>/<repository>/<path>}, where the server
 * is a host and an optional port, and the path names a resource or folder in the repository's resource tree. The
 * repository itself is {@code cdo://<server>/<repository>}.
 *
 * @param server     the host and optional port, as the URI's authority gives them
 * @param repository the repository name, decoded
 * @param segments   the path in the resource tree, each segment decoded; empty for the repository itself
 */
record CdoAddress(String server, String repository, List<String> segments) {

	/** The CDO URI scheme. */
	static final String SCHEME = "cdo";

	CdoAddress {
		segments = List.copyOf(segments);
	}

	/** @return the address {@code uri} names, or {@code null} if it is not a CDO address */
	static CdoAddress parse(URI uri) {
		if (uri == null || !SCHEME.equalsIgnoreCase(uri.scheme()) || !uri.isHierarchical() || uri.authority() == null
				|| uri.authority().isEmpty() || uri.segmentCount() == 0 || uri.query() != null || uri.fragment() != null) {
			return null;
		}
		List<String> decoded = new ArrayList<>();
		for (String segment : uri.segments()) {
			if (segment.isEmpty()) {
				return null;
			}
			decoded.add(URI.decode(segment));
		}
		return new CdoAddress(uri.authority(), decoded.get(0), decoded.subList(1, decoded.size()));
	}

	/** @return whether this names the repository itself rather than a node in it */
	boolean isRepository() {
		return segments.isEmpty();
	}

	/** @return the URI of the repository this is in */
	URI repositoryURI() {
		return new CdoAddress(server, repository, List.of()).toURI();
	}

	/** @return the absolute path in the repository's resource tree, such as {@code /docs/Orders.library} */
	String path() {
		return "/" + String.join("/", segments);
	}

	/** @return the key of the session this address uses: one per server and repository */
	String sessionKey() {
		return server + "/" + repository;
	}

	/** @return the address of {@code name} inside this one */
	CdoAddress child(String name) {
		List<String> child = new ArrayList<>(segments);
		child.add(name);
		return new CdoAddress(server, repository, child);
	}

	/** @return the URI for this address, each segment percent-encoded */
	URI toURI() {
		List<String> encoded = new ArrayList<>();
		encoded.add(URI.encodeSegment(repository, false));
		for (String segment : segments) {
			encoded.add(URI.encodeSegment(segment, false));
		}
		return URI.createHierarchicalURI(SCHEME, server, null, encoded.toArray(String[]::new), null, null);
	}
}
