/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.catalog;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import org.eclipse.emf.common.util.URI;
import org.eclipse.equinox.app.IApplication;
import org.eclipse.equinox.app.IApplicationContext;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;

/**
 * Runs the catalog by itself, as on a web server. Its argument is the library's URI. The environment gives the rest:
 * {@code CATALOG_USER} and {@code CATALOG_PASSWORD}, and optionally {@code CATALOG_PORT} (47804 if absent) and
 * {@code CATALOG_FOLDER}, where the library is saved to start again without the server.
 */
public final class CatalogApplication implements IApplication {

	/** The port the catalog answers on if none is given. */
	public static final int PORT = 47804;

	private final CountDownLatch stopped = new CountDownLatch(1);

	@Override
	public Object start(IApplicationContext context) throws Exception {
		context.applicationRunning();
		List<String> arguments = List.of((String[]) context.getArguments().get(IApplicationContext.APPLICATION_ARGS));
		String uri = arguments.stream().filter(argument -> argument.contains("://")).findFirst().orElse(null);
		if (uri == null) {
			System.err.println("Give the library's address, such as vellum://localhost:47801/classics/classics.");
			return 2;
		}
		Map<String, String> environment = System.getenv();
		try (LibraryCatalog catalog = new LibraryCatalog(URI.createURI(uri),
				options(environment.get("CATALOG_USER"), environment.get("CATALOG_PASSWORD"),
						environment.get("CATALOG_FOLDER")));
				CatalogServer server = new CatalogServer(catalog,
						Integer.parseInt(environment.getOrDefault("CATALOG_PORT", String.valueOf(PORT))))) {
			System.out.println("The catalog is at " + server.getAddress());
			stopped.await();
			return EXIT_OK;
		} catch (EDocumentException e) {
			System.err.println(e.getMessage() + " " + e.getDiagnostic().getRecovery());
			return 1;
		}
	}

	// docs:start options
	/** @return the options to open a replica with: an account that may only read the library, and a folder, or null */
	public static Map<String, Object> options(String user, String password, String folder) {
		Map<String, Object> options = new HashMap<>();
		if (user != null && password != null) {
			options.put(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request ->
					new EDocumentCredentialProvider.Credentials(user, password.toCharArray()));
		}
		if (folder != null) {
			options.put(EDocumentReplicas.OPTION_FOLDER, new File(folder)); // holds the library unencrypted
		}
		return options;
	}
	// docs:end options

	@Override
	public void stop() {
		stopped.countDown();
	}
}
