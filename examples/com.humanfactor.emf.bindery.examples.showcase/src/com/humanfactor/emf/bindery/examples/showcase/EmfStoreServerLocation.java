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

import java.io.File;

import org.eclipse.emf.emfstore.server.ESLocationProvider;

/** Puts the EMFStore demo server's files in the folder {@link DemoServers} chooses. */
public final class EmfStoreServerLocation implements ESLocationProvider {

	@Override
	public String getWorkspaceDirectory() {
		String folder = System.getProperty(DemoServers.EMFSTORE_FOLDER);
		if (folder == null) {
			throw new IllegalStateException("The EMFStore demo server's folder is not set");
		}
		return folder.endsWith(File.separator) ? folder : folder + File.separator;
	}
}
