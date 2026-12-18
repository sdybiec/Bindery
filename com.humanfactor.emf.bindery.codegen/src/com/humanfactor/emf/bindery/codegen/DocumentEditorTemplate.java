/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.codegen;

import org.eclipse.emf.codegen.ecore.genmodel.GenModel;
import org.eclipse.emf.codegen.ecore.genmodel.GenPackage;

/**
 * Writes a package's {@code <Prefix>DocumentEditor}: a subclass of EMF's generated {@code <Prefix>Editor} that
 * opens, saves and closes its model through the EDocument API, so the editor works with any Bindery engine
 * (01-base-spi.md, Edit and editor code generation). It hands the document work to
 * {@code com.humanfactor.emf.bindery.ui.EDocumentEditorSupport}; what is generated here only connects that to the
 * EMF editor's fields: its editing domain, viewers, property sheets and problem indication.
 * <p>
 * It has the shape of a precompiled JET template, so EMF's generator runs it like its own templates and
 * merges the result with JMerge: members tagged {@code @generated} are regenerated, others are kept.
 */
public class DocumentEditorTemplate {

	/** The line separator; JET reads it to reuse an instance. */
	public final String NL;

	private DocumentEditorTemplate(String lineSeparator) {
		this.NL = lineSeparator == null ? System.lineSeparator() : lineSeparator;
	}

	/** @return a template writing lines ending with {@code lineSeparator}; called by JET */
	public static synchronized DocumentEditorTemplate create(String lineSeparator) {
		return new DocumentEditorTemplate(lineSeparator);
	}

	/** @return the simple name of {@code genPackage}'s Bindery editor class */
	public static String getClassName(GenPackage genPackage) {
		return genPackage.getPrefix() + "DocumentEditor";
	}

	/** @return the fully qualified name of {@code genPackage}'s Bindery editor class */
	public static String getQualifiedClassName(GenPackage genPackage) {
		return genPackage.getPresentationPackageName() + "." + getClassName(genPackage);
	}

	/** @return the ID the editor plug-in registers {@code genPackage}'s Bindery editor under */
	public static String getEditorId(GenPackage genPackage) {
		return getQualifiedClassName(genPackage) + "ID";
	}

	/**
	 * @param argument the {@link GenPackage}, alone or first in an array, as EMF's generator passes it
	 * @return the Java source of the package's Bindery editor
	 */
	public String generate(Object argument) {
		GenPackage genPackage = (GenPackage) (argument instanceof Object[] array ? array[0] : argument);
		GenModel genModel = genPackage.getGenModel();
		String className = getClassName(genPackage);
		String editor = genPackage.getEditorClassName();

		StringBuilder out = new StringBuilder();
		out.append("/**\n");
		if (genPackage.hasCopyright()) {
			out.append(" * ").append(genPackage.getCopyright(genModel.getIndentation(new StringBuffer()))).append('\n');
		}
		out.append(" */\n");
		out.append("package ").append(genPackage.getPresentationPackageName()).append(";\n");
		out.append("""

				import java.util.EventObject;
				import java.util.HashMap;
				import java.util.Iterator;
				import java.util.Map;
				import java.util.function.Consumer;

				import org.eclipse.core.runtime.IProgressMonitor;
				import org.eclipse.emf.common.command.Command;
				import org.eclipse.emf.common.command.CommandStack;
				import org.eclipse.emf.common.command.CommandStackListener;
				import org.eclipse.emf.common.notify.AdapterFactory;
				import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
				import org.eclipse.jface.viewers.ISelection;
				import org.eclipse.jface.viewers.StructuredSelection;
				import org.eclipse.swt.graphics.Image;
				import org.eclipse.swt.widgets.Composite;
				import org.eclipse.ui.IEditorPart;
				import org.eclipse.ui.ISaveablePart2;
				import org.eclipse.ui.views.contentoutline.IContentOutlinePage;
				import org.eclipse.ui.views.properties.PropertySheetPage;

				import com.humanfactor.emf.bindery.core.AdapterFactoryProvider;
				import com.humanfactor.emf.bindery.core.EDocument;
				import com.humanfactor.emf.bindery.ui.EDocumentEditor;
				import com.humanfactor.emf.bindery.ui.EDocumentEditorInput;
				import com.humanfactor.emf.bindery.ui.EDocumentEditorSupport;

				/**
				 * The {@link $EDITOR} on a Bindery document: it opens, saves and closes its model through the
				 * EDocument API, so it works with any Bindery engine, and supports Save On... and Open From....
				 * <!-- begin-user-doc -->
				 * <!-- end-user-doc -->
				 * @generated
				 */
				public class $CLASS extends $EDITOR implements EDocumentEditor, ISaveablePart2
				{
					/**
					 * The ID the plug-in registers this editor under, for the model's files and content type.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					public static final String ID = "$ID";$NON_NLS

					/**
					 * Opens, saves and closes the editor's document.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected EDocumentEditorSupport documentSupport;

					/**
					 * Updates the dirty marker, selects what the most recent command affected, and refreshes the
					 * property sheets, as the editor's own command stack listener does, on the document's command stack.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected CommandStackListener documentCommandStackListener =
						new CommandStackListener()
						{
							@Override
							public void commandStackChanged(final EventObject event)
							{
								Composite container = getContainer();
								if (container == null || container.isDisposed())
								{
									return;
								}
								container.getDisplay().asyncExec
									(new Runnable()
									 {
										 @Override
										 public void run()
										 {
											 firePropertyChange(IEditorPart.PROP_DIRTY);
											 Command mostRecentCommand = ((CommandStack)event.getSource()).getMostRecentCommand();
											 if (mostRecentCommand != null)
											 {
												 setSelectionToViewer(mostRecentCommand.getAffectedObjects());
											 }
											 refreshPropertySheetPages();
										 }
									 });
							}
						};

					/**
					 * Opens the document the editor input names through Bindery, in place of loading a resource.
					 * The viewers then use an adapter factory that adds the element overlays (SH-08), and the tab
					 * shows the engine's icon with the document overlays.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public void createModel()
					{
						final ComposedAdapterFactory documentAdapterFactory = adapterFactory;
						documentSupport =
							EDocumentEditorSupport.forEditor
								(this,
								 new AdapterFactoryProvider()
								 {
									 @Override
									 public AdapterFactory getAdapterFactory()
									 {
										 return documentAdapterFactory;
									 }
								 },
								 documentOptions());
						documentSupport.setListeners
							(documentCommandStackListener,
							 new Runnable()
							 {
								 @Override
								 public void run()
								 {
									 firePropertyChange(IEditorPart.PROP_DIRTY);
								 }
							 });
						EDocument document = documentSupport.open(getEditorInput());
						if (document == null)
						{
							closeLater();
						}
						else
						{
							showDocument(document);
							adapterFactory = documentSupport.decorate(documentAdapterFactory);
							documentSupport.setTitleImageListener
								(new Consumer<Image>()
								 {
									 @Override
									 public void accept(Image image)
									 {
										 setTitleImage(image);
									 }
								 });
						}
					}

					/**
					 * The options the editor passes when it opens, saves and closes its document, such as
					 * XmiDocumentEngine.OPTION_EVICTION_BUDGET, so that a large partitioned model is not kept in memory
					 * whole (02-engines.md, Partitioning, Eviction). None by default: mark it {@code @generated NOT} to set
					 * them.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected Map<String, Object> documentOptions()
					{
						return new HashMap<String, Object>();
					}

					/**
					 * Makes the document's editing domain the editor's.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected void showDocument(EDocument document)
					{
						editingDomain = document.getEditingDomain();
						editingDomain.getResourceSet().eAdapters().add(problemIndicationAdapter);
					}

				""");
		out.append("""
					/**
					 * Creates the pages, then gives their viewers to the document support, for a model whose engine
					 * unloads parts of it to save memory (02-engines.md, Partitioning, Eviction).
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public void createPages()
					{
						super.createPages();
						manageViewers();
					}

					/**
					 * Gives the editor's viewers to the document support: for a model whose engine unloads parts of
					 * it, they find elements by ID, report what they show, and refresh after parts are unloaded.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected void manageViewers()
					{
						if (documentSupport == null)
						{
							return;
						}
						if (selectionViewer != null)
						{
							documentSupport.manage(selectionViewer);
						}
				""");
		if (genPackage.isMultipleEditorPages()) {
			out.append("""
							if (parentViewer != null)
							{
								documentSupport.manage(parentViewer);
							}
							if (treeViewer != null)
							{
								documentSupport.manage(treeViewer);
							}
							if (listViewer != null)
							{
								documentSupport.manage(listViewer);
							}
							if (tableViewer != null)
							{
								documentSupport.manage(tableViewer);
							}
							if (treeViewerWithColumns != null)
							{
								documentSupport.manage(treeViewerWithColumns);
							}
					""");
		}
		out.append("""
					}

					/**
					 * The outline page, whose viewer is given to the document support once the page has made it.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public IContentOutlinePage getContentOutlinePage()
					{
						IContentOutlinePage page = super.getContentOutlinePage();
						getSite().getShell().getDisplay().asyncExec
							(new Runnable()
							 {
								 @Override
								 public void run()
								 {
									 if (documentSupport != null && contentOutlineViewer != null
											 && !contentOutlineViewer.getControl().isDisposed())
									 {
										 documentSupport.manage(contentOutlineViewer);
									 }
								 }
							 });
						return page;
					}

					/**
					 * Shows another document in place of the one the editor showed: after Save On..., Revert, or a
					 * change on disk.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected void switchTo(EDocument document, boolean newInput)
					{
						editingDomain.getResourceSet().eAdapters().remove(problemIndicationAdapter);
						resourceToDiagnosticMap.clear();
						changedResources.clear();
						removedResources.clear();
						savedResources.clear();
						showDocument(document);
						if (newInput)
						{
							setInputWithNotify(new EDocumentEditorInput(document));
							setPartName(getEditorInput().getName());
						}
						if (selectionViewer != null)
						{
							selectionViewer.setInput(editingDomain.getResourceSet());
						}
				""");
		if (genPackage.isMultipleEditorPages()) {
			out.append("""
							if (parentViewer != null)
							{
								parentViewer.setInput(document.getRoot());
							}
							if (treeViewer != null)
							{
								treeViewer.setInput(document.getRootResource());
							}
							if (listViewer != null)
							{
								listViewer.setInput(document.getRootResource());
							}
							if (tableViewer != null)
							{
								tableViewer.setInput(document.getRootResource());
							}
							if (treeViewerWithColumns != null)
							{
								treeViewerWithColumns.setInput(document.getRootResource());
							}
					""");
		}
		out.append("""
						if (contentOutlineViewer != null)
						{
							contentOutlineViewer.setInput(editingDomain.getResourceSet());
						}
						refreshPropertySheetPages();
						if (getActionBarContributor() != null && getActionBarContributor().getActiveEditor() == this)
						{
							getActionBarContributor().setActiveEditor(null);
							getActionBarContributor().setActiveEditor(this);
						}
						setSelection(StructuredSelection.EMPTY);
						updateProblemIndication();
						firePropertyChange(IEditorPart.PROP_DIRTY);
					}

					/**
					 * Refreshes the property sheets, forgetting those that are closed.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected void refreshPropertySheetPages()
					{
						for (Iterator<?> i = propertySheetPages.iterator(); i.hasNext(); )
						{
							PropertySheetPage propertySheetPage = (PropertySheetPage)i.next();
							if (propertySheetPage.getControl() == null || propertySheetPage.getControl().isDisposed())
							{
								i.remove();
							}
							else
							{
								propertySheetPage.refresh();
							}
						}
					}

					/**
					 * Closes the editor once the workbench is ready, such as when its document could not be opened.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected void closeLater()
					{
						getSite().getShell().getDisplay().asyncExec
							(new Runnable()
							 {
								 @Override
								 public void run()
								 {
									 getSite().getPage().closeEditor($CLASS.this, false);
								 }
							 });
					}

					/**
					 * Reopens the document from its URI, discarding its unsaved changes.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					protected void reopen()
					{
						EDocument document = documentSupport.reopen();
						if (document == null)
						{
							closeLater();
						}
						else
						{
							switchTo(document, false);
						}
					}

					/**
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public EDocument getDocument()
					{
						return documentSupport == null ? null : documentSupport.getDocument();
					}

					/**
					 * The selection, with each element whose part of the model was unloaded replaced by its live
					 * element, so actions and the Properties view change the model rather than an unloaded copy.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public ISelection getSelection()
					{
						ISelection selection = super.getSelection();
						return documentSupport == null ? selection : documentSupport.liveSelection(selection);
					}

					/**
					 * Tells the selection's listeners, such as the actions and the Properties view, of live elements.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public void setSelection(ISelection selection)
					{
						super.setSelection(documentSupport == null ? selection : documentSupport.liveSelection(selection));
					}

					/**
					 * Goes on with the document Save On... created.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public void setDocument(EDocument document)
					{
						documentSupport.setDocument(document);
						switchTo(document, true);
					}

					/**
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public boolean isDirty()
					{
						return documentSupport != null && documentSupport.isDirty();
					}

					/**
					 * Saves the document through Bindery.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public void doSave(IProgressMonitor progressMonitor)
					{
						if (documentSupport != null && documentSupport.save(progressMonitor))
						{
							savedResources.addAll(editingDomain.getResourceSet().getResources());
						}
						firePropertyChange(IEditorPart.PROP_DIRTY);
					}

					/**
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public boolean isSaveAsAllowed()
					{
						return true;
					}

					/**
					 * Saves the document where the user chooses, on its own engine.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public void doSaveAs()
					{
						if (documentSupport != null && documentSupport.saveAs())
						{
							savedResources.addAll(editingDomain.getResourceSet().getResources());
							setInputWithNotify(new EDocumentEditorInput(documentSupport.getDocument()));
							setPartName(getEditorInput().getName());
							firePropertyChange(IEditorPart.PROP_DIRTY);
						}
					}

					/**
					 * Asks whether to save or discard the document's changes on Close.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public int promptToSaveOnClose()
					{
						return documentSupport == null ? ISaveablePart2.DEFAULT : documentSupport.promptToSaveOnClose();
					}

					/**
					 * Reopens the document when its files changed on disk, asking first if it has unsaved changes.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					protected void handleChangedResources()
					{
						if (!changedResources.isEmpty() && (!isDirty() || handleDirtyConflict()))
						{
							reopen();
						}
					}

				""");
		if (genModel.isRevertAction()) {
			out.append("""
						/**
						 * Reverts by reopening the document from its URI.
						 * <!-- begin-user-doc -->
						 * <!-- end-user-doc -->
						 * @generated
						 */
						@Override
						public void doRevert()
						{
							reopen();
						}

					""");
		}
		out.append("""
					/**
					 * Closes the document.
					 * <!-- begin-user-doc -->
					 * <!-- end-user-doc -->
					 * @generated
					 */
					@Override
					public void dispose()
					{
						if (documentSupport != null)
						{
							documentSupport.dispose();
						}
						super.dispose();
					}
				}
				""");

		String text = out.toString().replace("$CLASS", className).replace("$EDITOR", editor)
				.replace("$ID", getEditorId(genPackage)).replace("$NON_NLS", nonNls(genModel));
		return text.replace("\n", NL);
	}

	private static String nonNls(GenModel genModel) {
		String nonNls = genModel.getNonNLS();
		return nonNls == null || nonNls.isEmpty() ? "" : " " + nonNls;
	}
}
