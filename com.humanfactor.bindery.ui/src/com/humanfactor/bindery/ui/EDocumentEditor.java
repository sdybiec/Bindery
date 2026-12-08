package com.humanfactor.bindery.ui;

import com.humanfactor.bindery.core.EDocument;

/**
 * An editor of a Bindery document (01-base-spi.md, Editors). Generated editors implement it, so the
 * Save On... and Open From... commands work with them: Save On... finds the document with
 * {@link #getDocument()}, and the editor goes on with the new document through {@link #setDocument}.
 */
public interface EDocumentEditor {

	/** @return the document the editor shows */
	EDocument getDocument();

	/**
	 * The editor goes on with {@code document} in place of the one it showed, which Save On... (SPI-09) has
	 * closed: it shows the new document's model, editing domain and name.
	 */
	void setDocument(EDocument document);
}
