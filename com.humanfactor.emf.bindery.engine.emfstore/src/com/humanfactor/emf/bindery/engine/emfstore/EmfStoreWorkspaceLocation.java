/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import java.io.File;
import java.nio.file.Path;

import org.eclipse.emf.emfstore.server.ESLocationProvider;

/**
 * Gives EMFStore the folder of its client workspace (02-engines.md, EMFStore engine, Local workspace): the folder
 * {@link EmfStoreDocumentEngine#setWorkspaceFolder} named, or the engine bundle's data area. EMFStore asks once,
 * when its workspace first starts.
 */
public final class EmfStoreWorkspaceLocation implements ESLocationProvider {

	@Override
	public String getWorkspaceDirectory() {
		Path folder = EmfStoreDocumentEngine.workspaceFolder();
		String path = folder.toAbsolutePath().toString();
		return path.endsWith(File.separator) ? path : path + File.separator;
	}
}
