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

import java.io.File;
import java.io.IOException;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EPackage;

import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentReplicaListener;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.repository.api.ModelUpgradedException;
import com.humanfactor.emf.repository.clientkit.emf.follow.EmfFollower;
import com.humanfactor.emf.repository.clientkit.emf.follow.FollowerFolderException;
import com.humanfactor.emf.repository.clientkit.emf.follow.MetamodelNotAcceptedException;
import com.humanfactor.emf.repository.clientkit.emf.follow.ProjectNotFoundException;
import com.humanfactor.emf.repository.security.AuthenticationException;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;

/** Replicas of Vellum projects, which the client kit's follower keeps (REP-01 to REP-05; 02-engines.md, Replicas). */
final class VellumReplicas implements EDocumentReplicas {

	/**
	 * The file beside the follower's own, with the namespace URI of the metamodel the saved model is of. The follower
	 * needs the package before it reads its folder, and the server may not be there to name it.
	 */
	private static final String METAMODEL_FILE = "bindery-metamodel.txt";

	private static final Duration DEFAULT_DELAY = Duration.ofSeconds(1);

	/** How a server older than Vellum 1.9.0 names the metamodel the project has now: only in the refusal's message. */
	private static final Pattern UPGRADED_TO = Pattern.compile(" was upgraded from metamodel '.*?' to '(.*?)' since then");

	private final VellumDocumentEngine engine;

	VellumReplicas(VellumDocumentEngine engine) {
		this.engine = engine;
	}

	@Override
	public EDocumentReplica open(URI uri, Map<String, ?> options, EDocumentReplicaListener listener, Monitor monitor)
			throws EDocumentException {
		File file = option(options, OPTION_FOLDER, File.class);
		Path folder = file == null ? null : file.toPath();
		Duration delay = option(options, OPTION_UPDATE_DELAY, Duration.class);
		if (delay != null && delay.isNegative()) {
			throw new IllegalArgumentException(OPTION_UPDATE_DELAY + " is negative: " + delay);
		}
		VellumAddress address = engine.checkAddress(uri);
		RepositoryHttpClient client = engine.replicaClient(address);
		String saved = folder == null ? null : savedMetamodel(folder);
		SignIn signIn = signIn(client, address, options, saved != null);
		String nsURI = signIn.unreachable == null ? metamodelOf(client, address) : saved;
		EDocumentException other = otherVersion(nsURI, null, address);
		if (other != null) {
			throw signIn.unreachable == null ? other : signIn.unreachable; // a folder of another version isn't used
		}
		EPackage metamodel = EPackage.Registry.INSTANCE.getEPackage(nsURI);

		VellumReplica replica = new VellumReplica(this, address, listener);
		EmfFollower.Builder follower = EmfFollower.of(client, address.project(), metamodel)
				.waitingForMore(delay == null ? DEFAULT_DELAY : delay).accepting(nsURI::equals).telling(replica);
		if (signIn.user != null) {
			follower.signingInAs(signIn.user, signIn.password);
		}
		if (folder != null) {
			follower.keptIn(folder);
		}
		try {
			replica.bind(follower.open());
		} catch (RuntimeException e) {
			throw openFailure(e, address, folder);
		}
		try {
			if (folder != null) {
				saveMetamodel(folder, nsURI);
			}
			if (replica.read(model -> model.getRoot() == null)) {
				throw engine.diagnostic(EDocumentError.MISSING_ROOT, uri).toException();
			}
		} catch (IOException e) {
			replica.close();
			throw notUsable(folder, "it can't be written to", e, address);
		} catch (EDocumentException | RuntimeException e) {
			replica.close();
			throw e;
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

	// --- Signing in ---

	/**
	 * @param user        who to sign in as, or null if the server doesn't ask for it
	 * @param unreachable why the server couldn't be asked, or null if it was
	 */
	private record SignIn(String user, String password, EDocumentException unreachable) {
	}

	/**
	 * Signs {@code client} in, asking for credentials up to three times (SH-07). The follower needs the password itself,
	 * to sign in again later. A server that needs no sign-in isn't given one.
	 *
	 * @param orSaved whether there may be a saved model to start from, so that the server need not answer
	 */
	private SignIn signIn(RepositoryHttpClient client, VellumAddress address, Map<String, ?> options, boolean orSaved)
			throws EDocumentException {
		EDocumentException unreachable = null;
		try {
			client.listProjects();
			return new SignIn(null, null, null);
		} catch (AuthenticationException e) {
			// The server asks for a sign-in.
		} catch (RuntimeException e) {
			unreachable = failure(e, address);
			if (!orSaved || !isUnreachable(unreachable)) {
				throw unreachable;
			}
		}
		EDocumentCredentialProvider provider = EDocumentCredentialProvider.from(options);
		if (provider == null && unreachable != null) {
			return new SignIn(null, null, unreachable); // it may need none
		}
		EDocumentDiagnostic reason = engine.diagnostic(EDocumentError.SIGN_IN_NEEDED, address.toURI())
				.value("server", address.server()).build();
		for (int attempt = 1; provider != null && attempt <= 3; attempt++) {
			EDocumentCredentialProvider.Request request = new EDocumentCredentialProvider.Request(VellumDocumentEngine.ID,
					address.server(), null, reason);
			EDocumentCredentialProvider.Credentials given = provider.ask(request);
			if (given == null) {
				break;
			}
			try {
				SignIn signIn = new SignIn(given.getUserName(), new String(given.getSecret()), unreachable);
				if (unreachable == null) {
					client.login(signIn.user, signIn.password);
					provider.accepted(request, given);
				}
				return signIn;
			} catch (AuthenticationException e) {
				provider.rejected(request, given);
			} catch (RuntimeException e) {
				throw failure(e, address);
			} finally {
				given.clear();
			}
		}
		throw new EDocumentException(reason);
	}

	private static boolean isUnreachable(EDocumentException e) {
		return e.getError() == EDocumentError.SERVER_UNREACHABLE || e.getError() == EDocumentError.TIMED_OUT;
	}

	// --- Metamodels (SPI-05) ---

	private String metamodelOf(RepositoryHttpClient client, VellumAddress address) throws EDocumentException {
		String nsURI;
		try {
			if (!client.listProjects().contains(address.project())) {
				throw engine.diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
			}
			nsURI = client.metamodelOf(address.project());
		} catch (RuntimeException e) {
			throw failure(e, address);
		}
		if (nsURI == null) {
			throw engine.diagnostic(EDocumentError.UNREADABLE, address.toURI())
					.value("detail", "the server records no metamodel for the project").toException();
		}
		return nsURI;
	}

	/** @return why the application can't use a project under {@code nsURI}, or null if it can */
	private EDocumentException otherVersion(String nsURI, Throwable cause, VellumAddress address) {
		XmiUpgrading upgraders = engine.upgraders();
		String newer = upgraders == null ? null : upgraders.newerVersion(nsURI);
		if (newer != null) {
			return engine.diagnostic(EDocumentError.NEWER_VERSION, address.toURI()).value("version", newer).cause(cause)
					.toException();
		}
		XmiUpgrading.Upgrade upgrade = upgraders == null ? null : upgraders.find(nsURI);
		if (upgrade != null) {
			return engine.diagnostic(EDocumentError.UPGRADE_NEEDED, address.toURI()).value("from", upgrade.fromVersion())
					.value("to", upgrade.toVersion()).cause(cause).toException();
		}
		return EPackage.Registry.INSTANCE.getEPackage(nsURI) == null ? unknown(nsURI, cause, address) : null;
	}

	private EDocumentException unknown(String nsURI, Throwable cause, VellumAddress address) {
		return engine.diagnostic(EDocumentError.UNKNOWN_CONTENT_TYPE, address.toURI()).value("nsUri", nsURI).cause(cause)
				.toException();
	}

	private static String savedMetamodel(Path folder) {
		try {
			String nsURI = Files.readString(folder.resolve(METAMODEL_FILE));
			return nsURI.isEmpty() ? null : nsURI;
		} catch (IOException none) {
			return null;
		}
	}

	private static void saveMetamodel(Path folder, String nsURI) throws IOException {
		if (!nsURI.equals(savedMetamodel(folder))) {
			Path partial = Files.writeString(folder.resolve(METAMODEL_FILE + ".part"), nsURI);
			Files.move(partial, folder.resolve(METAMODEL_FILE), StandardCopyOption.REPLACE_EXISTING);
		}
	}

	// --- Failures ---

	private EDocumentException openFailure(RuntimeException e, VellumAddress address, Path folder) {
		if (e instanceof FollowerFolderException) {
			boolean inUse = e.getCause() instanceof OverlappingFileLockException;
			return notUsable(folder, inUse ? "another replica uses it" : "it can't be written to", e, address);
		}
		return failure(e, address);
	}

	private EDocumentException notUsable(Path folder, String detail, Exception cause, VellumAddress address) {
		return engine.diagnostic(EDocumentError.FOLDER_NOT_USABLE, address.toURI()).value("folder", folder)
				.value("detail", detail).cause(cause).toException();
	}

	/** @return {@code e} as the failure of a replica, without asking the server or waiting for the engine */
	EDocumentException failure(RuntimeException e, VellumAddress address) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof ProjectNotFoundException) {
				return engine.diagnostic(EDocumentError.NOT_FOUND, address.toURI()).cause(e).toException();
			}
			if (t instanceof AuthenticationException) {
				return engine.diagnostic(EDocumentError.SIGN_IN_NEEDED, address.toURI()).value("server", address.server())
						.cause(e).toException();
			}
			String nsURI = null;
			if (t instanceof MetamodelNotAcceptedException refused) {
				nsURI = refused.metamodelId();
			} else if (t instanceof ModelUpgradedException upgraded) {
				nsURI = upgradedTo(upgraded);
			}
			if (nsURI != null) {
				EDocumentException other = otherVersion(nsURI, e, address);
				return other != null ? other : unknown(nsURI, e, address); // installed, but not what readers have seen
			}
		}
		EDocumentException known = engine.knownFailure(e, address, EDocumentError.UNREADABLE, "read");
		return known != null ? known : engine.otherFailure(e, address, EDocumentError.UNREADABLE);
	}

	/** @return the metamodel the project has now, or {@code null} if the server didn't say */
	private static String upgradedTo(ModelUpgradedException upgraded) {
		if (upgraded.metamodelId() != null) {
			return upgraded.metamodelId();
		}
		Matcher matcher = UPGRADED_TO.matcher(String.valueOf(upgraded.getMessage()));
		return matcher.find() ? matcher.group(1) : null;
	}

	void closed(VellumReplica replica) {
		engine.closed(replica);
	}
}
