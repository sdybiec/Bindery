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

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.tests.contract.ContractModel;
import com.humanfactor.emf.bindery.core.tests.contract.SynchronizationContract;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/**
 * The synchronization contract on the CDO engine's offline mode, with a repository in memory.
 *
 * <p>One Java runtime can't hold two offline copies of one repository: CDO's workspace takes the repository's UUID and
 * names its in-process connection after it, so the second copy talks to the first. The user who creates a test's
 * document therefore works offline and the others online, and the tests that need several users syncing at the same
 * time are skipped.</p>
 */
class CdoSynchronizationTest extends SynchronizationContract {

	private static final AtomicInteger COUNT = new AtomicInteger();

	@TempDir
	Path folder;

	private CdoTestServer server;

	@BeforeAll
	static void prepareModel() {
		CDOUtil.prepareDynamicEPackage(ContractModel.PACKAGE);
	}

	@BeforeEach
	void startServer() {
		Map<String, String> accounts = new HashMap<>();
		for (int i = 1; i <= 10; i++) {
			accounts.put("u" + i, "u" + i);
		}
		server = new CdoTestServer(accounts, true, false, true, "repo");
	}

	@AfterEach
	void stopServer() {
		server.close();
	}

	@Override
	protected Map<String, String> knownGaps() {
		return Map.of("off01_syncSucceedsWhenAnotherUserCommitsMeanwhile",
				"Sync is an Update and then a Commit, which fails with EDOC-703 if another user commits in between");
	}

	@Override
	protected boolean hasConcurrentClients() {
		return false;
	}

	/** Opens the document online. */
	@Override
	protected EDocument open(EDocumentEngine engine, URI uri, Map<String, Object> options) throws Exception {
		Map<String, Object> online = new HashMap<>(options);
		online.remove(CdoDocumentEngine.OPTION_OFFLINE);
		return engine.open(uri, online, null);
	}

	@Override
	protected EDocumentEngine connect(String account) throws Exception {
		CdoDocumentEngine engine = CdoTestServer.engine(new EDocumentEngines());
		engine.setOfflineFolder(Files.createTempDirectory(folder, "client").toFile());
		return engine;
	}

	@Override
	protected void disconnect(EDocumentEngine engine) {
		((CdoDocumentEngine) engine).dispose();
	}

	@Override
	protected Map<String, Object> options(String account) {
		return Map.of(CdoDocumentEngine.OPTION_OFFLINE, true, EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(account,
						account.toCharArray()));
	}

	@Override
	protected URI newUri() {
		return server.uri("repo/Contract" + COUNT.incrementAndGet() + ".tracker");
	}

	@Override
	protected Synchronization synchronization(EDocument document) {
		CdoDocument cdo = (CdoDocument) document;
		return new Synchronization() {
			@Override
			public boolean isCommitNeeded() {
				return cdo.isCommitNeeded();
			}

			@Override
			public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				cdo.commit(options, monitor);
			}

			@Override
			public void update(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				cdo.update(options, monitor);
				if (!cdo.isOffline()) {
					// Other users' commits reach an online document by themselves, a moment later.
					CDOView view = CDOUtil.getCDOObject(cdo.getRoot()).cdoView();
					assertTrue(view.waitForUpdate(server.lastCommit("repo"), 10_000), "the server's commits arrive");
				}
			}

			@Override
			public void sync(Map<String, ?> options, Monitor monitor) throws EDocumentException {
				cdo.sync(options, monitor);
			}
		};
	}
}
