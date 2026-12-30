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

import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdFactory;

import com.humanfactor.emf.bindery.core.EDocumentLinks;

/** The project a document is stored in, for its links to other documents (DIR-03, DIR-05). */
final class EmfStoreLinks implements EDocumentLinks.Project {

	private final EmfStoreDocumentEngine engine;
	private final ESLocalProject project;
	private final EmfStoreAddress address;
	private final Set<URI> stored;

	/**
	 * @param project the local copy, or null for a project that is still to be created
	 * @param address the document's address in it
	 * @param stored  the addresses outside that an open document stores already ({@link EDocumentLinks#addresses})
	 */
	EmfStoreLinks(EmfStoreDocumentEngine engine, ESLocalProject project, EmfStoreAddress address, Set<URI> stored) {
		this.engine = engine;
		this.project = project;
		this.address = address;
		this.stored = stored;
	}

	@Override
	public String getName() {
		String name = project == null ? address.id() : project.getProjectName();
		return name == null ? address.id() : name;
	}

	@Override
	public EObject find(EObject element) {
		if (project == null || project.contains(element)) {
			return project == null ? null : element;
		}
		// Save As... of a past version (ON-06), whose elements are the project's own at another time.
		EmfStoreDocument owner = engine.documentOf(element);
		if (owner == null || !owner.isPast() || !Objects.equals(owner.address().id(), address.id())) {
			return null;
		}
		ESModelElementId id = owner.project().getModelElementId(element);
		return id == null ? null : project.getModelElement(id);
	}

	@Override
	public EObject find(URI link) {
		EmfStoreAddress named = EmfStoreAddress.parse(link.trimFragment());
		return project == null || named == null || link.fragment() == null || !named.isInProjectOf(address) ? null
				: project.getModelElement(ESModelElementIdFactory.fromString(link.fragment()));
	}

	@Override
	public boolean isStored(EObject element, EReference reference, EObject target) {
		return stored.contains(EcoreUtil.getURI(target));
	}

	@Override
	public List<String> getPath() {
		return address.path();
	}

	@Override
	public URI getAddress(List<String> path) {
		return !path.stream().allMatch(EmfStoreAddress::isName)
				|| project != null && !EmfStoreFolders.of(project).canStore(path) && !exists(path) ? null
						: address.at(path).toURI();
	}

	@Override
	public boolean exists(URI document) {
		return exists(EmfStoreAddress.parse(document).path());
	}

	private boolean exists(List<String> path) {
		return project != null && EmfStoreFolders.of(project).find(path) != null;
	}
}
