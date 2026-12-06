package com.humanfactor.bindery.core;

import java.util.List;

import org.eclipse.emf.common.util.URI;

/**
 * The hierarchical, directory-like structure an engine uses to name and find documents (SPI-01).
 * The XMI engine's namespace is the file system's directory tree; shared engines also hold blobs and
 * document metadata in it (SH-04).
 */
public interface EDocumentNamespace {

	/** @return the top-level containers, such as workspace projects or repository roots */
	List<URI> getRoots() throws EDocumentException;

	/** @return the containers and documents directly inside {@code container} */
	List<URI> getChildren(URI container) throws EDocumentException;

	/** @return whether {@code uri} names a container rather than a document */
	boolean isContainer(URI uri) throws EDocumentException;

	/** @return whether anything exists at {@code uri} */
	boolean exists(URI uri) throws EDocumentException;
}
