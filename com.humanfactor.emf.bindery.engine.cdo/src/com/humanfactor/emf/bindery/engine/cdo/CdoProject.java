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
import java.util.Collection;
import java.util.List;
import java.util.Objects;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.id.CDOIDExternal;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;

import com.humanfactor.emf.bindery.core.EDocumentLinks;

/** The repository a document is stored in, for the offer to add the documents it links to (DIR-05). */
final class CdoProject implements EDocumentLinks.Project {

	private final CDOTransaction transaction;
	private final CdoAddress address;

	/**
	 * @param transaction the transaction that stores the document
	 * @param address     the document's address
	 */
	CdoProject(CDOTransaction transaction, CdoAddress address) {
		this.transaction = transaction;
		this.address = address;
	}

	@Override
	public String getName() {
		return address.repository();
	}

	@Override
	public EObject find(EObject element) {
		CDOObject object = CDOUtil.getCDOObject(element, false);
		CDOView view = object == null ? null : object.cdoView();
		if (view == null) {
			return null;
		}
		if (view.getSession() == transaction.getSession()) {
			if (view.getBranch() == transaction.getBranch() && view.getTimeStamp() == transaction.getTimeStamp()) {
				return element;
			}
		} else if (!Objects.equals(view.getSession().getRepositoryInfo().getUUID(),
				transaction.getSession().getRepositoryInfo().getUUID())) {
			return null;
		}
		// CDO only refers to an object of another branch, time or session through this transaction's own.
		try {
			return CDOUtil.getEObject(transaction.getObject(object.cdoID()));
		} catch (RuntimeException e) {
			return null; // not there
		}
	}

	@Override
	public EObject find(URI link) {
		CdoAddress named = CdoAddress.parse(link.trimFragment());
		if (named == null || link.fragment() == null || !named.sessionKey().equals(address.sessionKey())
				|| !(CdoDocument.node(transaction, named.path()) instanceof CDOResource resource)) {
			return null;
		}
		try {
			return resource.getEObject(link.fragment());
		} catch (RuntimeException e) {
			return null;
		}
	}

	@Override
	public boolean isStored(EObject element, EReference reference, EObject target) {
		CDOObject object = CDOUtil.getCDOObject(element, false);
		if (object == null || !(((InternalCDOTransaction) transaction).getCleanRevisions()
				.get(object) instanceof InternalCDORevision clean)) {
			return false;
		}
		Object value = clean.getValue(reference);
		String uri = EcoreUtil.getURI(target).toString();
		Collection<?> values = value instanceof Collection<?> many ? many : value == null ? List.of() : List.of(value);
		return values.stream().anyMatch(each -> each instanceof CDOIDExternal external && uri.equals(external.getURI()));
	}

	@Override
	public List<String> getPath() {
		return address.segments();
	}

	@Override
	public URI getAddress(List<String> path) {
		for (String name : path) {
			if (name.isEmpty() || name.equals(".") || name.equals("..") || name.contains("/")) {
				return null;
			}
		}
		return path.isEmpty() || CdoAttachments.FOLDER.startsWith("/" + path.get(0) + "/") ? null
				: new CdoAddress(address.server(), address.repository(), path).toURI();
	}

	@Override
	public boolean exists(URI document) {
		return CdoDocument.node(transaction, CdoAddress.parse(document).path()) != null;
	}

	/**
	 * Adds the documents to the transaction.
	 *
	 * @return the topmost nodes this made, to take out again if the commit fails
	 */
	static List<CDOResourceNode> add(List<EDocumentLinks.Addition> documents, CDOTransaction transaction) {
		List<CDOResourceNode> added = new ArrayList<>();
		for (EDocumentLinks.Addition document : documents) {
			CdoAddress address = CdoAddress.parse(document.target());
			String missing = address.path();
			for (int i = 1; i <= address.segments().size(); i++) {
				String path = "/" + String.join("/", address.segments().subList(0, i));
				if (CdoDocument.node(transaction, path) == null) {
					missing = path;
					break;
				}
			}
			transaction.createResource(address.path()).getContents().add(document.root());
			added.add(CdoDocument.node(transaction, missing));
		}
		return added;
	}
}
