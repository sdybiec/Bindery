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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer.Answer;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Purpose;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Request;

/**
 * The document actions of a generated editor (01-base-spi.md, Edit and editor code generation): New, Open,
 * Save, Save As..., Save On..., Open From... and Close, on the base SPI only, so they work with any engine.
 * They ask the user through an {@link EDocumentLocationChooser} and an {@link EDocumentCloseConfirmer}
 * (Prompts), so they run without dialogs in tests and headless code.
 * <p>
 * Each action returns what the editor goes on with, or {@code null} or {@code false} if the user cancelled.
 * Failures throw {@link EDocumentException} with a catalog code (SPI-07), for the editor to show.
 */
public class EDocumentActions {

	private final EDocumentEngines engines;
	private final EDocumentEngine localEngine;
	private final EDocumentLocationChooser chooser;
	private final EDocumentCloseConfirmer confirmer;
	private final Map<String, ?> options;

	/**
	 * @param engines     the engines Save On... and Open From... offer
	 * @param localEngine the engine New and Open use, such as the XMI engine
	 * @param chooser     chooses document URIs
	 * @param confirmer   asks about unsaved changes on Close
	 * @param options     the options every action passes to the SPI, such as
	 *                    {@link EDocument#OPTION_WARNING_HANDLER}; may be empty
	 */
	public EDocumentActions(EDocumentEngines engines, EDocumentEngine localEngine, EDocumentLocationChooser chooser,
			EDocumentCloseConfirmer confirmer, Map<String, ?> options) {
		this.engines = Objects.requireNonNull(engines, "engines");
		this.localEngine = Objects.requireNonNull(localEngine, "localEngine");
		this.chooser = Objects.requireNonNull(chooser, "chooser");
		this.confirmer = Objects.requireNonNull(confirmer, "confirmer");
		this.options = options == null ? Map.of() : Map.copyOf(options);
	}

	/**
	 * New (SPI-03): creates a document holding {@code root} where the user chooses, on the local engine.
	 *
	 * @return the new document, or {@code null} if the user cancelled
	 */
	public EDocument newDocument(EObject root, Monitor monitor) throws EDocumentException {
		URI uri = choose(Purpose.NEW, null, List.of(localEngine));
		return uri == null ? null : engines.create(uri, root, options, monitor);
	}

	/**
	 * Open (SPI-03): opens the document the user chooses on the local engine.
	 *
	 * @return the document, or {@code null} if the user cancelled
	 */
	public EDocument open(Monitor monitor) throws EDocumentException {
		URI uri = choose(Purpose.OPEN, null, List.of(localEngine));
		return uri == null ? null : engines.open(uri, options, monitor);
	}

	/**
	 * Open From... (SPI-10): opens the document the user chooses on any configured engine.
	 *
	 * @return the document, or {@code null} if the user cancelled
	 */
	public EDocument openFrom(Monitor monitor) throws EDocumentException {
		URI uri = choose(Purpose.OPEN_FROM, null, allEngines());
		return uri == null ? null : engines.open(uri, options, monitor);
	}

	/** Save (SPI-03). */
	public void save(EDocument document, Monitor monitor) throws EDocumentException {
		document.save(options, monitor);
	}

	/**
	 * Save As... (SPI-03): saves the document where the user chooses on its own engine; the document takes
	 * that URI.
	 *
	 * @return whether it was saved; {@code false} if the user cancelled
	 */
	public boolean saveAs(EDocument document, Monitor monitor) throws EDocumentException {
		URI uri = choose(Purpose.SAVE_AS, document, List.of(document.getEngine()));
		if (uri == null) {
			return false;
		}
		document.saveAs(uri, options, monitor);
		return true;
	}

	/**
	 * Save On... (SPI-09): saves the document where the user chooses on another engine. The original
	 * closes, and the editor goes on with the returned document, as after Save As....
	 *
	 * @return the new document, or {@code null} if the user cancelled
	 */
	public EDocument saveOn(EDocument document, Monitor monitor) throws EDocumentException {
		List<EDocumentEngine> others = new ArrayList<>(allEngines());
		others.remove(document.getEngine());
		URI uri = choose(Purpose.SAVE_ON, document, others);
		return uri == null ? null : document.saveOn(uri, options, monitor);
	}

	/**
	 * Close (SPI-03). If the document has unsaved changes, asks the user whether to save or discard them
	 * (02-engines.md, Closing with unsaved changes).
	 *
	 * @return whether the document closed; {@code false} if the user cancelled
	 * @throws EDocumentException if saving failed or a warning was cancelled; the document stays open with
	 *                            its changes
	 */
	public boolean close(EDocument document, Monitor monitor) throws EDocumentException {
		if (!document.isOpen()) {
			return true;
		}
		UnsavedChanges unsavedChanges = UnsavedChanges.DISCARD;
		if (document.isSaveNeeded()) {
			Answer answer = confirmer.confirm(document);
			if (answer == null || answer == Answer.CANCEL) {
				return false;
			}
			unsavedChanges = answer == Answer.SAVE ? UnsavedChanges.SAVE : UnsavedChanges.DISCARD;
		}
		document.close(unsavedChanges, options, monitor);
		return true;
	}

	/** @return every registered engine, each once, in the order of their schemes */
	List<EDocumentEngine> allEngines() {
		List<EDocumentEngine> all = new ArrayList<>();
		for (String scheme : engines.getSchemes()) {
			engines.findEngine(scheme).filter(engine -> !all.contains(engine)).ifPresent(all::add);
		}
		return all;
	}

	private URI choose(Purpose purpose, EDocument document, List<EDocumentEngine> offered) {
		return chooser.choose(new Request(purpose, document, offered));
	}
}
