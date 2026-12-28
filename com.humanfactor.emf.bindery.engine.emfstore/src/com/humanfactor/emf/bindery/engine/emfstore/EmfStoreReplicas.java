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

import java.io.File;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.common.util.WrappedException;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.PackageNotFoundException;
import org.eclipse.emf.emfstore.client.ESReplicaOptions;
import org.eclipse.emf.emfstore.client.ESServer;
import org.eclipse.emf.emfstore.server.exceptions.ESAccessDeniedException;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.exceptions.ESPackageNotAcceptedException;

import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentReplicaListener;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;

/** Replicas of EMFStore projects, which EMFStore's client keeps (REP-01 to REP-05; 02-engines.md, Replicas). */
final class EmfStoreReplicas implements EDocumentReplicas {

	private final EmfStoreDocumentEngine engine;

	EmfStoreReplicas(EmfStoreDocumentEngine engine) {
		this.engine = engine;
	}

	@Override
	public EDocumentReplica open(URI uri, Map<String, ?> options,
			EDocumentReplicaListener listener, Monitor monitor) throws EDocumentException {
		File folder = option(options, OPTION_FOLDER, File.class);
		Duration delay = option(options, OPTION_UPDATE_DELAY, Duration.class);
		if (delay != null && delay.isNegative()) {
			throw new IllegalArgumentException(OPTION_UPDATE_DELAY + " is negative: " + delay);
		}
		EmfStoreAddress address = engine.checkAddress(uri);
		if (address.kind() != EmfStoreAddress.Kind.PROJECT) {
			// a project that was never shared isn't on the server
			throw engine.diagnostic(EDocumentError.NOT_FOUND, uri).toException();
		}
		ESServer server = engine.replicaServer(address);
		EmfStoreReplica replica = new EmfStoreReplica(engine, address, engine.getDisplayName(address.toURI()), listener);
		ESReplicaOptions theirs = new ESReplicaOptions().setFolder(folder).setListener(replica)
				.setAcceptedPackages(this::isCurrent);
		if (delay != null) {
			theirs.setCollectMs(delay.toMillis());
		}
		open(replica, server, theirs, options, monitor);
		if (replica.read(model -> model.getRoot() == null)) {
			replica.close();
			throw replica.diagnostic(EDocumentError.MISSING_ROOT).toException();
		}
		engine.opened(replica);
		return replica;
	}

	private static <T> T option(Map<String, ?> options, String key, Class<T> type) {
		Object value = options == null ? null : options.get(key);
		if (value != null && !type.isInstance(value)) {
			throw new IllegalArgumentException(key + " is not a " + type.getName() + ": " + value);
		}
		return type.cast(value);
	}

	/**
	 * @return whether elements of {@code ePackage} are of the application's own version, as far as its upgraders know:
	 *         what Open would upgrade or refuse (SPI-05) isn't. EMFStore calls this on threads of its own.
	 */
	private boolean isCurrent(EPackage ePackage) {
		XmiUpgrading upgraders = engine.upgraders();
		return upgraders == null || upgraders.find(ePackage.getNsURI()) == null
				&& upgraders.newerVersion(ePackage.getNsURI()) == null;
	}

	/**
	 * Asks for credentials, up to three times (SH-07). It always asks, although the engine may have a session on the
	 * server, because EMFStore needs the password to sign in again later.
	 */
	private void open(EmfStoreReplica replica, ESServer server, ESReplicaOptions theirs, Map<String, ?> options,
			Monitor monitor) throws EDocumentException {
		EmfStoreAddress address = replica.address();
		EDocumentDiagnostic reason = replica.diagnostic(EDocumentError.SIGN_IN_NEEDED)
				.value("server", address.serverName()).build();
		EDocumentCredentialProvider provider = EDocumentCredentialProvider.from(options);
		for (int attempt = 1; provider != null && attempt <= 3; attempt++) {
			EDocumentCredentialProvider.Request request = new EDocumentCredentialProvider.Request(
					EmfStoreDocumentEngine.ID, address.serverName(), null, reason);
			EDocumentCredentialProvider.Credentials given = provider.ask(request);
			if (given == null) {
				break;
			}
			try {
				String password = new String(given.getSecret());
				try {
					replica.bind(server.openReplica(address.id(), given.getUserName(), password, theirs,
							EmfStoreDocumentEngine.progress(monitor)));
				} catch (ESException | RuntimeException e) {
					if (!isSignInRefused(e)) {
						throw openFailure(e, replica, server, given.getUserName(), password, theirs.getFolder());
					}
					provider.rejected(request, given);
					continue;
				}
				if (replica.getLastCurrent() != null) { // else it opened from its folder, and the server hasn't answered yet
					provider.accepted(request, given);
				}
				return;
			} finally {
				given.clear();
			}
		}
		throw new EDocumentException(reason);
	}

	private EDocumentException openFailure(Exception e, EmfStoreReplica replica, ESServer server, String user,
			String password, File folder) {
		if (folder != null && isRaisedBy(e, "ReplicaFile", null)) {
			return replica.diagnostic(EDocumentError.FOLDER_NOT_USABLE).value("folder", folder)
					.value("detail", e instanceof ESException && e.getCause() == null ? "another replica uses it" : "it can't be written to").cause(e)
					.toException();
		}
		EDocumentException failure = replica.failure(e);
		// The server says the same about a project it no longer has to a user who isn't an administrator.
		if (failure.getError() == EDocumentError.ACCESS_DENIED
				&& engine.isGone(replica.address(), server, user, password)) {
			return replica.diagnostic(EDocumentError.NOT_FOUND).cause(e).toException();
		}
		return failure;
	}

	/** @return {@code e} as the failure of a replica, without asking the server or waiting for the engine */
	static EDocumentException failure(Throwable e, EmfStoreAddress address, String name, XmiUpgrading upgraders) {
		URI uri = address.toURI();
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof ESPackageNotAcceptedException refused) {
				return otherVersion(refused.getNsURIs(), e, address, name, upgraders);
			}
			if (t instanceof PackageNotFoundException missing) {
				return otherVersion(Set.of(missing.uri()), e, address, name, upgraders);
			}
			if (t instanceof WrappedException && t instanceof Resource.Diagnostic missing) {
				// EMF looked for the package at its namespace URI, on the network, and nothing was there
				return otherVersion(Set.of(missing.getLocation()), e, address, name, upgraders);
			}
		}
		if (isSignInRefused(e)) {
			return EmfStoreDocumentEngine.diagnostic(EDocumentError.SIGN_IN_NEEDED, uri, name)
					.value("server", address.serverName()).cause(e).toException();
		}
		return EmfStoreDocumentEngine.failure(e, address, name, EDocumentError.UNREADABLE, "read");
	}

	/** @return the failure for a document with elements of {@code nsURIs}, which the application can't use (SPI-05) */
	private static EDocumentException otherVersion(Set<String> nsURIs, Throwable cause, EmfStoreAddress address,
			String name, XmiUpgrading upgraders) {
		EDocumentDiagnostic.Builder older = null;
		for (String nsURI : upgraders == null ? Set.<String>of() : nsURIs) {
			String newer = upgraders.newerVersion(nsURI);
			if (newer != null) {
				return EmfStoreDocumentEngine.diagnostic(EDocumentError.NEWER_VERSION, address.toURI(), name)
						.value("version", newer).cause(cause).toException();
			}
			XmiUpgrading.Upgrade upgrade = upgraders.find(nsURI);
			if (upgrade != null) {
				older = EmfStoreDocumentEngine.diagnostic(EDocumentError.UPGRADE_NEEDED, address.toURI(), name)
						.value("from", upgrade.fromVersion()).value("to", upgrade.toVersion());
			}
		}
		if (older == null) {
			older = EmfStoreDocumentEngine.diagnostic(EDocumentError.UNKNOWN_CONTENT_TYPE, address.toURI(), name)
					.value("nsUri", String.join(", ", nsURIs));
		}
		return older.cause(cause).toException();
	}

	/**
	 * @return whether the server refused the user name or password, rather than what the user wanted to do. EMFStore has
	 *         one exception for both, so this looks at what was called.
	 */
	private static boolean isSignInRefused(Throwable e) {
		return e instanceof ESAccessDeniedException denied && !denied.isSessionExpired()
				&& isRaisedBy(e, "ReplicaImpl", "signIn");
	}

	/** @return whether the call that raised {@code e} came through a method of EMFStore's class, or null for any */
	private static boolean isRaisedBy(Throwable e, String simpleName, String method) {
		for (StackTraceElement frame : e.getStackTrace()) {
			if (frame.getClassName().endsWith("." + simpleName)
					&& (method == null || method.equals(frame.getMethodName()))) {
				return true;
			}
		}
		return false;
	}
}
