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

import org.eclipse.ui.IFolderLayout;
import org.eclipse.ui.IPageLayout;
import org.eclipse.ui.IPerspectiveFactory;

/** The showcase's perspective: projects on the left, the editor, and the demo servers, properties and history below. */
public final class ShowcasePerspective implements IPerspectiveFactory {

	/** The perspective's ID. */
	public static final String ID = "com.humanfactor.emf.bindery.examples.showcase.perspective";

	@Override
	public void createInitialLayout(IPageLayout layout) {
		String editors = layout.getEditorArea();
		layout.addView(IPageLayout.ID_PROJECT_EXPLORER, IPageLayout.LEFT, 0.22f, editors);
		layout.addView(IPageLayout.ID_OUTLINE, IPageLayout.RIGHT, 0.75f, editors);
		IFolderLayout bottom = layout.createFolder("bottom", IPageLayout.BOTTOM, 0.68f, editors);
		bottom.addView(DemoServersView.ID);
		bottom.addView(IPageLayout.ID_PROP_SHEET);
		bottom.addView("com.humanfactor.emf.bindery.ui.history");
		bottom.addView("org.eclipse.ui.views.ProgressView");
		layout.addShowViewShortcut(DemoServersView.ID);
		layout.addShowViewShortcut("com.humanfactor.emf.bindery.ui.history");
	}
}
