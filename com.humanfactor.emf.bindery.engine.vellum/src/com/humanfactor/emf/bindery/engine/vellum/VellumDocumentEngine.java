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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.XMIResource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;

import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentLinks;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.repository.api.LockUnavailableException;
import com.humanfactor.emf.repository.api.ModelUpgradedException;
import com.humanfactor.emf.repository.api.ProjectInMaintenanceException;
import com.humanfactor.emf.repository.client.SyncLeaseExpiredException;
import com.humanfactor.emf.repository.client.health.TransportFailures;
import com.humanfactor.emf.repository.client.workspace.ServerConnection;
import com.humanfactor.emf.repository.clientkit.emf.EmfModelMapper;
import com.humanfactor.emf.repository.clientkit.emf.workspace.CarriedAcross;
import com.humanfactor.emf.repository.clientkit.emf.workspace.UpgradeNotCarriedException;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspace;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspaceProject;
import com.humanfactor.emf.repository.clientkit.emf.workspace.KeptHistoryDiffersException;
import com.humanfactor.emf.repository.clientkit.emf.workspace.Resumed;
import com.humanfactor.emf.repository.api.CheckoutResult;
import com.humanfactor.emf.repository.api.RepositoryEndpoint;
import com.humanfactor.emf.repository.change.LogMessage;
import com.humanfactor.emf.repository.merge.AbortOnHardConflictPolicy;
import com.humanfactor.emf.repository.model.Project;
import com.humanfactor.emf.repository.security.AccessDeniedException;
import com.humanfactor.emf.repository.security.AuthenticationException;
import com.humanfactor.emf.repository.transport.VersionSummary;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;
import com.humanfactor.emf.repository.version.VersionId;
import com.humanfactor.emf.upgrade.MigrationCancelledException;

/**
 * The Vellum engine (02-engines.md, Vellum engine): documents are projects on Vellum servers, reached with its
 * EMF client over HTTP. A document's URI is {@code vellum://<server>/<project>/<model>}, and for now a document is a
 * whole project whose model segment is the project ID (SPI-02).
 * <p>
 * Each document keeps a local copy in the engine's workspace folder (OFF-03). Save writes the copy and commits
 * nothing, so it works without the server; Commit, Update and Sync talk to the server (OFF-01). Open resumes the
 * local copy when there is one, and opens it without the server when the server can't be reached.
 */
public final class VellumDocumentEngine implements EDocumentEngine {

	/** The engine's short ID. */
	public static final String ID = "vellum";

	/**
	 * Whether Open checks a project out when there is no local copy (02-engines.md, Vellum engine, Checkout and
	 * Share): a {@link Boolean}, {@code true} by default. With {@code false}, Open of a model with no local copy fails
	 * with EDOC-108, and the application checks it out with {@link #checkout}. Overrides
	 * {@link #setCheckoutOnOpen} for one call.
	 */
	public static final String OPTION_CHECKOUT_ON_OPEN = "com.humanfactor.emf.bindery.engine.vellum.checkoutOnOpen";

	/**
	 * Whether New shares the new project on the server (02-engines.md, Vellum engine, Checkout and Share): a
	 * {@link Boolean}, {@code true} by default. With {@code false}, New makes a document that exists only in the local
	 * workspace until {@link VellumDocument#share}. Overrides {@link #setShareOnNew} for one call.
	 */
	public static final String OPTION_SHARE_ON_NEW = "com.humanfactor.emf.bindery.engine.vellum.shareOnNew";

	/** How long a call waits for the server before failing with EDOC-603. */
	static final Duration TIMEOUT = Duration.ofSeconds(30);

	/**
	 * Connects to a Vellum server. The default reaches {@code vellum://<server>} at {@code http://<server>}, on port
	 * 8080 when the address names none; an application can connect another way, such as over HTTPS.
	 */
	@FunctionalInterface
	public interface Connector {

		/**
		 * @param server the URI's authority: a host and an optional port
		 * @return a client for the server; nothing is sent until the engine calls it
		 */
		RepositoryHttpClient connect(String server);
	}

	/** Plain HTTP, with a 10-second connect timeout and the engine's request timeout. */
	public static final Connector HTTP = server -> new RepositoryHttpClient(
			new VellumAddress(server, null, null).httpURI(),
			HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()).withRequestTimeout(TIMEOUT);

	private final Supplier<EDocumentEngines> engines;
	private final Connector connector;
	private final Supplier<Path> workspaceFolder;
	private VellumWorkspace workspace;
	private final Map<String, Server> servers = new ConcurrentHashMap<>();
	private final Map<URI, VellumDocument> openDocuments = new HashMap<>();
	/** Documents showing a past version (ON-06), which Open doesn't return (EDOC-105) until they close. */
	private final Set<VellumDocument> pastDocuments = new HashSet<>();
	private final Set<URI> serverRoots = new LinkedHashSet<>();
	/** The user name last used on each server (SH-07), to offer when it asks again. */
	private final Map<String, String> lastUsers = new HashMap<>();
	/** The credential provider New or Open last gave, for the namespace, whose calls take no options. */
	private EDocumentCredentialProvider lastProvider;
	private final VellumNamespace namespace = new VellumNamespace(this);
	private final VellumAdministration administration = new VellumAdministration(this);
	private final VellumReplicas replicas = new VellumReplicas(this);
	private final Set<VellumReplica> openReplicas = ConcurrentHashMap.newKeySet();
	private boolean checkoutOnOpen = true;
	private final Supplier<XmiUpgrading> upgrading;
	private boolean shareOnNew = true;

	/**
	 * Creates the engine for the shared registry, connecting over HTTP, with its workspace in the bundle's data area;
	 * this is what the extension point does.
	 */
	public VellumDocumentEngine() {
		this(EDocumentEngines::getDefault, HTTP, VellumDocumentEngine::bundleDataArea);
	}

	/**
	 * @param engines         the registry Save On... uses to find the target engine
	 * @param connector       how to reach servers
	 * @param workspaceFolder the local workspace folder, asked for when a document first needs it
	 */
	public VellumDocumentEngine(Supplier<EDocumentEngines> engines, Connector connector,
			Supplier<Path> workspaceFolder) {
		this(engines, connector, workspaceFolder, XmiUpgrading::getDefault);
	}

	/**
	 * @param engines         the registry Save On... uses to find the target engine
	 * @param connector       how to reach servers
	 * @param workspaceFolder the local workspace folder, asked for when a document first needs it
	 * @param upgrading       the Cambium upgraders Open asks whether a project needs an upgrade (SPI-05); the XMI
	 *                        engine's, by default
	 */
	public VellumDocumentEngine(Supplier<EDocumentEngines> engines, Connector connector,
			Supplier<Path> workspaceFolder, Supplier<XmiUpgrading> upgrading) {
		this.engines = engines;
		this.connector = connector;
		this.workspaceFolder = workspaceFolder;
		this.upgrading = upgrading;
	}

	@Override
	public String getId() {
		return ID;
	}

	@Override
	public String getName() {
		return "Vellum";
	}

	/** Accepts {@code vellum://<server>} and {@code vellum://<server>/<project>/<model>} URIs (SPI-02). */
	@Override
	public boolean canHandle(URI uri) {
		return VellumAddress.parse(uri) != null;
	}

	@Override
	public EDocumentNamespace getNamespace() {
		return namespace;
	}

	/** Details and deletion of the projects on Vellum servers (ADM-01, ADM-02). Deleting needs a project administrator. */
	@Override
	public EDocumentAdministration getAdministration() {
		return administration;
	}

	/**
	 * Replicas of the projects on Vellum servers (REP-01 to REP-05), which know nothing of the documents this engine has
	 * open. Each signs in for itself.
	 */
	@Override
	public EDocumentReplicas getReplicas() {
		return replicas;
	}

	/** The display name is the model's name: for now, the project ID. */
	@Override
	public String getDisplayName(URI uri) {
		VellumAddress address = VellumAddress.parse(uri);
		return address == null || address.isServer() ? EDocumentEngine.super.getDisplayName(uri) : address.model();
	}

	/**
	 * Names a server, {@code vellum://<server>}, as a root of the namespace (SPI-01). Servers a document was created
	 * or opened on are roots too.
	 *
	 * @throws IllegalArgumentException if {@code uri} is not a Vellum address
	 */
	public synchronized void addServer(URI uri) {
		VellumAddress address = VellumAddress.parse(uri);
		if (address == null) {
			throw new IllegalArgumentException("Not a Vellum address: " + uri);
		}
		serverRoots.add(address.serverAddress().toURI());
	}

	/**
	 * Sets whether Open checks a project out when there is no local copy, for calls that don't pass
	 * {@link #OPTION_CHECKOUT_ON_OPEN}. {@code true} at first.
	 */
	public synchronized void setCheckoutOnOpen(boolean checkoutOnOpen) {
		this.checkoutOnOpen = checkoutOnOpen;
	}

	/** @return whether Open checks a project out when there is no local copy and no option says otherwise */
	public synchronized boolean isCheckoutOnOpen() {
		return checkoutOnOpen;
	}

	/**
	 * Sets whether New shares the new project on the server, for calls that don't pass {@link #OPTION_SHARE_ON_NEW}.
	 * {@code true} at first.
	 */
	public synchronized void setShareOnNew(boolean shareOnNew) {
		this.shareOnNew = shareOnNew;
	}

	/** @return whether New shares the new project when no option says otherwise */
	public synchronized boolean isShareOnNew() {
		return shareOnNew;
	}

	private static boolean flag(Map<String, ?> options, String key, boolean otherwise) {
		Object value = options == null ? null : options.get(key);
		return value instanceof Boolean b ? b : otherwise;
	}

	synchronized List<URI> servers() {
		return new ArrayList<>(serverRoots);
	}

	/**
	 * New (SPI-03): shares a new project seeded with a copy of {@code root} (OFF-01, Share), recording the root's
	 * package namespace URI as the project's metamodel, and keeps the local copy. If the project already exists, the
	 * warning handler is asked whether to replace it (EDOC-103); replacing commits the new content as the project's
	 * next version.
	 * <p>
	 * When sharing on New is off ({@link #OPTION_SHARE_ON_NEW}), the document exists only in the local workspace,
	 * without the server, until {@link VellumDocument#share}; the warning handler is asked first if a local copy is
	 * already there (EDOC-103).
	 *
	 * @throws EDocumentException EDOC-102 if {@code uri} is not a Vellum document address; EDOC-101 if its model
	 *                            segment isn't the project ID; EDOC-106 if {@link EDocument#OPTION_BRANCH} names
	 *                            another branch than the first, the only one a new project has; EDOC-103 if replacing was cancelled; EDOC-501,
	 *                            EDOC-502, EDOC-601 or EDOC-603 if the server can't be used; EDOC-401 otherwise
	 */
	@Override
	public synchronized EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (root == null) {
			throw new IllegalArgumentException("A new document needs a root element");
		}
		VellumAddress address = checkAddress(uri, options);
		VellumDocument open = openDocuments.get(address.toURI());
		if (open != null) {
			throw new IllegalStateException("The document is open: " + address.toURI());
		}
		if (!address.isDefaultBranch()) {
			throw branchNotFound(address).toException(); // a new project has only the branch it starts with
		}
		EObject stored = new EDocumentLinks(getEngines(), EDocumentLinks.SINGLE_DOCUMENT, root, options)
				.copy(diagnostic(EDocumentError.LINKED_DOCUMENTS, uri)).root();
		VellumDocument document = flag(options, OPTION_SHARE_ON_NEW, shareOnNew)
				? publish(address, stored, options, monitor)
				: createLocal(address, stored, options);
		opened(document);
		return document;
	}

	/**
	 * Shares a new project at {@code address} seeded with a copy of {@code root}, or replaces an existing project's
	 * content after asking (EDOC-103), and keeps the local copy; the document isn't registered as open.
	 */
	VellumDocument publish(VellumAddress address, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		URI uri = address.toURI();
		Server server = signIn(address, options);
		EPackage metamodel = root.eClass().getEPackage();
		EmfWorkspaceProject handle;
		try {
			if (server.client.listProjects().contains(address.project())) {
				EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
				handle = replace(server, address, root, metamodel);
			} else {
				if (workspace().find(address).isPresent() && workspace().hasUncommitted(address)) {
					// The project is gone from the server, but its local copy holds changes the server never got.
					EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
				}
				handle = server.workspace(address, metamodel.getNsURI()).share(address.project(), seed(root), metamodel,
						"Created by Bindery");
			}
		} catch (EDocumentException e) {
			throw e;
		} catch (RuntimeException e) {
			throw failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
		VellumDocument document = new VellumDocument(this, address, handle, metamodel.getNsURI(), options, false);
		try {
			if (options != null && options.get(EDocumentAttachments.OPTION_CONTENT_SOURCE) instanceof EDocumentAttachments source) {
				document.attachments().setSource(source);
			}
			document.keep();
			if (handle.dirty()) {
				// The model's attachments: New shares their content too, as a second version (SH-05).
				document.commit(options, monitor);
			}
		} catch (EDocumentException | RuntimeException e) {
			document.dispose();
			throw e;
		}
		return document;
	}

	/** New without sharing: a project in the local workspace only, written as the local copy. */
	private VellumDocument createLocal(VellumAddress address, EObject root, Map<String, ?> options)
			throws EDocumentException {
		URI uri = address.toURI();
		if (hasLocalCopy(address)) {
			EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
		}
		EPackage metamodel = root.eClass().getEPackage();
		EmfWorkspaceProject handle;
		try {
			handle = server(address, options).workspace(address, metamodel.getNsURI()).createLocal(address.project(), seed(root),
					metamodel);
		} catch (RuntimeException e) {
			throw failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
		VellumDocument document = new VellumDocument(this, address, handle, metamodel.getNsURI(), options, false);
		try {
			if (options != null && options.get(EDocumentAttachments.OPTION_CONTENT_SOURCE) instanceof EDocumentAttachments source) {
				document.attachments().setSource(source);
			}
			document.keep();
		} catch (EDocumentException | RuntimeException e) {
			document.dispose();
			throw e;
		}
		return document;
	}

	private boolean hasLocalCopy(VellumAddress address) {
		try {
			return workspace().find(address).isPresent();
		} catch (RuntimeException e) {
			return true; // a record that can't be read is still a copy the user may want
		}
	}

	/**
	 * Open (SPI-03): resumes the local copy if there is one, with its saved changes pending, or checks the project
	 * out and keeps a local copy. When the server can't be reached, the local copy opens as last saved (OFF-01); the
	 * first Commit, Update or Sync then confirms its history with the server (EDOC-705). A local copy whose saved
	 * changes weren't committed is never replaced: if it can't be resumed, Open fails and leaves it as it was
	 * ({@link #checkout} replaces it, after asking). If its project is gone from the server, it opens as it does
	 * without the server, and Commit, Update and Sync fail with EDOC-101. A local copy that was never shared opens without the server. If the document is already open, returns the open document (EDOC-105).
	 * <p>
	 * When checking out on Open is off ({@link #OPTION_CHECKOUT_ON_OPEN}), a model with no local copy fails with
	 * EDOC-108; {@link #checkout} checks it out.
	 * <p>
	 * {@link EDocument#OPTION_BRANCH} opens the project on another branch than its first (ON-06), which has a local copy
	 * of its own.
	 *
	 * @throws EDocumentException EDOC-102 or EDOC-101 for an address the engine can't open; EDOC-106 if the project has
	 *                            no such branch; EDOC-108 if there is no
	 *                            local copy and checking out on Open is off; EDOC-101 if the server has no such
	 *                            project; EDOC-201 if its metamodel isn't installed; EDOC-302 if it has no root
	 *                            element; EDOC-501, EDOC-502, EDOC-601 or EDOC-603 if the server can't be used and
	 *                            there is no local copy; EDOC-206 if the project was upgraded on the server, the
	 *                            local copy's uncommitted changes can't be carried across, and the user declined to
	 *                            open the copy read-only; EDOC-705 if the local copy has saved changes and the
	 *                            server's history isn't the copy's; EDOC-301 otherwise
	 */
	@Override
	public synchronized EDocument open(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		VellumAddress address = checkAddress(uri, options);
		VellumDocument open = openDocuments.get(address.toURI());
		if (open != null) {
			return open;
		}
		VellumDocument document = load(address, options, monitor);
		opened(document);
		return document;
	}

	/** Open without registering the document, for Open and for switching to another branch (ON-06). */
	synchronized VellumDocument load(VellumAddress address, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		URI uri = address.toURI();
		boolean readOnly = options != null && Boolean.TRUE.equals(options.get(EDocument.OPTION_READ_ONLY));
		Optional<VellumWorkspace.Kept> kept;
		try {
			kept = workspace().find(address);
		} catch (RuntimeException e) {
			kept = Optional.empty(); // an unreadable record: check out again rather than trust the copy
		}
		RuntimeException notCarried = null;
		String upgradedTo = kept.isPresent() ? upgradedOnTheServer(address, kept.get(), options) : null;
		if (upgradedTo != null) {
			if (!workspace().hasUncommitted(address)) {
				return checkOut(address, options, readOnly, monitor);
			}
			if (!readOnly) {
				try {
					VellumDocument carried = carryAcross(address, kept.get(), upgradedTo, options, monitor);
					if (carried != null) {
						return carried;
					}
				} catch (UpgradeStopped e) {
					throw upgradeCancelled(e, address);
				} catch (RuntimeException e) {
					notCarried = e; // the copy is as it was: it opens upgraded, read-only, after saying why
				}
			}
		}
		if (kept.isPresent()) {
			String nsURI = kept.get().nsURI();
			XmiUpgrading.Upgrade upgrade = upgradeFor(nsURI, address, options, readOnly || notCarried != null);
			if (notCarried != null) {
				EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.CHANGES_NOT_CARRIED, uri)
						.value("to", XmiUpgrading.version(upgradedTo)).value("detail", notCarriedBecause(notCarried))
						.cause(notCarried).build());
			}
			EPackage metamodel = upgrade == null ? metamodel(nsURI, address) : sourcePackage(upgrade, address);
			Server server = server(address, options);
			if (kept.get().copy().version() != null) {
				try {
					signIn(address, options);
				} catch (EDocumentException e) {
					if (e.getError() != EDocumentError.SERVER_UNREACHABLE && e.getError() != EDocumentError.TIMED_OUT) {
						throw e;
					}
					// Offline: the copy opens from the file alone (02-engines.md, Vellum engine, Actions).
				}
			}
			EmfWorkspaceProject handle;
			try {
				Resumed resumed = server.workspace(address, nsURI).resume(address.project(), metamodel, kept.get().copy());
				handle = resumed.project();
				if (!resumed.fromTheKeptCopy() && workspace().hasUncommitted(address)) {
					// Vellum checked the project out instead. Showing that would hide the copy's saved changes, and
					// the next Save would overwrite them.
					handle.close();
					throw notResumed(resumed.fullCheckoutBecause().orElseThrow(), address);
				}
			} catch (RuntimeException e) {
				if (!isMissing(e, address) || !workspace().hasUncommitted(address)) {
					throw failure(e, address, EDocumentError.UNREADABLE, "read");
				}
				// The project was deleted from the server, but the copy holds changes it never got: show them.
				try {
					handle = server.workspace(address, nsURI).openKept(address.project(), metamodel, kept.get().copy());
				} catch (RuntimeException unusable) {
					throw diagnostic(EDocumentError.UNREADABLE, uri).value("detail", String.valueOf(unusable.getMessage()))
							.cause(unusable).toException();
				}
			}
			return document(address, handle, nsURI, options, readOnly || upgrade != null, false, upgrade, monitor);
		}
		if (!flag(options, OPTION_CHECKOUT_ON_OPEN, checkoutOnOpen)) {
			throw diagnostic(EDocumentError.NO_LOCAL_COPY, uri).value("server", address.server()).toException();
		}
		return checkOut(address, options, readOnly, monitor);
	}

	/**
	 * The project's metamodel now, if an operator upgraded the project after {@code kept} was saved (SPI-05) and this
	 * application has the newer version. No update leads from the copy to the upgraded project, so Open then checks it
	 * out again, or carries the copy's uncommitted changes across ({@link #carryAcross}). Null otherwise, and if the
	 * server can't be asked; the copy then opens as it does offline.
	 */
	private String upgradedOnTheServer(VellumAddress address, VellumWorkspace.Kept kept, Map<String, ?> options)
			throws EDocumentException {
		if (kept.copy().version() == null) {
			return null;
		}
		String now;
		try {
			now = metamodelOf(signIn(address, options), address);
		} catch (EDocumentException e) {
			if (e.getError() != EDocumentError.SERVER_UNREACHABLE && e.getError() != EDocumentError.TIMED_OUT) {
				throw e; // as Open fails when it signs in to resume the copy
			}
			return null;
		} catch (RuntimeException e) {
			return null; // a project that is gone, for one: opening the copy says so
		}
		if (now == null || now.equals(kept.nsURI())) {
			return null;
		}
		try {
			metamodel(now, address);
			return now;
		} catch (EDocumentException e) {
			return null; // an application older than the project: it can still read its copy
		}
	}

	/**
	 * Opens the upgraded project with the copy's uncommitted changes, upgraded and still uncommitted (SPI-05;
	 * 02-engines.md, Vellum engine, Upgrading), and replaces the local copy with it. Changes that can't be carried
	 * whole aren't carried at all: the copy stays as it was.
	 *
	 * @return the document, or {@code null} if no upgrader knows the copy's version
	 * @throws UpgradeStopped   if the upgrade's progress was cancelled
	 * @throws RuntimeException if the changes weren't carried ({@link #notCarriedBecause})
	 */
	private VellumDocument carryAcross(VellumAddress address, VellumWorkspace.Kept kept, String now,
			Map<String, ?> options, Monitor monitor) throws EDocumentException {
		XmiUpgrading upgrading = this.upgrading.get();
		XmiUpgrading.Upgrade upgrade = upgrading == null || upgrading.isEmpty() ? null : upgrading.find(kept.nsURI());
		if (upgrade == null) {
			return null;
		}
		if (!upgrade.to().equals(now)) {
			throw new NotCarriedException("this application upgrades to another version");
		}
		EPackage from = sourcePackage(upgrade, address);
		EPackage to = metamodel(now, address);
		CarriedAcross carried = signIn(address, options).workspace(address, now).carryAcrossUpgrade(address.project(), from, to,
				kept.copy(), state -> upgraded(state, upgrade, from, to, address, monitor),
				new AbortOnHardConflictPolicy());
		if (!carried.withoutEffect().isEmpty()) {
			carried.project().close();
			int lost = carried.withoutEffect().size();
			throw new NotCarriedException("it has no place for your changes to " + lost
					+ (lost == 1 ? " element" : " elements"));
		}
		return document(address, carried.project(), now, options, false, true);
	}

	/** {@code state} upgraded as the server's {@code CambiumMigrationStrategy} does it, so that the two agree. */
	private static Project upgraded(Project state, XmiUpgrading.Upgrade upgrade, EPackage from, EPackage to,
			VellumAddress address, Monitor monitor) {
		EmfModelMapper mapper = new EmfModelMapper();
		URI uri = address.toURI();
		byte[] xmi = mapper.toXmi(mapper.toResource(state, from, mapper.newResourceSet(from), uri))
				.getBytes(StandardCharsets.UTF_8);
		try (InputStream in = upgrade.upgrader().upgradeModel(new ByteArrayInputStream(xmi), uri, upgrade.from(),
				upgrade.to(), monitor)) {
			return mapper.toProject(mapper.loadXmi(mapper.newResourceSet(to), uri,
					new String(in.readAllBytes(), StandardCharsets.UTF_8)));
		} catch (MigrationCancelledException e) {
			throw new UpgradeStopped(upgrade, e);
		} catch (RuntimeException e) {
			throw e;
		} catch (Exception e) {
			throw new IllegalStateException(XmiUpgrading.failureDetail(e), e);
		}
	}

	/** @return why {@link #carryAcross} failed, in the user's words, as EDOC-206's detail */
	private static String notCarriedBecause(RuntimeException e) {
		if (e instanceof NotCarriedException) {
			return e.getMessage();
		}
		if (e instanceof UpgradeNotCarriedException vellum) {
			return switch (vellum.reason()) {
			case CONFLICT -> "they conflict with changes committed before the upgrade";
			case UPGRADES_DIFFER -> "this application's upgrade differs from the server's";
			case NOT_THIS_UPGRADE -> "it was upgraded more than once since your last update";
			case DIFFERENT_HISTORY -> "the server's document has a different history";
			case NOT_UPGRADED -> "the server's document changed meanwhile";
			};
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof HttpTimeoutException) {
				return "the server didn't answer";
			}
		}
		return TransportFailures.isUnreachable(e) ? "the server didn't answer" : "upgrading them failed";
	}

	/** Uncommitted changes that can't be carried across an upgrade, for a reason the engine found itself. */
	private static final class NotCarriedException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		NotCarriedException(String because) {
			super(because);
		}
	}

	/** The user cancelled an upgrade's progress. */
	private static final class UpgradeStopped extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private final transient XmiUpgrading.Upgrade upgrade;

		UpgradeStopped(XmiUpgrading.Upgrade upgrade, Throwable cause) {
			super(cause);
			this.upgrade = upgrade;
		}
	}

	/** Cancelling the upgrade's progress is declining it, as Cancel at the question is. */
	private EDocumentException upgradeCancelled(UpgradeStopped e, VellumAddress address) {
		return diagnostic(EDocumentError.UPGRADE_NEEDED, address.toURI()).value("from", e.upgrade.fromVersion())
				.value("to", e.upgrade.toVersion()).cause(e.getCause()).toException();
	}

	/**
	 * Open couldn't use a local copy that holds saved changes: EDOC-301 if the copy itself couldn't be read, EDOC-705
	 * if the server's history isn't the copy's, or can't be told to be. Vellum says which only in words.
	 */
	private EDocumentException notResumed(String because, VellumAddress address) {
		if (because.contains("could not be used")) {
			return diagnostic(EDocumentError.UNREADABLE, address.toURI()).value("detail", because).toException();
		}
		return diagnostic(EDocumentError.DIFFERENT_HISTORY, address.toURI()).value("server", address.server())
				.cause(new IllegalStateException(because)).toException();
	}

	/**
	 * Checkout (OFF-01): checks the project out from the server into the local workspace and opens it, whether or not
	 * Open would (02-engines.md, Vellum engine, Checkout and Share). A local copy already there is replaced after
	 * asking (EDOC-103), losing its saved changes that weren't committed.
	 *
	 * @throws IllegalStateException if the document is open
	 * @throws EDocumentException    EDOC-102 or EDOC-101 for an address the engine can't open; EDOC-103 if replacing
	 *                               the local copy was cancelled; otherwise as {@link #open} when it checks out
	 */
	public synchronized EDocument checkout(URI uri, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		VellumAddress address = checkAddress(uri, options);
		if (openDocuments.containsKey(address.toURI())) {
			throw new IllegalStateException("The document is open: " + address.toURI());
		}
		if (hasLocalCopy(address)) {
			EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
		}
		boolean readOnly = options != null && Boolean.TRUE.equals(options.get(EDocument.OPTION_READ_ONLY));
		VellumDocument document = checkOut(address, options, readOnly, monitor);
		opened(document);
		return document;
	}

	private VellumDocument checkOut(VellumAddress address, Map<String, ?> options, boolean readOnly, Monitor monitor)
			throws EDocumentException {
		URI uri = address.toURI();
		Server server = signIn(address, options);
		String nsURI;
		try {
			if (!server.client.listProjects().contains(address.project())) {
				throw diagnostic(EDocumentError.NOT_FOUND, uri).toException();
			}
			nsURI = metamodelOf(server, address);
		} catch (EDocumentException e) {
			throw e;
		} catch (RuntimeException e) {
			throw failure(e, address, EDocumentError.UNREADABLE, "read");
		}
		if (nsURI == null) {
			throw diagnostic(EDocumentError.UNREADABLE, uri)
					.value("detail", "the server records no metamodel for the project").toException();
		}
		XmiUpgrading.Upgrade upgrade = upgradeFor(nsURI, address, options, readOnly);
		EPackage metamodel = upgrade == null ? metamodel(nsURI, address) : sourcePackage(upgrade, address);
		EmfWorkspaceProject handle;
		try {
			handle = server.workspace(address, nsURI).checkout(address.project(), metamodel);
		} catch (RuntimeException e) {
			throw failure(e, address, EDocumentError.UNREADABLE, "read");
		}
		// An upgraded copy is read-only and keeps no local copy: the stored version is the server's to migrate.
		boolean shown = readOnly || upgrade != null;
		return document(address, handle, nsURI, options, shown, !shown, upgrade, monitor);
	}

	/** @return the metamodel of {@code address}'s branch as it is on the server, or null if it records none */
	private static String metamodelOf(Server server, VellumAddress address) {
		if (!address.isDefaultBranch()) {
			// An operator can migrate one branch, and a branch may start before the project was migrated.
			List<VersionSummary> versions = server.client.history(address.project(), address.branch());
			String metamodel = versions.isEmpty() ? null : versions.get(versions.size() - 1).metamodel();
			if (metamodel != null) {
				return metamodel;
			}
		}
		return server.client.metamodelOf(address.project());
	}

	private VellumDocument document(VellumAddress address, EmfWorkspaceProject handle, String nsURI,
			Map<String, ?> options, boolean readOnly, boolean keep) throws EDocumentException {
		return document(address, handle, nsURI, options, readOnly, keep, null, null);
	}

	private VellumDocument document(VellumAddress address, EmfWorkspaceProject handle, String nsURI,
			Map<String, ?> options, boolean readOnly, boolean keep, XmiUpgrading.Upgrade upgrade, Monitor monitor)
			throws EDocumentException {
		VellumDocument document = new VellumDocument(this, address, handle, nsURI, options, readOnly);
		try {
			if (document.getRoot() == null) {
				throw diagnostic(EDocumentError.MISSING_ROOT, address.toURI()).toException();
			}
			if (upgrade != null) {
				document.showUpgraded(upgrade, monitor);
			}
			if (keep) {
				document.keep();
			}
		} catch (EDocumentException | RuntimeException e) {
			document.dispose();
			throw e;
		}
		return document;
	}

	/** Closes every open document without saving, and closes the replicas. */
	public void dispose() {
		// not while holding this engine: closing waits for the replica's listener, which may use the engine
		for (VellumReplica replica : List.copyOf(openReplicas)) {
			replica.close();
		}
		disposeDocuments();
	}

	private synchronized void disposeDocuments() {
		for (VellumDocument document : new ArrayList<>(openDocuments.values())) {
			document.dispose();
		}
		for (VellumDocument document : new ArrayList<>(pastDocuments)) {
			document.dispose();
		}
		openDocuments.clear();
		pastDocuments.clear();
		servers.clear();
	}

	// --- For documents and the namespace ---

	EDocumentEngines getEngines() {
		return engines.get();
	}

	void opened(VellumReplica replica) {
		openReplicas.add(replica);
	}

	void closed(VellumReplica replica) {
		openReplicas.remove(replica);
	}

	/** @return a client of its own for a replica, so that its session isn't the documents' */
	RepositoryHttpClient replicaClient(VellumAddress address) {
		return connector.connect(address.server());
	}

	/** @return the upgraders that know the application's metamodel versions (SPI-05), or null */
	XmiUpgrading upgraders() {
		return upgrading.get();
	}

	synchronized VellumWorkspace workspace() {
		if (workspace == null) {
			workspace = new VellumWorkspace(workspaceFolder.get());
		}
		return workspace;
	}

	private void opened(VellumDocument document) {
		openDocuments.put(document.getURI(), document);
		serverRoots.add(document.address().serverAddress().toURI());
		document.watch(); // change notification, while connected
	}

	synchronized void moved(URI from, VellumDocument document) {
		openDocuments.remove(from, document);
		opened(document);
	}

	synchronized void closed(VellumDocument document) {
		openDocuments.remove(document.getURI(), document);
		pastDocuments.remove(document);
	}

	/**
	 * History (ON-06, OFF-05): opens {@code version} of the project at {@code address} read-only, checked out from
	 * the server into memory only, so it is not a local copy and nothing is written to the workspace folder. The
	 * document isn't registered as open: Open of the URI still returns the document as it is now (EDOC-105).
	 * <p>
	 * A version stored under an older version of the metamodel than the project records now, such as one from before
	 * an operator migrated the project (SPI-05), is checked out under that older version's packages, which the Cambium
	 * upgrader supplies, and shown upgraded in memory, as Open shows a project not yet migrated (02-engines.md, Vellum
	 * engine, History and Upgrading). It doesn't ask first (EDOC-202), since a past version always opens read-only.
	 * The upgraded copy keeps the elements' Vellum element IDs, so {@code getCounterpart} still pairs them. A version
	 * whose metamodel the server didn't record is read with the document's; the history opens one only if the project
	 * wasn't upgraded in between.
	 *
	 * @param nsURI  the metamodel the project records now
	 * @param stored the metamodel the server recorded for the version ({@code VersionSummary.metamodel()}), or
	 *               {@code null} if it recorded none
	 * @throws EDocumentException EDOC-201 if the version's metamodel isn't installed and no upgrader supplies it;
	 *                            EDOC-204 if it is newer than any the upgraders know; EDOC-202 if the upgrade's
	 *                            progress was cancelled; EDOC-203 if the upgrade failed; EDOC-302 if the version has
	 *                            no root element; EDOC-501, EDOC-502, EDOC-503, EDOC-601 or EDOC-603 if the server
	 *                            can't be used; EDOC-301 otherwise
	 */
	VellumDocument openPast(VellumAddress address, VersionId version, String nsURI, String stored,
			Map<String, ?> options, Monitor monitor) throws EDocumentException {
		Server server = signIn(address, options);
		// Unknown (null): the server recorded no metamodel for the version, so it is read with the document's.
		String storedURI = stored == null ? nsURI : stored;
		XmiUpgrading.Upgrade upgrade = storedURI.equals(nsURI) ? null : upgradeFor(storedURI, address, options, true);
		EPackage metamodel = upgrade == null ? metamodel(storedURI, address) : sourcePackage(upgrade, address);
		EmfWorkspaceProject handle;
		try {
			handle = EmfWorkspace.of(new PastVersion(server.client, version)).declaring(storedURI)
					.checkout(address.project(), metamodel);
		} catch (RuntimeException e) {
			throw failure(e, address, EDocumentError.UNREADABLE, "read");
		}
		VellumDocument document = new VellumDocument(this, address, handle, storedURI, options, true);
		document.showPast();
		try {
			if (document.getRoot() == null) {
				throw diagnostic(EDocumentError.MISSING_ROOT, address.toURI()).toException();
			}
			if (upgrade != null) {
				document.showUpgraded(upgrade, monitor);
			}
		} catch (EDocumentException | RuntimeException e) {
			document.dispose();
			throw e;
		}
		synchronized (this) {
			pastDocuments.add(document);
		}
		return document;
	}

	/**
	 * @return the open document, current or past (ON-06), whose model holds {@code element}; or null
	 */
	synchronized VellumDocument documentOf(EObject element) {
		for (VellumDocument document : openDocuments.values()) {
			if (document.holds(element)) {
				return document;
			}
		}
		for (VellumDocument document : pastDocuments) {
			if (document.holds(element)) {
				return document;
			}
		}
		return null;
	}

	/**
	 * A connection whose checkout is one past version of a project ({@code checkoutVersion}), so that Vellum's EMF
	 * client builds the model as that version left it, with the elements' IDs; it shares nothing.
	 */
	private record PastVersion(RepositoryHttpClient client, VersionId version) implements ServerConnection {

		@Override
		public RepositoryEndpoint endpoint() {
			return client;
		}

		@Override
		public CheckoutResult checkout(String projectId) {
			return client.checkoutVersion(projectId, version);
		}

		@Override
		public CheckoutResult checkoutVersion(String projectId, VersionId at) {
			return client.checkoutVersion(projectId, at);
		}

		@Override
		public VersionId share(String projectId, Project initial, LogMessage log) {
			throw new UnsupportedOperationException("A past version shares nothing");
		}
	}

	synchronized boolean isOpen(URI uri) {
		return openDocuments.containsKey(uri);
	}

	VellumAddress checkAddress(URI uri) throws EDocumentException {
		VellumAddress address = VellumAddress.parse(uri);
		if (address == null || address.isServer()) {
			throw diagnostic(EDocumentError.INVALID_URI, uri).value("engine", getName()).toException();
		}
		if (!address.isProject()) {
			// Projects holding several models aren't opened yet (02-engines.md, Vellum engine, URIs).
			throw diagnostic(EDocumentError.NOT_FOUND, uri).toException();
		}
		return address;
	}

	/** @return the address {@code uri} names, on the branch {@link EDocument#OPTION_BRANCH} names (ON-06) */
	private VellumAddress checkAddress(URI uri, Map<String, ?> options) throws EDocumentException {
		VellumAddress address = checkAddress(uri);
		Object branch = options == null ? null : options.get(EDocument.OPTION_BRANCH);
		return branch instanceof String name && !name.isEmpty() ? address.onBranch(name) : address;
	}

	EDocumentDiagnostic.Builder branchNotFound(VellumAddress address) {
		return diagnostic(EDocumentError.BRANCH_NOT_FOUND, address.toURI()).value("branch", address.branch());
	}

	EDocumentDiagnostic.Builder diagnostic(EDocumentError error, URI uri) {
		return EDocumentDiagnostic.of(error).document(uri, getDisplayName(uri)).engine(ID);
	}

	// --- Upgrading (SPI-05) ---

	/** The refusal of a server older than Vellum 1.10.0, which has what the operator wrote only here, in parentheses. */
	private static final Pattern MAINTENANCE_REASON = Pattern
			.compile(" is closed for maintenance \\((.+)\\)\\. Nothing was changed", Pattern.DOTALL);

	/** @return what the operator wrote when closing the project, without a final period, or that it is closed */
	private static String maintenanceReason(ProjectInMaintenanceException closed) {
		String reason = closed.reason();
		if (reason == null) {
			Matcher matcher = MAINTENANCE_REASON.matcher(String.valueOf(closed.getMessage()));
			reason = matcher.find() ? matcher.group(1) : "";
		}
		reason = reason.strip();
		reason = reason.endsWith(".") ? reason.substring(0, reason.length() - 1) : reason;
		return reason.isEmpty() ? "the project is closed for maintenance" : reason;
	}

	/**
	 * The upgrade a project stored under {@code nsURI} needs, or {@code null} if it is current or no Cambium upgrader
	 * knows it. Asks first (EDOC-202) unless the document opens read-only anyway: the engine only offers the upgraded
	 * copy, read-only, because the server refuses a commit under another metamodel until the project is migrated there
	 * (02-engines.md, Vellum engine, Upgrading).
	 *
	 * @throws EDocumentException EDOC-204 if the version is newer than any the upgraders know; EDOC-202 if the user
	 *                            declined
	 */
	private XmiUpgrading.Upgrade upgradeFor(String nsURI, VellumAddress address, Map<String, ?> options,
			boolean readOnly) throws EDocumentException {
		XmiUpgrading upgrading = this.upgrading.get();
		if (upgrading == null || upgrading.isEmpty()) {
			return null;
		}
		String newer = upgrading.newerVersion(nsURI);
		if (newer != null) {
			throw diagnostic(EDocumentError.NEWER_VERSION, address.toURI()).value("version", newer).toException();
		}
		XmiUpgrading.Upgrade upgrade = upgrading.find(nsURI);
		if (upgrade != null && !readOnly) {
			EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.UPGRADE_NEEDED, address.toURI())
					.value("from", upgrade.fromVersion()).value("to", upgrade.toVersion()).build());
		}
		return upgrade;
	}

	/**
	 * @return the root package of the version {@code upgrade} starts from, which the project is checked out under
	 * @throws EDocumentException EDOC-201 if neither the upgrader nor the package registry has it
	 */
	private EPackage sourcePackage(XmiUpgrading.Upgrade upgrade, VellumAddress address) throws EDocumentException {
		EPackage.Registry packages = new org.eclipse.emf.ecore.impl.EPackageRegistryImpl(EPackage.Registry.INSTANCE);
		try {
			upgrade.registerSourcePackages(packages);
		} catch (com.humanfactor.emf.upgrade.NewerVersionException e) {
			throw diagnostic(EDocumentError.NEWER_VERSION, address.toURI())
					.value("version", XmiUpgrading.version(e.getContentType())).cause(e).toException();
		}
		EPackage source = packages.getEPackage(upgrade.from());
		if (source == null) {
			throw diagnostic(EDocumentError.UNKNOWN_CONTENT_TYPE, address.toURI()).value("nsUri", upgrade.from())
					.toException();
		}
		return source;
	}

	/** @return the metamodel registered for {@code nsURI} */
	private EPackage metamodel(String nsURI, VellumAddress address) throws EDocumentException {
		EPackage metamodel = EPackage.Registry.INSTANCE.getEPackage(nsURI);
		if (metamodel == null) {
			throw diagnostic(EDocumentError.UNKNOWN_CONTENT_TYPE, address.toURI()).value("nsUri", nsURI).toException();
		}
		return metamodel;
	}

	/** A copy of {@code root}'s tree as a seed project, each element keyed by an XMI ID. */
	private static Project seed(EObject root) {
		XMIResource resource = new XMIResourceImpl(org.eclipse.emf.common.util.URI.createURI("seed.xmi"));
		resource.getContents().add(EcoreUtil.copy(root));
		return new EmfModelMapper().toProject(resource);
	}

	/** Replaces an existing project's content with a copy of {@code root}, committed as its next version. */
	private EmfWorkspaceProject replace(Server server, VellumAddress address, EObject root, EPackage metamodel) {
		EmfWorkspaceProject handle = server.workspace(address, metamodel.getNsURI()).checkout(address.project(), metamodel);
		try {
			handle.edit(resource -> {
				resource.getContents().clear();
				resource.getContents().add(EcoreUtil.copy(root));
			});
			handle.push("Replaced by Bindery");
			return handle;
		} catch (RuntimeException e) {
			handle.close();
			throw e;
		}
	}

	// --- Servers and sign-in ---

	/** A server the engine has reached: its client, and whether it has signed in or needs no sign-in. */
	final class Server {
		final String name;
		final RepositoryHttpClient client;
		/** Cleared without the engine's lock, which a thread asking the user to sign in may hold. */
		volatile boolean signedIn;

		Server(String name, RepositoryHttpClient client) {
			this.name = name;
			this.client = client;
		}

		/**
		 * @return an EMF workspace on this server and {@code address}'s branch that declares {@code nsURI} as the metamodel: a share records it
		 *         with the project, and every commit carries it, so the server refuses a commit from another
		 *         metamodel (02-engines.md, Vellum engine, Metamodel)
		 */
		EmfWorkspace workspace(VellumAddress address, String nsURI) {
			// Vellum records the client ID as each version's author; Bindery's is the user name it signed in with,
			// which the history then shows as the commit's user (ON-06).
			String user;
			synchronized (VellumDocumentEngine.this) {
				user = lastUsers.get(name);
			}
			ServerConnection connection = ServerConnection.http(client).onBranch(address.branch());
			EmfWorkspace workspace = user == null ? EmfWorkspace.of(connection)
					: EmfWorkspace.of(connection, user, Clock.systemUTC());
			// The key policy says what a duplicate key means (SH-10), and VellumKeys checks it after the merge: Vellum
			// would ask about each one, whatever the policy.
			return workspace.declaring(nsURI).askingAboutDuplicatesIn(list -> false);
		}
	}

	synchronized Server server(VellumAddress address, Map<String, ?> options) {
		EDocumentCredentialProvider provider = EDocumentCredentialProvider.from(options);
		if (provider != null) {
			lastProvider = provider;
		}
		return servers.computeIfAbsent(address.server(), name -> new Server(name, connector.connect(name)));
	}

	/**
	 * @return the server, signed in: the first call to a server lists its projects, and if it asks for a sign-in,
	 *         the credential provider is asked, up to three times (SH-07, OFF-04)
	 * @throws EDocumentException EDOC-501 if the sign-in was refused or not given; EDOC-601 or EDOC-603
	 */
	synchronized Server signIn(VellumAddress address, Map<String, ?> options) throws EDocumentException {
		Server server = server(address, options);
		if (server.signedIn) {
			return server;
		}
		URI uri = address.toURI();
		try {
			server.client.listProjects();
			server.signedIn = true;
			return server;
		} catch (AuthenticationException e) {
			// The server asks for a sign-in.
		} catch (RuntimeException e) {
			throw failure(e, address, EDocumentError.UNREADABLE, "read");
		}
		EDocumentCredentialProvider provider = EDocumentCredentialProvider.from(options);
		if (provider == null) {
			provider = lastProvider;
		}
		EDocumentDiagnostic reason = diagnostic(EDocumentError.SIGN_IN_NEEDED, uri).value("server", address.server())
				.build();
		for (int attempt = 1; provider != null && attempt <= 3; attempt++) {
			EDocumentCredentialProvider.Request request = new EDocumentCredentialProvider.Request(ID, address.server(),
					lastUsers.get(address.server()), reason);
			EDocumentCredentialProvider.Credentials given = provider.ask(request);
			if (given == null) {
				break;
			}
			try {
				String password = new String(given.getSecret());
				server.client.login(given.getUserName(), password);
				// Kept in memory only, so that the client signs in again by itself when the session expires.
				server.client.withAutoReauthentication(given.getUserName(), password);
				lastUsers.put(address.server(), given.getUserName());
				provider.accepted(request, given);
				server.signedIn = true;
				return server;
			} catch (AuthenticationException e) {
				provider.rejected(request, given);
			} catch (RuntimeException e) {
				throw failure(e, address, EDocumentError.UNREADABLE, "read");
			} finally {
				given.clear();
			}
		}
		throw new EDocumentException(reason);
	}

	/**
	 * Maps a failure to reach or use a server: a local copy from another history (EDOC-705), an expired session
	 * (EDOC-503), refused access (EDOC-502), a project another user is syncing (EDOC-707), a
	 * project closed for maintenance (EDOC-604), a server that doesn't answer (EDOC-603) or can't be reached (EDOC-601), or, failing those, {@code otherwise} with the failure as its detail.
	 *
	 * @param permission the access the call needed, for EDOC-502: {@code read} or {@code write}
	 */
	EDocumentException failure(Throwable e, VellumAddress address, EDocumentError otherwise, String permission) {
		URI uri = address.toURI();
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof KeptHistoryDiffersException) {
				// A copy opened without asking the server: its project may be gone rather than another one.
				return (isGone(address) ? diagnostic(EDocumentError.NOT_FOUND, uri)
						: diagnostic(EDocumentError.DIFFERENT_HISTORY, uri).value("server", address.server())).cause(e)
								.toException();
			}
		}
		EDocumentException known = knownFailure(e, address, otherwise, permission);
		if (known != null) {
			if (known.getError() == EDocumentError.SESSION_EXPIRED) {
				Server server = servers.get(address.server());
				if (server != null) {
					// The kept password didn't work either: don't try it again, and ask on the next call (SH-07).
					server.client.withAutoReauthentication(null, null);
					server.signedIn = false;
				}
			}
			return known;
		}
		if (isMissing(e, address)) {
			return diagnostic(EDocumentError.NOT_FOUND, uri).cause(e).toException();
		}
		if (isBranchMissing(e, address)) {
			return branchNotFound(address).cause(e).toException();
		}
		return otherFailure(e, address, otherwise);
	}

	EDocumentException otherFailure(Throwable e, VellumAddress address, EDocumentError otherwise) {
		String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		return diagnostic(otherwise, address.toURI()).value("detail", detail).cause(e).toException();
	}

	/** @return what {@code e} alone says about a failed call, without asking the server, or null if it doesn't say */
	EDocumentException knownFailure(Throwable e, VellumAddress address, EDocumentError otherwise, String permission) {
		URI uri = address.toURI();
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof AuthenticationException) {
				return diagnostic(EDocumentError.SESSION_EXPIRED, uri).value("server", address.server()).cause(e)
						.toException();
			}
			if (t instanceof AccessDeniedException) {
				return diagnostic(EDocumentError.ACCESS_DENIED, uri).value("permission", permission).cause(e)
						.toException();
			}
			if (t instanceof LockUnavailableException || t instanceof SyncLeaseExpiredException) {
				return diagnostic(EDocumentError.BUSY, uri).cause(e).toException();
			}
			if (t instanceof HttpTimeoutException) {
				return diagnostic(EDocumentError.TIMED_OUT, uri).value("server", address.server())
						.value("seconds", TIMEOUT.toSeconds()).cause(e).toException();
			}
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof ProjectInMaintenanceException closed) {
				return diagnostic(EDocumentError.IN_MAINTENANCE, uri).value("server", address.server())
						.value("detail", maintenanceReason(closed)).cause(e).toException();
			}
			if (t instanceof ModelUpgradedException) {
				return diagnostic(otherwise, uri).value("detail", "its metamodel was upgraded on the server since your"
						+ " local copy was made; your changes are kept, so close it and open it again").cause(e).toException();
			}
		}
		if (TransportFailures.isUnreachable(e)) {
			return diagnostic(EDocumentError.SERVER_UNREACHABLE, uri).value("server", address.server()).cause(e)
					.toException();
		}
		return null;
	}

	/**
	 * Vellum refuses a call for a project it doesn't have with the exception it uses for any wrong argument, so
	 * this asks the server whether the project is there.
	 *
	 * @return whether {@code e} may say that the project is missing, and it is
	 */
	private boolean isMissing(Throwable e, VellumAddress address) {
		if (!address.isProject()) {
			return false;
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof IllegalArgumentException) {
				return isGone(address);
			}
		}
		return false;
	}

	/** @return whether {@code e} may say that the project has no such branch, and it hasn't (ON-06) */
	private boolean isBranchMissing(Throwable e, VellumAddress address) {
		if (address.isDefaultBranch() || !address.isProject()) {
			return false;
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof IllegalArgumentException) {
				try {
					return !server(address, null).client.branches(address.project()).contains(address.branch());
				} catch (RuntimeException cannotSay) {
					return false;
				}
			}
		}
		return false;
	}

	/** @return whether the server answers that it has no such project, or none this user may read */
	private boolean isGone(VellumAddress address) {
		try {
			return !server(address, null).client.listProjects().contains(address.project());
		} catch (RuntimeException cannotSay) {
			return false;
		}
	}

	static Monitor monitor(Monitor monitor) {
		return monitor != null ? monitor : new BasicMonitor();
	}

	/** The engine bundle's data area, or a folder in the user's home when not running in OSGi. */
	private static Path bundleDataArea() {
		org.osgi.framework.Bundle bundle = org.osgi.framework.FrameworkUtil.getBundle(VellumDocumentEngine.class);
		java.io.File data = bundle == null || bundle.getBundleContext() == null ? null
				: bundle.getBundleContext().getDataFile("workspace");
		return data != null ? data.toPath()
				: Path.of(System.getProperty("user.home"), ".bindery", "vellum", "workspace");
	}
}
