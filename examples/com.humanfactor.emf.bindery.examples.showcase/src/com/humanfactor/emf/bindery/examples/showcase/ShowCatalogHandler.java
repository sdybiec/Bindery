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

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.core.runtime.ICoreRunnable;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.emf.common.util.URI;
import org.eclipse.swt.program.Program;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.handlers.HandlerUtil;

import com.humanfactor.emf.bindery.ui.EDocumentEditor;

/** Shows the active editor's library in the {@link WebCatalog}, and opens its page in the web browser. */
public final class ShowCatalogHandler extends AbstractHandler {

	@Override
	public Object execute(ExecutionEvent event) {
		EDocumentEditor editor = Adapters.adapt(HandlerUtil.getActiveEditor(event), EDocumentEditor.class);
		if (editor == null || editor.getDocument() == null) {
			return null;
		}
		URI uri = editor.getDocument().getURI();
		Job job = Job.create("Opening the web catalog", (ICoreRunnable) monitor -> {
			try {
				String address = ShowcasePlugin.catalog().show(uri);
				Display.getDefault().asyncExec(() -> Program.launch(address));
			} catch (Exception e) {
				throw new org.eclipse.core.runtime.CoreException(
						Status.error("The web catalog didn't open. " + e.getMessage(), e));
			}
		});
		job.setUser(true);
		job.schedule();
		return null;
	}
}
