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

import org.eclipse.core.runtime.ILog;
import org.eclipse.core.runtime.Platform;
import org.eclipse.ui.plugin.AbstractUIPlugin;
import org.osgi.framework.BundleContext;

/** The showcase's plug-in: owns the {@link DemoServers}, and stops them when the application exits. */
public final class ShowcasePlugin extends AbstractUIPlugin {

	/** The plug-in's ID, its bundle's symbolic name. */
	public static final String ID = "com.humanfactor.emf.bindery.examples.showcase";

	private static ShowcasePlugin plugin;

	private DemoServers servers;
	private WebCatalog catalog;

	@Override
	public void start(BundleContext context) throws Exception {
		super.start(context);
		plugin = this;
		servers = new DemoServers(Platform.getStateLocation(getBundle()).toFile().toPath().resolve("servers"));
		catalog = new WebCatalog();
	}

	@Override
	public void stop(BundleContext context) throws Exception {
		catalog.close();
		servers.stopAll();
		plugin = null;
		super.stop(context);
	}

	/** @return the running plug-in */
	public static ShowcasePlugin getDefault() {
		return plugin;
	}

	/** @return the demo servers */
	public static DemoServers servers() {
		return plugin.servers;
	}

	/** @return the web catalog of the library shown last */
	public static WebCatalog catalog() {
		return plugin.catalog;
	}

	static void log(String message, Throwable error) {
		ILog.of(ShowcasePlugin.class).error(message, error);
	}
}
