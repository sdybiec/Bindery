/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.dialogs;

import java.util.Collection;
import java.util.List;
import java.util.StringJoiner;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.edit.provider.AdapterFactoryItemDelegator;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.provider.IItemPropertyDescriptor;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryLabelProvider;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.jface.viewers.ILabelProvider;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.FeatureConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentException;

/**
 * Resolve Conflicts (SH-09, 01-base-spi.md, Resolving conflicts): lists a document's elements in conflict, with
 * the values both users gave each feature they both changed, and lets the user choose Keep Mine or Keep Theirs for
 * each. Elements resolved together are chosen together ({@link EDocumentConflictChoices}). Resolve applies the
 * choices through {@link EDocumentConflicts#resolve}; Cancel leaves the conflicts as they are.
 */
public class EDocumentConflictDialog extends Dialog {

	/** {@link EDocumentLocationDialog#CONTROL_ID}s of the dialog's controls. */
	public static final String CONFLICTS_ID = "conflicts", FEATURES_ID = "features", NOTE_ID = "note",
			KEEP_MINE_ID = "keepMine", KEEP_THEIRS_ID = "keepTheirs", KEEP_ALL_MINE_ID = "keepAllMine",
			KEEP_ALL_THEIRS_ID = "keepAllTheirs";

	private final EDocument document;
	private final EDocumentConflictChoices choices;
	private final ComposedAdapterFactory adapterFactory;
	private final ILabelProvider labels;
	private final AdapterFactoryItemDelegator items;
	private Table conflictsTable;
	private Table featuresTable;
	private Label note;
	private Button keepMine;
	private Button keepTheirs;

	/** A dialog naming elements as the installed EMF item providers label them. */
	public EDocumentConflictDialog(Shell parent, EDocument document) {
		super(parent);
		this.document = document;
		EDocumentConflicts conflicts = document.getConflicts();
		this.choices = new EDocumentConflictChoices(conflicts == null ? List.of() : conflicts.getConflicts());
		this.adapterFactory = new ComposedAdapterFactory(ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
		this.labels = new AdapterFactoryLabelProvider(adapterFactory);
		this.items = new AdapterFactoryItemDelegator(adapterFactory);
		setShellStyle(getShellStyle() | SWT.RESIZE);
	}

	/** @return the choices, as the dialog shows them */
	public EDocumentConflictChoices getChoices() {
		return choices;
	}

	/** The introduction (03-errors.md, Message voice): what happened, to which document, by its display name. */
	public static String message(EDocument document) {
		return "Your changes to " + document.getDisplayName()
				+ " conflict with another user's. Choose whose changes to keep for each element.";
	}

	@Override
	protected void configureShell(Shell shell) {
		super.configureShell(shell);
		shell.setText("Resolve Conflicts");
	}

	@Override
	protected Control createDialogArea(Composite parent) {
		Composite area = (Composite) super.createDialogArea(parent);
		GridLayoutFactory.fillDefaults().numColumns(2).margins(10, 10).applyTo(area);

		Label intro = new Label(area, SWT.WRAP);
		intro.setText(message(document));
		GridDataFactory.fillDefaults().span(2, 1).hint(480, SWT.DEFAULT).applyTo(intro);

		conflictsTable = table(area, CONFLICTS_ID, "Element", "Keep");
		GridDataFactory.fillDefaults().grab(true, true).hint(360, 160).applyTo(conflictsTable);
		for (EDocumentConflict conflict : choices.getConflicts()) {
			TableItem item = new TableItem(conflictsTable, SWT.NONE);
			item.setData(conflict);
			item.setText(0, labels.getText(conflict.element()));
			item.setImage(0, labels.getImage(conflict.element()));
		}

		Composite buttons = new Composite(area, SWT.NONE);
		GridLayoutFactory.fillDefaults().applyTo(buttons);
		GridDataFactory.fillDefaults().align(SWT.FILL, SWT.BEGINNING).applyTo(buttons);
		keepMine = button(buttons, KEEP_MINE_ID, "Keep Mine", () -> chooseSelected(Resolution.KEEP_MINE));
		keepTheirs = button(buttons, KEEP_THEIRS_ID, "Keep Theirs", () -> chooseSelected(Resolution.KEEP_THEIRS));
		button(buttons, KEEP_ALL_MINE_ID, "Keep All Mine", () -> chooseAll(Resolution.KEEP_MINE));
		button(buttons, KEEP_ALL_THEIRS_ID, "Keep All Theirs", () -> chooseAll(Resolution.KEEP_THEIRS));

		note = new Label(area, SWT.WRAP);
		note.setData(EDocumentLocationDialog.CONTROL_ID, NOTE_ID);
		GridDataFactory.fillDefaults().span(2, 1).hint(480, SWT.DEFAULT).applyTo(note);

		featuresTable = table(area, FEATURES_ID, "Feature", "Mine", "Theirs");
		GridDataFactory.fillDefaults().span(2, 1).grab(true, true).hint(480, 100).applyTo(featuresTable);

		conflictsTable.addListener(SWT.Selection, e -> showSelected());
		if (conflictsTable.getItemCount() > 0) {
			conflictsTable.select(0);
		}
		refresh();
		return area;
	}

	@Override
	protected void createButtonsForButtonBar(Composite parent) {
		createButton(parent, IDialogConstants.OK_ID, "Resolve", true);
		createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
	}

	/** Resolve: applies the choices; a failure shows the error dialog and leaves this one open, to retry or cancel. */
	@Override
	protected void okPressed() {
		try {
			document.getConflicts().resolve(choices.getChoices(), null);
		} catch (EDocumentException e) {
			EDocumentDialogs.showError(getShell(), e);
			return;
		}
		super.okPressed();
	}

	@Override
	public boolean close() {
		boolean closed = super.close();
		if (closed) {
			labels.dispose();
			adapterFactory.dispose();
		}
		return closed;
	}

	private void chooseSelected(Resolution resolution) {
		for (TableItem item : conflictsTable.getSelection()) {
			choices.choose(((EDocumentConflict) item.getData()).element(), resolution);
		}
		refresh();
	}

	private void chooseAll(Resolution resolution) {
		choices.chooseAll(resolution);
		refresh();
	}

	private void refresh() {
		for (TableItem item : conflictsTable.getItems()) {
			EObject element = ((EDocumentConflict) item.getData()).element();
			item.setText(1, choices.getChoice(element) == Resolution.KEEP_THEIRS ? "Theirs" : "Mine");
		}
		showSelected();
	}

	/** Shows the selected element's features, what was deleted, and what it is chosen together with. */
	private void showSelected() {
		featuresTable.removeAll();
		TableItem[] selection = conflictsTable.getSelection();
		EDocumentConflict conflict = selection.length == 1 ? (EDocumentConflict) selection[0].getData() : null;
		boolean mineAllowed = selection.length > 0;
		for (TableItem item : selection) {
			mineAllowed &= choices.canKeepMine(((EDocumentConflict) item.getData()).element());
		}
		keepMine.setEnabled(mineAllowed);
		keepTheirs.setEnabled(selection.length > 0);
		if (conflict == null) {
			note.setText("");
			return;
		}
		StringJoiner text = new StringJoiner(" ");
		if (conflict.deleted()) {
			text.add("Another user deleted " + labels.getText(conflict.element()) + ", so only theirs can be kept.");
		} else if (conflict.features().isEmpty()) {
			text.add("You and another user changed different parts of " + labels.getText(conflict.element()) + ".");
		}
		List<EObject> together = choices.getTogether(conflict.element());
		if (!together.isEmpty()) {
			text.add("One change of theirs conflicts with your changes to " + names(together)
					+ " too, so they are kept or dropped together.");
			if (!choices.canKeepMine(conflict.element()) && !conflict.deleted()) {
				text.add("Another user deleted one of them, so only theirs can be kept.");
			}
		}
		note.setText(text.toString());
		for (FeatureConflict feature : conflict.features()) {
			TableItem item = new TableItem(featuresTable, SWT.NONE);
			item.setText(new String[] { featureName(conflict.element(), feature.feature()), text(feature.mine()),
					text(feature.theirs()) });
		}
		note.getParent().layout(true, true);
	}

	private String names(List<EObject> elements) {
		StringJoiner names = new StringJoiner(", ");
		for (EObject element : elements) {
			names.add(labels.getText(element));
		}
		return names.toString();
	}

	/** The feature's name as the editor's Properties view shows it, or its EMF name without a descriptor. */
	private String featureName(EObject element, EStructuralFeature feature) {
		IItemPropertyDescriptor descriptor = items.getPropertyDescriptor(element, feature);
		return descriptor != null ? descriptor.getDisplayName(element) : feature.getName();
	}

	/** A value as text: elements by their labels, lists joined, and an unset value as "none". */
	String text(Object value) {
		if (value == null) {
			return "none";
		}
		if (value instanceof EObject element) {
			return labels.getText(element);
		}
		if (value instanceof Collection<?> values) {
			StringJoiner joined = new StringJoiner(", ");
			for (Object each : values) {
				joined.add(text(each));
			}
			return values.isEmpty() ? "none" : joined.toString();
		}
		return String.valueOf(value);
	}

	private static Table table(Composite parent, String id, String... columns) {
		Table table = new Table(parent, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI);
		table.setData(EDocumentLocationDialog.CONTROL_ID, id);
		table.setHeaderVisible(true);
		table.setLinesVisible(true);
		for (String name : columns) {
			TableColumn column = new TableColumn(table, SWT.NONE);
			column.setText(name);
			column.setWidth(name.equals("Keep") ? 80 : 160);
		}
		return table;
	}

	private static Button button(Composite parent, String id, String text, Runnable action) {
		Button button = new Button(parent, SWT.PUSH);
		button.setText(text);
		button.setData(EDocumentLocationDialog.CONTROL_ID, id);
		button.addListener(SWT.Selection, e -> action.run());
		GridDataFactory.fillDefaults().applyTo(button);
		return button;
	}
}
