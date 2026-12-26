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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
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
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;

/**
 * Duplicate Keys (SH-10, 01-base-spi.md, Deciding duplicate keys): lists the keys that several of a document's elements
 * share, with what differs between those elements, and lets the user keep all of them, mine or theirs. Nothing is chosen
 * to begin with. Resolve applies the choices made through {@link EDocumentConflicts#resolveKeys} and leaves the other
 * duplicates to be decided; Cancel changes nothing.
 */
public class EDocumentKeyConflictDialog extends Dialog {

	/** {@link EDocumentLocationDialog#CONTROL_ID}s of the dialog's controls. */
	public static final String DUPLICATES_ID = "duplicates", DIFFERENCES_ID = "differences", NOTE_ID = "note",
			KEEP_ALL_ID = "keepAll", KEEP_MINE_ID = "keepMine", KEEP_THEIRS_ID = "keepTheirs";

	private final EDocument document;
	private final EDocumentKeyConflictChoices choices;
	private final ElementTexts texts = new ElementTexts();
	private Table duplicates;
	private Table differences;
	private Label note;
	private Button keepAll;
	private Button keepMine;
	private Button keepTheirs;

	/** A dialog naming elements as the installed EMF item providers label them. */
	public EDocumentKeyConflictDialog(Shell parent, EDocument document) {
		super(parent);
		this.document = document;
		EDocumentConflicts conflicts = document.getConflicts();
		this.choices = new EDocumentKeyConflictChoices(conflicts == null ? List.of() : conflicts.getKeyConflicts());
		setShellStyle(getShellStyle() | SWT.RESIZE);
	}

	/** @return the choices, as the dialog shows them */
	public EDocumentKeyConflictChoices getChoices() {
		return choices;
	}

	/** The introduction (03-errors.md, Message voice): what happened, to which document, by its display name. */
	public static String message(EDocument document) {
		return "Some elements in " + document.getDisplayName()
				+ " have the same key. Choose which to keep, or cancel and give one of them another key.";
	}

	@Override
	protected void configureShell(Shell shell) {
		super.configureShell(shell);
		shell.setText("Duplicate Keys");
	}

	@Override
	protected Control createDialogArea(Composite parent) {
		Composite area = (Composite) super.createDialogArea(parent);
		GridLayoutFactory.fillDefaults().numColumns(2).margins(10, 10).applyTo(area);

		Label intro = new Label(area, SWT.WRAP);
		intro.setText(message(document));
		GridDataFactory.fillDefaults().span(2, 1).hint(480, SWT.DEFAULT).applyTo(intro);

		duplicates = EDocumentConflictDialog.table(area, DUPLICATES_ID, "Key", "In", "Keep");
		GridDataFactory.fillDefaults().grab(true, true).hint(420, 120).applyTo(duplicates);
		for (EDocumentKeyConflict conflict : choices.getConflicts()) {
			TableItem item = new TableItem(duplicates, SWT.NONE);
			item.setData(conflict);
			item.setText(0, texts.text(conflict.values()));
			item.setImage(0, texts.image(conflict.mine().get(0)));
			item.setText(1, conflict.owner() == null ? document.getDisplayName()
					: texts.text(conflict.owner()) + ", " + texts.name(conflict.owner(), conflict.reference()));
		}

		Composite buttons = new Composite(area, SWT.NONE);
		GridLayoutFactory.fillDefaults().applyTo(buttons);
		GridDataFactory.fillDefaults().align(SWT.FILL, SWT.BEGINNING).applyTo(buttons);
		keepAll = button(buttons, KEEP_ALL_ID, "Keep All", Resolution.KEEP_ALL);
		keepMine = button(buttons, KEEP_MINE_ID, "Keep Mine", Resolution.KEEP_MINE);
		keepTheirs = button(buttons, KEEP_THEIRS_ID, "Keep Theirs", Resolution.KEEP_THEIRS);

		note = new Label(area, SWT.WRAP);
		note.setData(EDocumentLocationDialog.CONTROL_ID, NOTE_ID);
		GridDataFactory.fillDefaults().span(2, 1).hint(480, SWT.DEFAULT).applyTo(note);

		differences = EDocumentConflictDialog.table(area, DIFFERENCES_ID, "Feature");
		GridDataFactory.fillDefaults().span(2, 1).grab(true, true).hint(480, 120).applyTo(differences);

		duplicates.addListener(SWT.Selection, e -> showSelected());
		if (duplicates.getItemCount() > 0) {
			duplicates.select(0);
		}
		return area;
	}

	@Override
	protected void createButtonsForButtonBar(Composite parent) {
		createButton(parent, IDialogConstants.OK_ID, "Resolve", true);
		createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CANCEL_LABEL, false);
		refresh();
	}

	@Override
	protected void okPressed() {
		document.getConflicts().resolveKeys(choices.getChoices());
		super.okPressed();
	}

	@Override
	public boolean close() {
		boolean closed = super.close();
		if (closed) {
			texts.dispose();
		}
		return closed;
	}

	private Button button(Composite parent, String id, String text, Resolution resolution) {
		return EDocumentConflictDialog.button(parent, id, text, () -> {
			for (EDocumentKeyConflict conflict : selected()) {
				choices.choose(conflict, resolution);
			}
			refresh();
		});
	}

	private List<EDocumentKeyConflict> selected() {
		List<EDocumentKeyConflict> selected = new ArrayList<>();
		for (TableItem item : duplicates.getSelection()) {
			selected.add((EDocumentKeyConflict) item.getData());
		}
		return selected;
	}

	private void refresh() {
		for (TableItem item : duplicates.getItems()) {
			Resolution choice = choices.getChoice((EDocumentKeyConflict) item.getData());
			item.setText(2, choice == null ? "Undecided" : switch (choice) {
			case KEEP_ALL -> "All";
			case KEEP_MINE -> "Mine";
			case KEEP_THEIRS -> "Theirs";
			});
		}
		getButton(IDialogConstants.OK_ID).setEnabled(!choices.getChoices().isEmpty());
		showSelected();
	}

	/** Shows what the selected duplicate's elements differ in, and what each choice would do. */
	private void showSelected() {
		List<EDocumentKeyConflict> selected = selected();
		enable(keepAll, selected, Resolution.KEEP_ALL);
		enable(keepMine, selected, Resolution.KEEP_MINE);
		enable(keepTheirs, selected, Resolution.KEEP_THEIRS);
		differences.removeAll();
		while (differences.getColumnCount() > 1) {
			differences.getColumn(1).dispose();
		}
		if (selected.size() != 1) {
			note.setText("");
			return;
		}
		EDocumentKeyConflict conflict = selected.get(0);
		note.setText(note(conflict));
		List<EObject> elements = new ArrayList<>(conflict.mine());
		elements.addAll(conflict.theirs());
		for (EObject element : elements) {
			TableColumn column = new TableColumn(differences, SWT.NONE);
			column.setText(conflict.mine().contains(element) ? "Mine" : "Theirs");
			column.setWidth(160);
		}
		for (EStructuralFeature feature : differing(elements)) {
			TableItem item = new TableItem(differences, SWT.NONE);
			for (int i = 0; i < elements.size(); i++) {
				EObject element = elements.get(i);
				if (element.eClass().getEAllStructuralFeatures().contains(feature)) {
					item.setText(0, texts.name(element, feature));
					item.setText(i + 1, texts.text(element.eGet(feature)));
				}
			}
		}
		note.getParent().layout(true, true);
	}

	private void enable(Button button, List<EDocumentKeyConflict> selected, Resolution resolution) {
		button.setEnabled(!selected.isEmpty() && selected.stream().allMatch(c -> choices.canChoose(c, resolution)));
	}

	private String note(EDocumentKeyConflict conflict) {
		StringJoiner text = new StringJoiner(" ");
		boolean mine = choices.canChoose(conflict, Resolution.KEEP_MINE);
		boolean theirs = choices.canChoose(conflict, Resolution.KEEP_THEIRS);
		if (conflict.theirs().isEmpty()) {
			text.add("All of them are yours.");
		}
		if (conflict.rejected()) {
			text.add("They can't be committed with the same key." + (mine || theirs ? "" : " Give one another key."));
		}
		if (mine || theirs) {
			String kept = mine && theirs ? "Keep Mine or Keep Theirs" : mine ? "Keep Mine" : "Keep Theirs";
			text.add(conflict.reference().isContainment()
					? kept + " deletes the others with everything in them, and references to them go to the one kept."
							+ " References from documents that aren't open break."
					: kept + " takes the others out of this list. They stay in the document.");
		}
		if (mine && conflict.mine().size() > 1) {
			text.add("Keep Mine leaves several of yours with the key.");
		}
		if (theirs && conflict.theirs().size() > 1) {
			text.add("Keep Theirs leaves several of theirs with the key.");
		}
		if (!conflict.theirs().isEmpty() && !(mine && theirs)) {
			text.add("One of them is inside another, which can't be deleted without it.");
		}
		return text.toString();
	}

	/** The features whose values aren't the same in all of {@code elements}, compared by content for contained ones. */
	private static Set<EStructuralFeature> differing(List<EObject> elements) {
		Set<EStructuralFeature> features = new LinkedHashSet<>();
		for (EObject element : elements) {
			features.addAll(element.eClass().getEAllStructuralFeatures());
		}
		features.removeIf(feature -> feature.isDerived() || feature.isTransient()
				|| feature instanceof EReference reference && reference.isContainer());
		features.removeIf(feature -> elements.stream().allMatch(element -> same(elements.get(0), element, feature)));
		return features;
	}

	private static boolean same(EObject one, EObject other, EStructuralFeature feature) {
		if (!one.eClass().getEAllStructuralFeatures().contains(feature)
				|| !other.eClass().getEAllStructuralFeatures().contains(feature)) {
			return false;
		}
		Object left = one.eGet(feature);
		Object right = other.eGet(feature);
		if (!(feature instanceof EReference reference) || !reference.isContainment()) {
			return left == null ? right == null : left.equals(right);
		}
		return feature.isMany() ? EcoreUtil.equals(cast(left), cast(right))
				: EcoreUtil.equals((EObject) left, (EObject) right);
	}

	@SuppressWarnings("unchecked")
	private static List<EObject> cast(Object value) {
		return (List<EObject>) value;
	}
}
