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

import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.ESServer;
import org.eclipse.emf.emfstore.client.ESUsersession;
import org.eclipse.emf.emfstore.client.ESWorkspace;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.eclipse.emf.emfstore.client.directory.Element;
import org.eclipse.emf.emfstore.client.exceptions.ESCertificateException;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdFactory;
import org.eclipse.emf.emfstore.server.exceptions.ESDifferentBaseVersionException;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.exceptions.ESLockExpiredException;
import org.eclipse.emf.emfstore.server.exceptions.ESLockTimeoutException;
import org.eclipse.emf.emfstore.server.exceptions.ESNotLockOwnerException;
import org.eclipse.emf.emfstore.server.exceptions.ESServerMaintenanceException;
import org.eclipse.emf.emfstore.server.exceptions.ESUpdateRequiredException;
import org.eclipse.emf.emfstore.server.model.versionspec.ESPrimaryVersionSpec;

import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentLinks;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.emfstore.client.provider.ESKeyStoreManager;
import org.eclipse.emf.emfstore.server.exceptions.ESAccessDeniedException;
import org.eclipse.emf.emfstore.server.exceptions.ESConnectionException;
import org.eclipse.emf.emfstore.server.exceptions.ESProjectNotFoundException;

/**
 * The EMFStore engine (02-engines.md, EMFStore engine): documents are stored in projects on EMFStore servers, in
 * folders (DIR-01), reached with EMFStore's client. A shared document's URI is
 * {@code emfstore://<host>[:port]/<projectId>/<folder>/.../<name>}, naming the project by its global ID (SPI-02).
 * <p>
 * EMFStore keeps one client workspace per runtime, which holds the local copy of every project (OFF-03). Save writes
 * the local copy and commits nothing, so it works without the server; Commit, Update and Sync talk to the server
 * (OFF-01). Open resumes the local copy when there is one, and opens it without the server when the server can't be
 * reached.
 */
public final class EmfStoreDocumentEngine implements EDocumentEngine {

	/** The engine's short ID. */
	public static final String ID = "emfstore";

	/**
	 * Whether Open checks a project out when there is no local copy (02-engines.md, EMFStore engine, Checkout and
	 * Share): a {@link Boolean}, {@code true} by default. With {@code false}, Open of a project with no local copy
	 * fails with EDOC-108, and the application checks it out with {@link #checkout}. Overrides
	 * {@link #setCheckoutOnOpen} for one call.
	 */
	public static final String OPTION_CHECKOUT_ON_OPEN = "com.humanfactor.emf.bindery.engine.emfstore.checkoutOnOpen";

	/**
	 * Whether New shares the new project on the server (02-engines.md, EMFStore engine, Checkout and Share): a
	 * {@link Boolean}, {@code true} by default. With {@code false}, New makes a document that exists only in the local
	 * workspace until {@link EmfStoreDocument#share}. Overrides {@link #setShareOnNew} for one call.
	 */
	public static final String OPTION_SHARE_ON_NEW = "com.humanfactor.emf.bindery.engine.emfstore.shareOnNew";

	/** How often an open shared document asks its server whether a newer version exists, by default. */
	public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMinutes(5);

	/** The seconds EDOC-603 names: EMFStore's client gives up on a call after this long. */
	static final int TIMEOUT_SECONDS = 600;

	/** EMFStore's setting that names the classes it may read as serialized values, besides Java's value types. */
	private static final String ALLOWED_CLASSES = "emfstore.serialization.allow";

	/** EMFStore's setting for its own report of duplicate {@code eKeys}. */
	private static final String DUPLICATE_KEYS = "emfstore.duplicateKeys";

	private static Path folder;
	private static volatile boolean started;

	static {
		// EMFStore's operations carry attachment values serialized (FS-04, The value).
		String attachments = EDocumentAttachment.class.getName() + ';' + EDocumentAttachment.class.getName() + "$*";
		String allowed = System.getProperty(ALLOWED_CLASSES);
		System.setProperty(ALLOWED_CLASSES,
				allowed == null || allowed.isBlank() ? attachments : attachments + ';' + allowed);
		// Bindery's key policies decide about duplicates (SH-10); EMFStore would also log those they allow.
		if (System.getProperty(DUPLICATE_KEYS) == null) {
			System.setProperty(DUPLICATE_KEYS, "off");
		}
	}

	private final Supplier<EDocumentEngines> engines;
	private final Supplier<XmiUpgrading> upgrading;
	private final Map<String, Server> servers = new HashMap<>();
	private final Map<URI, EmfStoreDocument> openDocuments = new HashMap<>();
	/** The projects with open documents, by local ID. */
	private final Map<String, EmfStoreProject> projects = new HashMap<>();
	/** Documents showing a past version (ON-06), which Open never returns: they share their URI with the project's. */
	private final Set<EmfStoreDocument> pastDocuments = new LinkedHashSet<>();
	private final Set<URI> serverRoots = new LinkedHashSet<>();
	/** The user name last used on each server (SH-07), to offer when it asks again. */
	private final Map<String, String> lastUsers = new HashMap<>();
	/** The credential provider New or Open last gave, for the namespace and polling, whose calls take no options. */
	private EDocumentCredentialProvider lastProvider;
	private final EmfStoreNamespace namespace = new EmfStoreNamespace(this);
	private final EmfStoreAdministration administration = new EmfStoreAdministration(this);
	private final EmfStoreReplicas replicas = new EmfStoreReplicas(this);
	private final Set<EmfStoreReplica> openReplicas = ConcurrentHashMap.newKeySet();
	private boolean checkoutOnOpen = true;
	private boolean shareOnNew = true;
	private Duration pollInterval = DEFAULT_POLL_INTERVAL;
	private ScheduledExecutorService poller;
	private ScheduledFuture<?> polling;

	/** Creates the engine for the shared registry; this is what the extension point does. */
	public EmfStoreDocumentEngine() {
		this(EDocumentEngines::getDefault);
	}

	/** @param engines the registry Save On... uses to find the target engine */
	public EmfStoreDocumentEngine(Supplier<EDocumentEngines> engines) {
		this(engines, XmiUpgrading::getDefault);
	}

	/**
	 * @param engines   the registry Save On... uses to find the target engine
	 * @param upgrading the Cambium upgraders Open uses for a project the server holds at an older version (SPI-05)
	 */
	public EmfStoreDocumentEngine(Supplier<EDocumentEngines> engines, Supplier<XmiUpgrading> upgrading) {
		this.engines = engines;
		this.upgrading = upgrading;
	}

	// --- The local workspace ---

	/**
	 * Names the folder of EMFStore's client workspace (02-engines.md, EMFStore engine, Local workspace). EMFStore has
	 * one client workspace per runtime and asks for its folder once, when it starts, so this must come before any
	 * engine reaches EMFStore; by default the folder is the engine bundle's data area.
	 *
	 * @throws IllegalStateException if EMFStore's workspace has started
	 */
	public static synchronized void setWorkspaceFolder(Path folder) {
		if (started) {
			throw new IllegalStateException("EMFStore's client workspace has started");
		}
		EmfStoreDocumentEngine.folder = folder;
	}

	/** @return the folder EMFStore's client workspace is kept in */
	static synchronized Path workspaceFolder() {
		return folder != null ? folder : bundleDataArea();
	}

	/**
	 * @return EMFStore's client workspace, which starts on first use. As it starts, EMFStore upgrades the local copies
	 *         in it with the installed migrator (02-engines.md, EMFStore engine, Upgrading).
	 * @throws IllegalStateException if it can't start, because a local copy can't be upgraded; the next call tries again
	 */
	static ESWorkspace workspace() {
		boolean starting;
		synchronized (EmfStoreDocumentEngine.class) {
			starting = !started;
			started = true;
		}
		if (!starting) {
			return ESWorkspaceProvider.INSTANCE.getWorkspace();
		}
		XmiUpgrading.getDefault().registerVersions(EPackage.Registry.INSTANCE);
		try {
			return ESWorkspaceProvider.INSTANCE.getWorkspace();
		} catch (RuntimeException e) {
			synchronized (EmfStoreDocumentEngine.class) {
				started = false;
			}
			throw e;
		}
	}

	/**
	 * Starts EMFStore's client workspace, if it hasn't started.
	 *
	 * @throws EDocumentException EDOC-301 if it can't start, with EMFStore's reason, which names the local copy
	 */
	void startWorkspace(EmfStoreAddress address) throws EDocumentException {
		if (started) {
			return;
		}
		try {
			workspace();
		} catch (RuntimeException e) {
			throw diagnostic(EDocumentError.UNREADABLE, address.toURI()).value("detail", detail(e)).cause(e)
					.toException();
		}
	}

	/** @return the reason of {@code e} without a final period, which the messages end with themselves */
	private static String detail(Throwable e) {
		String reason = String.valueOf(e.getMessage()).strip();
		return reason.endsWith(".") ? reason.substring(0, reason.length() - 1) : reason;
	}

	// --- EDocumentEngine ---

	@Override
	public String getId() {
		return ID;
	}

	@Override
	public String getName() {
		return "EMFStore";
	}

	/**
	 * Accepts {@code emfstore://<host>[:port]}, {@code .../<projectId>}, {@code .../new/<project>} and
	 * {@code .../local/<localId>} URIs, the last three with or without a path in the project (SPI-02, DIR-01).
	 */
	@Override
	public boolean canHandle(URI uri) {
		return EmfStoreAddress.parse(uri) != null;
	}

	@Override
	public EDocumentNamespace getNamespace() {
		return namespace;
	}

	/**
	 * Details and deletion of the projects on EMFStore servers (ADM-01, ADM-02). Deleting needs an administrator of
	 * the project or the server. The server keeps a deleted project for 30 days, and its attachments until they are removed
	 * by hand unless a server administrator deletes it.
	 */
	@Override
	public EDocumentAdministration getAdministration() {
		return administration;
	}

	/**
	 * Replicas of the projects on EMFStore servers (REP-01 to REP-05), which know nothing of the documents this engine
	 * has open. A server ends a user's session for every client of that user, so a replica's account should be its own.
	 */
	@Override
	public EDocumentReplicas getReplicas() {
		return replicas;
	}

	/**
	 * The display name is the document's name in its folder, or, for a project's own address, the project's name when it
	 * has a local copy; otherwise the name New gives, or the project ID.
	 */
	@Override
	public String getDisplayName(URI uri) {
		EmfStoreAddress address = EmfStoreAddress.parse(uri);
		if (address == null || address.kind() == EmfStoreAddress.Kind.SERVER) {
			return EDocumentEngine.super.getDisplayName(uri);
		}
		if (!address.path().isEmpty()) {
			return address.path().get(address.path().size() - 1);
		}
		if (address.kind() == EmfStoreAddress.Kind.NEW) {
			return address.id();
		}
		if (started) {
			try {
				ESLocalProject local = findLocal(address);
				if (local != null && local.getProjectName() != null) {
					return local.getProjectName();
				}
			} catch (RuntimeException e) {
				// the ID will do
			}
		}
		return address.id();
	}

	/**
	 * Names a server, {@code emfstore://<host>[:port]}, as a root of the namespace (SPI-01), and gives the client the
	 * certificate it trusts the server by (02-engines.md, EMFStore engine, Certificates). Servers a document was
	 * created or opened on are roots too. Call it before the first document on the server opens; calling it again
	 * replaces the certificate.
	 *
	 * @param certificate the server's X.509 certificate, PEM or DER, which this closes; or {@code null} to keep the
	 *                    certificate the client already has for the server
	 * @return the server's URI
	 * @throws IllegalArgumentException if {@code certificate} isn't a certificate
	 * @throws IllegalStateException    if EMFStore's workspace can't start, because a local copy can't be upgraded. The
	 *                                  client has the certificate then, and Open says why with EDOC-301
	 */
	public synchronized URI addServer(String host, int port, InputStream certificate) {
		EmfStoreAddress address = EmfStoreAddress.server(host, port);
		if (EmfStoreAddress.parse(address.toURI()) == null) {
			throw new IllegalArgumentException("Not a server address: " + host + ":" + port);
		}
		String alias = certificateAlias(address);
		if (certificate != null) {
			try (InputStream in = certificate) {
				ESKeyStoreManager.get().addCertificate(alias, in);
			} catch (ESCertificateException | java.io.IOException e) {
				throw new IllegalArgumentException("Not a certificate for " + address.serverName(), e);
			}
		}
		ESServer server = findServer(address);
		if (server == null) {
			workspace().addServer(ESServer.FACTORY.createServer(host, port, alias));
		} else if (!alias.equals(server.getCertificateAlias())) {
			RunESCommand.run(() -> {
				server.setCertificateAlias(alias);
				return null;
			});
		}
		servers.remove(address.serverName()); // a new certificate needs a new session
		serverRoots.add(address.toURI());
		return address.toURI();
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

	/**
	 * Sets how often each open shared document asks its server whether a newer version exists while the server can't
	 * tell it (02-engines.md, EMFStore engine, Change notification); {@link #DEFAULT_POLL_INTERVAL} at first.
	 * {@link Duration#ZERO} turns change notification off: documents neither ask nor listen.
	 */
	public synchronized void setPollInterval(Duration interval) {
		if (interval == null || interval.isNegative()) {
			throw new IllegalArgumentException("Not an interval: " + interval);
		}
		this.pollInterval = interval;
		schedulePolling();
	}

	/** @return how often open shared documents ask their server whether a newer version exists */
	public synchronized Duration getPollInterval() {
		return pollInterval;
	}

	private static boolean flag(Map<String, ?> options, String key, boolean otherwise) {
		Object value = options == null ? null : options.get(key);
		return value instanceof Boolean b ? b : otherwise;
	}

	synchronized List<URI> servers() {
		return new ArrayList<>(serverRoots);
	}

	/**
	 * New (SPI-03): stores a copy of {@code root} as a document.
	 * <ul>
	 * <li>{@code emfstore://<host>[:port]/new/<project>/<folder>/.../<name>} creates a project in the local workspace
	 * and shares it (OFF-01, Share). The document's URI then names the project by the global ID the server gave it.
	 * {@code new/<name>} alone names both the project and the document. When sharing on New is off
	 * ({@link #OPTION_SHARE_ON_NEW}), the project exists only in the local workspace until
	 * {@link EmfStoreDocument#share}, and its URI is {@code emfstore://<host>[:port]/local/<localId>/...}. Project names
	 * need not be unique, so this never replaces a project.
	 * <li>An address in an existing project adds the document to its local copy, checking the project out if there is
	 * none, with the folders that are missing; the next Commit sends it. A document that is there is replaced after
	 * asking (EDOC-103).
	 * </ul>
	 *
	 * @throws EDocumentException EDOC-102 if {@code uri} can't name a document; EDOC-103, EDOC-407 or EDOC-804 if the
	 *                            user doesn't agree; EDOC-105 if the document to replace is open; EDOC-501, EDOC-502,
	 *                            EDOC-601 or EDOC-603 if the server can't be used, and nothing is left in the local
	 *                            workspace; EDOC-401 otherwise
	 */
	@Override
	public EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (root == null) {
			throw new IllegalArgumentException("A new document needs a root element");
		}
		EmfStoreAddress address = EmfStoreAddress.parse(uri);
		if (address == null) {
			throw diagnostic(EDocumentError.INVALID_URI, uri).value("engine", getName()).toException();
		}
		EmfStoreDocument document = store(address, root, options, monitor);
		synchronized (this) {
			opened(document);
		}
		return document;
	}

	/** Stores a copy of {@code root} as a new document, which isn't registered as open. */
	EmfStoreDocument store(EmfStoreAddress address, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (address.kind() == EmfStoreAddress.Kind.NEW) {
			return createProject(address, root, options, monitor);
		}
		if (address.path().isEmpty()) {
			throw diagnostic(EDocumentError.INVALID_URI, address.toURI()).value("engine", getName()).toException();
		}
		return addDocument(address, root, options, monitor);
	}

	/** Adds a document to the local copy of an existing project, and saves that. */
	private synchronized EmfStoreDocument addDocument(EmfStoreAddress address, EObject root, Map<String, ?> options,
			Monitor monitor) throws EDocumentException {
		startWorkspace(address);
		registerVersions();
		ESLocalProject existing = findLocal(address);
		ESLocalProject local = existing != null ? existing : checkOutIfAllowed(address, options, monitor);
		EmfStoreProject shared = project(local, address);
		boolean done = false;
		try {
			EmfStoreFolders folders = shared.folders();
			if (!folders.canStore(address.path())) {
				throw diagnostic(EDocumentError.INVALID_URI, address.toURI()).value("engine", getName()).toException();
			}
			if (folders.find(address.path()) != null) {
				checkNotOpen(address);
				EDocumentWarningHandler.confirm(options,
						diagnostic(EDocumentError.ALREADY_EXISTS, address.toURI()).build());
				checkNotOpen(address); // the handler may have let the user open it
			}
			EDocumentLinks.Copy copy = links(new EmfStoreLinks(this, local, address, Set.of()), address, root, options);
			storeAttachments(local, address.toURI(), documents(address, copy), copy.content());
			shared.change(null, () -> addAll(local, documents(address, copy)),
					() -> shared.saveWith(List.of(), false, address.toURI(), options)
							.forEach(document -> document.fire(EDocumentListener::saved)));
			EmfStoreDocument document = new EmfStoreDocument(this, shared, address,
					shared.folders().find(address.path()).root(), withContent(options, copy.content()), false);
			done = true;
			return document;
		} finally {
			if (!done) {
				releaseIfUnused(shared);
				if (existing == null) {
					deleteQuietly(local);
				}
			}
		}
	}

	/** @return a project as {@code version} left it, outside the client workspace; the caller is signed in */
	ESLocalProject fetch(ESRemoteProject remote, EmfStoreAddress address, ESPrimaryVersionSpec version, Monitor monitor)
			throws ESException, EDocumentException {
		registerVersions();
		return remote.fetch(remote.getProjectName(), signIn(address, null).session, version, progress(monitor));
	}

	private void checkNotOpen(EmfStoreAddress address) throws EDocumentException {
		if (openDocuments.containsKey(address.toURI())) {
			throw diagnostic(EDocumentError.ALREADY_OPEN, address.toURI()).toException();
		}
	}

	/** @return a copy of {@code root}, and of documents it links to outside the project if the user agrees (DIR-05) */
	private EDocumentLinks.Copy links(EmfStoreLinks project, EmfStoreAddress address, EObject root,
			Map<String, ?> options) throws EDocumentException {
		EDocumentLinks.Copy copy = new EDocumentLinks(getEngines(), project, root, options)
				.copy(diagnostic(EDocumentError.LINKED_DOCUMENTS, address.toURI()));
		return copy.root() != root ? copy
				: new EDocumentLinks.Copy(EcoreUtil.copy(root), copy.added(), copy.content());
	}

	/** The documents to store: those added first, so that the one that links to them finds them. */
	private static List<EDocumentLinks.Addition> documents(EmfStoreAddress address, EDocumentLinks.Copy copy) {
		List<EDocumentLinks.Addition> all = new ArrayList<>(copy.added());
		all.add(new EDocumentLinks.Addition(address.toURI(), copy.root()));
		return all;
	}

	/** Stores documents in the project. Call it in an EMFStore command. */
	static void addAll(ESLocalProject local, List<EDocumentLinks.Addition> documents) {
		Map<List<String>, EObject> roots = new LinkedHashMap<>();
		documents.forEach(each -> roots.put(EmfStoreAddress.parse(each.target()).path(), each.root()));
		EmfStoreFolders.store(local, roots);
	}

	private static Map<String, ?> withContent(Map<String, ?> options, EDocumentAttachments content) {
		Map<String, Object> own = new HashMap<>(options == null ? Map.of() : options);
		if (content != null) {
			own.put(EDocumentAttachments.OPTION_CONTENT_SOURCE, content);
		}
		return own;
	}

	/** Hands EMFStore the attachment content of documents that are about to be added (SH-05, SPI-09). */
	void storeAttachments(ESLocalProject local, URI uri, List<EDocumentLinks.Addition> documents,
			EDocumentAttachments content) throws EDocumentException {
		EmfStoreAttachments attachments = new EmfStoreAttachments(this, () -> local, () -> uri, () -> false);
		attachments.setSource(content);
		try {
			for (EDocumentLinks.Addition each : documents) {
				attachments.store(each.root());
			}
		} finally {
			attachments.forgetPending();
		}
	}

	/** Creates and, unless sharing on New is off, shares a project holding {@code root}; not registered as open. */
	private EmfStoreDocument createProject(EmfStoreAddress address, EObject root, Map<String, ?> options,
			Monitor monitor) throws EDocumentException {
		List<String> path = address.path().isEmpty() ? List.of(EmfStoreFolders.documentName(address.id()))
				: address.path();
		EDocumentLinks.Copy copy = links(new EmfStoreLinks(this, null, address.at(path), Set.of()), address, root,
				options);
		startWorkspace(address);
		boolean share = flag(options, OPTION_SHARE_ON_NEW, isShareOnNew());
		Server server = share ? signIn(address, options) : null;
		ESLocalProject local;
		try {
			local = workspace().createLocalProject(address.id());
		} catch (RuntimeException e) {
			throw failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
		EmfStoreAddress created;
		EmfStoreAttachments attachments = new EmfStoreAttachments(this, () -> local, address::toURI, () -> false);
		try {
			storeAttachments(local, address.toURI(), documents(address, copy), copy.content());
			RunESCommand.run(() -> {
				if (address.path().isEmpty() && copy.added().isEmpty()) {
					// One document needs no folders, and older versions of Bindery can open it.
					local.getModelElements().add(copy.root());
				} else {
					addAll(local, documents(address.at(path), copy));
				}
				return null;
			});
			local.save();
			if (share) {
				server.assign(local);
				local.shareProject(server.session, progress(monitor));
				try {
					attachments.upload();
				} catch (EDocumentException e) {
					// the project is shared; content still queued is uploaded by the next Commit
				}
				local.save();
				created = address.project(local.getGlobalProjectId().getId());
			} else {
				created = address.local(local.getLocalProjectId().getId());
			}
		} catch (EDocumentException e) {
			deleteQuietly(local);
			throw e;
		} catch (ESException | RuntimeException e) {
			deleteQuietly(local);
			throw failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
		EmfStoreProject shared = project(local, created);
		return new EmfStoreDocument(this, shared, created.at(path), shared.folders().find(path).root(),
				withContent(options, copy.content()), false);
	}

	/** @return the project of a local copy, shared by the documents open in it */
	private synchronized EmfStoreProject project(ESLocalProject local, EmfStoreAddress address) {
		return projects.computeIfAbsent(local.getLocalProjectId().getId(), id -> {
			EmfStoreAttachments.deleteLeftovers(local);
			EmfStoreProject created = new EmfStoreProject(this, local, address);
			created.recover();
			return created;
		});
	}

	synchronized void released(EmfStoreProject project) {
		projects.remove(project.local.getLocalProjectId().getId(), project);
	}

	private void releaseIfUnused(EmfStoreProject project) {
		if (project.documents().isEmpty()) {
			released(project);
		}
	}

	/**
	 * Open (SPI-03): resumes the local copy if there is one, with its saved changes pending, or checks the project
	 * out. When the server can't be reached, the local copy opens as last saved (OFF-01). A local copy that was never
	 * shared opens without the server. If the document is already open, returns the open document (EDOC-105).
	 * <p>
	 * When checking out on Open is off ({@link #OPTION_CHECKOUT_ON_OPEN}), a project with no local copy fails with
	 * EDOC-108; {@link #checkout} checks it out.
	 * <p>
	 * A project's own address opens its document if it holds just one, which then reports its full address (DIR-01). If
	 * the local copy doesn't have the document, and no document of the project is open and none has changes, the
	 * copy is updated first.
	 *
	 * @throws EDocumentException EDOC-102 for an address that names no document, or a project with several; EDOC-101 if
	 *                            there is no such project or document; EDOC-108 if there is no local copy and checking out on
	 *                            Open is off; EDOC-302 if the project has no root element; EDOC-501, EDOC-502,
	 *                            EDOC-601 or EDOC-603 if the server can't be used and there is no local copy;
	 *                            EDOC-301 otherwise
	 */
	@Override
	public synchronized EDocument open(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		EmfStoreAddress address = checkAddress(uri);
		EmfStoreDocument open = findOpen(address);
		if (open != null) {
			return open;
		}
		boolean readOnly = options != null && Boolean.TRUE.equals(options.get(EDocument.OPTION_READ_ONLY));
		startWorkspace(address);
		registerVersions();
		ESLocalProject local = findLocal(address);
		if (local != null) {
			if (local.isShared()) {
				try {
					signIn(address, options).assign(local);
				} catch (EDocumentException e) {
					if (e.getError() != EDocumentError.SERVER_UNREACHABLE && e.getError() != EDocumentError.TIMED_OUT) {
						throw e;
					}
					// Offline: the copy opens as last saved (02-engines.md, EMFStore engine, Actions).
				}
			}
			return opened(address, local, options, readOnly, false, monitor);
		}
		return opened(address, checkOutIfAllowed(address, options, monitor), options, readOnly, true, monitor);
	}

	/** @return the open document {@code address} names, or null; a project's own address names its only document */
	private EmfStoreDocument findOpen(EmfStoreAddress address) {
		EmfStoreDocument open = openDocuments.get(address.toURI());
		if (open != null || !address.path().isEmpty()) {
			return open;
		}
		for (EmfStoreProject project : projects.values()) {
			if (project.address().equals(address) && project.folders().getDocuments().size() == 1) {
				return project.documents().isEmpty() ? null : project.documents().get(0);
			}
		}
		return null;
	}

	private ESLocalProject checkOutIfAllowed(EmfStoreAddress address, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (address.kind() == EmfStoreAddress.Kind.LOCAL) {
			throw diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
		}
		if (!flag(options, OPTION_CHECKOUT_ON_OPEN, isCheckoutOnOpen())) {
			throw diagnostic(EDocumentError.NO_LOCAL_COPY, address.toURI()).value("server", address.serverName())
					.toException();
		}
		return checkOut(address, options, monitor);
	}

	/**
	 * Checkout (OFF-01): checks the project out from the server into the local workspace and opens it, whether or not
	 * Open would (02-engines.md, EMFStore engine, Checkout and Share). A local copy already there is replaced after
	 * asking (EDOC-103), losing its changes that weren't committed.
	 *
	 * @throws IllegalStateException if a document of the project is open
	 * @throws EDocumentException    EDOC-102 if {@code uri} doesn't name a shared project; EDOC-103 if replacing the
	 *                               local copy was cancelled; otherwise as {@link #open} when it checks out
	 */
	public synchronized EDocument checkout(URI uri, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		EmfStoreAddress address = checkAddress(uri);
		if (address.kind() != EmfStoreAddress.Kind.PROJECT) {
			throw diagnostic(EDocumentError.INVALID_URI, uri).value("engine", getName()).toException();
		}
		if (isProjectOpen(address)) {
			throw new IllegalStateException("A document of the project is open: " + address.toURI());
		}
		startWorkspace(address);
		ESLocalProject existing = findLocal(address);
		if (existing != null) {
			EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
		}
		ESLocalProject local = checkOut(address, options, monitor);
		if (existing != null) {
			deleteQuietly(existing);
		}
		boolean readOnly = options != null && Boolean.TRUE.equals(options.get(EDocument.OPTION_READ_ONLY));
		return opened(address, local, options, readOnly, true, monitor);
	}

	ESLocalProject checkOut(EmfStoreAddress address, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		Server server = signIn(address, options);
		registerVersions();
		try {
			ESRemoteProject remote = server.remoteProject(address.id());
			if (remote == null) {
				throw diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
			}
			ESLocalProject local = remote.checkout(remote.getProjectName(), server.session, progress(monitor));
			server.assign(local);
			local.save();
			return local;
		} catch (ESException | RuntimeException e) {
			throw failure(e, address, EDocumentError.UNREADABLE, "read");
		}
	}

	/**
	 * Opens the document on {@code local}. A project stored under an older version than this application's is shown
	 * upgraded, read-only, after asking (02-engines.md, EMFStore engine, Upgrading).
	 *
	 * @param checkedOut whether {@code local} was checked out just now, so goes if Open fails or the document shows
	 *                   an upgraded copy and closes
	 */
	private EmfStoreDocument opened(EmfStoreAddress address, ESLocalProject local, Map<String, ?> options,
			boolean readOnly, boolean checkedOut, Monitor monitor) throws EDocumentException {
		EmfStoreProject shared = project(local, address);
		EmfStoreDocument document = null;
		try {
			EmfStoreFolders.Item item = findDocument(shared, address, !checkedOut, monitor);
			EmfStoreAddress full = shared.address().at(item.path());
			EmfStoreDocument open = openDocuments.get(full.toURI());
			if (open != null) {
				return open;
			}
			XmiUpgrading.Upgrade upgrade = upgradeFor(item.root().eClass().getEPackage().getNsURI(), full, options,
					readOnly);
			document = new EmfStoreDocument(this, shared, full, item.root(), options, readOnly || upgrade != null);
			if (upgrade != null) {
				document.showUpgraded(upgrade, monitor);
			}
			if (checkedOut || upgrade == null) {
				shared.setTemporary(checkedOut && upgrade != null);
			}
			opened(document);
			return document;
		} catch (EDocumentException | RuntimeException e) {
			if (document != null) {
				document.dispose();
			}
			releaseIfUnused(shared);
			if (checkedOut) {
				deleteQuietly(local);
			}
			throw e;
		}
	}

	/**
	 * @param mayUpdate whether to update a local copy without changes that doesn't have the document, once
	 * @throws EDocumentException EDOC-302 if the project is empty; EDOC-102 if {@code address} names a folder, or a
	 *                            project with several documents; EDOC-101 if there is nothing at it
	 */
	private EmfStoreFolders.Item findDocument(EmfStoreProject shared, EmfStoreAddress address, boolean mayUpdate,
			Monitor monitor) throws EDocumentException {
		EmfStoreFolders folders = shared.folders();
		EmfStoreFolders.Item found = null;
		if (address.path().isEmpty()) {
			List<EmfStoreFolders.Item> documents = folders.getDocuments();
			if (documents.isEmpty()) {
				throw diagnostic(EDocumentError.MISSING_ROOT, address.toURI()).toException();
			}
			found = documents.size() == 1 ? documents.get(0) : null;
		} else {
			found = folders.find(address.path());
			if (found == null) {
				if (mayUpdate && shared.updateIfUnused(monitor)) {
					return findDocument(shared, address, false, monitor);
				}
				throw diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
			}
		}
		if (found == null || found.isFolder()) {
			throw diagnostic(EDocumentError.INVALID_URI, address.toURI()).value("engine", getName()).toException();
		}
		return found;
	}

	/**
	 * Opens a second document, read-only, showing the project as {@code version} left it (ON-06): EMFStore fetches
	 * that version's state into a project outside the client workspace, so nothing is written to disk and Open of
	 * the same URI still returns the document showing the local copy. A state stored under an older version of the
	 * metamodel is shown upgraded, without asking, as for any read-only Open (SPI-05).
	 *
	 * @param rootId  the ID of the document's root element
	 * @param entryId the ID of its node in the folders, or null; a version before it was filed has only the root
	 * @throws EDocumentException EDOC-101 if the server no longer holds the project, or the version doesn't have the
	 *                            document; EDOC-501, EDOC-502, EDOC-503,
	 *                            EDOC-601 or EDOC-603 if the server can't be used; EDOC-301 otherwise
	 */
	EmfStoreDocument openPast(EmfStoreAddress address, ESPrimaryVersionSpec version, String rootId, String entryId,
			Map<String, ?> options, Monitor monitor) throws EDocumentException {
		Server server = signIn(address, options);
		ESLocalProject past;
		try {
			ESRemoteProject remote = server.remoteProject(address.id());
			if (remote == null) {
				throw diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
			}
			past = fetch(remote, address, version, monitor);
		} catch (ESException | RuntimeException e) {
			throw failure(e, address, EDocumentError.UNREADABLE, "read");
		}
		EObject root = entryId != null
				&& past.getModelElement(ESModelElementIdFactory.fromString(entryId)) instanceof Element entry
						? entry.getContent()
						: past.getModelElement(ESModelElementIdFactory.fromString(rootId));
		if (root == null) {
			throw diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
		}
		XmiUpgrading.Upgrade upgrade = upgradeFor(root.eClass().getEPackage().getNsURI(), address, options, true);
		EmfStoreDocument document = new EmfStoreDocument(this, new EmfStoreProject(this, past, address), address, root,
				options, true);
		document.showPast();
		if (upgrade != null) {
			document.showUpgraded(upgrade, monitor);
		}
		synchronized (this) {
			pastDocuments.add(document);
		}
		return document;
	}

	/**
	 * Tells which document an element of the client workspace is in (DIR-03), open or not, as long as a document of its
	 * project is open.
	 */
	@Override
	public synchronized Location locate(EObject element) {
		EmfStoreDocument open = documentOf(element);
		if (open != null) {
			return new Location(open.getURI(), open.getRoot());
		}
		for (EmfStoreProject project : projects.values()) {
			EmfStoreFolders.Item item = project.local.contains(element) ? project.folders().documentOf(element) : null;
			if (item != null) {
				return new Location(project.address().at(item.path()).toURI(), item.root());
			}
		}
		return null;
	}

	/**
	 * @return the open document, current or past (ON-06), that holds {@code element}; or null
	 */
	synchronized EmfStoreDocument documentOf(EObject element) {
		for (EmfStoreDocument document : openDocuments.values()) {
			if (document.holds(element)) {
				return document;
			}
		}
		for (EmfStoreDocument document : pastDocuments) {
			if (document.holds(element)) {
				return document;
			}
		}
		return null;
	}

	/**
	 * @return the upgrade from {@code nsURI} to this application's version, after asking (EDOC-202) unless the
	 *         document opens read-only; or null if none is needed
	 * @throws EDocumentException EDOC-204 if the version is newer than any the upgraders know; EDOC-202 if the user
	 *                            declined
	 */
	private XmiUpgrading.Upgrade upgradeFor(String nsURI, EmfStoreAddress address, Map<String, ?> options,
			boolean readOnly) throws EDocumentException {
		XmiUpgrading upgraders = upgrading.get();
		if (upgraders == null || upgraders.isEmpty()) {
			return null;
		}
		String newer = upgraders.newerVersion(nsURI);
		if (newer != null) {
			throw diagnostic(EDocumentError.NEWER_VERSION, address.toURI()).value("version", newer).toException();
		}
		XmiUpgrading.Upgrade upgrade = upgraders.find(nsURI);
		if (upgrade != null && !readOnly) {
			EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.UPGRADE_NEEDED, address.toURI())
					.value("from", upgrade.fromVersion()).value("to", upgrade.toVersion()).build());
		}
		return upgrade;
	}

	/** Registers every version the upgraders know, so EMFStore can load a project stored under an older one. */
	private void registerVersions() {
		XmiUpgrading upgraders = upgrading.get();
		if (upgraders != null) {
			upgraders.registerVersions(EPackage.Registry.INSTANCE);
		}
	}

	/** Takes a document that was added and never committed out of the local copy again. */
	synchronized void deleteAdded(ESLocalProject local, EmfStoreAddress address, EmfStoreProject.Change check,
			Map<String, ?> options) throws EDocumentException {
		EmfStoreProject shared = project(local, address);
		try {
			check.run();
			shared.change(null, () -> EmfStoreAdministration.remove(local, address),
					() -> shared.saveWith(List.of(), false, address.toURI(), options));
		} finally {
			releaseIfUnused(shared);
		}
	}

	/** Closes every open document without saving, closes the replicas, and stops polling. */
	public void dispose() {
		// not while holding this engine: closing waits for the replica's listener, which may use the engine
		for (EmfStoreReplica replica : List.copyOf(openReplicas)) {
			replica.close();
		}
		disposeDocuments();
	}

	private synchronized void disposeDocuments() {
		for (EmfStoreDocument document : new ArrayList<>(openDocuments.values())) {
			document.dispose();
		}
		for (EmfStoreDocument document : new ArrayList<>(pastDocuments)) {
			document.dispose();
		}
		openDocuments.clear();
		projects.clear();
		pastDocuments.clear();
		servers.clear();
		if (poller != null) {
			poller.shutdownNow();
			poller = null;
			polling = null;
		}
	}

	// --- For documents and the namespace ---

	EDocumentEngines getEngines() {
		return engines.get();
	}

	void opened(EmfStoreReplica replica) {
		openReplicas.add(replica);
	}

	void closed(EmfStoreReplica replica) {
		openReplicas.remove(replica);
	}

	/** @return the upgraders that tell which metamodel versions are the application's own (SPI-05), or null */
	XmiUpgrading upgraders() {
		return upgrading.get();
	}

	private void opened(EmfStoreDocument document) {
		openDocuments.put(document.getURI(), document);
		serverRoots.add(document.address().serverAddress().toURI());
		schedulePolling();
	}

	synchronized void moved(URI from, EmfStoreDocument document) {
		openDocuments.remove(from, document);
		pastDocuments.remove(document);
		opened(document);
	}

	synchronized void closed(EmfStoreDocument document) {
		openDocuments.remove(document.getURI(), document);
		pastDocuments.remove(document);
	}

	synchronized boolean isOpen(URI uri) {
		return openDocuments.containsKey(uri);
	}

	/** @return whether a document of the project that {@code address} is in is open */
	synchronized boolean isProjectOpen(EmfStoreAddress address) {
		return projects.values().stream()
				.anyMatch(project -> project.address().isInProjectOf(address) && !project.documents().isEmpty());
	}

	/** @return the address of a project, or something in one, that {@code uri} names: a shared project or a local one */
	EmfStoreAddress checkAddress(URI uri) throws EDocumentException {
		EmfStoreAddress address = EmfStoreAddress.parse(uri);
		if (address == null || address.kind() == EmfStoreAddress.Kind.SERVER
				|| address.kind() == EmfStoreAddress.Kind.NEW) {
			throw diagnostic(EDocumentError.INVALID_URI, uri).value("engine", getName()).toException();
		}
		return address;
	}

	EDocumentDiagnostic.Builder diagnostic(EDocumentError error, URI uri) {
		return diagnostic(error, uri, getDisplayName(uri));
	}

	static EDocumentDiagnostic.Builder diagnostic(EDocumentError error, URI uri, String name) {
		return EDocumentDiagnostic.of(error).document(uri, name).engine(ID);
	}

	/** @return the local copy {@code address} names, or null: a shared project by global ID, or a local one */
	static ESLocalProject findLocal(EmfStoreAddress address) {
		for (ESLocalProject local : workspace().getLocalProjects()) {
			if (address.kind() == EmfStoreAddress.Kind.PROJECT && local.isShared()
					&& address.id().equals(local.getGlobalProjectId().getId())) {
				return local;
			}
			if (address.kind() == EmfStoreAddress.Kind.LOCAL && !local.isShared()
					&& address.id().equals(local.getLocalProjectId().getId())) {
				return local;
			}
		}
		return null;
	}

	static void deleteQuietly(ESLocalProject local) {
		try {
			Path unsaved = EmfStoreProject.unsavedFile(local);
			EmfStoreAttachments.deleteLeftovers(local);
			local.delete(new NullProgressMonitor());
			Files.deleteIfExists(unsaved);
		} catch (Exception e) {
			// The project stays in the local workspace; nothing names it.
		}
	}

	static NullProgressMonitor progress(Monitor monitor) {
		return new NullProgressMonitor() {
			@Override
			public boolean isCanceled() {
				return monitor != null && monitor.isCanceled();
			}
		};
	}

	// --- Polling ---

	/** @return whether {@code project} is to hear of new versions on its server */
	synchronized boolean notifiesOfChanges(EmfStoreProject project) {
		return !pollInterval.isZero() && projects.containsValue(project);
	}

	private synchronized void schedulePolling() {
		for (EmfStoreProject project : List.copyOf(projects.values())) {
			project.updateWatch();
		}
		if (polling != null) {
			polling.cancel(false);
			polling = null;
		}
		if (pollInterval.isZero() || openDocuments.isEmpty()) {
			return;
		}
		if (poller == null) {
			poller = Executors.newSingleThreadScheduledExecutor(task -> {
				Thread thread = new Thread(task, "EMFStore change notification");
				thread.setDaemon(true);
				return thread;
			});
		}
		long millis = Math.max(1, pollInterval.toMillis());
		polling = poller.scheduleWithFixedDelay(this::poll, millis, millis, TimeUnit.MILLISECONDS);
	}

	private void poll() {
		List<EmfStoreProject> open;
		synchronized (this) {
			open = List.copyOf(projects.values());
		}
		for (EmfStoreProject project : open) {
			try {
				project.poll();
			} catch (RuntimeException e) {
				// Best effort: the next poll asks again.
			}
		}
	}

	// --- Servers and sign-in ---

	/** A server the engine has reached, and its session once signed in. */
	final class Server {
		final EmfStoreAddress address;
		final ESServer server;
		ESUsersession session;

		Server(EmfStoreAddress address, ESServer server) {
			this.address = address;
			this.server = server;
		}

		/** Makes the project's calls to the server use this session, not EMFStore's sign-in prompt. */
		void assign(ESLocalProject local) {
			if (session == null) {
				return;
			}
			local.setUsersession(session);
		}

		ESRemoteProject remoteProject(String projectId) throws ESException {
			for (ESRemoteProject remote : server.getRemoteProjects(session)) {
				if (projectId.equals(remote.getGlobalProjectId().getId())) {
					return remote;
				}
			}
			return null;
		}
	}

	/** @return EMFStore's entry for the server of {@code address}, ready to open a replica of it */
	ESServer replicaServer(EmfStoreAddress address) throws EDocumentException {
		startWorkspace(address);
		registerVersions();
		synchronized (this) {
			serverRoots.add(address.serverAddress().toURI());
			// without options, so that documents don't sign in with the replica's account
			return server(address, null).server;
		}
	}

	private static String certificateAlias(EmfStoreAddress address) {
		return "bindery " + address.host() + ":" + address.port();
	}

	private static ESServer findServer(EmfStoreAddress address) {
		for (ESServer server : workspace().getServers()) {
			if (address.host().equalsIgnoreCase(server.getURL()) && address.port() == server.getPort()) {
				return server;
			}
		}
		return null;
	}

	/** @return the server {@code address} is on, known to EMFStore's workspace */
	synchronized Server server(EmfStoreAddress address, Map<String, ?> options) {
		EDocumentCredentialProvider provider = EDocumentCredentialProvider.from(options);
		if (provider != null) {
			lastProvider = provider;
		}
		return servers.computeIfAbsent(address.serverName(), name -> {
			EmfStoreAddress serverAddress = address.serverAddress();
			ESServer server = findServer(serverAddress);
			if (server == null) {
				String alias = certificateAlias(serverAddress);
				try {
					if (!ESKeyStoreManager.get().certificateExists(alias)) {
						alias = ESKeyStoreManager.get().getDefaultCertificate();
					}
				} catch (ESCertificateException e) {
					alias = ESKeyStoreManager.get().getDefaultCertificate();
				}
				server = workspace().addServer(ESServer.FACTORY.createServer(address.host(), address.port(), alias));
			}
			return new Server(serverAddress, server);
		});
	}

	/**
	 * @return the server, signed in: EMFStore always asks for one, so the first call to a server asks the credential
	 *         provider, up to three times (SH-07, OFF-04). EMFStore's client keeps the password in memory, to sign in
	 *         again by itself when the session ends, and never stores it.
	 * @throws EDocumentException EDOC-501 if the sign-in was refused or not given; EDOC-601 or EDOC-603
	 */
	synchronized Server signIn(EmfStoreAddress address, Map<String, ?> options) throws EDocumentException {
		startWorkspace(address);
		Server server = server(address, options);
		if (server.session != null && server.session.isLoggedIn()) {
			return server;
		}
		URI uri = address.toURI();
		EDocumentCredentialProvider provider = EDocumentCredentialProvider.from(options);
		if (provider == null) {
			provider = lastProvider;
		}
		EDocumentDiagnostic reason = diagnostic(EDocumentError.SIGN_IN_NEEDED, uri)
				.value("server", address.serverName()).build();
		for (int attempt = 1; provider != null && attempt <= 3; attempt++) {
			EDocumentCredentialProvider.Request request = new EDocumentCredentialProvider.Request(ID,
					address.serverName(), lastUsers.get(address.serverName()), reason);
			EDocumentCredentialProvider.Credentials given = provider.ask(request);
			if (given == null) {
				break;
			}
			try {
				ESUsersession session = server.server.login(given.getUserName(), new String(given.getSecret()));
				RunESCommand.run(() -> {
					session.setSavePassword(false);
					return null;
				});
				server.session = session;
				lastUsers.put(address.serverName(), given.getUserName());
				provider.accepted(request, given);
				return server;
			} catch (ESException | RuntimeException e) {
				if (!isRefused(e)) {
					throw failure(e, address, EDocumentError.UNREADABLE, "read");
				}
				provider.rejected(request, given);
			} finally {
				given.clear();
			}
		}
		throw new EDocumentException(reason);
	}

	/** Whether {@code e} is the server refusing a user name and password, rather than failing to answer. */
	private static boolean isRefused(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof ESConnectionException) {
				return false;
			}
			if (t instanceof ESAccessDeniedException) {
				return true;
			}
		}
		return false;
	}

	/** Forgets a server's session, so the next call that needs it signs in again (EDOC-503). */
	synchronized void sessionExpired(EmfStoreAddress address) {
		Server server = servers.get(address.serverName());
		if (server != null) {
			server.session = null;
		}
	}

	/**
	 * Maps a failure to reach or use a server: a copy behind the server (EDOC-703), a copy that isn't of what the
	 * server holds (EDOC-705), a project another user holds (EDOC-707), an expired session (EDOC-503), refused access
	 * (EDOC-502), an unknown project (EDOC-101), a server that doesn't answer (EDOC-603) or can't be reached
	 * (EDOC-601), or, failing those, {@code otherwise} with the failure as its detail.
	 *
	 * @param permission the access the call needed, for EDOC-502: {@code read} or {@code write}
	 */
	EDocumentException failure(Throwable e, EmfStoreAddress address, EDocumentError otherwise, String permission) {
		if (e instanceof EDocumentException d) {
			return d;
		}
		EDocumentException failure = failure(e, address, getDisplayName(address.toURI()), otherwise, permission);
		if (failure.getError() == otherwise && isSignInLost(address)) {
			failure = diagnostic(EDocumentError.SESSION_EXPIRED, address.toURI()).value("server", address.serverName())
					.cause(e).toException();
		}
		if (failure.getError() == EDocumentError.SESSION_EXPIRED) {
			sessionExpired(address);
		} else if (failure.getError() == EDocumentError.ACCESS_DENIED && isGone(address)) {
			// To a user who isn't an administrator, the server refuses a project it no longer has.
			return diagnostic(EDocumentError.NOT_FOUND, address.toURI()).cause(e).toException();
		}
		return failure;
	}

	/** What the failure is, from {@code e} alone: this asks no server and changes nothing. */
	static EDocumentException failure(Throwable e, EmfStoreAddress address, String name, EDocumentError otherwise,
			String permission) {
		URI uri = address.toURI();
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof ESUpdateRequiredException) {
				return diagnostic(EDocumentError.OUT_OF_DATE, uri, name).cause(e).toException();
			}
			if (t instanceof ESDifferentBaseVersionException) {
				// The server was upgraded and this copy wasn't, or an older state of the project was restored.
				return diagnostic(EDocumentError.DIFFERENT_HISTORY, uri, name).value("server", address.serverName())
						.cause(e).toException();
			}
			if (t instanceof ESServerMaintenanceException) {
				// The operator's own text, or that the server's disk is almost full.
				return diagnostic(EDocumentError.IN_MAINTENANCE, uri, name).value("server", address.serverName())
						.value("detail", detail(t)).cause(e).toException();
			}
			// OperationCanceledException: canceled while waiting in line for a project another user holds
			if (t instanceof ESLockTimeoutException || t instanceof ESLockExpiredException
					|| t instanceof ESNotLockOwnerException || t instanceof OperationCanceledException) {
				return diagnostic(EDocumentError.BUSY, uri, name).cause(e).toException();
			}
			if (t instanceof ESAccessDeniedException denied && denied.isSessionExpired()) {
				return diagnostic(EDocumentError.SESSION_EXPIRED, uri, name).value("server", address.serverName()).cause(e)
						.toException();
			}
			if (t instanceof ESAccessDeniedException) {
				return diagnostic(EDocumentError.ACCESS_DENIED, uri, name).value("permission", permission).cause(e)
						.toException();
			}
			if (t instanceof ESProjectNotFoundException) {
				return diagnostic(EDocumentError.NOT_FOUND, uri, name).cause(e).toException();
			}
			if (t instanceof SocketTimeoutException) {
				return diagnostic(EDocumentError.TIMED_OUT, uri, name).value("server", address.serverName())
						.value("seconds", TIMEOUT_SECONDS).cause(e).toException();
			}
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof ESConnectionException) {
				return diagnostic(EDocumentError.SERVER_UNREACHABLE, uri, name).value("server", address.serverName())
						.cause(e).toException();
			}
		}
		String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		return diagnostic(otherwise, uri, name).value("detail", detail).cause(e).toException();
	}

	/**
	 * EMFStore's client signs in again by itself when a session ended, with the password its session keeps in memory.
	 * If the server refuses that password, the client fails with an exception that says so only in its text. This
	 * tells such a failure from others by asking the server for its projects, which needs nothing but a session.
	 *
	 * @return whether the engine's session on the server can't be used anymore
	 */
	private synchronized boolean isSignInLost(EmfStoreAddress address) {
		Server server = servers.get(address.serverName());
		if (server == null || server.session == null) {
			return false;
		}
		try {
			server.server.getRemoteProjects(server.session);
			return false;
		} catch (ESConnectionException unreachable) {
			return false;
		} catch (ESException e) {
			return true;
		} catch (RuntimeException cannotSay) {
			return false;
		}
	}

	/** @return whether the server answers that it has no such project, or none this user may read */
	private synchronized boolean isGone(EmfStoreAddress address) {
		Server server = servers.get(address.serverName());
		if (address.kind() != EmfStoreAddress.Kind.PROJECT || server == null || server.session == null) {
			return false;
		}
		try {
			return server.remoteProject(address.id()) == null;
		} catch (ESException | RuntimeException cannotSay) {
			return false;
		}
	}

	/** The same, asked with an account of its own. */
	boolean isGone(EmfStoreAddress address, ESServer server, String user, String password) {
		try {
			ESUsersession session = server.login(user, password);
			RunESCommand.run(() -> {
				session.setSavePassword(false);
				return null;
			});
			for (ESRemoteProject remote : server.getRemoteProjects(session)) {
				if (address.id().equals(remote.getGlobalProjectId().getId())) {
					return false;
				}
			}
			return true;
		} catch (ESException | RuntimeException cannotSay) {
			return false;
		}
	}

	/** The engine bundle's data area, or a folder in the user's home when not running in OSGi. */
	private static Path bundleDataArea() {
		org.osgi.framework.Bundle bundle = org.osgi.framework.FrameworkUtil.getBundle(EmfStoreDocumentEngine.class);
		java.io.File data = bundle == null || bundle.getBundleContext() == null ? null
				: bundle.getBundleContext().getDataFile("workspace");
		return data != null ? data.toPath()
				: Path.of(System.getProperty("user.home"), ".bindery", "emfstore", "workspace");
	}
}
