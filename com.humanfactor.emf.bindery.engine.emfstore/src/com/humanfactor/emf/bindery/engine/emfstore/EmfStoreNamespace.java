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
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.server.exceptions.ESException;

import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;

/**
 * The EMFStore namespace (SPI-01): the roots are the servers the engine knows, and below each, its projects, each a
 * document named by its global ID (02-engines.md, EMFStore engine, URIs). The server is signed in to with the
 * credential provider New or Open was last given.
 */
final class EmfStoreNamespace implements EDocumentNamespace {

	private final EmfStoreDocumentEngine engine;

	EmfStoreNamespace(EmfStoreDocumentEngine engine) {
		this.engine = engine;
	}

	@Override
	public List<URI> getRoots() {
		return engine.servers();
	}

	@Override
	public List<URI> getChildren(URI container) throws EDocumentException {
		EmfStoreAddress address = address(container);
		if (address.kind() != EmfStoreAddress.Kind.SERVER) {
			return List.of();
		}
		List<URI> children = new ArrayList<>();
		for (ESRemoteProject project : projects(address)) {
			children.add(address.project(project.getGlobalProjectId().getId()).toURI());
		}
		return children;
	}

	@Override
	public boolean isContainer(URI uri) throws EDocumentException {
		return address(uri).kind() == EmfStoreAddress.Kind.SERVER;
	}

	@Override
	public boolean exists(URI uri) throws EDocumentException {
		EmfStoreAddress address = address(uri);
		return switch (address.kind()) {
		case SERVER -> true;
		case NEW -> false;
		case LOCAL -> {
			engine.startWorkspace(address);
			yield EmfStoreDocumentEngine.findLocal(address) != null;
		}
		case PROJECT -> projects(address).stream()
				.anyMatch(project -> address.id().equals(project.getGlobalProjectId().getId()));
		};
	}

	private EmfStoreAddress address(URI uri) throws EDocumentException {
		EmfStoreAddress address = EmfStoreAddress.parse(uri);
		if (address == null) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, uri).value("engine", engine.getName()).toException();
		}
		return address;
	}

	private List<ESRemoteProject> projects(EmfStoreAddress address) throws EDocumentException {
		EmfStoreDocumentEngine.Server server = engine.signIn(address, null);
		try {
			return server.server.getRemoteProjects(server.session);
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
	}
}
