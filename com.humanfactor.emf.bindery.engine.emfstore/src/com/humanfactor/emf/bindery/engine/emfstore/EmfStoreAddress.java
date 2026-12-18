/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import org.eclipse.emf.common.util.URI;

/**
 * An EMFStore address (02-engines.md, EMFStore engine, URIs): {@code emfstore://<host>[:port]} for a server, a root
 * of the namespace; {@code emfstore://<host>[:port]/<projectId>} for a shared project, by its global ID;
 * {@code emfstore://<host>[:port]/new/<name>} for a project New or Save As... creates; and
 * {@code emfstore://<host>[:port]/local/<localId>} for a project in the local workspace that isn't shared yet.
 *
 * @param host the server's host
 * @param port the server's port
 * @param kind what the address names
 * @param id   the project's global ID, its name for {@link Kind#NEW}, or its local ID for {@link Kind#LOCAL}; null
 *             for a server
 */
record EmfStoreAddress(String host, int port, Kind kind, String id) {

	/** What an address names. */
	enum Kind {
		SERVER, PROJECT, NEW, LOCAL
	}

	/** The EMFStore URI scheme. */
	static final String SCHEME = "emfstore";

	/** The port EMFStore's server listens on by default, which an address leaves out. */
	static final int DEFAULT_PORT = 8080;

	private static final String NEW_SEGMENT = "new";
	private static final String LOCAL_SEGMENT = "local";

	/** @return the address {@code uri} names, or {@code null} if it is not an EMFStore address */
	static EmfStoreAddress parse(URI uri) {
		if (uri == null || !SCHEME.equalsIgnoreCase(uri.scheme()) || !uri.isHierarchical() || uri.host() == null
				|| uri.host().isEmpty() || uri.query() != null || uri.fragment() != null || uri.userInfo() != null) {
			return null;
		}
		int port = DEFAULT_PORT;
		if (uri.port() != null) {
			try {
				port = Integer.parseInt(uri.port());
			} catch (NumberFormatException e) {
				return null;
			}
			if (port <= 0 || port > 65535) {
				return null;
			}
		}
		int count = uri.segmentCount();
		if (count == 1 && uri.segment(0).isEmpty()) {
			count = 0; // emfstore://host/
		}
		for (int i = 0; i < count; i++) {
			if (uri.segment(i).isEmpty()) {
				return null;
			}
		}
		String host = uri.host();
		return switch (count) {
		case 0 -> new EmfStoreAddress(host, port, Kind.SERVER, null);
		case 1 -> new EmfStoreAddress(host, port, Kind.PROJECT, URI.decode(uri.segment(0)));
		case 2 -> switch (uri.segment(0)) {
			case NEW_SEGMENT -> new EmfStoreAddress(host, port, Kind.NEW, URI.decode(uri.segment(1)));
			case LOCAL_SEGMENT -> new EmfStoreAddress(host, port, Kind.LOCAL, URI.decode(uri.segment(1)));
			default -> null;
		};
		default -> null;
		};
	}

	static EmfStoreAddress server(String host, int port) {
		return new EmfStoreAddress(host, port, Kind.SERVER, null);
	}

	/** @return the address of this address's server */
	EmfStoreAddress serverAddress() {
		return server(host, port);
	}

	/** @return the address of the shared project {@code projectId} on this address's server */
	EmfStoreAddress project(String projectId) {
		return new EmfStoreAddress(host, port, Kind.PROJECT, projectId);
	}

	/** @return the address of the unshared local project {@code localId} on this address's server */
	EmfStoreAddress local(String localId) {
		return new EmfStoreAddress(host, port, Kind.LOCAL, localId);
	}

	/** @return the server's display address: the host, and the port if it isn't 8080 */
	String serverName() {
		return port == DEFAULT_PORT ? host : host + ":" + port;
	}

	/** @return the URI for this address, each segment percent-encoded */
	URI toURI() {
		String authority = serverName();
		return switch (kind) {
		case SERVER -> URI.createURI(SCHEME + "://" + authority);
		case PROJECT -> URI.createHierarchicalURI(SCHEME, authority, null,
				new String[] { URI.encodeSegment(id, false) }, null, null);
		case NEW -> URI.createHierarchicalURI(SCHEME, authority, null,
				new String[] { NEW_SEGMENT, URI.encodeSegment(id, false) }, null, null);
		case LOCAL -> URI.createHierarchicalURI(SCHEME, authority, null,
				new String[] { LOCAL_SEGMENT, URI.encodeSegment(id, false) }, null, null);
		};
	}
}
