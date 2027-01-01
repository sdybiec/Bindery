/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.internal;

import java.io.File;
import java.util.Map;

import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.Platform;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.humanfactor.emf.bindery.core.EDocument;

/**
 * Where the workbench keeps edits that aren't saved yet, for after a crash (EDOC-409): in the workspace's metadata,
 * unless the product's preferences or the editor's options say otherwise.
 */
public final class RecoveryFolder {

	/** The preference node, which a product can set defaults for in its {@code plugin_customization.ini}. */
	public static final String PREFERENCES = "com.humanfactor.emf.bindery.ui";
	/** Whether to keep them: {@code true} unless set. */
	public static final String KEEP = "keepUnsavedEdits";
	/** The path of another folder. */
	public static final String FOLDER = "recoveryFolder";

	private RecoveryFolder() {
	}

	/** Adds {@link EDocument#OPTION_RECOVERY_FOLDER} to {@code options}, unless the editor set it. */
	public static void addTo(Map<String, Object> options) {
		File folder = options.containsKey(EDocument.OPTION_RECOVERY_FOLDER) ? null : get();
		if (folder != null) {
			options.put(EDocument.OPTION_RECOVERY_FOLDER, folder);
		}
	}

	/** @return the folder, or {@code null} to keep no edits */
	static File get() {
		Bundle bundle = FrameworkUtil.getBundle(RecoveryFolder.class);
		if (bundle == null || !Platform.getPreferencesService().getBoolean(PREFERENCES, KEEP, true, null)) {
			return null;
		}
		String path = Platform.getPreferencesService().getString(PREFERENCES, FOLDER, "", null);
		if (!path.isBlank()) {
			return new File(path);
		}
		try {
			IPath state = Platform.getStateLocation(bundle);
			return state.append("recovery").toFile();
		} catch (IllegalStateException e) {
			return null; // the program runs without a workspace
		}
	}
}
