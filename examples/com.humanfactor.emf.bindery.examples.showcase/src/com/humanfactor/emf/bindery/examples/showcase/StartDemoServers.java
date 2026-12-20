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

import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.ui.IStartup;
import org.osgi.service.prefs.BackingStoreException;
import org.osgi.service.prefs.Preferences;

/**
 * Starts the demo servers in the background when the showcase starts, so Save On... can use them right away. On the
 * first start in a workspace, also creates the sample libraries and opens the classics.
 */
public final class StartDemoServers implements IStartup {

	private static final String SAMPLES_CREATED = "samplesCreated";

	/** The system property that, set to {@code false}, keeps the first start from creating the samples, as in tests. */
	public static final String CREATE_SAMPLES = "com.humanfactor.emf.bindery.examples.showcase.createSamples";

	@Override
	public void earlyStartup() {
		DemoServersView.startAll();
		Preferences preferences = InstanceScope.INSTANCE.getNode(ShowcasePlugin.ID);
		if (Boolean.parseBoolean(System.getProperty(CREATE_SAMPLES, "true"))
				&& !preferences.getBoolean(SAMPLES_CREATED, false)) {
			preferences.putBoolean(SAMPLES_CREATED, true);
			try {
				preferences.flush();
			} catch (BackingStoreException e) {
				ShowcasePlugin.log("The showcase's preferences were not saved", e);
			}
			CreateSamplesHandler.createInBackground();
		}
	}
}
