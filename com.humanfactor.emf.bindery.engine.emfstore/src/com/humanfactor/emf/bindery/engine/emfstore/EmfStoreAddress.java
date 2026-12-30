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

import java.util.ArrayList;
import java.util.List;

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
record EmfStoreAddress(String host, int port, Kind kind, String id, List<String> path) {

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
		String host = uri.host();
		if (uri.segmentCount() == 0 || uri.segmentCount() == 1 && uri.segment(0).isEmpty()) { // emfstore://host/
			return server(host, port);
		}
		List<String> segments = uri.segmentsList().stream().map(URI::decode).toList();
		Kind kind = segments.size() == 1 ? Kind.PROJECT : switch (uri.segment(0)) {
		case NEW_SEGMENT -> Kind.NEW;
		case LOCAL_SEGMENT -> Kind.LOCAL;
		default -> Kind.PROJECT;
		};
		int project = kind == Kind.PROJECT ? 0 : 1;
		List<String> path = segments.subList(project + 1, segments.size());
		if (segments.get(project).isEmpty() || !path.stream().allMatch(EmfStoreAddress::isName)) {
			return null;
		}
		return new EmfStoreAddress(host, port, kind, segments.get(project), List.copyOf(path));
	}

	/** @return whether a folder or document can have this name (09-model-folders.md, Addresses) */
	static boolean isName(String name) {
		return !name.isEmpty() && !name.equals(".") && !name.equals("..") && !name.contains("/");
	}

	static EmfStoreAddress server(String host, int port) {
		return new EmfStoreAddress(host, port, Kind.SERVER, null, List.of());
	}

	/** @return the address of this address's server */
	EmfStoreAddress serverAddress() {
		return server(host, port);
	}

	/** @return the address of the shared project {@code projectId} on this address's server */
	EmfStoreAddress project(String projectId) {
		return new EmfStoreAddress(host, port, Kind.PROJECT, projectId, List.of());
	}

	/** @return the address of the unshared local project {@code localId} on this address's server */
	EmfStoreAddress local(String localId) {
		return new EmfStoreAddress(host, port, Kind.LOCAL, localId, List.of());
	}

	/** @return the address of a folder or document in this address's project, or of the project if {@code path} is empty */
	EmfStoreAddress at(List<String> path) {
		return new EmfStoreAddress(host, port, kind, id, List.copyOf(path));
	}

	/** @return whether both are in the same project */
	boolean isInProjectOf(EmfStoreAddress other) {
		return at(List.of()).equals(other.at(List.of()));
	}

	/** @return the server's display address: the host, and the port if it isn't 8080 */
	String serverName() {
		return port == DEFAULT_PORT ? host : host + ":" + port;
	}

	/** @return the URI for this address, each segment percent-encoded */
	URI toURI() {
		if (kind == Kind.SERVER) {
			return URI.createURI(SCHEME + "://" + serverName());
		}
		List<String> segments = new ArrayList<>();
		if (kind != Kind.PROJECT) {
			segments.add(kind == Kind.NEW ? NEW_SEGMENT : LOCAL_SEGMENT);
		}
		segments.add(URI.encodeSegment(id, false));
		path.forEach(name -> segments.add(URI.encodeSegment(name, false)));
		return URI.createHierarchicalURI(SCHEME, serverName(), null, segments.toArray(String[]::new), null, null);
	}
}
