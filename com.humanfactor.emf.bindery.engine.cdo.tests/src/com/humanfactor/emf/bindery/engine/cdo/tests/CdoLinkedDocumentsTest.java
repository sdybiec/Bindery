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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EPackage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.ContractModel;
import com.humanfactor.emf.bindery.core.tests.contract.LinkedDocumentsContract;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/** The offer to add linked documents (DIR-05) on CDO. */
class CdoLinkedDocumentsTest extends LinkedDocumentsContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	static {
		EPackage tracker = ContractModel.PACKAGE;
		CDOUtil.prepareDynamicEPackage(tracker);
	}

	CdoTestServer server;

	@TempDir
	Path folder;

	@BeforeEach
	void startServer() {
		server = new CdoTestServer("repo");
	}

	@AfterEach
	void stopServer() {
		server.close();
	}

	@Override
	protected EDocumentEngines connect() throws Exception {
		EDocumentEngines engines = new EDocumentEngines();
		CdoTestServer.engine(engines).setOfflineFolder(Files.createTempDirectory(folder, "client").toFile());
		engines.register(new XmiDocumentEngine(() -> engines), "file");
		return engines;
	}

	@Override
	protected void disconnect(EDocumentEngines engines) {
		((CdoDocumentEngine) engines.findEngine("cdo").orElseThrow()).dispose();
	}

	@Override
	protected Map<String, Object> options() {
		return Map.of();
	}

	@Override
	protected boolean savesToServer() {
		return !options().containsKey(CdoDocumentEngine.OPTION_OFFLINE);
	}

	@Override
	protected URI newUri() {
		return server.uri("repo/Test" + COUNT.incrementAndGet() + "/sales/Orders");
	}
}
