/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core;

/**
 * What a document can hold beyond its model and attachments, which Save On... (SPI-09) doesn't carry to the
 * target: it copies the model and the attachments' content only. {@link EDocument#getFeatures()} says which a
 * document holds, and Save On... asks before leaving one behind (EDOC-801).
 */
public enum EDocumentFeature {

	/** The versions committed to a server: Vellum, EMFStore and CDO keep them; a copy starts its own history. */
	VERSION_HISTORY("version history");

	private final String label;

	EDocumentFeature(String label) {
		this.label = label;
	}

	/** @return how messages name the feature, such as "version history" in EDOC-801 */
	public String getLabel() {
		return label;
	}
}
