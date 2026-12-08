package com.humanfactor.bindery.core;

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
