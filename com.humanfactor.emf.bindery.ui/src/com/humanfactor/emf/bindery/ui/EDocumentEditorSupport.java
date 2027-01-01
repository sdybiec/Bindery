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

import java.util.Collection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.emf.common.command.CommandStackListener;
import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryContentProvider;
import org.eclipse.emf.edit.ui.util.EditUIUtil;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.viewers.AbstractTreeViewer;
import org.eclipse.jface.viewers.IElementComparer;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.ITreeViewerListener;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.StructuredViewer;
import org.eclipse.jface.viewers.TreeExpansionEvent;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.jface.viewers.ViewerFilter;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.ISaveablePart2;
import org.eclipse.ui.PlatformUI;

import com.humanfactor.emf.bindery.core.AdapterFactoryProvider;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.ExecutionListener;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack.SaveNeededListener;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentRecoveryHandler;
import com.humanfactor.emf.bindery.core.EDocumentUnloading;
import com.humanfactor.emf.bindery.ui.EDocumentCloseConfirmer.Answer;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;
import com.humanfactor.emf.bindery.ui.internal.RecoveryFolder;
import com.humanfactor.emf.partitioning.jface.ObjectIdComparer;

/**
 * The document side of a generated editor (01-base-spi.md, Editors). A generated {@code <Model>DocumentEditor}
 * extends EMF's generated {@code <Model>Editor} and hands its document work to this class: Open, Save,
 * Save As... and Close (SPI-03) on the base SPI, the Close confirmation, Save On... (SPI-09) through
 * {@link #setDocument}, and reopening the document after Revert or a change on disk.
 * <p>
 * It keeps the editor's listeners on whichever document the editor shows, and reports failures (SPI-07)
 * through the error reporter it was made with: by default, the error dialog. It also gives the editor its
 * tab image, the engine's icon with the document overlays, and its items' element overlays (SH-08,
 * 04-icons.md), and redraws both when the document's state changes.
 */
public class EDocumentEditorSupport {

	private final EDocumentEngines engines;
	private final EDocumentLocationChooser chooser;
	private final EDocumentCloseConfirmer confirmer;
	private final Map<String, Object> options;
	private final Consumer<EDocumentException> errors;
	private final BooleanSupplier workbenchClosing;

	private EDocument document;
	/** The document is a past version (ON-06): its URI names the document as it is now. */
	private boolean past;
	private CommandStackListener commandStackListener;
	private Runnable dirtyChanged;
	private final SaveNeededListener saveNeededListener = (stack, saveNeeded) -> {
		fireDirtyChanged();
		stateChanged();
	};
	private final CommandStackListener stateListener = event -> stateChanged();
	private Consumer<Image> titleImageListener;
	private ImageDescriptor titleImageDescriptor;
	private Image titleImage;
	private ElementStateAdapterFactory elementStates;
	private EDocumentImages images;
	private EDocumentRecentDocuments recentDocuments;
	/** The viewers {@link #manage} was given, for a model whose parts may be unloaded (FS-03, Eviction). */
	private final List<StructuredViewer> viewers = new ArrayList<>();
	/** The display the managed viewers are on, where they refresh after parts are unloaded. */
	private Display viewerDisplay;
	/** Stops the refreshes after parts of the shown document are unloaded; {@code null} if none. */
	private AutoCloseable unloadedRefresh;
	/** Shows a notice on the status line (03-errors.md, Message voice: info goes there); {@code null} for none. */
	private Consumer<String> statusLine;
	/** Says that the oldest changes can no longer be undone, when the undo history drops them (SPI-06). */
	private final ExecutionListener historyListener = new ExecutionListener() {
		@Override
		public void historyShortened(EDocumentCommandStack stack, int count) {
			EDocument shown = document;
			Consumer<String> line = statusLine;
			if (shown != null && line != null && count > 0) {
				onDisplay(() -> line.accept(historyShortenedMessage(shown.getDisplayName(), count)));
			}
		}
	};
	/** Save and Save As... put the document first on the recent list (SPI-11). */
	private final EDocumentListener documentListener = new EDocumentListener() {
		@Override
		public void saved(EDocument saved) {
			past = false; // Save As... made it a document of its own
			if (recentDocuments != null) {
				recentDocuments.add(saved);
			}
			stateChanged();
		}

		@Override
		public void committed(EDocument committed) {
			stateChanged();
		}

		@Override
		public void updated(EDocument updated) {
			stateChanged();
		}

		@Override
		public void locksChanged(EDocument changed) {
			stateChanged();
		}

		@Override
		public void serverChanged(EDocument changed) {
			stateChanged();
		}

		@Override
		public void connectionChanged(EDocument changed) {
			stateChanged();
			Consumer<String> line = statusLine;
			if (line != null) {
				onDisplay(() -> {
					if (changed.isOpen()) {
						line.accept(connectionMessage(changed.getDisplayName(), changed.isConnected()));
					}
				});
			}
		}

		@Override
		public void locksLost(EDocument changed, Collection<? extends EObject> elements) {
			Consumer<String> line = statusLine;
			if (line != null) {
				onDisplay(() -> {
					if (changed.isOpen()) {
						line.accept(locksLostMessage(changed.getDisplayName(), elements.size()));
					}
				});
			}
		}

		@Override
		public void deleted(EDocument gone) {
			stateChanged();
			Consumer<String> line = statusLine;
			onDisplay(() -> {
				if (gone.isOpen()) {
					gone.getEditingDomain().getCommandStack().flush(); // Undo has nothing left to work on
				}
				if (line != null) {
					line.accept(deletedMessage(gone.getDisplayName()));
				}
			});
		}
	};

	/**
	 * @param engines          the engines that open the editor's input
	 * @param chooser          chooses the URI for Save As...
	 * @param confirmer        asks about unsaved changes on Close
	 * @param options          the options every action passes to the SPI, such as
	 *                         {@link EDocument#OPTION_WARNING_HANDLER},
	 *                         {@link EDocument#OPTION_ADAPTER_FACTORY_PROVIDER} and
	 *                         {@link EDocument#OPTION_CREDENTIAL_PROVIDER}; may be empty
	 * @param errors           reports failures to the user
	 * @param workbenchClosing whether the workbench is shutting down, when Close leaves the prompt to the
	 *                         workbench's one list of unsaved documents (02-engines.md, Application shutdown)
	 */
	public EDocumentEditorSupport(EDocumentEngines engines, EDocumentLocationChooser chooser,
			EDocumentCloseConfirmer confirmer, Map<String, ?> options, Consumer<EDocumentException> errors,
			BooleanSupplier workbenchClosing) {
		this.engines = Objects.requireNonNull(engines, "engines");
		this.chooser = Objects.requireNonNull(chooser, "chooser");
		this.confirmer = Objects.requireNonNull(confirmer, "confirmer");
		this.options = options == null ? Map.of() : Map.copyOf(options);
		this.errors = Objects.requireNonNull(errors, "errors");
		this.workbenchClosing = Objects.requireNonNull(workbenchClosing, "workbenchClosing");
	}

	/**
	 * The support a generated editor uses: the default engine registry, dialogs on the editor's shell, the
	 * workbench's sign-in (SH-07) and recent documents, and the editor's adapter factory for the document's
	 * editing domain (SPI-06).
	 */
	public static EDocumentEditorSupport forEditor(IEditorPart editor, AdapterFactoryProvider adapterFactories) {
		return forEditor(editor, adapterFactories, Map.of());
	}

	/**
	 * The support a generated editor uses, as {@link #forEditor(IEditorPart, AdapterFactoryProvider)}, with
	 * {@code documentOptions} added to the options every action on the document passes to the SPI: the generated
	 * editor's {@code documentOptions()}, such as an engine's eviction budget (02-engines.md, Partitioning).
	 * The support's own options win over them, except for the folder that unsaved edits are kept in for after a crash
	 * ({@link EDocument#OPTION_RECOVERY_FOLDER}), which is in the workspace unless they name one. It also says on the editor's status line when the oldest changes
	 * can no longer be undone (02-engines.md, Partitioning, Undo and Redo).
	 */
	public static EDocumentEditorSupport forEditor(IEditorPart editor, AdapterFactoryProvider adapterFactories,
			Map<String, ?> documentOptions) {
		Supplier<Shell> shell = () -> editor.getSite() == null ? null : editor.getSite().getShell();
		Map<String, Object> options = new HashMap<>();
		if (documentOptions != null) {
			options.putAll(documentOptions);
		}
		options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentDialogs.warningHandler(shell));
		if (PlatformUI.isWorkbenchRunning()) {
			options.put(EDocument.OPTION_CHANGE_THREAD,
					new EDocumentDisplayThread(PlatformUI.getWorkbench().getDisplay()));
		}
		options.put(EDocumentLinkHandler.OPTION_LINK_HANDLER, EDocumentDialogs.linkHandler(shell));
		options.put(EDocumentRecoveryHandler.OPTION_RECOVERY_HANDLER, EDocumentDialogs.recoveryHandler(shell));
		RecoveryFolder.addTo(options);
		options.put(EDocument.OPTION_CREDENTIAL_PROVIDER, EDocumentDialogs.credentialProvider(shell));
		if (adapterFactories != null) {
			options.put(EDocument.OPTION_ADAPTER_FACTORY_PROVIDER, adapterFactories);
		}
		// A failure on the editor's document offers Resolve... where it left conflicts to resolve (SH-09).
		EDocumentEditorSupport[] made = new EDocumentEditorSupport[1];
		EDocumentEditorSupport support = new EDocumentEditorSupport(EDocumentEngines.getDefault(),
				EDocumentDialogs.locationChooser(shell), EDocumentDialogs.closeConfirmer(shell), options,
				e -> EDocumentDialogs.showError(shell.get(), e, made[0] == null ? null : made[0].getDocument()),
				() -> PlatformUI.isWorkbenchRunning() && PlatformUI.getWorkbench().isClosing());
		made[0] = support;
		support.setRecentDocuments(EDocumentRecentDocuments.getDefault());
		support.setStatusLine(message -> {
			if (editor.getEditorSite() != null) {
				editor.getEditorSite().getActionBars().getStatusLineManager().setMessage(message);
			}
		});
		return support;
	}

	/**
	 * Keeps the documents this editor opens and saves on the File menu's recent list (01-base-spi.md, Recent
	 * documents); {@code null}, the default for the constructor, keeps none.
	 */
	public void setRecentDocuments(EDocumentRecentDocuments recentDocuments) {
		this.recentDocuments = recentDocuments;
		if (recentDocuments != null && document != null && document.isOpen() && !past) {
			recentDocuments.add(document);
		}
	}

	/**
	 * Where the support shows notices, such as that the oldest changes can no longer be undone; {@code null}, the
	 * default for the constructor, shows none. Called on the display thread.
	 */
	public void setStatusLine(Consumer<String> statusLine) {
		this.statusLine = statusLine;
	}

	/**
	 * @return the notice that the {@code count} oldest changes to {@code document} can no longer be undone, which the
	 *         undo history dropped to keep the memory it holds within its limit (02-engines.md, Partitioning)
	 */
	public static String historyShortenedMessage(String document, int count) {
		return count == 1
				? "The oldest change to " + document + " can no longer be undone, to save memory."
				: "The " + count + " oldest changes to " + document + " can no longer be undone, to save memory.";
	}

	/** @return the notice that {@code document} lost the connection to its server, or has it back (SPI-11, EDOC-602) */
	public static String connectionMessage(String document, boolean connected) {
		return connected ? document + " is connected to its server again."
				: document + " lost the connection to its server. You can keep editing, and save once it is back.";
	}

	/** @return the notice that the user lost the locks on {@code count} elements of {@code document} (SPI-11, ON-10) */
	public static String locksLostMessage(String document, int count) {
		return "You no longer have the lock on " + (count == 1 ? "an element" : count + " elements") + " of " + document
				+ ". Another user changed or locked " + (count == 1 ? "it" : "them") + " while the connection was lost.";
	}

	/** @return the notice that another user deleted {@code document}, which emptied it (SPI-11) */
	public static String deletedMessage(String document) {
		return document + " was deleted by another user. Close it, or open another document.";
	}

	/**
	 * The editor's listeners, which follow the document it shows: {@code commandStackListener} on the
	 * document's command stack, and {@code dirtyChanged}, run on the display thread when the document's
	 * save-needed state changes (SPI-06), such as for the editor's dirty marker.
	 */
	public void setListeners(CommandStackListener commandStackListener, Runnable dirtyChanged) {
		detach();
		this.commandStackListener = commandStackListener;
		this.dirtyChanged = dirtyChanged;
		attach();
	}

	/** @return the URI of the document {@code input} names: an {@link EDocumentEditorInput}'s, or a file's */
	public static URI getURI(IEditorInput input) {
		if (input instanceof EDocumentEditorInput documentInput) {
			return documentInput.getURI();
		}
		return input == null ? null : EditUIUtil.getURI(input);
	}

	/**
	 * Open (SPI-03): opens the document {@code input} names, or takes the open document an
	 * {@link EDocumentEditorInput} holds, such as after Open From... (SPI-10). A past version (ON-06) isn't put on
	 * the recent list, and Revert leaves it as it is.
	 *
	 * @return the document, or {@code null} if it could not be opened, which has been reported
	 */
	public EDocument open(IEditorInput input) {
		EDocument opened = input instanceof EDocumentEditorInput documentInput ? documentInput.getDocument() : null;
		boolean version = input instanceof EDocumentEditorInput documentInput && documentInput.getCommit() != null;
		if (opened == null || !opened.isOpen()) {
			if (version) {
				return null; // the URI would open the document as it is now
			}
			URI uri = getURI(input);
			if (uri == null) {
				return null;
			}
			try {
				opened = engines.open(uri, options, null);
			} catch (EDocumentException e) {
				errors.accept(e);
				return null;
			}
		}
		past = version;
		show(opened);
		return opened;
	}

	/** @return the document the editor shows, or {@code null} before it opens */
	public EDocument getDocument() {
		return document;
	}

	/**
	 * The editor's adapter factory with the element overlays (SH-08, 04-icons.md, Element overlays): every
	 * item's image gains the overlay of its element's state in the document the editor shows, and the items
	 * are redrawn when the states change without a change to the element, such as after Save, Commit or
	 * Rollback. The editor's viewers use what this returns in place of {@code adapterFactory}, and disposing
	 * it disposes {@code adapterFactory} too. Engines that report no state, such as XMI, leave the images as
	 * they are.
	 */
	public ComposedAdapterFactory decorate(AdapterFactory adapterFactory) {
		Objects.requireNonNull(adapterFactory, "adapterFactory");
		elementStates = new ElementStateAdapterFactory(adapterFactory, this::getDocument, images());
		return elementStates;
	}

	/**
	 * The editor's tab image (04-icons.md): the document's engine icon with the document overlays, such as
	 * Unsaved, Read-only and the engine's own, given to {@code listener} on the display thread now and
	 * whenever it changes. The images are disposed with this support, after the editor has let go of them.
	 */
	public void setTitleImageListener(Consumer<Image> listener) {
		titleImageListener = listener;
		stateChanged();
	}

	private EDocumentImages images() {
		if (images == null) {
			images = EDocumentImages.getDefault();
		}
		return images;
	}

	/**
	 * Lets {@code viewer} show the model of a document whose engine unloads parts of it to save memory, such as a
	 * partitioned XMI document with an eviction budget (02-engines.md, Partitioning, Eviction). For such a document
	 * the viewer finds its elements by ID rather than by Java identity, since an unloaded copy of an element is
	 * another Java object (Tessera's {@code ObjectIdComparer}); its selection and, in a tree, its expanded nodes are
	 * reported as shown, so their parts are unloaded last ({@link EDocumentUnloading#show}); its selection's parts
	 * stay loaded until the selection changes, since actions and the Properties view change it
	 * ({@link EDocumentUnloading#select}); and it is refreshed once
	 * on its display after parts are unloaded. A partitioned document's partition resources are left out of the
	 * viewer, since their elements show under the document's root ({@link EDocumentUnloading#isPart}).
	 * <p>
	 * A viewer on the resource set of a document whose root resource isn't in it, as on EMFStore, shows the root
	 * resource rather than the engine's own data. For any other document it changes nothing. The generated editor
	 * passes each of its viewers, the outline's included.
	 */
	public void manage(StructuredViewer viewer) {
		Objects.requireNonNull(viewer, "viewer");
		if (viewers.contains(viewer)) {
			return;
		}
		viewers.add(viewer);
		viewerDisplay = viewer.getControl().getDisplay();
		viewer.addSelectionChangedListener(event -> reportShown());
		// A partitioned document's partitions show under its root, not beside it.
		viewer.addFilter(new ViewerFilter() {
			@Override
			public boolean select(Viewer filtered, Object parent, Object element) {
				return !(element instanceof Resource resource && document != null && document.isOpen()
						&& document instanceof EDocumentUnloading parts && parts.isPart(resource));
			}
		});
		if (viewer instanceof AbstractTreeViewer tree) {
			tree.addTreeListener(new ITreeViewerListener() {
				@Override
				public void treeExpanded(TreeExpansionEvent event) {
					// The tree lists the node as expanded once the event is over.
					viewerDisplay.asyncExec(EDocumentEditorSupport.this::reportShown);
				}

				@Override
				public void treeCollapsed(TreeExpansionEvent event) {
					viewerDisplay.asyncExec(EDocumentEditorSupport.this::reportShown);
				}
			});
		}
		viewer.getControl().addDisposeListener(event -> {
			viewers.remove(viewer);
			reportShown();
		});
		showDocumentIn(viewer);
		EDocumentUnloading unloading = unloading();
		if (unloading != null) {
			compareById(viewer);
			if (unloadedRefresh == null) {
				unloadedRefresh = unloading.onUnloaded(viewerDisplay::asyncExec, this::refreshViewers);
			}
			reportShown();
		}
	}

	/**
	 * The selection with each unloaded copy of a model element replaced by its live element
	 * ({@link EDocumentUnloading#current}), and elements deleted since left out. The generated editor hands this
	 * out as its selection, so actions and the Properties view change the model rather than an unloaded copy. For
	 * a document whose parts are never unloaded, {@code selection} as it is.
	 */
	public ISelection liveSelection(ISelection selection) {
		EDocumentUnloading unloading = unloading();
		if (unloading == null || !(selection instanceof IStructuredSelection structured) || structured.isEmpty()) {
			return selection;
		}
		List<Object> live = new ArrayList<>();
		boolean changed = false;
		for (Object element : structured.toList()) {
			Object current = unloading.current(element);
			changed |= current != element;
			if (current != null) {
				live.add(current);
			}
		}
		return changed ? new StructuredSelection(live) : selection;
	}

	/**
	 * What the editor's trees show for its document, in place of EMF.Edit's content provider.
	 * <p>
	 * EMF's editors show the resource set. A document whose root resource isn't in its resource set, such as one on
	 * EMFStore, whose set holds EMFStore's own data, shows its root resource instead.
	 * <p>
	 * EMF.Edit's content provider refreshes the viewer for each element resolved when its part of the model is loaded
	 * again. A viewer that shows more parts than the budget holds then refreshes for ever: each refresh loads the
	 * parts it shows, unloading others, which resolve when read again. A resolve changes nothing the viewer shows, and
	 * the viewer refreshes once after parts are unloaded, so for such a document this leaves resolves out.
	 */
	private final class DocumentContentProvider extends AdapterFactoryContentProvider {

		DocumentContentProvider(AdapterFactory adapterFactory) {
			super(adapterFactory);
		}

		@Override
		public Object[] getElements(Object input) {
			Resource apart = input instanceof ResourceSet set ? rootResourceOutside(set) : null;
			return apart == null ? super.getElements(input) : new Object[] { apart };
		}

		@Override
		public Object getParent(Object element) {
			if (element instanceof EObject object && document != null && document.isOpen()
					&& object == document.getRoot()) {
				Resource apart = rootResourceOutside(document.getEditingDomain().getResourceSet());
				if (apart != null) {
					return apart;
				}
			}
			return super.getParent(element);
		}

		@Override
		public void notifyChanged(Notification notification) {
			if (notification.getEventType() != Notification.RESOLVE || unloading() == null) {
				super.notifyChanged(notification);
			}
		}

		/** @return the document's root resource if {@code set} is its resource set but doesn't hold it, or null */
		private Resource rootResourceOutside(ResourceSet set) {
			if (document == null || !document.isOpen() || document.getEditingDomain().getResourceSet() != set) {
				return null;
			}
			Resource root = document.getRootResource();
			return root == null || set.getResources().contains(root) ? null : root;
		}
	}

	/** Gives a viewer that has EMF.Edit's own content provider the document's; an editor's own stays. */
	private void showDocumentIn(StructuredViewer viewer) {
		if (viewer.getContentProvider() != null
				&& viewer.getContentProvider().getClass() == AdapterFactoryContentProvider.class) {
			AdapterFactoryContentProvider old = (AdapterFactoryContentProvider) viewer.getContentProvider();
			viewer.setContentProvider(new DocumentContentProvider(old.getAdapterFactory()));
			old.dispose();
		}
	}

	/** @return the shown document as one whose parts may be unloaded, or {@code null} */
	private EDocumentUnloading unloading() {
		return document != null && document.isOpen() && document instanceof EDocumentUnloading unloading
				&& unloading.isUnloading() ? unloading : null;
	}

	private static void compareById(StructuredViewer viewer) {
		if (viewer.getComparer() == null) {
			viewer.setComparer(IdComparer.create());
		}
	}

	/**
	 * Makes Tessera's comparer. Tessera's package is an optional import, needed only for a document whose parts may
	 * be unloaded, which only an engine built on Tessera opens: this class keeps the reference out of the support's
	 * own linking.
	 */
	private static final class IdComparer {
		static IElementComparer create() {
			return new ObjectIdComparer();
		}
	}

	/** Tells the document what the managed viewers show: their selections and expanded tree nodes. */
	private void reportShown() {
		EDocumentUnloading unloading = unloading();
		if (unloading == null) {
			return;
		}
		List<Object> shown = new ArrayList<>();
		List<Object> selected = new ArrayList<>();
		for (StructuredViewer viewer : viewers) {
			if (viewer.getControl().isDisposed()) {
				continue;
			}
			if (viewer.getSelection() instanceof IStructuredSelection selection) {
				// The live elements: a viewer may still hold unloaded copies of what it selects, and the selection
				// is what the actions and the Properties view are about to change.
				for (Object element : selection.toList()) {
					Object live = unloading.current(element);
					if (live != null) {
						selected.add(live);
						shown.add(live);
					}
				}
			}
			if (viewer instanceof AbstractTreeViewer tree) {
				shown.addAll(Arrays.asList(tree.getExpandedElements()));
			}
		}
		unloading.show(shown);
		unloading.select(selected);
	}

	/** After parts were unloaded: the viewers hold unloaded copies, so they show the live elements again. */
	private void refreshViewers() {
		for (StructuredViewer viewer : List.copyOf(viewers)) {
			if (!viewer.getControl().isDisposed()) {
				viewer.refresh();
			}
		}
		reportShown();
	}

	/**
	 * The editor goes on with {@code next}, such as after Save On... (SPI-09), which has closed the document
	 * it showed. The editor's listeners move to it.
	 */
	public void setDocument(EDocument next) {
		Objects.requireNonNull(next, "document");
		past = false;
		show(next);
	}

	/** @return whether the document has unsaved changes (SPI-06), for the editor's dirty marker */
	public boolean isDirty() {
		return document != null && document.isOpen() && document.isSaveNeeded();
	}

	/**
	 * Save (SPI-03). If it fails, the failure is reported and {@code progressMonitor} cancelled, which keeps
	 * the editor open with its changes when the workbench saves on Close (02-engines.md, Closing with unsaved
	 * changes).
	 *
	 * @return whether the document was saved
	 */
	public boolean save(IProgressMonitor progressMonitor) {
		if (document == null) {
			return false;
		}
		try {
			document.save(options, toMonitor(progressMonitor));
			return true;
		} catch (EDocumentException e) {
			errors.accept(e);
			if (progressMonitor != null) {
				progressMonitor.setCanceled(true);
			}
			return false;
		}
	}

	/**
	 * Save As... (SPI-03): saves the document where the user chooses on its own engine; it takes that URI.
	 *
	 * @return whether it was saved; {@code false} if the user cancelled or it failed, which has been reported
	 */
	public boolean saveAs() {
		if (document == null) {
			return false;
		}
		try {
			return actions().saveAs(document, null);
		} catch (EDocumentException e) {
			errors.accept(e);
			return false;
		}
	}

	/**
	 * For {@link ISaveablePart2#promptToSaveOnClose()}: asks whether to save or discard the document's
	 * unsaved changes, or cancel Close (02-engines.md, Closing with unsaved changes). While the workbench
	 * shuts down, it leaves the prompt to the workbench, which lists every document with unsaved changes in
	 * one prompt (Application shutdown).
	 *
	 * @return {@link ISaveablePart2#YES} to save, {@link ISaveablePart2#NO} to discard,
	 *         {@link ISaveablePart2#CANCEL}, or {@link ISaveablePart2#DEFAULT} for the workbench's prompt
	 */
	public int promptToSaveOnClose() {
		if (workbenchClosing.getAsBoolean()) {
			return ISaveablePart2.DEFAULT;
		}
		if (!isDirty()) {
			return ISaveablePart2.NO;
		}
		Answer answer = confirmer.confirm(document);
		if (answer == Answer.SAVE) {
			return ISaveablePart2.YES;
		}
		return answer == Answer.DISCARD ? ISaveablePart2.NO : ISaveablePart2.CANCEL;
	}

	/**
	 * Reopens the document from its URI, discarding its unsaved changes: the editor's Revert, and its answer
	 * to a change on disk (01-base-spi.md, Editors). The editor's listeners move to the reopened document.
	 *
	 * @return the reopened document, or {@code null} if it could not be closed or opened again, which has
	 *         been reported
	 */
	public EDocument reopen() {
		if (document == null) {
			return null;
		}
		if (past) {
			return document; // read-only, so there is nothing to discard, and its URI names the document as it is now
		}
		URI uri = document.getURI();
		try {
			if (document.isOpen()) {
				document.close(UnsavedChanges.DISCARD, options, null);
			}
		} catch (EDocumentException e) {
			errors.accept(e);
			return null;
		}
		detach();
		document = null;
		try {
			EDocument reopened = engines.open(uri, options, null);
			show(reopened);
			return reopened;
		} catch (EDocumentException e) {
			errors.accept(e);
			return null;
		}
	}

	/**
	 * Close (SPI-03), when the editor closes. The workbench has already saved or discarded the changes, as
	 * {@link #promptToSaveOnClose()} answered, so what is left is discarded.
	 */
	public void dispose() {
		detach();
		if (document != null && document.isOpen()) {
			try {
				document.close(UnsavedChanges.DISCARD, options, null);
			} catch (EDocumentException e) {
				errors.accept(e);
			}
		}
		document = null;
		if (titleImage != null) {
			titleImage.dispose();
			titleImage = null;
		}
		titleImageDescriptor = null;
	}

	private void show(EDocument next) {
		if (next == document) {
			return;
		}
		detach();
		document = next;
		clearSelections();
		attach();
		if (recentDocuments != null && document != null && document.isOpen() && !past) {
			recentDocuments.add(document);
		}
		stateChanged();
	}

	/**
	 * The viewers and actions still hold elements of the document the editor showed, which is closed. Reading one can
	 * fail, as on CDO, when a viewer that is given the new document looks for what was selected.
	 */
	private void clearSelections() {
		for (StructuredViewer viewer : List.copyOf(viewers)) {
			if (!viewer.getControl().isDisposed()) {
				viewer.setSelection(StructuredSelection.EMPTY);
			}
		}
	}

	private void attach() {
		if (document == null || !document.isOpen()) {
			return;
		}
		EDocumentCommandStack stack = document.getCommandStack();
		if (commandStackListener != null) {
			stack.addCommandStackListener(commandStackListener);
		}
		stack.addCommandStackListener(stateListener);
		stack.addSaveNeededListener(saveNeededListener);
		stack.addExecutionListener(historyListener);
		document.addListener(documentListener);
		EDocumentUnloading unloading = unloading();
		if (unloading != null && !viewers.isEmpty()) {
			viewers.forEach(EDocumentEditorSupport::compareById);
			unloadedRefresh = unloading.onUnloaded(viewerDisplay::asyncExec, this::refreshViewers);
			reportShown();
		}
	}

	private void detach() {
		if (document == null || !document.isOpen()) {
			return;
		}
		EDocumentCommandStack stack = document.getCommandStack();
		if (commandStackListener != null) {
			stack.removeCommandStackListener(commandStackListener);
		}
		stack.removeCommandStackListener(stateListener);
		stack.removeSaveNeededListener(saveNeededListener);
		stack.removeExecutionListener(historyListener);
		document.removeListener(documentListener);
		stopUnloadedRefresh();
	}

	private void stopUnloadedRefresh() {
		if (unloadedRefresh != null) {
			try {
				unloadedRefresh.close();
			} catch (Exception e) {
				// Stopping a listener: nothing to report.
			}
			unloadedRefresh = null;
		}
	}

	private void fireDirtyChanged() {
		Runnable callback = dirtyChanged;
		if (callback != null) {
			onDisplay(callback);
		}
	}

	/**
	 * The document's state may have changed: Save, Commit, an update from another user, a command, or
	 * another document. Redraws the tab image and the element overlays.
	 */
	private void stateChanged() {
		if (titleImageListener != null || elementStates != null) {
			onDisplay(this::redraw);
		}
	}

	private void redraw() {
		if (elementStates != null) {
			elementStates.refreshLabels();
		}
		Consumer<Image> listener = titleImageListener;
		if (listener == null || document == null || !document.isOpen()) {
			return;
		}
		ImageDescriptor next = images().decorate(images().getEngineImage(document), document);
		if (next == null || next.equals(titleImageDescriptor)) {
			return;
		}
		Image previous = titleImage;
		titleImage = next.createImage();
		titleImageDescriptor = next;
		listener.accept(titleImage);
		if (previous != null) {
			// The editor has let go of it for the new one.
			previous.dispose();
		}
	}

	private static void onDisplay(Runnable runnable) {
		if (Display.getCurrent() == null && PlatformUI.isWorkbenchRunning()) {
			PlatformUI.getWorkbench().getDisplay().asyncExec(runnable);
		} else {
			// On the display thread, or with no workbench whose thread to hop to, such as headless code.
			runnable.run();
		}
	}

	private EDocumentActions actions() {
		return new EDocumentActions(engines, document.getEngine(), chooser, confirmer, options);
	}

	private static Monitor toMonitor(IProgressMonitor progressMonitor) {
		return progressMonitor == null ? null : BasicMonitor.toMonitor(progressMonitor);
	}
}
