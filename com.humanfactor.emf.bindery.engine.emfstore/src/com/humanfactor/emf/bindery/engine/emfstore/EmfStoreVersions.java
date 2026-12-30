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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.server.ESCloseableIterable;
import org.eclipse.emf.emfstore.server.model.ESElementChange;
import org.eclipse.emf.emfstore.server.model.ESElementChange.Kind;
import org.eclipse.emf.emfstore.server.model.ESHistoryInfo;
import org.eclipse.emf.emfstore.server.model.ESOperation;

/**
 * Tells which versions of a project changed one of its documents (ON-06, DIR-04). Ask about them from the newest to the
 * oldest: elements that a version deleted from the document are the document's in the versions before.
 */
final class EmfStoreVersions {

	private final String rootId;
	private final Set<String> ids = new HashSet<>();
	/** Whether a version already asked about added the document, so that the ones before don't have it. */
	private boolean added;

	/** @param root the document's root element in {@code project}, as the newest version has it */
	EmfStoreVersions(ESLocalProject project, EObject root) {
		this.rootId = project.getModelElementId(root).getId();
		EcoreUtil.<EObject>getAllContents(List.of(root), false).forEachRemaining(element -> {
			ESModelElementId id = project.getModelElementId(element);
			if (id != null) {
				ids.add(id.getId());
			}
		});
	}

	/** @param info a version with its changes */
	boolean changed(ESHistoryInfo info) {
		if (added) {
			return false;
		}
		if (info.getPrimarySpec().getIdentifier() == 0) {
			return true; // the project as it was shared, with the document
		}
		if (info.getChangePackage() == null) {
			return false;
		}
		boolean changed = false;
		ESCloseableIterable<ESOperation> operations = info.getChangePackage().operations();
		try {
			for (ESOperation operation : operations.iterable()) {
				List<ESElementChange> changes = operation.getElementChanges();
				if (changes.stream().noneMatch(change -> ids.contains(change.getElementId().getId()))) {
					continue;
				}
				changed = true;
				for (ESElementChange change : changes) {
					String id = change.getElementId().getId();
					if (change.getKind() == Kind.DELETED) {
						ids.add(id);
					} else if (change.getKind() == Kind.CREATED && id.equals(rootId)) {
						added = true;
					}
				}
			}
		} finally {
			operations.close();
		}
		return changed;
	}
}
