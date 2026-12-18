/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.codegen.editor.tests;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jface.viewers.TreeViewer;

import com.humanfactor.emf.bindery.codegen.editor.tests.shelf.presentation.ShelfDocumentEditor;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.ui.EDocumentEditorSupport;

/**
 * The generated editor as an application customizes it for a large model: {@code documentOptions()} sets an eviction
 * budget (02-engines.md, Partitioning, Eviction). The tests set the budget and read what the editor shows.
 */
public class EvictingShelfEditor extends ShelfDocumentEditor {

	/** The budget and undo limit the next editor opens its document with. */
	static volatile int budget = 2;
	static volatile int undoPartitions = 8;

	/** What the editor said on its status line. */
	final List<String> notices = new CopyOnWriteArrayList<>();

	@Override
	protected Map<String, Object> documentOptions() {
		Map<String, Object> options = super.documentOptions();
		options.put(XmiDocumentEngine.OPTION_EVICTION_BUDGET, budget);
		options.put(XmiDocumentEngine.OPTION_UNDO_PARTITIONS, undoPartitions);
		return options;
	}

	@Override
	public void createModel() {
		super.createModel();
		if (documentSupport != null) {
			documentSupport.setStatusLine(message -> {
				notices.add(message);
				getEditorSite().getActionBars().getStatusLineManager().setMessage(message);
			});
		}
	}

	TreeViewer tree() {
		return selectionViewer;
	}

	EDocumentEditorSupport support() {
		return documentSupport;
	}

	/** The problems the editor shows for its resources, as its problem page would. */
	Map<?, ?> problems() {
		return resourceToDiagnosticMap;
	}
}
