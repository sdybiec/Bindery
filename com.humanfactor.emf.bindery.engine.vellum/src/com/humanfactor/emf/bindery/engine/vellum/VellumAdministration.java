/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum;

import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentDetails;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.repository.transport.VersionSummary;
import com.humanfactor.emf.repository.version.Branch;
import com.humanfactor.emf.repository.version.VersionId;

/** Details and deletion of Vellum projects (ADM-01, ADM-02; 02-engines.md, Vellum engine, Administration). */
final class VellumAdministration implements EDocumentAdministration {

	private final VellumDocumentEngine engine;

	VellumAdministration(VellumDocumentEngine engine) {
		this.engine = engine;
	}

	@Override
	public EDocumentDetails getDetails(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		VellumAddress address = engine.checkAddress(uri);
		VellumDocumentEngine.Server server = find(address, options);
		try {
			VersionId head = server.client.headOf(address.project(), Branch.DEFAULT);
			List<VersionSummary> versions = server.client.history(address.project(), Branch.DEFAULT);
			for (VersionSummary version : versions) {
				if (version.id().equals(head)) {
					// The user the server signed in, or the name the client gave if the server recorded none.
					String user = version.committedBy() != null ? version.committedBy() : version.author();
					return new EDocumentDetails(address.toURI(), version.time(), user, version.metamodel());
				}
			}
			return new EDocumentDetails(address.toURI(), null, null, null);
		} catch (RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
	}

	@Override
	public void delete(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		VellumAddress address = engine.checkAddress(uri);
		synchronized (engine) {
			checkClosed(address);
			VellumDocumentEngine.Server server = find(address, options);
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.DELETE_DOCUMENT, address.toURI())
					.value("server", address.server()).build());
			checkClosed(address); // the handler may have let the user open it
			try {
				server.client.deleteProject(address.project(), address.project());
			} catch (RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.NOT_DELETED, "administrator");
			}
			engine.workspace().removeCommitted(address);
		}
	}

	private void checkClosed(VellumAddress address) throws EDocumentException {
		if (engine.isOpen(address.toURI())) {
			throw engine.diagnostic(EDocumentError.ALREADY_OPEN, address.toURI()).toException();
		}
	}

	/** @return the server, signed in, which has the project and lets this user read it */
	private VellumDocumentEngine.Server find(VellumAddress address, Map<String, ?> options) throws EDocumentException {
		VellumDocumentEngine.Server server = engine.signIn(address, options);
		boolean found;
		try {
			found = server.client.listProjects().contains(address.project());
		} catch (RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
		if (!found) {
			throw engine.diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
		}
		return server;
	}
}
