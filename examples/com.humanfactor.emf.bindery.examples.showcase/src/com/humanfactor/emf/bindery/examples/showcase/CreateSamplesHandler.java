/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.showcase;

import java.util.Map;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.emf.common.ui.viewer.IViewerProvider;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.jface.viewers.AbstractTreeViewer;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.ide.IDE;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/**
 * Creates the {@value #PROJECT} project with two sample libraries: {@value #CLASSICS}, eight books with covers, and
 * {@value #LARGE}, {@value #LARGE_BOOKS} generated books written partitioned (FS-03). Opens the classics.
 */
public final class CreateSamplesHandler extends AbstractHandler {

	/** The sample project's name. */
	public static final String PROJECT = "Showcase";
	/** The classics' file name. */
	public static final String CLASSICS = "Classics.library";
	/** The large library's file name. */
	public static final String LARGE = "Large.library";
	/** How many books the large library has. */
	public static final int LARGE_BOOKS = 2000;

	@Override
	public Object execute(ExecutionEvent event) {
		createInBackground();
		return null;
	}

	/** The family of the job that creates the samples, for {@code IJobManager.join}. */
	public static final Object FAMILY = CreateSamplesHandler.class;

	/** Creates the samples in a job, then opens the classics. */
	static void createInBackground() {
		Job job = new Job("Creating the sample libraries") {
			@Override
			protected IStatus run(IProgressMonitor monitor) {
				try {
					IFile classics = CreateSamplesHandler.create();
					PlatformUI.getWorkbench().getDisplay().asyncExec(() -> {
						try {
							IEditorPart editor = IDE.openEditor(
									PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage(), classics);
							// Shows the library's books and authors rather than a closed document.
							if (editor instanceof IViewerProvider provider
									&& provider.getViewer() instanceof AbstractTreeViewer tree) {
								tree.expandToLevel(3);
							}
						} catch (PartInitException e) {
							ShowcasePlugin.log("The classics did not open", e);
						}
					});
					return Status.OK_STATUS;
				} catch (CoreException | EDocumentException e) {
					return Status.error(e.getMessage(), e);
				}
			}

			@Override
			public boolean belongsTo(Object family) {
				return family == FAMILY;
			}
		};
		job.setUser(true);
		job.schedule();
	}

	/** Creates the project and both libraries, replacing ones that are there; @return the classics' file */
	public static synchronized IFile create() throws CoreException, EDocumentException {
		IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(PROJECT);
		if (!project.exists()) {
			project.create(null);
		}
		project.open(null);
		EDocumentEngines engines = EDocumentEngines.getDefault();
		for (String name : new String[] { CLASSICS, LARGE }) {
			IFile file = project.getFile(name);
			if (file.exists()) {
				file.delete(true, null);
			}
			if (project.getFolder(name + ".partitions").exists()) {
				project.getFolder(name + ".partitions").delete(true, null);
			}
			if (project.getFolder(name + ".attachments").exists()) {
				project.getFolder(name + ".attachments").delete(true, null);
			}
		}
		URI classics = URI.createPlatformResourceURI("/" + PROJECT + "/" + CLASSICS, true);
		// The classics are small, so they are one file, easy to read; the large library shows partitioning.
		close(SampleLibraries.createClassics(engines, classics, Map.of(XmiDocumentEngine.OPTION_PARTITIONED, false),
				new BasicMonitor()));
		URI large = URI.createPlatformResourceURI("/" + PROJECT + "/" + LARGE, true);
		close(SampleLibraries.createLarge(engines, large, LARGE_BOOKS, Map.of(), new BasicMonitor()));
		project.refreshLocal(IProject.DEPTH_INFINITE, null);
		return project.getFile(CLASSICS);
	}

	private static void close(EDocument document) throws EDocumentException {
		document.close(EDocument.UnsavedChanges.DISCARD, Map.of(), new BasicMonitor());
	}
}
