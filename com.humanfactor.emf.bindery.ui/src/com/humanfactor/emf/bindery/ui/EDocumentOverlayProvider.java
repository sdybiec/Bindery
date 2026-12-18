/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui;

import java.util.Set;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.ui.EDocumentImages.DocumentOverlay;

/**
 * Gives the state overlays of 04-icons.md that only an engine can tell, such as CDO's Locked by you and Locked by
 * someone else. An engine's UI bundle names one in the {@code com.humanfactor.emf.bindery.ui.engines} extension point;
 * {@link EDocumentImages#decorate(org.eclipse.jface.resource.ImageDescriptor, EDocument)} adds its overlays to
 * those every document has.
 */
@FunctionalInterface
public interface EDocumentOverlayProvider {

	/**
	 * Called on the UI thread, often: answer from what the document already knows, without asking its server.
	 *
	 * @param document an open document of the provider's engine
	 * @return the overlays {@code document} calls for, at most one for each corner; empty for none
	 */
	Set<DocumentOverlay> getOverlays(EDocument document);
}
