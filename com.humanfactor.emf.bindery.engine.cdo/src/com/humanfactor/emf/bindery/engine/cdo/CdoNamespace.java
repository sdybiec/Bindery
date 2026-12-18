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
import java.util.function.Function;

import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceFolder;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;

import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;

/**
 * The CDO namespace (SPI-01, SH-04): the roots are the repositories the engine knows, and below each, its resource
 * tree, where CDO folders are folders and CDO resources are documents. The reserved {@code .bindery} folder, which
 * holds attachment content, is hidden. Each call reads through a short-lived view; a server that asks for a
 * sign-in is answered by the credential provider New or Open was last given.
 */
final class CdoNamespace implements EDocumentNamespace {

	/** The reserved folder at the top of every repository (02-engines.md, CDO engine, Attachments). */
	static final String RESERVED = ".bindery";

	private final CdoDocumentEngine engine;

	CdoNamespace(CdoDocumentEngine engine) {
		this.engine = engine;
	}

	@Override
	public List<URI> getRoots() {
		return engine.repositories();
	}

	@Override
	public List<URI> getChildren(URI container) throws EDocumentException {
		CdoAddress address = address(container);
		return read(address, view -> {
			List<EObject> nodes = new ArrayList<>();
			if (address.isRepository()) {
				nodes.addAll(view.getRootResource().getContents());
			} else if (CdoDocument.node(view, address.path()) instanceof CDOResourceFolder folder) {
				nodes.addAll(folder.getNodes());
			}
			List<URI> children = new ArrayList<>();
			for (EObject object : nodes) {
				if (object instanceof CDOResourceNode node && (node instanceof CDOResourceFolder || node instanceof CDOResource)
						&& !(address.isRepository() && RESERVED.equals(node.getName()))) {
					children.add(address.child(node.getName()).toURI());
				}
			}
			return children;
		});
	}

	@Override
	public boolean isContainer(URI uri) throws EDocumentException {
		CdoAddress address = address(uri);
		return address.isRepository()
				|| read(address, view -> CdoDocument.node(view, address.path()) instanceof CDOResourceFolder);
	}

	@Override
	public boolean exists(URI uri) throws EDocumentException {
		CdoAddress address = address(uri);
		return address.isRepository() || read(address, view -> {
			CDOResourceNode node = CdoDocument.node(view, address.path());
			return node instanceof CDOResourceFolder || node instanceof CDOResource;
		});
	}

	private CdoAddress address(URI uri) throws EDocumentException {
		CdoAddress address = CdoAddress.parse(uri);
		if (address == null) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, uri).value("engine", engine.getName()).toException();
		}
		return address;
	}

	private <T> T read(CdoAddress address, Function<CDOView, T> reader) throws EDocumentException {
		CDOView view = engine.session(address, null).openView();
		try {
			return reader.apply(view);
		} catch (RuntimeException e) {
			throw engine.failure(e, address.toURI(), address.server());
		} finally {
			view.close();
			engine.release(address);
		}
	}
}
