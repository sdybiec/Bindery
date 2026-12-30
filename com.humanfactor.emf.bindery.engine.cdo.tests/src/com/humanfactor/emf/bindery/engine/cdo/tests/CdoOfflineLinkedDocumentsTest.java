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

/** The offer to add linked documents (DIR-05) in CDO's offline mode, where a Commit sends what Save stored. */
class CdoOfflineLinkedDocumentsTest extends CdoLinkedDocumentsTest {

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
