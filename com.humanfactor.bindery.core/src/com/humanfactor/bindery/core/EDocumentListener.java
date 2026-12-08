package com.humanfactor.bindery.core;

/**
 * Hears what happens to one open document (SPI-11). Every method does nothing by default. Methods are
 * called after the work is done, on the thread that did it, which for {@link #updated} may not be the
 * UI thread.
 *
 * @see EDocument#addListener(EDocumentListener)
 * @see EDocumentEnginesListener
 */
public interface EDocumentListener {

	/** After Save or Save As...; after Save As... the document already has its new URI. */
	default void saved(EDocument document) {
	}

	/** After Close. */
	default void closed(EDocument document) {
	}

	/** After a shared engine brought other users' changes into the open document (SH-06). */
	default void updated(EDocument document) {
	}

	/** After a shared engine committed the document's changes to its server. */
	default void committed(EDocument document) {
	}
}
