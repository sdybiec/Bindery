/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.ui;

import java.util.EnumSet;
import java.util.Set;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.ui.EDocumentImages.DocumentOverlay;
import com.humanfactor.emf.bindery.ui.EDocumentOverlayProvider;

/**
 * The EMFStore engine's own document overlays (04-icons.md, State overlays): Pending commit while the local copy
 * holds operations the server hasn't received, saved or not ({@link EmfStoreDocument#isCommitNeeded()}, OFF-01);
 * Out of date once polling found a newer version on the server or the server refused a Commit for it (EDOC-703,
 * {@link EmfStoreDocument#isOutOfDate()}); and Conflict from an Update or Sync that failed with EDOC-702 until the
 * conflicts are resolved (SH-09, {@link EmfStoreDocument#hasConflicts()}). All three answer from what the document
 * already knows, without asking the server. Where Conflict and Out of date share their corner, Conflict is drawn
 * ({@code EDocumentImages} ranks them). No Checked out: every open EMFStore document has a local copy.
 */
public final class EmfStoreOverlayProvider implements EDocumentOverlayProvider {

	@Override
	public Set<DocumentOverlay> getOverlays(EDocument document) {
		if (!(document instanceof EmfStoreDocument emfStore)) {
			return Set.of();
		}
		return overlays(emfStore.isCommitNeeded(), emfStore.hasConflicts(), emfStore.isOutOfDate());
	}

	/** @return the overlays for pending changes, unresolved conflicts and newer versions on the server */
	public static Set<DocumentOverlay> overlays(boolean commitNeeded, boolean conflicts, boolean outOfDate) {
		Set<DocumentOverlay> overlays = EnumSet.noneOf(DocumentOverlay.class);
		if (commitNeeded) {
			overlays.add(DocumentOverlay.PENDING_COMMIT);
		}
		if (conflicts) {
			overlays.add(DocumentOverlay.CONFLICT);
		}
		if (outOfDate) {
			overlays.add(DocumentOverlay.OUT_OF_DATE);
		}
		return overlays;
	}
}
