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

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.eclipse.emf.common.EMFPlugin;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;

import com.humanfactor.emf.bindery.core.internal.EngineExtensionReader;

/**
 * Finds the engine that owns a URI by its scheme (SPI-02), and opens or creates documents on any
 * configured engine (SPI-10, Open From...). In Eclipse, engines come from the
 * {@code com.humanfactor.emf.bindery.core.engines} extension point; standalone code registers them with
 * {@link #register}.
 */
public final class EDocumentEngines {

	private static EDocumentEngines defaultInstance;

	private final Map<String, Supplier<EDocumentEngine>> suppliers = new LinkedHashMap<>();
	private final Map<String, EDocumentEngine> engines = new LinkedHashMap<>();
	private final EDocumentListeners<EDocumentEnginesListener> listeners = new EDocumentListeners<>();
	/** The documents this registry opened or created that are still open, by URI (EDOC-105). */
	private final Map<URI, EDocument> open = new HashMap<>();
	/**
	 * Tells this registry's listeners when one of its documents closes (SPI-11), and keeps {@link #open} up to date:
	 * Save As... moves a document to its new URI, and Close forgets it.
	 */
	private final EDocumentListener closeReporter = new EDocumentListener() {
		@Override
		public void saved(EDocument document) {
			synchronized (open) {
				open.values().removeIf(each -> each == document);
				open.put(document.getURI(), document);
			}
		}

		@Override
		public void closed(EDocument document) {
			document.removeListener(this);
			synchronized (open) {
				open.values().removeIf(each -> each == document);
			}
			listeners.fire(l -> l.closed(document));
		}
	};

	/** Creates an empty registry; most code uses {@link #getDefault()}. */
	public EDocumentEngines() {
	}

	/** @return the shared registry, filled from the extension registry when Eclipse is running */
	public static synchronized EDocumentEngines getDefault() {
		if (defaultInstance == null) {
			defaultInstance = new EDocumentEngines();
			if (EMFPlugin.IS_ECLIPSE_RUNNING) {
				EngineExtensionReader.readInto(defaultInstance);
			}
		}
		return defaultInstance;
	}

	/**
	 * Registers {@code engine} for {@code schemes}, such as {@code "cdo"}.
	 *
	 * @throws IllegalStateException if another engine already owns one of the schemes
	 */
	public synchronized void register(EDocumentEngine engine, String... schemes) {
		register(() -> engine, schemes);
		for (String scheme : schemes) {
			engines.put(normalize(scheme), engine);
		}
	}

	/**
	 * Registers an engine that is created the first time one of its schemes is used.
	 *
	 * @throws IllegalStateException if another engine already owns one of the schemes
	 */
	public synchronized void register(Supplier<EDocumentEngine> engine, String... schemes) {
		if (schemes.length == 0) {
			throw new IllegalArgumentException("An engine needs at least one URI scheme");
		}
		for (String scheme : schemes) {
			if (suppliers.containsKey(normalize(scheme))) {
				throw new IllegalStateException("The URI scheme '" + scheme + "' already has an engine");
			}
		}
		Supplier<EDocumentEngine> once = memoize(engine);
		for (String scheme : schemes) {
			suppliers.put(normalize(scheme), once);
		}
	}

	/** One engine instance however many schemes it owns, such as the XMI engine's file and platform. */
	private static Supplier<EDocumentEngine> memoize(Supplier<EDocumentEngine> supplier) {
		return new Supplier<>() {
			private EDocumentEngine engine;

			@Override
			public synchronized EDocumentEngine get() {
				if (engine == null) {
					engine = supplier.get();
				}
				return engine;
			}
		};
	}

	/** Removes the engine for {@code scheme}, if any. */
	public synchronized void unregister(String scheme) {
		suppliers.remove(normalize(scheme));
		engines.remove(normalize(scheme));
	}

	/** @return the schemes that have an engine, in registration order */
	public synchronized Collection<String> getSchemes() {
		return List.copyOf(suppliers.keySet());
	}

	/** @return the engine for {@code scheme}, if one is registered */
	public synchronized Optional<EDocumentEngine> findEngine(String scheme) {
		if (scheme == null) {
			return Optional.empty();
		}
		String key = normalize(scheme);
		EDocumentEngine engine = engines.get(key);
		if (engine == null) {
			Supplier<EDocumentEngine> supplier = suppliers.get(key);
			if (supplier == null) {
				return Optional.empty();
			}
			engine = supplier.get();
			engines.put(key, engine);
		}
		return Optional.of(engine);
	}

	/**
	 * @return the engine that owns {@code uri}
	 * @throws EDocumentException EDOC-104 if no engine is configured for the URI's scheme, or EDOC-102
	 *                            if the engine does not accept the URI
	 */
	public EDocumentEngine getEngine(URI uri) throws EDocumentException {
		String scheme = uri.scheme();
		EDocumentEngine engine = findEngine(scheme).orElseThrow(
				() -> EDocumentDiagnostic.of(EDocumentError.NO_ENGINE_FOR_SCHEME).document(uri)
						.value("scheme", scheme == null ? uri.toString() : scheme).toException());
		if (!engine.canHandle(uri)) {
			throw EDocumentDiagnostic.of(EDocumentError.INVALID_URI).document(uri, engine.getDisplayName(uri))
					.engine(engine.getId()).value("engine", engine.getName()).toException();
		}
		return engine;
	}

	/**
	 * Adds a listener told about every document created or opened through this registry, and when it
	 * closes (SPI-11). Adding one already added does nothing.
	 */
	public void addListener(EDocumentEnginesListener listener) {
		listeners.add(listener);
	}

	/** Removes a listener added with {@link #addListener}, if it is there. */
	public void removeListener(EDocumentEnginesListener listener) {
		listeners.remove(listener);
	}

	/**
	 * Open From... (SPI-10): opens the document at {@code uri} on whichever engine owns it. If it is already open,
	 * the engine returns the open document as it is (EDOC-105).
	 */
	public EDocument open(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		return opened(getEngine(uri).open(uri, options, monitor));
	}

	/**
	 * @return the document at {@code uri} that this registry opened or created and that is still open, or empty;
	 *         Open returns it as it is, and New and Save On... refuse its URI (EDOC-105)
	 */
	public Optional<EDocument> getOpen(URI uri) {
		synchronized (open) {
			// By the address each has now: Share, and moving a document or a folder above it, change it (DIR-01).
			return open.values().stream().filter(document -> document.isOpen() && document.getURI().equals(uri))
					.findFirst();
		}
	}

	/** Fails with EDOC-105 if this registry has the document at {@code uri} open, so New and Save On... never replace it. */
	private void checkNotOpen(URI uri) throws EDocumentException {
		Optional<EDocument> already = getOpen(uri);
		if (already.isPresent()) {
			EDocument document = already.get();
			throw EDocumentDiagnostic.of(EDocumentError.ALREADY_OPEN).document(uri, document.getDisplayName())
					.engine(document.getEngine().getId()).toException();
		}
	}

	private EDocument track(EDocument document) {
		synchronized (open) {
			open.put(document.getURI(), document);
		}
		return document;
	}

	private EDocument opened(EDocument document) {
		track(document);
		document.addListener(closeReporter);
		listeners.fire(l -> l.opened(document));
		return document;
	}

	private EDocument created(EDocument document) {
		track(document);
		document.addListener(closeReporter);
		listeners.fire(l -> l.created(document));
		return document;
	}

	/**
	 * Save On... (SPI-09): copies {@code source}'s root element to a new document at {@code target} on
	 * whichever engine owns that URI, with the content of its attachments
	 * ({@link EDocumentAttachments#OPTION_CONTENT_SOURCE}, FS-04). Then {@code source} closes, discarding its
	 * changes, which the new document has; its stored document is left as it was. If closing fails,
	 * {@code source} stays open and the new document is still returned: the copy is made. Before copying, it
	 * asks the warning handler about each of {@code source}'s {@link EDocument#getFeatures() features}, which
	 * the copy leaves behind (EDOC-801). A shared engine also asks about the documents outside its project that
	 * {@code source} links to (EDOC-804, {@link EDocumentLinkHandler}).
	 *
	 * @throws EDocumentException EDOC-105 if this registry has a document at {@code target} open; EDOC-801 if
	 *                            leaving a feature behind was cancelled; EDOC-804 if the
	 *                            question about linked documents was; otherwise the target
	 *                            engine's own error, such as EDOC-103 if a document already exists at
	 *                            {@code target}, EDOC-404 if it cannot store an attachment's content, or
	 *                            EDOC-802 if the move failed for another reason. {@code source} stays open,
	 *                            unchanged, in every case.
	 */
	public EDocument saveOn(EDocument source, URI target, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		EDocumentEngine engine = getEngine(target);
		checkNotOpen(target);
		for (EDocumentFeature feature : source.getFeatures()) {
			EDocumentWarningHandler.confirm(options, EDocumentDiagnostic.of(EDocumentError.FEATURE_NOT_CARRIED)
					.document(source.getURI(), source.getDisplayName()).engine(engine.getId())
					.value("target", engine.getName()).value("feature", feature.getLabel()).build());
		}
		EObject copy = EcoreUtil.copy(source.getRoot());
		// The target stores the content of every attachment value from the original's (FS-04).
		Map<String, Object> createOptions = options == null ? new HashMap<>() : new HashMap<>(options);
		createOptions.put(EDocumentAttachments.OPTION_CONTENT_SOURCE, source.getAttachments());
		// A shared engine asks about links to other documents, which the copy doesn't have in full (DIR-05).
		createOptions.put(EDocumentLinks.OPTION_ORIGINAL, source);
		EDocument created;
		try {
			created = created(engine.create(target, copy, createOptions, monitor));
		} catch (RuntimeException e) {
			throw EDocumentDiagnostic.of(EDocumentError.MOVE_FAILED)
					.document(source.getURI(), source.getDisplayName()).engine(engine.getId())
					.value("target", engine.getName()).value("detail", "the target engine stopped unexpectedly")
					.cause(e).toException();
		}
		try {
			source.close(EDocument.UnsavedChanges.DISCARD, options, monitor);
		} catch (EDocumentException | RuntimeException e) {
			// The original stays open, as isOpen() shows; the new document holds the model either way.
		}
		return created;
	}

	/**
	 * New (SPI-03) on whichever engine owns {@code uri}.
	 *
	 * @throws EDocumentException EDOC-105 if this registry has a document at {@code uri} open; otherwise the
	 *                            engine's own error
	 */
	public EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		checkNotOpen(uri);
		return created(getEngine(uri).create(uri, root, options, monitor));
	}

	private static String normalize(String scheme) {
		return scheme.toLowerCase(Locale.ROOT);
	}
}
