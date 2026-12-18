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
 * An element's sharing state (SH-08), from {@link EDocument#getObjectState}. Editors show each but
 * {@link #CLEAN} with an element overlay (04-icons.md, Element overlays).
 */
public enum EDocumentObjectState {
	/** Added since the last commit. */
	NEW,
	/** Unchanged since the last commit. */
	CLEAN,
	/** Changed since the last commit. */
	CHANGED,
	/** An Update left a conflict on it to resolve. */
	CONFLICT,
	/** A proxy the engine has not fetched from its server yet. */
	NOT_LOADED
}
