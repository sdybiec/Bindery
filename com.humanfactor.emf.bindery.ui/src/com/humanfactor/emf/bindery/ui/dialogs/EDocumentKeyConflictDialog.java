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
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Difference;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;

/**
 * Duplicate Keys (SH-10, 01-base-spi.md, Deciding duplicate keys): lists the keys that several of a document's elements
 * share, with what differs between those elements, and lets the user keep all of them, mine or theirs, or combine them.
 * Nothing is chosen to begin with, and combining asks whose value to take where they differ. Resolve applies the choices made through {@link EDocumentConflicts#resolveKeys} and leaves the other
 * duplicates to be decided; Cancel changes nothing.
 */
public class EDocumentKeyConflictDialog extends Dialog {

	/** {@link EDocumentLocationDialog#CONTROL_ID}s of the dialog's controls. */
	public static final String DUPLICATES_ID = "duplicates", DIFFERENCES_ID = "differences", NOTE_ID = "note",
			KEEP_ALL_ID = "keepAll", KEEP_MINE_ID = "keepMine", KEEP_THEIRS_ID = "keepTheirs", COMBINE_ID = "combine",
			TAKE_ID = "take";

	private final EDocument document;
	private final EDocumentKeyConflictChoices choices;
	private final ElementTexts texts = new ElementTexts();
	private Table duplicates;
	private Table differences;
	private Label note;
	private Button keepAll;
	private Button keepMine;
	private Button keepTheirs;
	private Button combine;
	/** While a duplicate is to be combined, a button for each of its elements that takes that one's value. */
	private Composite takes;

	/** A dialog naming elements as the installed EMF item providers label them. */
	public EDocumentKeyConflictDialog(Shell parent, EDocument document) {
		super(parent);
		this.document = document;
		EDocumentConflicts conflicts = document.getConflicts();
		this.choices = conflicts == null ? new EDocumentKeyConflictChoices(List.of())
				: new EDocumentKeyConflictChoices(conflicts.getKeyConflicts(), conflicts::getKeyDifferences);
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
		combine = button(buttons, COMBINE_ID, "Combine", Resolution.COMBINE);

		note = new Label(area, SWT.WRAP);
		note.setData(EDocumentLocationDialog.CONTROL_ID, NOTE_ID);
		GridDataFactory.fillDefaults().span(2, 1).hint(480, SWT.DEFAULT).applyTo(note);

		differences = EDocumentConflictDialog.table(area, DIFFERENCES_ID, "Feature");
		GridDataFactory.fillDefaults().grab(true, true).hint(420, 120).applyTo(differences);
		takes = new Composite(area, SWT.NONE);
		GridLayoutFactory.fillDefaults().applyTo(takes);
		GridDataFactory.fillDefaults().align(SWT.FILL, SWT.BEGINNING).applyTo(takes);
		differences.addListener(SWT.Selection, e -> enableTakes());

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
		document.getConflicts().resolveKeys(choices.getChoices(), choices.getValues());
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
		showChoices();
		showSelected();
	}

	private void showChoices() {
		for (TableItem item : duplicates.getItems()) {
			EDocumentKeyConflict conflict = (EDocumentKeyConflict) item.getData();
			Resolution choice = choices.getChoice(conflict);
			item.setText(2, choice == null ? "Undecided" : switch (choice) {
			case KEEP_ALL -> "All";
			case KEEP_MINE -> "Mine";
			case KEEP_THEIRS -> "Theirs";
			case COMBINE -> choices.isIncomplete(conflict) ? "Values undecided" : "Combined";
			});
		}
		getButton(IDialogConstants.OK_ID).setEnabled(choices.canResolve());
	}

	/** Shows what the selected duplicate's elements differ in, and what each choice would do. */
	private void showSelected() {
		List<EDocumentKeyConflict> selected = selected();
		enable(keepAll, selected, Resolution.KEEP_ALL);
		enable(keepMine, selected, Resolution.KEEP_MINE);
		enable(keepTheirs, selected, Resolution.KEEP_THEIRS);
		enable(combine, selected, Resolution.COMBINE);
		differences.removeAll();
		while (differences.getColumnCount() > 1) {
			differences.getColumn(1).dispose();
		}
		for (Control each : takes.getChildren()) {
			each.dispose();
		}
		if (selected.size() != 1) {
			note.setText("");
			return;
		}
		EDocumentKeyConflict conflict = selected.get(0);
		note.setText(note(conflict));
		List<EObject> elements = new ArrayList<>(conflict.mine());
		elements.addAll(conflict.theirs());
		boolean combining = choices.getChoice(conflict) == Resolution.COMBINE;
		differences.getColumn(0).setWidth(combining ? 120 : 160); // so that Mine and Theirs both show beside Take
		for (EObject element : elements) {
			TableColumn column = new TableColumn(differences, SWT.NONE);
			column.setText(whose(conflict, element));
			column.setWidth(combining ? 90 : 160);
		}
		if (combining) {
			showCombined(conflict, elements);
			note.getParent().layout(true, true);
			return;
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

	/** Shows the values to choose, or that are lost, when {@code conflict} is combined, with whose is taken. */
	private void showCombined(EDocumentKeyConflict conflict, List<EObject> elements) {
		TableColumn take = new TableColumn(differences, SWT.NONE, 1); // before the values, which may need scrolling
		take.setText("Take");
		take.setWidth(120);
		for (Difference difference : choices.getDifferences(conflict)) {
			TableItem item = new TableItem(differences, SWT.NONE);
			item.setData(difference);
			String name = texts.name(difference.elements().get(0), difference.feature());
			item.setText(0, difference.key() == null ? name : name + " " + texts.text(difference.key()));
			for (EObject element : difference.elements()) {
				item.setText(elements.indexOf(element) + 2, texts.text(value(element, difference)));
			}
			showTaken(item, conflict);
		}
		List<EObject> combined = new ArrayList<>(conflict.getDropped(Resolution.COMBINE));
		combined.add(conflict.getKept(Resolution.COMBINE));
		for (EObject element : elements) {
			if (combined.contains(element) && choices.getDifferences(conflict).stream()
					.anyMatch(difference -> !difference.readOnly() && difference.elements().contains(element))) {
				EDocumentConflictDialog.button(takes, TAKE_ID, "Take " + whose(conflict, element), () -> {
					for (TableItem item : differences.getSelection()) {
						choices.take(conflict, (Difference) item.getData(), element);
						showTaken(item, conflict);
					}
					showChoices();
				}).setData(element);
			}
		}
		if (differences.getItemCount() > 0) {
			differences.select(0);
		}
		enableTakes();
	}

	private void showTaken(TableItem item, EDocumentKeyConflict conflict) {
		Difference difference = (Difference) item.getData();
		EObject taken = choices.getValue(conflict, difference);
		item.setText(1, difference.readOnly() ? "Can't be changed" : taken == null ? "Undecided" : whose(conflict, taken));
	}

	private void enableTakes() {
		for (Control each : takes.getChildren()) {
			each.setEnabled(List.of(differences.getSelection()).stream().map(item -> (Difference) item.getData())
					.anyMatch(difference -> !difference.readOnly() && difference.elements().contains(each.getData())));
		}
	}

	/** Mine or Theirs, with a number where there are several. */
	private static String whose(EDocumentKeyConflict conflict, EObject element) {
		boolean mine = conflict.mine().contains(element);
		List<EObject> all = mine ? conflict.mine() : conflict.theirs();
		return (mine ? "Mine" : "Theirs") + (all.size() > 1 ? " " + (all.indexOf(element) + 1) : "");
	}

	private static Object value(EObject element, Difference difference) {
		if (!element.eClass().getEAllStructuralFeatures().contains(difference.feature())) {
			return null;
		}
		Object value = element.eGet(difference.feature());
		if (difference.key() == null) {
			return value;
		}
		EStructuralFeature key = ((EReference) difference.feature()).getEReferenceType().getEStructuralFeature("key");
		return cast(value).stream().filter(entry -> difference.key().equals(entry.eGet(key))).findFirst()
				.map(entry -> entry.eGet(entry.eClass().getEStructuralFeature("value"))).orElse(null);
	}

	private void enable(Button button, List<EDocumentKeyConflict> selected, Resolution resolution) {
		button.setEnabled(!selected.isEmpty() && selected.stream().allMatch(c -> choices.canChoose(c, resolution)));
	}

	private String note(EDocumentKeyConflict conflict) {
		StringJoiner text = new StringJoiner(" ");
		boolean mine = choices.canChoose(conflict, Resolution.KEEP_MINE);
		boolean theirs = choices.canChoose(conflict, Resolution.KEEP_THEIRS);
		boolean combined = choices.canChoose(conflict, Resolution.COMBINE);
		if (conflict.theirs().isEmpty()) {
			text.add("All of them are yours.");
		}
		if (conflict.rejected()) {
			text.add("They can't be committed with the same key." + (mine || theirs || combined ? "" : " Give one another key."));
		}
		if (mine || theirs) {
			String kept = mine && theirs ? "Keep Mine or Keep Theirs" : mine ? "Keep Mine" : "Keep Theirs";
			text.add(conflict.reference().isContainment()
					? kept + " deletes the others with everything in them, and references to them go to the one kept."
							+ " References from documents that aren't open break."
					: kept + " takes the others out of this list. They stay in the document.");
		}
		if (combined) {
			text.add(conflict.theirs().isEmpty()
					? "Combine makes one of them: the first takes what only the others have, and they are deleted."
					: "Combine makes one of them: theirs takes what only yours has, and yours is deleted.");
			text.add("Where they differ, you choose whose value to take.");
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
