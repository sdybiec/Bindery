/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.tests;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;

import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** Folders of documents in CDO's offline mode. */
class CdoOfflineFoldersTest extends CdoFoldersTest {

	@Override
	@BeforeEach
	void startServer() {
		server = new CdoTestServer(Map.of(), true, false, true, "repo");
	}

	@Override
	protected Map<String, Object> options() {
		return Map.of(CdoDocumentEngine.OPTION_OFFLINE, true);
	}
}
