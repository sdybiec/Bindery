/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.showcase;

import java.util.List;

import org.eclipse.emf.common.util.URI;

/**
 * The three servers the showcase runs on this computer, one for each sharable engine (02-engines.md). Each listens on
 * {@code localhost} only, on a fixed port, so documents saved on it keep their URIs from one run to the next.
 */
public enum DemoServer {

	/** A Vellum server (offline sharable): {@code vellum://localhost:47801/<project>/<model>}. */
	VELLUM("Vellum", 47801, "vellum://localhost:47801/"),

	/** A CDO server (online sharable) with one repository, {@code library}: {@code cdo://localhost:47802/library/<path>}. */
	CDO("CDO", 47802, "cdo://localhost:47802/library/"),

	/** An EMFStore server (offline sharable): {@code emfstore://localhost:47803/<projectId>}. */
	EMFSTORE("EMFStore", 47803, "emfstore://localhost:47803/");

	/** The user name and password of the Vellum and EMFStore servers. CDO asks for no sign-in. */
	public static final String USER = "demo";

	/** The port of the EMFStore server's interface for browsers, {@code https://localhost:47805} (WEB-08). */
	public static final int EMFSTORE_WEB_PORT = 47805;

	/** {@link #USER}'s password. */
	public static final String PASSWORD = "demo";

	private final String label;
	private final int port;
	private final String base;

	DemoServer(String label, int port, String base) {
		this.label = label;
		this.port = port;
		this.base = base;
	}

	/** @return the engine's name, as people know it */
	public String label() {
		return label;
	}

	/** @return the port the server listens on */
	public int port() {
		return port;
	}

	/** @return every port the server listens on, {@link #port()} first */
	public List<Integer> ports() {
		return this == EMFSTORE ? List.of(port, EMFSTORE_WEB_PORT) : List.of(port);
	}

	/** @return the start of every document URI on this server, ending in {@code /} */
	public String base() {
		return base;
	}

	/**
	 * @return the URI New takes for a new document called {@code name} on this server: a project holding one model for
	 *         Vellum ({@code <name>/<name>}), a new project for EMFStore ({@code new/<name>}), a resource path in
	 *         the repository for CDO
	 */
	public URI newDocument(String name) {
		return switch (this) {
		case VELLUM -> URI.createURI(base + name + "/" + name);
		case EMFSTORE -> URI.createURI(base + "new/" + name);
		case CDO -> URI.createURI(base + name);
		};
	}

	/** @return the server's own URI, which the namespace browser lists documents under */
	public URI serverUri() {
		return URI.createURI(base.substring(0, base.length() - 1));
	}
}
