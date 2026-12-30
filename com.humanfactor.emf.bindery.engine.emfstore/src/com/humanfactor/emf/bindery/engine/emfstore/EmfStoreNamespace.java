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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.ESUsersession;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.model.versionspec.ESPrimaryVersionSpec;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;

import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;

/**
 * The EMFStore namespace (SPI-01, DIR-01): the roots are the servers the engine knows; below each are its projects, by
 * global ID, and below those their folders and documents (02-engines.md, EMFStore engine, URIs). The server is signed
 * in to with the credential provider New or Open was last given.
 * <p>
 * A project's folders are read from the local copy if there is one, and else from the server's newest version.
 */
final class EmfStoreNamespace implements EDocumentNamespace {

	private final EmfStoreDocumentEngine engine;
	/** What the server's versions held that were read last, by the project's address, since EMFStore sends it whole. */
	private final Map<EmfStoreAddress, Listing> listings = new ConcurrentHashMap<>();

	/** The path of every folder and document of a project at one version, and whether it is a folder. */
	private record Listing(int version, Map<List<String>, Boolean> paths) {
	}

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
		List<URI> children = new ArrayList<>();
		if (address.kind() == EmfStoreAddress.Kind.SERVER) {
			for (ESRemoteProject project : projects(address)) {
				children.add(address.project(project.getGlobalProjectId().getId()).toURI());
			}
			return children;
		}
		Map<List<String>, Boolean> paths = paths(address);
		if (paths == null) {
			return children;
		}
		int depth = address.path().size();
		for (List<String> path : paths.keySet()) {
			if (path.size() == depth + 1 && path.subList(0, depth).equals(address.path())) {
				children.add(address.at(path).toURI());
			}
		}
		return children;
	}

	@Override
	public boolean isContainer(URI uri) throws EDocumentException {
		EmfStoreAddress address = address(uri);
		return switch (address.kind()) {
		case SERVER -> true;
		case NEW -> false;
		default -> {
			if (address.path().isEmpty()) {
				yield true;
			}
			Map<List<String>, Boolean> paths = paths(address);
			yield paths != null && Boolean.TRUE.equals(paths.get(address.path()));
		}
		};
	}

	@Override
	public boolean exists(URI uri) throws EDocumentException {
		EmfStoreAddress address = address(uri);
		return switch (address.kind()) {
		case SERVER -> true;
		case NEW -> false;
		case LOCAL, PROJECT -> {
			if (address.path().isEmpty() && address.kind() == EmfStoreAddress.Kind.PROJECT) {
				yield project(address) != null;
			}
			if (address.kind() == EmfStoreAddress.Kind.PROJECT && isDeleted(address)) {
				yield false; // though a local copy with changes may be left
			}
			Map<List<String>, Boolean> paths = paths(address);
			yield paths != null && (address.path().isEmpty() || paths.containsKey(address.path()));
		}
		};
	}

	/** @return whether the server has no such project; false if it can't be asked, so the local copy serves offline */
	private boolean isDeleted(EmfStoreAddress address) {
		try {
			return project(address) == null;
		} catch (EDocumentException e) {
			return false;
		}
	}

	/** @return what is in the project of {@code address}, or null if there is no such project */
	private Map<List<String>, Boolean> paths(EmfStoreAddress address) throws EDocumentException {
		engine.startWorkspace(address);
		ESLocalProject local = EmfStoreDocumentEngine.findLocal(address);
		if (local != null) {
			return EmfStoreFolders.of(local).getPaths();
		}
		ESRemoteProject remote = address.kind() == EmfStoreAddress.Kind.PROJECT ? project(address) : null;
		if (remote == null) {
			return null;
		}
		EmfStoreAddress project = address.at(List.of());
		try {
			ESUsersession session = engine.signIn(address, null).session;
			ESPrimaryVersionSpec head = remote.resolveVersionSpec(session, ESVersionSpec.FACTORY.createHEAD(),
					new NullProgressMonitor());
			Listing listing = listings.get(project);
			if (listing == null || listing.version != head.getIdentifier()) {
				listing = new Listing(head.getIdentifier(), EmfStoreFolders.of(engine.fetch(remote, address, head, null))
						.getPaths());
				listings.put(project, listing);
			}
			return listing.paths;
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
	}

	private EmfStoreAddress address(URI uri) throws EDocumentException {
		EmfStoreAddress address = EmfStoreAddress.parse(uri);
		if (address == null) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, uri).value("engine", engine.getName()).toException();
		}
		return address;
	}

	private ESRemoteProject project(EmfStoreAddress address) throws EDocumentException {
		return projects(address).stream().filter(project -> address.id().equals(project.getGlobalProjectId().getId()))
				.findFirst().orElse(null);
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
