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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.delta.CDOContainerFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.util.ObjectNotFoundException;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;

/**
 * Keeps what a moved element contains when CDO applies changes that also delete the element it was moved out of.
 * <p>
 * CDO deletes what an element contains along with it, also an element that the same changes move elsewhere. That one it
 * puts back, unless it is where it belongs already, but never what it contains in turn.
 */
final class CdoMoves {

	private CdoMoves() {
	}

	/**
	 * Before {@code transaction} applies {@code changes}: takes each element that they move out of the one it is moved
	 * out of, if they delete that.
	 */
	static void letGo(InternalCDOTransaction transaction, CDOChangeSetData changes) {
		Set<CDOID> moved = new HashSet<>();
		for (CDORevisionKey change : changes.getChangedObjects()) {
			if (((CDORevisionDelta) change).getFeatureDelta(CDOContainerFeatureDelta.CONTAINER_FEATURE) != null) {
				moved.add(change.getID());
			}
		}
		if (!moved.isEmpty()) {
			for (CDOIDAndVersion each : changes.getDetachedObjects()) {
				letGo(transaction, each.getID(), moved);
			}
		}
	}

	private static void letGo(InternalCDOTransaction transaction, CDOID id, Set<CDOID> moved) {
		InternalCDOObject object;
		try {
			object = (InternalCDOObject) transaction.getObject(id);
		} catch (ObjectNotFoundException e) {
			return; // another user deleted it
		}
		InternalCDORevision revision = object.cdoRevision(true);
		InternalCDORevision left = revision.copy();
		boolean changed = false;
		for (EStructuralFeature feature : left.getClassInfo().getAllPersistentFeatures()) {
			if (!(feature instanceof EReference reference) || !reference.isContainment()) {
				continue;
			}
			if (!feature.isMany()) {
				if (moved.contains(left.getValue(feature))) {
					left.setValue(feature, null);
					changed = true;
				}
				continue;
			}
			List<?> list = left.getListOrNull(feature);
			for (int i = list == null ? -1 : list.size() - 1; i >= 0; i--) {
				if (moved.contains(list.get(i))) {
					list.remove(i);
					changed = true;
				}
			}
		}
		if (changed) {
			transaction.getCleanRevisions().putIfAbsent(object, revision);
			object.cdoInternalSetRevision(left);
			object.cdoInternalPostLoad();
		}
	}
}
