package com.humanfactor.bindery.engine.xmi;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.URIConverter;

import com.humanfactor.bindery.core.EDocument;
import com.humanfactor.bindery.core.EDocumentDiagnostic;
import com.humanfactor.bindery.core.EDocumentEngine;
import com.humanfactor.bindery.core.EDocumentEngines;
import com.humanfactor.bindery.core.EDocumentError;
import com.humanfactor.bindery.core.EDocumentException;
import com.humanfactor.bindery.core.EDocumentNamespace;
import com.humanfactor.bindery.core.EDocumentWarningHandler;

/**
 * The Bindery XMI engine: stores each document as XMI files on disk with EMF's own serialization
 * (FS-01). It is the default engine and always available (FS-02). Its namespace is the file system's
 * directory tree, and its URIs use the {@code file:} and {@code platform:/resource} schemes (SPI-01,
 * SPI-02).
 * <p>
 * Not yet here: Tessera partitioning (FS-03) and attachments (FS-04).
 */
public class XmiDocumentEngine implements EDocumentEngine {

	/** The engine's short ID. */
	public static final String ID = "xmi";

	private final Supplier<EDocumentEngines> engines;
	private final Map<URI, XmiDocument> openDocuments = new HashMap<>();
	private final XmiNamespace namespace = new XmiNamespace(this);

	/** Creates the engine for the shared registry; this is what the extension point does. */
	public XmiDocumentEngine() {
		this(EDocumentEngines::getDefault);
	}

	/** Creates the engine for a given registry, which Save On... uses to find the target engine. */
	public XmiDocumentEngine(Supplier<EDocumentEngines> engines) {
		this.engines = engines;
	}

	@Override
	public String getId() {
		return ID;
	}

	@Override
	public String getName() {
		return "XMI";
	}

	/** Accepts absolute {@code file:} URIs and {@code platform:/resource} URIs (SPI-02). */
	@Override
	public boolean canHandle(URI uri) {
		return uri != null && (uri.isFile() && !uri.isRelative() || uri.isPlatformResource());
	}

	@Override
	public EDocumentNamespace getNamespace() {
		return namespace;
	}

	/**
	 * New (SPI-03): writes a new XMI document holding {@code root} and opens it. If a document already
	 * exists at {@code uri}, the warning handler is asked whether to replace it (EDOC-103).
	 *
	 * @throws EDocumentException EDOC-103 if replacing was cancelled, which leaves the existing document
	 *                            as it was; EDOC-102 if this engine does not take {@code uri}
	 */
	@Override
	public synchronized EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (root == null) {
			throw new IllegalArgumentException("A new document needs a root element");
		}
		checkAddress(uri);
		if (exists(uri)) {
			EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
		}
		XmiDocument document = new XmiDocument(this, uri, options);
		document.create(root, monitor(monitor));
		openDocuments.put(uri, document);
		return document;
	}

	/**
	 * Open (SPI-03). If the document is already open, returns the open document (EDOC-105).
	 *
	 * @throws EDocumentException EDOC-101, EDOC-201, EDOC-301, EDOC-302 or EDOC-502; EDOC-303 if
	 *                            references could not be resolved and the warning handler cancelled
	 */
	@Override
	public synchronized EDocument open(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkAddress(uri);
		XmiDocument open = openDocuments.get(uri);
		if (open != null) {
			return open;
		}
		XmiDocument document = new XmiDocument(this, uri, options);
		document.load(monitor(monitor));
		openDocuments.put(uri, document);
		return document;
	}

	/** @return the registry that Save On... uses to find the target engine */
	EDocumentEngines getEngines() {
		return engines.get();
	}

	synchronized void moved(URI from, URI to, XmiDocument document) {
		openDocuments.remove(from, document);
		openDocuments.put(to, document);
	}

	synchronized void closed(URI uri, XmiDocument document) {
		// Only this document: New or Save As... may have replaced it at the same URI.
		openDocuments.remove(uri, document);
	}

	boolean exists(URI uri) {
		return URIConverter.INSTANCE.exists(uri, null);
	}

	void checkAddress(URI uri) throws EDocumentException {
		if (!canHandle(uri)) {
			throw diagnostic(EDocumentError.INVALID_URI, uri).value("engine", getName()).toException();
		}
	}

	EDocumentDiagnostic.Builder diagnostic(EDocumentError error, URI uri) {
		return EDocumentDiagnostic.of(error).document(uri, getDisplayName(uri)).engine(ID);
	}

	private static Monitor monitor(Monitor monitor) {
		return monitor != null ? monitor : new BasicMonitor();
	}
}
