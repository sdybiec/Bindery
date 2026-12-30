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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.tests.contract.ContractModel;
import com.humanfactor.emf.bindery.core.tests.contract.FoldersContract;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/** Folders of documents on CDO. */
class CdoFoldersTest extends FoldersContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	static {
		CDOUtil.prepareDynamicEPackage(ContractModel.PACKAGE);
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
	protected EDocumentEngine connect() throws Exception {
		CdoDocumentEngine engine = CdoTestServer.engine(new EDocumentEngines());
		engine.setOfflineFolder(Files.createTempDirectory(folder, "client").toFile());
		return engine;
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((CdoDocumentEngine) engine).dispose();
	}

	@Override
	protected Map<String, Object> options() {
		return Map.of();
	}

	@Override
	protected boolean hasLocalCopies() {
		return options().containsKey(CdoDocumentEngine.OPTION_OFFLINE);
	}

	@Override
	protected URI newProject() {
		return server.uri("repo/Test" + COUNT.incrementAndGet());
	}
}
