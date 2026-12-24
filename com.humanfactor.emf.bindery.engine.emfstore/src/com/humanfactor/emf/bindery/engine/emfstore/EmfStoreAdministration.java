/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.internal.server.model.impl.api.ESHistoryInfoImpl;
import org.eclipse.emf.emfstore.internal.server.model.versioning.LogMessage;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.model.ESHistoryInfo;
import org.eclipse.emf.emfstore.server.model.query.ESHistoryQuery;
import org.eclipse.emf.emfstore.server.model.versionspec.ESPrimaryVersionSpec;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;

import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentDetails;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;

/** Details and deletion of EMFStore projects (ADM-01, ADM-02; 02-engines.md, EMFStore engine, Administration). */
final class EmfStoreAdministration implements EDocumentAdministration {

	private final EmfStoreDocumentEngine engine;

	EmfStoreAdministration(EmfStoreDocumentEngine engine) {
		this.engine = engine;
	}

	/** A server and one project on it. */
	private record Found(EmfStoreDocumentEngine.Server server, ESRemoteProject project) {
	}

	@Override
	public EDocumentDetails getDetails(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		EmfStoreAddress address = engine.checkAddress(uri);
		Found found = find(address, options);
		try {
			ESPrimaryVersionSpec head = found.project.resolveVersionSpec(found.server.session,
					ESVersionSpec.FACTORY.createHEAD(), EmfStoreDocumentEngine.progress(monitor));
			List<ESHistoryInfo> infos = found.project.getHistoryInfos(found.server.session,
					ESHistoryQuery.FACTORY.rangeQuery(head, 0, 0, false, false, false, false),
					EmfStoreDocumentEngine.progress(monitor));
			LogMessage log = infos.isEmpty() ? null : ((ESHistoryInfoImpl) infos.get(0)).toInternalAPI().getLogMessage();
			Date date = log == null ? null : log.getDate() != null ? log.getDate() : log.getClientDate();
			// EMFStore doesn't record the metamodel, and finding it means fetching the project.
			return new EDocumentDetails(address.toURI(), date == null ? null : date.toInstant(),
					log == null ? null : log.getAuthor(), null);
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
	}

	@Override
	public void delete(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		EmfStoreAddress address = engine.checkAddress(uri);
		synchronized (engine) {
			checkClosed(address);
			Found found = find(address, options);
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.DELETE_DOCUMENT, address.toURI())
					.value("server", address.serverName()).build());
			checkClosed(address); // the handler may have let the user open it
			try {
				found.project.delete(found.server.session, EmfStoreDocumentEngine.progress(monitor));
			} catch (ESException | RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.NOT_DELETED, "administrator");
			}
			ESLocalProject local = EmfStoreDocumentEngine.findLocal(address);
			if (local != null && !local.hasUncommitedChanges()) {
				EmfStoreDocumentEngine.deleteQuietly(local);
			}
		}
	}

	private void checkClosed(EmfStoreAddress address) throws EDocumentException {
		if (engine.isOpen(address.toURI())) {
			throw engine.diagnostic(EDocumentError.ALREADY_OPEN, address.toURI()).toException();
		}
	}

	private Found find(EmfStoreAddress address, Map<String, ?> options) throws EDocumentException {
		if (address.kind() == EmfStoreAddress.Kind.PROJECT) {
			EmfStoreDocumentEngine.Server server = engine.signIn(address, options);
			try {
				ESRemoteProject project = server.remoteProject(address.id());
				if (project != null) {
					return new Found(server, project);
				}
			} catch (ESException | RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
			}
		}
		// A project that was never shared isn't on the server.
		throw engine.diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
	}
}
