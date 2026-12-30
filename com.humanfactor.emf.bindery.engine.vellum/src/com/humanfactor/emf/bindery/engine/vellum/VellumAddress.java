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

import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.repository.version.Branch;

/**
 * A Vellum address (02-engines.md, Vellum engine, URIs): {@code vellum://<server>} for a server, a root of the
 * namespace, or {@code vellum://<server>/<project>/<model>} for a document. For now a document is a whole project
 * and its model segment is the project ID; {@link #isProject()} says whether this address names one.
 *
 * @param server  the URI's authority: a host and an optional port
 * @param project the project ID, or {@code null} for a server
 * @param model   the model segment, or {@code null} for a server
 * @param branch  the branch of the project (ON-06), which the URI doesn't name
 */
record VellumAddress(String server, String project, String model, String branch) {

	/** The Vellum URI scheme. */
	static final String SCHEME = "vellum";

	/** The port a server listens on when its address names none (02-engines.md, Vellum engine, URIs). */
	static final int DEFAULT_PORT = 8080;

	VellumAddress(String server, String project, String model) {
		this(server, project, model, Branch.DEFAULT);
	}

	/** @return this document on {@code other} */
	VellumAddress onBranch(String other) {
		return new VellumAddress(server, project, model, other);
	}

	/** @return whether this is the branch every project starts with */
	boolean isDefaultBranch() {
		return Branch.DEFAULT.equals(branch);
	}

	/** @return the address {@code uri} names, on the default branch, or {@code null} if it is not a Vellum address */
	static VellumAddress parse(URI uri) {
		if (uri == null || !SCHEME.equalsIgnoreCase(uri.scheme()) || !uri.isHierarchical() || uri.authority() == null
				|| uri.authority().isEmpty() || uri.query() != null || uri.fragment() != null) {
			return null;
		}
		int count = uri.segmentCount();
		if (count == 1 && uri.segment(0).isEmpty()) {
			count = 0; // vellum://server/
		}
		if (count == 0) {
			return new VellumAddress(uri.authority(), null, null);
		}
		if (count != 2 || uri.segment(0).isEmpty() || uri.segment(1).isEmpty()) {
			return null;
		}
		return new VellumAddress(uri.authority(), URI.decode(uri.segment(0)), URI.decode(uri.segment(1)));
	}

	/** @return the address of {@code project}'s document on {@code server} */
	static VellumAddress document(String server, String project) {
		return new VellumAddress(server, project, project);
	}

	/** @return whether this names a server rather than a document */
	boolean isServer() {
		return project == null;
	}

	/** @return whether this names a document the engine can open today: its model segment is the project ID */
	boolean isProject() {
		return project != null && project.equals(model);
	}

	/** @return the address of this address's server */
	VellumAddress serverAddress() {
		return new VellumAddress(server, null, null);
	}

	/** @return the URI for this address, each segment percent-encoded */
	URI toURI() {
		if (isServer()) {
			return URI.createURI(SCHEME + "://" + server); // no path, so no trailing slash
		}
		return URI.createHierarchicalURI(SCHEME, server, null,
				new String[] { URI.encodeSegment(project, false), URI.encodeSegment(model, false) }, null, null);
	}

	/** @return the HTTP address the engine reaches the server at by default: {@code http://<server>} */
	java.net.URI httpURI() {
		String authority = server.lastIndexOf(':') > server.lastIndexOf(']') ? server : server + ":" + DEFAULT_PORT;
		return java.net.URI.create("http://" + authority);
	}
}
