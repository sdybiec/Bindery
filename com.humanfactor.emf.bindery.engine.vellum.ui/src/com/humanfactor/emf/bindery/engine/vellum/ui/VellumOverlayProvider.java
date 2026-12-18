/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum.ui;

import java.util.EnumSet;
import java.util.Set;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.ui.EDocumentImages.DocumentOverlay;
import com.humanfactor.emf.bindery.ui.EDocumentOverlayProvider;

/**
 * The Vellum engine's own document overlays (04-icons.md): Pending commit while the local copy holds changes the
 * server hasn't received, and Conflict from an Update or Sync that conflicted until the conflicts are resolved
 * (SH-09). Both answer from the local copy, without asking the server.
 */
public final class VellumOverlayProvider implements EDocumentOverlayProvider {

	@Override
	public Set<DocumentOverlay> getOverlays(EDocument document) {
		if (!(document instanceof VellumDocument vellum)) {
			return Set.of();
		}
		return overlays(vellum.isCommitNeeded(), vellum.hasConflicts(), vellum.isOutOfDate());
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
