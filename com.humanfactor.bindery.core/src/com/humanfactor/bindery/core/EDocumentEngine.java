package com.humanfactor.bindery.core;

import java.util.Map;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;

/**
 * A persistence engine: an implementation of the base SPI on one storage technology (00-overview.md).
 * Implementations are named {@code <Engine>DocumentEngine}, such as {@code XmiDocumentEngine}, and
 * register their URI schemes with the {@code com.humanfactor.bindery.core.engines} extension point or
 * {@link EDocumentEngines#register}.
 */
public interface EDocumentEngine {

	/** @return the engine's short ID: {@code xmi}, {@code vellum}, {@code emfstore} or {@code cdo} */
	String getId();

	/** @return the engine's name in messages, such as "CDO"; fills {@code {engine}} in EDOC-102 */
	String getName();

	/**
	 * @return whether {@code uri} is a valid document address for this engine (SPI-02); for example
	 *         the XMI engine takes {@code platform:/resource} but not {@code platform:/plugin}
	 */
	boolean canHandle(URI uri);

	/** @return the hierarchical namespace of the documents this engine stores (SPI-01) */
	EDocumentNamespace getNamespace();

	/** @return the name of the document at {@code uri} for messages and titles */
	default String getDisplayName(URI uri) {
		return EDocumentNames.displayName(uri);
	}

	/** New (SPI-03): creates a document at {@code uri} holding {@code root}, and opens it. */
	EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/** Open (SPI-03): opens the document at {@code uri}. */
	EDocument open(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;
}
