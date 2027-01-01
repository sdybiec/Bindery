/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.eclipse.emf.cdo.common.CDOCommonSession.Options.PassiveUpdateMode;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.util.TransportException;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.net4j.CDONet4jSessionConfiguration;
import org.eclipse.emf.cdo.net4j.CDONet4jUtil;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.net4j.Net4jUtil;
import org.eclipse.net4j.channel.ChannelException;
import org.eclipse.net4j.connector.ConnectorException;
import org.eclipse.net4j.connector.IConnector;
import org.eclipse.net4j.util.concurrent.TimeoutRuntimeException;
import org.eclipse.net4j.util.container.ContainerUtil;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.security.IPasswordCredentials;
import org.eclipse.net4j.util.security.IPasswordCredentialsProvider;
import org.eclipse.net4j.util.security.PasswordCredentials;

import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentBranches;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;

/**
 * The CDO engine (02-engines.md, CDO engine): documents are resources in CDO repositories, reached with CDO's
 * Net4j client. A document's URI is {@code cdo://<server>/<repository>/<path>} (SPI-02).
 * <p>
 * The engine keeps one session per server and repository, opened by the first document that needs it and closed
 * with the last (ON-07). Each open document has its own transaction (ON-01), and Save commits it (ON-09).
 */
public final class CdoDocumentEngine implements EDocumentEngine {

	/** The engine's short ID. */
	public static final String ID = "cdo";

	/**
	 * Connects to a CDO server. The default uses Net4j's TCP transport, with CDO's default port when the URI names
	 * none; an application can connect another way, such as over SSL, and tests reach an in-memory server.
	 */
	@FunctionalInterface
	public interface Connector {

		/**
		 * @param container the engine's Net4j container, prepared for Net4j, TCP and CDO's client
		 * @param server    the URI's authority: a host and an optional port
		 * @return an active connector to the server
		 * @throws RuntimeException if the server can't be reached (EDOC-601)
		 */
		IConnector connect(IManagedContainer container, String server);
	}

	/** How often the engine checks that each server still answers, unless {@link #setCheckInterval} says otherwise. */
	public static final Duration DEFAULT_CHECK_INTERVAL = Duration.ofSeconds(10);

	/**
	 * Net4j's TCP transport, to {@code host[:port]}, on CDO's port 2036 by default. It fails at once if the server
	 * refuses, where Net4j's {@code TCPUtil.getConnector} waits 10 seconds.
	 */
	public static final Connector TCP = CdoTcp::connect;

	/**
	 * New and Open option, a {@link Boolean}: {@code true} opens the document in offline mode, on a local copy of
	 * its repository (02-engines.md, CDO engine, Offline mode). It needs the fragment
	 * {@code com.humanfactor.emf.bindery.engine.cdo.offline}; without it, the call fails with EDOC-109. Online by
	 * default.
	 */
	public static final String OPTION_OFFLINE = "com.humanfactor.emf.bindery.engine.cdo.offline";

	/**
	 * Open option for offline mode, a {@link Boolean}: whether Open checks the repository out when there is no local
	 * copy of it. {@code true} by default; with {@code false}, Open fails with EDOC-108 instead, and
	 * {@link #checkout} checks it out.
	 */
	public static final String OPTION_CHECKOUT_ON_OPEN = "com.humanfactor.emf.bindery.engine.cdo.checkoutOnOpen";

	private final Supplier<EDocumentEngines> engines;
	private final Connector connector;
	private final Supplier<XmiUpgrading> upgrading;
	private IManagedContainer container;
	private final Map<String, Session> sessions = new HashMap<>();
	private final Map<URI, CdoDocument> openDocuments = new HashMap<>();
	private final Set<URI> repositories = new LinkedHashSet<>();
	/** The user name last used on each server (SH-07), to offer when it asks again. */
	private volatile Duration checkInterval = DEFAULT_CHECK_INTERVAL;
	private final Map<String, String> lastUsers = new ConcurrentHashMap<>();
	/** The credential provider New or Open last gave, for the namespace, whose calls take no options. */
	private EDocumentCredentialProvider lastProvider;
	private final CdoNamespace namespace = new CdoNamespace(this);
	private final CdoAdministration administration = new CdoAdministration(this);
	/** The folder for local copies (offline mode), or {@code null} for the offline fragment's data area. */
	private File offlineFolder;
	/** The offline mode, once asked for, if its fragment is installed. */
	private CdoOffline offline;

	/** Creates the engine for the shared registry, connecting over TCP; this is what the extension point does. */
	public CdoDocumentEngine() {
		this(EDocumentEngines::getDefault, TCP);
	}

	/**
	 * @param engines   the registry Save On... uses to find the target engine
	 * @param connector how to reach servers
	 */
	public CdoDocumentEngine(Supplier<EDocumentEngines> engines, Connector connector) {
		this(engines, connector, XmiUpgrading::getDefault);
	}

	/**
	 * @param engines   the registry Save On... uses to find the target engine
	 * @param connector how to reach servers
	 * @param upgrading the Cambium upgraders Open asks whether a document needs an upgrade (SPI-05); the XMI
	 *                  engine's, by default
	 */
	public CdoDocumentEngine(Supplier<EDocumentEngines> engines, Connector connector,
			Supplier<XmiUpgrading> upgrading) {
		this.engines = engines;
		this.connector = connector;
		this.upgrading = upgrading;
	}

	@Override
	public String getId() {
		return ID;
	}

	@Override
	public String getName() {
		return "CDO";
	}

	/** Accepts {@code cdo://<server>/<repository>/...} URIs (SPI-02). */
	@Override
	public boolean canHandle(URI uri) {
		return CdoAddress.parse(uri) != null;
	}

	@Override
	public EDocumentNamespace getNamespace() {
		return namespace;
	}

	/** Details and deletion of the documents in repositories, always on the server (ADM-01, ADM-02). */
	@Override
	public EDocumentAdministration getAdministration() {
		return administration;
	}

	/**
	 * Names a repository, {@code cdo://<server>/<repository>}, as a root of the namespace (SPI-01). Repositories
	 * that a document was created or opened in are roots too.
	 *
	 * @throws IllegalArgumentException if {@code uri} is not a CDO address
	 */
	public synchronized void addRepository(URI uri) {
		CdoAddress address = CdoAddress.parse(uri);
		if (address == null) {
			throw new IllegalArgumentException("Not a CDO address: " + uri);
		}
		repositories.add(address.repositoryURI());
	}

	/**
	 * Tells what a repository offers, such as history and offline work, and which settings it lacks for the rest
	 * (ON-11). It asks the server, unless a document is open there. For an offline document, too, this is the server's
	 * repository, not the local copy.
	 *
	 * @param uri     the address of the repository, or of anything in it
	 * @param options those of Open, such as {@link EDocument#OPTION_CREDENTIAL_PROVIDER}
	 * @throws EDocumentException EDOC-102 if {@code uri} is not a CDO address; EDOC-501, EDOC-601 or EDOC-603 if the
	 *                            server can't be used
	 */
	public CdoRepository getRepository(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		CdoAddress address = CdoAddress.parse(uri);
		if (address == null) {
			throw diagnostic(EDocumentError.INVALID_URI, uri).value("engine", getName()).toException();
		}
		CDONet4jSession session = session(address, options);
		try {
			return CdoRepository.of(address, session.getRepositoryInfo());
		} finally {
			release(address);
		}
	}

	/**
	 * Sets how often the engine checks that each server still answers (02-engines.md, CDO engine, Watching the
	 * connection); {@link #DEFAULT_CHECK_INTERVAL} at first. {@link Duration#ZERO} turns that off, and connecting again
	 * in the background too: then only a call that needs the server connects again.
	 */
	public synchronized void setCheckInterval(Duration interval) {
		if (interval == null || interval.isNegative()) {
			throw new IllegalArgumentException("Not an interval: " + interval);
		}
		checkInterval = interval;
		for (Session session : sessions.values()) {
			((CdoSession) session.cdo).connectionChanged();
		}
	}

	/** @return how often the engine checks that each server still answers */
	public Duration getCheckInterval() {
		return checkInterval;
	}

	synchronized List<URI> repositories() {
		return new ArrayList<>(repositories);
	}

	/**
	 * Sets the folder that holds the local copies of offline mode, one folder per server and repository
	 * (02-engines.md, CDO engine, Offline mode), for local copies opened after this call.
	 *
	 * @param folder the folder, or {@code null} for the offline fragment's data area
	 */
	public synchronized void setOfflineFolder(File folder) {
		this.offlineFolder = folder;
	}

	/** @return the folder for local copies, or {@code null} for the offline fragment's data area */
	public synchronized File getOfflineFolder() {
		return offlineFolder;
	}

	/**
	 * Checkout (OFF-01): checks {@code uri}'s repository out into a new local copy and opens the document in offline
	 * mode. A local copy already there is replaced after asking (EDOC-103), losing its saved changes; documents open
	 * on it must be closed first.
	 *
	 * @throws EDocumentException EDOC-109 if the offline fragment isn't installed or the repository isn't set up for
	 *                            offline work; EDOC-103 if replacing was cancelled; EDOC-101 if the repository has
	 *                            no document at {@code uri}; EDOC-501, EDOC-601 or EDOC-603 if the server can't be
	 *                            used
	 */
	public synchronized EDocument checkout(URI uri, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		CdoAddress address = checkAddress(uri);
		return openOffline(address, options, CdoOffline.Checkout.REPLACE, monitor);
	}

	/** @return whether {@code options} ask for offline mode ({@link #OPTION_OFFLINE}) */
	static boolean offline(Map<String, ?> options) {
		return options != null && Boolean.TRUE.equals(options.get(OPTION_OFFLINE));
	}

	/**
	 * @return the offline mode
	 * @throws EDocumentException EDOC-109 if its fragment isn't installed
	 */
	private CdoOffline offlineMode(URI uri) throws EDocumentException {
		if (offline == null) {
			try {
				offline = (CdoOffline) Class.forName(CdoOffline.SUPPORT, true, CdoDocumentEngine.class.getClassLoader())
						.getConstructor(CdoDocumentEngine.class).newInstance(this);
			} catch (ClassNotFoundException e) {
				throw offlineUnavailable(uri, address(uri), e);
			} catch (ReflectiveOperationException e) {
				Throwable cause = e instanceof InvocationTargetException i && i.getCause() != null ? i.getCause() : e;
				throw offlineUnavailable(uri, address(uri), cause);
			}
		}
		return offline;
	}

	private static CdoAddress address(URI uri) {
		return CdoAddress.parse(uri);
	}

	/** EDOC-109: the document can't be opened offline, for the reason {@code cause} gives in Details. */
	EDocumentException offlineUnavailable(URI uri, CdoAddress address, Throwable cause) {
		return diagnostic(EDocumentError.OFFLINE_UNAVAILABLE, uri)
				.value("server", address == null ? uri.authority() : address.server()).cause(cause).toException();
	}

	/** Opens the document at {@code address} in offline mode, on the local copy {@code checkout} says. */
	private EDocument openOffline(CdoAddress address, Map<String, ?> options, CdoOffline.Checkout checkout,
			Monitor monitor) throws EDocumentException {
		URI uri = address.toURI();
		checkMainBranch(address, options);
		CdoOffline.Copy copy = offlineMode(uri).acquire(address, options, checkout, offlineFolder, monitor(monitor));
		boolean readOnly = options != null && Boolean.TRUE.equals(options.get(EDocument.OPTION_READ_ONLY));
		CdoDocument document;
		try {
			document = new CdoDocument(this, address, copy, options, readOnly);
		} catch (RuntimeException e) {
			copy.release();
			throw e;
		}
		try {
			document.load(monitor(monitor));
		} catch (EDocumentException | RuntimeException e) {
			document.dispose();
			throw e;
		}
		openDocuments.put(document.getURI(), document);
		return document;
	}

	/** Offline mode works on {@code MAIN} only: {@link EDocument#OPTION_BRANCH} naming another fails with EDOC-109. */
	private void checkMainBranch(CdoAddress address, Map<String, ?> options) throws EDocumentException {
		Object path = options == null ? null : options.get(EDocument.OPTION_BRANCH);
		if (path instanceof String p && !p.isEmpty() && !EDocumentBranches.MAIN.equals(p)) {
			throw offlineUnavailable(address.toURI(), address,
					new IllegalArgumentException("Offline mode works on MAIN only, not on " + p));
		}
	}

	/**
	 * A configuration for a session on the server itself, for the offline mode's Checkout, Commit and Update: it
	 * connects through the engine's {@link Connector} and signs in through the credential provider (SH-07).
	 */
	CDONet4jSessionConfiguration remoteConfiguration(CdoAddress address, Map<String, ?> options) {
		return remoteConfiguration(container(), address, options);
	}

	/** As {@link #remoteConfiguration(CdoAddress, Map)}, in this container, which fails once the engine is disposed. */
	CDONet4jSessionConfiguration remoteConfiguration(IManagedContainer in, CdoAddress address,
			Map<String, ?> options) {
		EDocumentCredentialProvider given = EDocumentCredentialProvider.from(options);
		EDocumentCredentialProvider provider = given != null ? given : lastProvider;
		EDocumentCredentialProvider.Request request = new EDocumentCredentialProvider.Request(ID, address.server(),
				lastUser(address.server()), diagnostic(EDocumentError.SIGN_IN_NEEDED, address.toURI())
						.value("server", address.server()).build());
		Asker asker = new Asker(provider, request, () -> request);
		asker.signedIn = true; // asks each time: the provider offers a remembered password without the dialog
		IConnector net4j;
		try {
			net4j = connector.connect(in, address.server());
		} catch (TimeoutRuntimeException | ConnectorException e) {
			throw e;
		} catch (RuntimeException e) {
			// Whatever the transport says, failing to connect is failing to reach the server (EDOC-601).
			throw new ConnectorException("Can't reach " + address.server(), e);
		}
		CDONet4jSessionConfiguration configuration = CDONet4jUtil.createNet4jSessionConfiguration();
		configuration.setConnector(net4j);
		configuration.setRepositoryName(address.repository());
		configuration.setCredentialsProvider(asker);
		return configuration;
	}

	/**
	 * New (SPI-03): creates the resource in a new transaction, adds {@code root}, stores the content of its
	 * attachment values (SH-05), and commits. If a resource already exists at {@code uri}, the warning handler is
	 * asked whether to replace it (EDOC-103).
	 *
	 * @throws EDocumentException EDOC-102 if {@code uri} is not a CDO document address; EDOC-103 if replacing was
	 *                            cancelled; EDOC-404 if attachment content is not at hand; EDOC-408 if the model has
	 *                            a feature map; EDOC-501, EDOC-601 or EDOC-603 if the server can't be used; EDOC-401
	 *                            if the commit fails
	 */
	@Override
	public synchronized EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (root == null) {
			throw new IllegalArgumentException("A new document needs a root element");
		}
		CdoAddress address = checkAddress(uri);
		CdoFeatureMaps.check(this, uri, root);
		if (offline(options)) {
			return createOffline(address, root, options, monitor);
		}
		Session session = acquire(address, options);
		CdoDocument document;
		try {
			document = new CdoDocument(this, address, session.cdo, options, false, branch(session.cdo, options, uri),
					CDOBranchPoint.UNSPECIFIED_DATE);
		} catch (EDocumentException | RuntimeException e) {
			release(address);
			throw e;
		}
		try {
			if (document.exists()) {
				EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
			}
			document.create(root, monitor(monitor));
		} catch (EDocumentException | RuntimeException e) {
			document.dispose();
			release(address);
			throw e;
		}
		openDocuments.put(document.getURI(), document);
		return document;
	}

	/** New in offline mode: creates the resource in the local copy and commits it there. */
	private EDocument createOffline(CdoAddress address, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		URI uri = address.toURI();
		checkMainBranch(address, options);
		CdoOffline.Copy copy = offlineMode(uri).acquire(address, options, CdoOffline.Checkout.IF_NEEDED,
				offlineFolder, monitor(monitor));
		CdoDocument document;
		try {
			document = new CdoDocument(this, address, copy, options, false);
		} catch (RuntimeException e) {
			copy.release();
			throw e;
		}
		try {
			if (document.exists()) {
				EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
			}
			document.create(root, monitor(monitor));
		} catch (EDocumentException | RuntimeException e) {
			document.dispose();
			throw e;
		}
		openDocuments.put(document.getURI(), document);
		return document;
	}

	/**
	 * Open (SPI-03): opens a transaction, or a view with {@link EDocument#OPTION_READ_ONLY}, and loads the
	 * resource. Objects load from the server as they are reached (ON-04). If the document is already open, returns
	 * the open document (EDOC-105).
	 * <p>
	 * If the document is stored under an older version of its metamodel that a Cambium upgrader knows (SPI-05), the
	 * warning handler is asked first (EDOC-202). Cambium upgrades an XMI copy in memory, and the upgraded objects
	 * replace the old ones in the transaction: the document needs a save and reports
	 * {@link EDocument#isUpgradeNeeded()}. With {@link EDocument#OPTION_READ_ONLY}, the document is upgraded without
	 * asking and shows the upgraded copy, replacing nothing.
	 *
	 * @throws EDocumentException EDOC-101 if there is no resource at {@code uri}; EDOC-302 if it is empty;
	 *                            EDOC-202 if the upgrade was declined; EDOC-203 if Cambium failed; EDOC-204 if
	 *                            the document is newer than every version Cambium knows; EDOC-102, EDOC-501,
	 *                            EDOC-601 or EDOC-603
	 */
	@Override
	public synchronized EDocument open(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		CdoAddress address = checkAddress(uri);
		CdoDocument open = openDocuments.get(address.toURI());
		if (open != null) {
			return open;
		}
		if (offline(options)) {
			boolean checkout = options.get(OPTION_CHECKOUT_ON_OPEN) instanceof Boolean b ? b : true;
			return openOffline(address, options,
					checkout ? CdoOffline.Checkout.IF_NEEDED : CdoOffline.Checkout.NEVER, monitor);
		}
		Session session = acquire(address, options);
		boolean readOnly = options != null && Boolean.TRUE.equals(options.get(EDocument.OPTION_READ_ONLY));
		CdoDocument document;
		try {
			document = new CdoDocument(this, address, session.cdo, options, readOnly,
					branch(session.cdo, options, uri), CDOBranchPoint.UNSPECIFIED_DATE);
		} catch (EDocumentException | RuntimeException e) {
			release(address);
			throw e;
		}
		try {
			document.load(monitor(monitor));
		} catch (EDocumentException | RuntimeException e) {
			document.dispose();
			release(address);
			throw e;
		}
		openDocuments.put(document.getURI(), document);
		return document;
	}

	/**
	 * Opens the document at {@code address} read-only, as the commit at {@code time} on {@code branch} left it
	 * (ON-06). It is not one of the open documents that Open returns again: the caller closes it.
	 */
	synchronized EDocument openPast(CdoAddress address, CDOBranch branch, long time, Map<String, ?> options,
			Monitor monitor) throws EDocumentException {
		Session session = acquire(address, options);
		CdoDocument document = null;
		try {
			document = new CdoDocument(this, address, session.cdo, options, true, branch, time);
			document.load(monitor(monitor));
		} catch (EDocumentException | RuntimeException e) {
			if (document != null) {
				document.dispose();
			}
			release(address);
			throw e;
		}
		return document;
	}

	/** @return the branch {@link EDocument#OPTION_BRANCH} names, or the main branch if it names none (ON-06) */
	CDOBranch branch(CDONet4jSession session, Map<String, ?> options, URI uri) throws EDocumentException {
		Object path = options == null ? null : options.get(EDocument.OPTION_BRANCH);
		return branch(session, path instanceof String p && !p.isEmpty() ? p : EDocumentBranches.MAIN, uri);
	}

	/** @return the branch at {@code path} (ON-06) */
	CDOBranch branch(CDONet4jSession session, String path, URI uri) throws EDocumentException {
		CDOBranch branch;
		try {
			branch = path == null ? null : session.getBranchManager().getBranch(path);
		} catch (RuntimeException e) {
			branch = null;
		}
		if (branch == null) {
			throw diagnostic(EDocumentError.BRANCH_NOT_FOUND, uri).value("branch", String.valueOf(path))
					.toException();
		}
		return branch;
	}

	/** Closes every session this engine opened. Open documents can no longer be used. */
	public synchronized void dispose() {
		for (CdoDocument document : new ArrayList<>(openDocuments.values())) {
			document.dispose();
		}
		openDocuments.clear();
		if (offline != null) {
			offline.dispose();
			offline = null;
		}
		for (Session session : sessions.values()) {
			LifecycleUtil.deactivate(session.cdo);
		}
		sessions.clear();
		if (container != null) {
			LifecycleUtil.deactivate(container);
			container = null;
		}
	}

	// --- For documents and the namespace ---

	EDocumentEngines getEngines() {
		return engines.get();
	}

	XmiUpgrading upgrading() {
		return upgrading.get();
	}

	synchronized boolean isOpen(URI uri) {
		return openDocuments.containsKey(uri);
	}

	synchronized void moved(URI from, URI to, CdoDocument document) {
		openDocuments.remove(from, document);
		openDocuments.put(to, document);
	}

	synchronized void closed(CdoDocument document, CdoAddress address) {
		openDocuments.remove(document.getURI(), document);
		if (!document.isOffline()) { // an offline document gives its local copy back itself
			release(address);
		}
	}

	CdoAddress checkAddress(URI uri) throws EDocumentException {
		CdoAddress address = CdoAddress.parse(uri);
		if (address == null || address.isRepository()) {
			throw diagnostic(EDocumentError.INVALID_URI, uri).value("engine", getName()).toException();
		}
		return address;
	}

	EDocumentDiagnostic.Builder diagnostic(EDocumentError error, URI uri) {
		return EDocumentDiagnostic.of(error).document(uri, getDisplayName(uri)).engine(ID);
	}

	/** One session per server and repository, counted by its users: open documents and namespace calls. */
	private static final class Session {
		final CDONet4jSession cdo;
		int users;

		Session(CDONet4jSession cdo) {
			this.cdo = cdo;
		}
	}

	/** @return the session for {@code address}, opening it if needed; {@link #release} it when done */
	synchronized CDONet4jSession session(CdoAddress address, Map<String, ?> options) throws EDocumentException {
		return acquire(address, options).cdo;
	}

	private Session acquire(CdoAddress address, Map<String, ?> options) throws EDocumentException {
		EDocumentCredentialProvider provider = EDocumentCredentialProvider.from(options);
		if (provider != null) {
			lastProvider = provider;
		}
		Session session = sessions.get(address.sessionKey());
		if (session == null || session.cdo.isClosed()) {
			session = new Session(openSession(address, provider != null ? provider : lastProvider));
			sessions.put(address.sessionKey(), session);
			repositories.add(address.repositoryURI());
		}
		session.users++;
		return session;
	}

	synchronized void release(CdoAddress address) {
		Session session = sessions.get(address.sessionKey());
		if (session != null && --session.users <= 0) {
			sessions.remove(address.sessionKey());
			LifecycleUtil.deactivate(session.cdo);
		}
	}

	/**
	 * Opens a session, asking the credential provider when the server asks for a sign-in (SH-07, ON-08). A
	 * refused password is reported to the provider, which is asked again, up to three times.
	 */
	private CDONet4jSession openSession(CdoAddress address, EDocumentCredentialProvider provider)
			throws EDocumentException {
		URI uri = address.toURI();
		// Not fetched when connecting again: another thread may hold the engine while it waits for that.
		IManagedContainer net4jContainer = container();
		IConnector net4j;
		try {
			net4j = connector.connect(net4jContainer, address.server());
		} catch (RuntimeException e) {
			// Whatever the transport says, failing to connect is failing to reach the server, unless it timed out.
			EDocumentException failure = failure(e, uri, address.server());
			throw failure.getError() == EDocumentError.TIMED_OUT ? failure
					: diagnostic(EDocumentError.SERVER_UNREACHABLE, uri).value("server", address.server()).cause(e)
							.toException();
		}
		EDocumentDiagnostic reason = diagnostic(EDocumentError.SIGN_IN_NEEDED, uri).value("server", address.server())
				.build();
		for (int attempt = 1;; attempt++) {
			EDocumentCredentialProvider.Request request = new EDocumentCredentialProvider.Request(ID, address.server(),
					lastUser(address.server()), reason);
			Asker asker = new Asker(provider, request, () -> new EDocumentCredentialProvider.Request(ID,
					address.server(), lastUser(address.server()), reason));
			// The session outlives a dropped connection and connects again when next needed (EDOC-602).
			CDONet4jSessionConfiguration configuration = CdoSession
					.configuration(net4jContainer, () -> connector.connect(net4jContainer, address.server()), asker);
			configuration.setConnector(net4j);
			configuration.setRepositoryName(address.repository());
			configuration.setCredentialsProvider(asker);
			try {
				CDONet4jSession session = configuration.openNet4jSession();
				session.options().setPassiveUpdateEnabled(true); // ON-03
				// ON-03: changes, not only invalidations, so adapters hear each feature another user changed
				session.options().setPassiveUpdateMode(PassiveUpdateMode.CHANGES);
				// Attachment values convert with Bindery's factory (02-engines.md, The Bindery types package).
				session.getPackageRegistry().putEPackage(BinderyTypes.eINSTANCE);
				if (asker.given != null) {
					rememberUser(address.server(), asker.given.getUserName());
					provider.accepted(request, asker.given);
					asker.keep(asker.given);
				}
				asker.keeps = true;
				asker.signedIn = true;
				((CdoSession) session).keep(() -> checkInterval);
				return session;
			} catch (RuntimeException e) {
				if (asker.given != null && isSignInFailure(e)) {
					provider.rejected(request, asker.given);
					if (attempt < 3) {
						continue;
					}
				}
				if (asker.asked || isSignInFailure(e)) {
					throw new EDocumentException(reason);
				}
				throw failure(e, uri, address.server());
			} finally {
				if (asker.given != null) {
					asker.given.clear();
				}
			}
		}
	}

	private String lastUser(String server) {
		return lastUsers.get(server);
	}

	private void rememberUser(String server, String user) {
		lastUsers.put(server, user);
	}

	/** Answers CDO's sign-in challenge with the credential provider (SH-07). */
	private static final class Asker implements IPasswordCredentialsProvider, CdoSession.SignIn {
		private final EDocumentCredentialProvider provider;
		private final EDocumentCredentialProvider.Request request;
		/** The request for signing in again after the connection dropped (EDOC-602), with the last user name. */
		private final Supplier<EDocumentCredentialProvider.Request> again;
		volatile boolean asked;
		volatile EDocumentCredentialProvider.Credentials given;
		/** The session is open: CDO asks again only to reconnect. */
		volatile boolean signedIn;
		/** Whether to keep the credentials to reconnect with. */
		volatile boolean keeps;
		/** What opened the session, kept in memory only, to reconnect without asking the user (SH-07, EDOC-602). */
		private EDocumentCredentialProvider.Credentials kept;

		Asker(EDocumentCredentialProvider provider, EDocumentCredentialProvider.Request request,
				Supplier<EDocumentCredentialProvider.Request> again) {
			this.provider = provider;
			this.request = request;
			this.again = again;
		}

		synchronized void keep(EDocumentCredentialProvider.Credentials credentials) {
			kept = new EDocumentCredentialProvider.Credentials(credentials.getUserName(), credentials.getSecret());
		}

		/** Whether the session connects again by itself, when the user must not be asked. */
		private volatile boolean quiet;

		@Override
		public void quietly(boolean quietly) {
			quiet = quietly;
		}

		/** The server refused what was kept, so the next reconnect asks. */
		@Override
		public synchronized void refused() {
			if (kept != null) {
				kept.clear();
				kept = null;
			}
		}

		private synchronized IPasswordCredentials kept() {
			return kept == null ? null : new PasswordCredentials(kept.getUserName(), kept.getSecret().clone());
		}

		@Override
		public boolean isInteractive() {
			return true;
		}

		@Override
		public IPasswordCredentials getCredentials() {
			if (signedIn) {
				IPasswordCredentials same = kept();
				if (same != null) {
					return same;
				}
				if (quiet) {
					return null; // the next call that needs the server asks
				}
				// The kept password was refused, or this is an offline copy's session, whose password CDO keeps.
				EDocumentCredentialProvider.Credentials answer = provider == null ? null : provider.ask(again.get());
				if (answer == null) {
					return null;
				}
				try {
					if (keeps) {
						keep(answer);
					}
					return new PasswordCredentials(answer.getUserName(), answer.getSecret().clone());
				} finally {
					answer.clear();
				}
			}
			asked = true;
			given = provider == null ? null : provider.ask(request);
			if (given == null) {
				return null;
			}
			// CDO keeps and clears its own copy; ours is cleared once the session is open or refused.
			return new PasswordCredentials(given.getUserName(), given.getSecret().clone());
		}
	}

	static boolean isSignInFailure(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof SecurityException || t instanceof org.eclipse.net4j.util.security.NotAuthenticatedException
					|| t instanceof org.eclipse.emf.cdo.common.util.NotAuthenticatedException) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Maps a failure to reach or use a server: a lost connection that could not be made again (EDOC-602), a refused
	 * sign-in (EDOC-501), a server that doesn't answer (EDOC-603), one that can't be reached (EDOC-601), or, failing
	 * those, a document that could not be read (EDOC-301).
	 */
	EDocumentException failure(Throwable e, URI uri, String server) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof CdoSession.ConnectionLostException) {
				return diagnostic(EDocumentError.CONNECTION_LOST, uri).value("server", server).cause(e).toException();
			}
			if (isSignInFailure(t)) {
				return diagnostic(EDocumentError.SIGN_IN_NEEDED, uri).value("server", server).cause(e).toException();
			}
			if (t instanceof TimeoutRuntimeException || t instanceof org.eclipse.net4j.util.io.IOTimeoutException) {
				return diagnostic(EDocumentError.TIMED_OUT, uri).value("server", server).value("seconds", 30).cause(e)
						.toException();
			}
			if (t instanceof ConnectorException || t instanceof ChannelException || t instanceof TransportException
					|| t instanceof java.net.ConnectException) {
				return diagnostic(EDocumentError.SERVER_UNREACHABLE, uri).value("server", server).cause(e).toException();
			}
		}
		String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		return diagnostic(EDocumentError.UNREADABLE, uri).value("detail", detail).cause(e).toException();
	}

	synchronized IManagedContainer container() {
		if (container == null) {
			container = ContainerUtil.createContainer();
			Net4jUtil.prepareContainer(container);
			CdoTcp.prepareContainer(container);
			CDONet4jUtil.prepareContainer(container);
			LifecycleUtil.activate(container);
		}
		return container;
	}

	static Monitor monitor(Monitor monitor) {
		return monitor != null ? monitor : new BasicMonitor();
	}
}
