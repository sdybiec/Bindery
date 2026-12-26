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
 * The CDO engine's own document overlays (04-icons.md, State overlays): Locked by you and Locked by someone else, from
 * the locks CDO reported to the document since it opened (ON-10), without asking the server. Locked by someone else
 * outranks Locked by you in their corner. An offline document holds no locks; its Pending commit, Out of date and
 * Conflict overlays are the ones {@code EDocumentImages} gives every document with a local copy.
 */
public final class CdoOverlayProvider implements EDocumentOverlayProvider {

	@Override
	public Set<DocumentOverlay> getOverlays(EDocument document) {
		return document instanceof CdoDocument cdo && !cdo.isOffline()
				? overlays(cdo.isLockedByYou(), cdo.isLockedByOthers())
				: Set.of();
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
}
