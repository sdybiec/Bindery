/*******************************************************************************
 * Copyright (c) 2026 Human Factor.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package com.humanfactor.emf.bindery.engine.emfstore.tests;

import java.io.File;

import org.eclipse.emf.emfstore.server.ESLocationProvider;

/**
 * Puts EMFStore's client files in the folder that {@link EmfStorePrototypeTest} chooses.
 */
public final class ClientLocation implements ESLocationProvider {

	/** The system property that names the folder. */
	static final String PROPERTY = "bindery.emfstore.client";

	@Override
	public String getWorkspaceDirectory() {
		String folder = System.getProperty(PROPERTY);
		if (folder == null) {
			throw new IllegalStateException(PROPERTY + " is not set");
		}
		return folder.endsWith(File.separator) ? folder : folder + File.separator;
	}
}
