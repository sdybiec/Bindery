/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.server;

import java.util.Map;

import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.RepositoryConfigurator;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.w3c.dom.Element;

/**
 * Turns {@link CdoKeyCheck} on for a repository whose configuration in {@code cdo-server.xml} contains
 * {@code <keyCheck/>}. A repository that can't be protected stops the server from starting.
 */
public final class CdoKeyCheckConfiguration implements RepositoryConfigurator.Extension {

	@Override
	public String configureRepository(InternalRepository repository, Element extensionConfig,
			Map<String, String> parameters, IManagedContainer container) {
		CdoKeyCheck.install(repository);
		return "refuses duplicate business keys"; // CDO logs it after the repository's name
	}
}
