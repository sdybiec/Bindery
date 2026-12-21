/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.ui;

import java.util.EnumSet;
import java.util.Set;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.ui.EDocumentImages.DocumentOverlay;
import com.humanfactor.emf.bindery.ui.EDocumentOverlayProvider;

/**
 * The CDO engine's own document overlays (04-icons.md, State overlays). Online: Locked by you and Locked by someone
 * else, from the locks CDO reported to the document since it opened (ON-10); Locked by someone else outranks Locked
 * by you in their corner. In offline mode (02-engines.md, CDO engine, Offline mode), as for the offline engines:
 * Pending commit while the local copy holds changes the server hasn't received, saved or not
 * ({@link CdoDocument#isCommitNeeded()}, OFF-01); Out of date while the server has a commit the local copy hasn't
 * taken ({@link CdoDocument#isOutOfDate()}, never true online); and Conflict from an Update or Sync that failed with
 * EDOC-702 until the conflicts are resolved (SH-09). Online, Pending commit would only repeat Unsaved, and an
 * offline document holds no locks. All answer from what the document already knows, without asking the server.
 */
public final class CdoOverlayProvider implements EDocumentOverlayProvider {

	@Override
	public Set<DocumentOverlay> getOverlays(EDocument document) {
		if (!(document instanceof CdoDocument cdo)) {
			return Set.of();
		}
		return overlays(cdo.isOffline(), cdo.isLockedByYou(), cdo.isLockedByOthers(), cdo.isCommitNeeded(),
				cdo.isOutOfDate(), cdo.hasConflicts());
	}

	/**
	 * @return the overlays of a document in offline mode, or online, given its state: offline, those of
	 *         {@link #offlineOverlays}; online, those of {@link #overlays(boolean, boolean)}
	 */
	public static Set<DocumentOverlay> overlays(boolean offline, boolean lockedByYou, boolean lockedByOthers,
			boolean commitNeeded, boolean outOfDate, boolean conflicts) {
		return offline ? offlineOverlays(commitNeeded, outOfDate, conflicts) : overlays(lockedByYou, lockedByOthers);
	}

	/** @return the overlays of an online document for locks you hold and locks others hold */
	public static Set<DocumentOverlay> overlays(boolean lockedByYou, boolean lockedByOthers) {
		Set<DocumentOverlay> overlays = EnumSet.noneOf(DocumentOverlay.class);
		if (lockedByOthers) {
			overlays.add(DocumentOverlay.LOCKED_BY_OTHERS);
		} else if (lockedByYou) {
			overlays.add(DocumentOverlay.LOCKED_BY_YOU);
		}
		return overlays;
	}

	/**
	 * @return the overlays of an offline document for changes the server hasn't received, newer commits on the
	 *         server, and unresolved conflicts
	 */
	public static Set<DocumentOverlay> offlineOverlays(boolean commitNeeded, boolean outOfDate, boolean conflicts) {
		Set<DocumentOverlay> overlays = EnumSet.noneOf(DocumentOverlay.class);
		if (commitNeeded) {
			overlays.add(DocumentOverlay.PENDING_COMMIT);
		}
		if (outOfDate) {
			overlays.add(DocumentOverlay.OUT_OF_DATE);
		}
		if (conflicts) {
			overlays.add(DocumentOverlay.CONFLICT);
		}
		return overlays;
	}
}
