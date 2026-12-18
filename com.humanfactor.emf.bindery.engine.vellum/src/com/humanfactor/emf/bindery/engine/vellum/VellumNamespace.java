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

import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;

/**
 * The Vellum namespace (SPI-01): the roots are the servers the engine knows, and below each, its projects, each a
 * document (02-engines.md, Vellum engine, URIs). A server that asks for a sign-in is answered by the credential
 * provider New or Open was last given.
 */
final class VellumNamespace implements EDocumentNamespace {

	private final VellumDocumentEngine engine;

	VellumNamespace(VellumDocumentEngine engine) {
		this.engine = engine;
	}

	@Override
	public List<URI> getRoots() {
		return engine.servers();
	}

	@Override
	public List<URI> getChildren(URI container) throws EDocumentException {
		VellumAddress address = address(container);
		if (!address.isServer()) {
			return List.of();
		}
		List<URI> children = new ArrayList<>();
		for (String project : projects(address)) {
			children.add(VellumAddress.document(address.server(), project).toURI());
		}
		return children;
	}

	@Override
	public boolean isContainer(URI uri) throws EDocumentException {
		return address(uri).isServer();
	}

	@Override
	public boolean exists(URI uri) throws EDocumentException {
		VellumAddress address = address(uri);
		if (address.isServer()) {
			return true;
		}
		return address.isProject() && projects(address).contains(address.project());
	}

	private VellumAddress address(URI uri) throws EDocumentException {
		VellumAddress address = VellumAddress.parse(uri);
		if (address == null) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, uri).value("engine", engine.getName()).toException();
		}
		return address;
	}

	private List<String> projects(VellumAddress address) throws EDocumentException {
		VellumDocumentEngine.Server server = engine.signIn(address, null);
		try {
			return server.client.listProjects();
		} catch (RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
	}
}
