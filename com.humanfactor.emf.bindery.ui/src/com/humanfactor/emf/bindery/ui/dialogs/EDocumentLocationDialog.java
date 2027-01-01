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

import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.jface.resource.LocalResourceManager;
import org.eclipse.jface.viewers.IElementComparer;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.accessibility.ACC;
import org.eclipse.swt.accessibility.AccessibleAdapter;
import org.eclipse.swt.accessibility.AccessibleEvent;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.ISharedImages;
import org.eclipse.ui.PlatformUI;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;
import com.humanfactor.emf.bindery.ui.EDocumentImages;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Purpose;
import com.humanfactor.emf.bindery.ui.EDocumentLocationChooser.Request;

/**
 * The namespace browser (SPI-01) that chooses a document's URI for New, Open, Save As..., Save On... and
 * Open From... (01-base-spi.md, Prompts). It lists the namespace of the engine chosen from the request's
 * engines. To open, the user picks a document; to create or save, a folder and a name. The result is
 * {@code null} if the user cancelled.
 * <p>
 * Whether to replace an existing document is not asked here: the engine asks the warning handler
 * (EDOC-103).
 * <p>
 * Its texts are in {@code messages.properties} beside this class, and its translations beside that; they are
 * shown in the language Eclipse was started in. Its controls have names for screen readers.
 */
public class EDocumentLocationDialog extends TitleAreaDialog {

	/** The key under which each control's {@link #getControlId ID} is set, so tests can find it. */
	public static final String CONTROL_ID = "com.humanfactor.emf.bindery.ui.controlId";
	/** The ID of the engine selector, shown when the request offers more than one engine. */
	public static final String ENGINE_ID = "engine";
	/** The ID of the namespace tree. */
	public static final String TREE_ID = "namespace";
	/** The ID of the name field, shown when the request creates or saves a document. */
	public static final String NAME_ID = "name";

	private final Request request;
	private EDocumentEngine engine;
	private Combo engineCombo;
	private TreeViewer tree;
	private Text nameText;
	private URI result;
	private URI initialSelection;

	public EDocumentLocationDialog(Shell parent, Request request) {
		super(parent);
		this.request = request;
		this.engine = request.engines().isEmpty() ? null : request.engines().get(0);
	}

	/**
	 * Sets what the tree shows selected when the dialog opens, such as the folder last used; by default, the
	 * folder of the document being saved. Call before {@link #open()}.
	 */
	public void setInitialSelection(URI uri) {
		this.initialSelection = uri;
	}

	/** @return the chosen URI, or {@code null} if the user cancelled or the dialog is still open */
	public URI getResult() {
		return result;
	}

	private boolean isSaving() {
		Purpose purpose = request.purpose();
		return purpose == Purpose.NEW || purpose == Purpose.SAVE_AS || purpose == Purpose.SAVE_ON;
	}

	@Override
	protected void configureShell(Shell shell) {
		super.configureShell(shell);
		shell.setText(switch (request.purpose()) {
		case NEW -> DialogTexts.get("location.title.new");
		case OPEN -> DialogTexts.get("location.title.open");
		case SAVE_AS -> DialogTexts.get("location.title.saveAs");
		case SAVE_ON -> DialogTexts.get("location.title.saveOn");
		case OPEN_FROM -> DialogTexts.get("location.title.openFrom");
		});
	}

	@Override
	protected Control createDialogArea(Composite parent) {
		Composite area = (Composite) super.createDialogArea(parent);
		setTitle(getShell().getText());
		Composite body = new Composite(area, SWT.NONE);
		GridDataFactory.fillDefaults().grab(true, true).applyTo(body);
		GridLayoutFactory.swtDefaults().numColumns(2).applyTo(body);

		if (request.engines().size() > 1) {
			new Label(body, SWT.NONE).setText(DialogTexts.get("location.engineLabel"));
			engineCombo = new Combo(body, SWT.READ_ONLY | SWT.DROP_DOWN);
			engineCombo.setData(CONTROL_ID, ENGINE_ID);
			name(engineCombo, DialogTexts.get("location.engineName"));
			for (EDocumentEngine each : request.engines()) {
				engineCombo.add(each.getName());
			}
			engineCombo.select(0);
			engineCombo.addListener(SWT.Selection, event -> {
				engine = request.engines().get(engineCombo.getSelectionIndex());
				tree.setInput(engine);
				validate();
			});
			GridDataFactory.fillDefaults().grab(true, false).applyTo(engineCombo);
		}

		tree = new TreeViewer(body, SWT.SINGLE | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
		tree.getTree().setData(CONTROL_ID, TREE_ID);
		name(tree.getTree(), DialogTexts.get("location.treeName"));
		tree.setComparer(new UriComparer());
		tree.setContentProvider(new NamespaceContentProvider());
		LocalResourceManager images = new LocalResourceManager(JFaceResources.getResources(), tree.getControl());
		tree.setLabelProvider(new LabelProvider() {
			@Override
			public Image getImage(Object element) {
				// Folders as the platform draws them; documents with their engine's icon (04-icons.md).
				URI uri = (URI) element;
				if (isContainer(uri)) {
					return PlatformUI.isWorkbenchRunning()
							? PlatformUI.getWorkbench().getSharedImages().getImage(ISharedImages.IMG_OBJ_FOLDER)
							: null;
				}
				return engine == null ? null : images.create(EDocumentImages.getDefault().getEngineImage(engine.getId()));
			}

			@Override
			public String getText(Object element) {
				URI uri = (URI) element;
				String segment = lastSegment(uri);
				return segment == null || segment.isEmpty() ? uri.toString() : URI.decode(segment);
			}
		});
		GridDataFactory.fillDefaults().grab(true, true).span(2, 1).hint(420, 300).applyTo(tree.getControl());
		tree.addSelectionChangedListener(event -> {
			URI selected = selection();
			if (selected != null && isSaving() && !isContainer(selected)) {
				nameText.setText(URI.decode(lastSegment(selected)));
			}
			validate();
		});
		tree.addDoubleClickListener(event -> {
			if (getButton(IDialogConstants.OK_ID).isEnabled()) {
				okPressed();
			}
		});

		if (isSaving()) {
			new Label(body, SWT.NONE).setText(DialogTexts.get("location.nameLabel"));
			nameText = new Text(body, SWT.BORDER | SWT.SINGLE);
			nameText.setData(CONTROL_ID, NAME_ID);
			name(nameText, DialogTexts.get("location.nameName"));
			GridDataFactory.fillDefaults().grab(true, false).applyTo(nameText);
			EDocument document = request.document();
			if (document != null) {
				nameText.setText(URI.decode(lastSegment(document.getURI())));
			}
			nameText.addListener(SWT.Modify, event -> validate());
		}

		if (engine != null) {
			tree.setInput(engine);
			EDocument document = request.document();
			if (initialSelection != null) {
				tree.setSelection(new StructuredSelection(initialSelection), true);
			} else if (document != null && engine.canHandle(document.getURI())) {
				tree.setSelection(new StructuredSelection(parent(document.getURI())), true);
			}
		}
		return area;
	}

	/** Gives a control the name that screen readers say. */
	private static void name(Control control, String name) {
		control.getAccessible().addAccessibleListener(new AccessibleAdapter() {
			@Override
			public void getName(AccessibleEvent event) {
				// Not for the tree's items, which have texts of their own.
				if (event.childID == ACC.CHILDID_SELF) {
					event.result = name;
				}
			}
		});
	}

	@Override
	protected void createButtonsForButtonBar(Composite parent) {
		String verb = switch (request.purpose()) {
		case NEW -> DialogTexts.get("location.create");
		case OPEN, OPEN_FROM -> DialogTexts.get("location.open");
		case SAVE_AS, SAVE_ON -> DialogTexts.get("location.save");
		};
		createButton(parent, IDialogConstants.OK_ID, verb, true);
		createButton(parent, IDialogConstants.CANCEL_ID, DialogTexts.get("location.cancel"), false);
		validate();
	}

	@Override
	protected void okPressed() {
		result = candidate();
		super.okPressed();
	}

	/** Shows what is missing and enables the OK button once a valid URI is chosen. */
	private void validate() {
		if (getButton(IDialogConstants.OK_ID) == null) {
			return;
		}
		String problem = problem();
		setErrorMessage(null);
		if (problem != null) {
			setMessage(problem);
		} else {
			setMessage(switch (request.purpose()) {
			case NEW -> DialogTexts.get("location.message.new");
			case OPEN, OPEN_FROM -> DialogTexts.get("location.message.open");
			case SAVE_AS, SAVE_ON -> DialogTexts.get("location.message.save",
					Map.of("document", request.document().getDisplayName()));
			});
		}
		getButton(IDialogConstants.OK_ID).setEnabled(problem == null);
	}

	/** @return what keeps the choice from being made, in the Message voice of 03-errors.md, or {@code null} */
	private String problem() {
		if (engine == null) {
			return DialogTexts.get("location.problem.noEngine");
		}
		URI selected = selection();
		if (!isSaving()) {
			return selected == null || isContainer(selected) ? DialogTexts.get("location.problem.noDocument") : null;
		}
		String name = nameText.getText().trim();
		if (name.isEmpty()) {
			return DialogTexts.get("location.problem.noName");
		}
		if (name.contains("/") || name.contains("\\")) {
			return DialogTexts.get("location.problem.slash");
		}
		URI uri = candidate();
		if (uri == null) {
			return DialogTexts.get("location.problem.noFolder");
		}
		return engine.canHandle(uri) ? null : DialogTexts.get("location.problem.cantStore", Map.of("engine", engine.getName()));
	}

	/** @return the URI the current choice names, or {@code null} */
	private URI candidate() {
		URI selected = selection();
		if (!isSaving()) {
			return selected;
		}
		if (selected == null) {
			return null;
		}
		URI folder = isContainer(selected) ? selected : parent(selected);
		if (folder == null) {
			return null;
		}
		URI base = folder.hasTrailingPathSeparator() ? folder.trimSegments(1) : folder;
		return base.appendSegment(nameText.getText().trim());
	}

	private URI selection() {
		Object first = tree.getStructuredSelection().getFirstElement();
		return first instanceof URI uri ? uri : null;
	}

	private boolean isContainer(URI uri) {
		try {
			return engine.getNamespace().isContainer(uri);
		} catch (EDocumentException e) {
			return false;
		}
	}

	private static String lastSegment(URI uri) {
		URI trimmed = uri.hasTrailingPathSeparator() && uri.segmentCount() > 0 ? uri.trimSegments(1) : uri;
		return trimmed.lastSegment();
	}

	/** @return the folder that holds {@code uri}, or {@code null} for a root */
	private static URI parent(URI uri) {
		URI trimmed = uri.hasTrailingPathSeparator() && uri.segmentCount() > 0 ? uri.trimSegments(1) : uri;
		return trimmed.segmentCount() == 0 ? null : trimmed.trimSegments(1);
	}

	/** Lists the engine's namespace (SPI-01) as the tree is expanded. */
	private final class NamespaceContentProvider implements ITreeContentProvider {

		@Override
		public Object[] getElements(Object input) {
			try {
				return ((EDocumentEngine) input).getNamespace().getRoots().toArray();
			} catch (EDocumentException e) {
				setErrorMessage(e.getMessage());
				return new Object[0];
			}
		}

		@Override
		public Object[] getChildren(Object element) {
			EDocumentNamespace namespace = engine.getNamespace();
			try {
				List<URI> children = namespace.getChildren((URI) element);
				return children.toArray();
			} catch (EDocumentException e) {
				return new Object[0];
			}
		}

		@Override
		public Object getParent(Object element) {
			return parent((URI) element);
		}

		@Override
		public boolean hasChildren(Object element) {
			return isContainer((URI) element);
		}
	}

	/** Compares URIs with and without a trailing slash as the same folder. */
	private static final class UriComparer implements IElementComparer {

		@Override
		public boolean equals(Object a, Object b) {
			return key(a).equals(key(b));
		}

		@Override
		public int hashCode(Object element) {
			return key(element).hashCode();
		}

		private static String key(Object element) {
			String text = String.valueOf(element);
			return text.length() > 1 && text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
		}
	}
}
