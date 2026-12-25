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
import java.util.TreeMap;
import java.util.function.BiConsumer;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentDetails;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.repository.security.LastAdminException;
import com.humanfactor.emf.repository.transport.VersionSummary;
import com.humanfactor.emf.repository.version.Branch;
import com.humanfactor.emf.repository.version.VersionId;

/** Details, deletion and access of Vellum projects (ADM-01 to ADM-03; 02-engines.md, Vellum engine, Administration). */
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

	@Override
	public boolean hasAccess() {
		return true;
	}

	@Override
	public Map<String, Role> getAccess(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		VellumAddress address = engine.checkAddress(uri);
		VellumDocumentEngine.Server server = find(address, options);
		try {
			Map<String, Role> roles = new TreeMap<>();
			server.client.listGrants(address.project()).forEach((user, role) -> roles.put(user, switch (role) {
			case READER -> Role.READER;
			case WRITER -> Role.WRITER;
			case ADMIN -> Role.ADMINISTRATOR;
			}));
			return roles;
		} catch (RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "administrator");
		}
	}

	@Override
	public void grant(URI uri, String user, Role role, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		com.humanfactor.emf.repository.security.Role theirs = switch (role) {
		case READER -> com.humanfactor.emf.repository.security.Role.READER;
		case WRITER -> com.humanfactor.emf.repository.security.Role.WRITER;
		case ADMINISTRATOR -> com.humanfactor.emf.repository.security.Role.ADMIN;
		};
		change(uri, user, options, (server, project) -> server.client.grantRole(project, user, theirs));
	}

	@Override
	public void revoke(URI uri, String user, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		change(uri, user, options, (server, project) -> server.client.revokeRole(project, user));
	}

	private void change(URI uri, String user, Map<String, ?> options,
			BiConsumer<VellumDocumentEngine.Server, String> change) throws EDocumentException {
		checkUser(user);
		VellumAddress address = engine.checkAddress(uri);
		VellumDocumentEngine.Server server = find(address, options);
		if (!canSend(user)) {
			throw engine.diagnostic(EDocumentError.ACCESS_NOT_CHANGED, address.toURI()).value("user", user)
					.value("detail", "Bindery can't send Vellum a user name with a space or a slash, or one of only dots").toException();
		}
		try {
			change.accept(server, address.project());
		} catch (LastAdminException e) {
			throw engine.diagnostic(EDocumentError.LAST_ADMINISTRATOR, address.toURI()).value("user", user).cause(e)
					.toException();
		} catch (RuntimeException e) {
			throw notChanged(e, address, user, "administrator");
		}
	}

	/**
	 * Vellum 1.5.0's client puts the name into the request's path with a space as "+", which the server takes for a
	 * plus: the change would be made for another name, and nobody would be told. A slash or dots change the path.
	 */
	private static boolean canSend(String user) {
		return user.indexOf(' ') < 0 && user.indexOf('/') < 0 && !user.equals(".") && !user.equals("..");
	}

	private static String checkUser(String user) {
		if (user.isBlank()) {
			throw new IllegalArgumentException("The user name is blank");
		}
		return user;
	}

	/** Like the engine's own mapping, but anything it doesn't know is EDOC-506, which names the user. */
	private EDocumentException notChanged(Exception e, VellumAddress address, String user, String permission) {
		EDocumentException failure = engine.failure(e, address, EDocumentError.ACCESS_NOT_CHANGED, permission);
		if (failure.getError() != EDocumentError.ACCESS_NOT_CHANGED) {
			return failure;
		}
		return engine.diagnostic(EDocumentError.ACCESS_NOT_CHANGED, address.toURI()).value("user", user)
				.value("detail", failure.getDiagnostic().getValues().get("detail")).cause(e).toException();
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
