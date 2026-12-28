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

import java.io.IOException;

import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.examples.catalog.CatalogApplication;
import com.humanfactor.emf.bindery.examples.catalog.CatalogServer;
import com.humanfactor.emf.bindery.examples.catalog.LibraryCatalog;

/** Serves one library of the demo Vellum server as web pages, inside the showcase. */
public final class WebCatalog implements AutoCloseable {

	private URI uri;
	private LibraryCatalog catalog;
	private CatalogServer server;

	/** Shows the library at {@code uri} instead of the one before, and returns the address of its page. */
	public synchronized String show(URI uri) throws EDocumentException, IOException {
		if (server != null && uri.equals(this.uri)) {
			return server.getAddress();
		}
		close();
		LibraryCatalog opened = new LibraryCatalog(uri,
				CatalogApplication.options(DemoServer.USER, DemoServer.PASSWORD, null));
		try {
			server = new CatalogServer(opened, CatalogApplication.PORT);
		} catch (IOException | RuntimeException e) {
			opened.close();
			throw e;
		}
		catalog = opened;
		this.uri = uri;
		return server.getAddress();
	}

	@Override
	public synchronized void close() {
		if (server != null) {
			server.close();
			catalog.close();
			server = null;
			catalog = null;
			uri = null;
		}
	}
}
