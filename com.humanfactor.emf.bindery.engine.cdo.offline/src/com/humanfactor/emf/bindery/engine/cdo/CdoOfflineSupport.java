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
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.CDOCommonSession.Options.PassiveUpdateMode;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.commit.CDOChangeSet;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.model.CDOPackageRegistry;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOContainerFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.net4j.CDONet4jSessionConfiguration;
import org.eclipse.emf.cdo.server.IStore;
import org.eclipse.emf.cdo.server.IStoreAccessor;
import org.eclipse.emf.cdo.server.StoreThreadLocal;
import org.eclipse.emf.cdo.server.db.CDODBUtil;
import org.eclipse.emf.cdo.server.db.mapping.IMappingStrategy;
import org.eclipse.emf.cdo.session.CDOSessionConfiguration;
import org.eclipse.emf.cdo.session.CDOSessionInvalidationEvent;
import org.eclipse.emf.cdo.spi.common.branch.CDOBranchUtil;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.SyntheticCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.workspace.InternalCDOWorkspace;
import org.eclipse.emf.cdo.transaction.CDOCommitContext;
import org.eclipse.emf.cdo.transaction.CDOMerger;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.transaction.CDOTransactionHandler3;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitConflictException;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.cdo.util.ObjectNotFoundException;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.cdo.workspace.CDOWorkspace;
import org.eclipse.emf.cdo.workspace.CDOWorkspaceConfiguration;
import org.eclipse.emf.cdo.workspace.CDOWorkspaceUtil;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger;
import org.eclipse.emf.spi.cdo.InternalCDOSession;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.ChangeSetOutdatedException;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.net4j.db.DBUtil;
import org.eclipse.net4j.db.h2.H2Adapter;
import org.eclipse.net4j.util.container.ContainerEventAdapter;
import org.eclipse.net4j.util.container.IContainer;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.security.IPasswordCredentials;
import org.eclipse.net4j.util.security.IPasswordCredentialsProvider;
import org.eclipse.net4j.util.security.PasswordCredentials;
import org.h2.jdbcx.JdbcDataSource;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;

/**
 * The CDO engine's offline mode (02-engines.md, CDO engine, Offline mode), on CDO's workspaces: one local copy per
 * server and repository, a CDO repository on the user's machine in an H2 database, checked out from the
 * repository's {@code MAIN} branch. The engine loads this class by name when a document is opened offline.
 */
final class CdoOfflineSupport implements CdoOffline {

	/** The file a finished checkout leaves in a local copy's folder, so a cut-off checkout is never resumed. */
	private static final String CHECKED_OUT = "checked-out";

	private final CdoDocumentEngine engine;
	private final Map<String, LocalCopy> copies = new HashMap<>();

	/** Made by the engine, by name, when offline mode is first asked for. */
	public CdoOfflineSupport(CdoDocumentEngine engine) {
		this.engine = engine;
	}

	@Override
	public synchronized Copy acquire(CdoAddress address, Map<String, ?> options, Checkout checkout, File root,
			Monitor monitor) throws EDocumentException {
		String key = address.server() + "/" + address.repository();
		LocalCopy open = copies.get(key);
		if (open != null) {
			if (checkout == Checkout.REPLACE) {
				throw new IllegalStateException("Close the documents open on the local copy of "
						+ address.repository() + " before checking it out again");
			}
			open.users++;
			return open;
		}
		File folder = new File(new File(root != null ? root : defaultRoot(), encode(address.server())),
				encode(address.repository()));
		org.eclipse.emf.common.util.URI repository = repositoryUri(address);
		boolean exists = new File(folder, CHECKED_OUT).isFile();
		if (exists && checkout == Checkout.REPLACE) {
			EDocumentWarningHandler.confirm(options,
					engine.diagnostic(EDocumentError.ALREADY_EXISTS, repository).build());
		}
		if (!exists && checkout == Checkout.NEVER) {
			throw engine.diagnostic(EDocumentError.NO_LOCAL_COPY, address.toURI()).value("server", address.server())
					.toException();
		}
		LocalCopy copy = new LocalCopy(address, options, folder);
		if (exists && checkout != Checkout.REPLACE) {
			copy.resume();
		} else {
			copy.checkout(monitor);
		}
		copies.put(key, copy);
		copy.startWatching();
		return copy;
	}

	@Override
	public synchronized void dispose() {
		for (LocalCopy copy : new ArrayList<>(copies.values())) {
			copy.close();
		}
		copies.clear();
	}

	private synchronized void closed(LocalCopy copy) {
		copies.values().remove(copy);
	}

	/** @return the folder for local copies when the application chose none: in the CDO engine's data area */
	private static File defaultRoot() {
		Bundle bundle = FrameworkUtil.getBundle(CdoOfflineSupport.class);
		File data = bundle == null ? null : bundle.getDataFile("offline");
		return data != null ? data
				: new File(new File(System.getProperty("user.home"), ".bindery"), "cdo-offline");
	}

	private static String encode(String segment) {
		return URLEncoder.encode(segment, StandardCharsets.UTF_8);
	}

	private static org.eclipse.emf.common.util.URI repositoryUri(CdoAddress address) {
		return new CdoAddress(address.server(), address.repository(), List.of()).toURI();
	}

	private static void deleteFolder(File folder) {
		if (!folder.exists()) {
			return;
		}
		try (Stream<Path> paths = Files.walk(folder.toPath())) {
			paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
		} catch (IOException e) {
			// What is left is overwritten by the checkout.
		}
	}

	private static boolean cause(Throwable e, Class<? extends Throwable> type) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (type.isInstance(t)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Remembers, in memory only, the password the user gave for a local copy's server, so Commit, Update, Sync and
	 * the watch don't ask again while the copy is open (SH-07). The provider is asked only while an action the user
	 * started reaches the server, which {@link #asking} counts: CDO asks for the password on its own thread, so the
	 * count can't be per thread. The watch never asks.
	 */
	private static final class Credentials implements IPasswordCredentialsProvider {
		private final java.util.concurrent.atomic.AtomicInteger asking = new java.util.concurrent.atomic.AtomicInteger();
		private volatile IPasswordCredentialsProvider provider;
		private volatile PasswordCredentials given;

		@Override
		public boolean isInteractive() {
			return asking.get() > 0;
		}

		@Override
		public IPasswordCredentials getCredentials() {
			PasswordCredentials known = given;
			if (known != null) {
				return new PasswordCredentials(known.getUserID(), known.getPassword().clone());
			}
			if (asking.get() <= 0 || provider == null) {
				return null;
			}
			IPasswordCredentials answer = provider.getCredentials();
			if (answer != null) {
				given = new PasswordCredentials(answer.getUserID(), answer.getPassword().clone());
			}
			return answer;
		}

		/** The server refused the password: ask again next time. */
		void refused() {
			PasswordCredentials known = given;
			given = null;
			if (known != null) {
				java.util.Arrays.fill(known.getPassword(), '\0');
			}
		}
	}

	/** A local copy of one repository's {@code MAIN} branch. */
	private final class LocalCopy implements Copy {
		final CdoAddress address;
		final Map<String, ?> options;
		final File folder;
		final Credentials credentials = new Credentials();
		CDOWorkspace workspace;
		int users = 1;
		final List<OfflineDocument> documents = new CopyOnWriteArrayList<>();
		/** The newest commit on the server's {@code MAIN} that the watch has heard of, or 0. */
		volatile long serverHead;
		private volatile CDONet4jSession watch;
		private volatile Thread watcher;
		private volatile boolean closed;
		/** Whether the workspace's next session on the server is a Commit's. */
		private boolean committing;
		/** Runs an Update, whose changes go into the next transaction that its thread opens on the local session. */
		private volatile Updating updating;
		/** Why {@link #letGo} closed the transaction of the Update or Commit that is under way, or null. */
		private RuntimeException stopped;

		LocalCopy(CdoAddress address, Map<String, ?> options, File folder) {
			this.address = address;
			this.options = options;
			this.folder = folder;
		}

		private CDOWorkspaceConfiguration configuration() {
			folder.mkdirs();
			JdbcDataSource dataSource = new JdbcDataSource();
			dataSource.setURL("jdbc:h2:" + new File(folder, "local").getAbsolutePath());
			// Audits: reverting and merging read the local repository's earlier revisions.
			IMappingStrategy strategy = CDODBUtil.createHorizontalMappingStrategy(true, false);
			IStore store = CDODBUtil.createStore(strategy, new H2Adapter(),
					DBUtil.createConnectionProvider(dataSource));
			CDOWorkspaceConfiguration configuration = CDOWorkspaceUtil.createWorkspaceConfiguration();
			configuration.setStore(store);
			configuration.setBase(CDOWorkspaceUtil.createFolderWorkspaceBase(new File(folder, "base")));
			configuration.setRemote(this::workspaceRemote);
			configuration.setBranchPath(CDOBranch.MAIN_BRANCH_NAME);
			return configuration;
		}

		/** A configuration for a session on the server, signing in through {@link #credentials}. */
		CDONet4jSessionConfiguration remote() {
			return remote(engine.container());
		}

		private CDONet4jSessionConfiguration remote(IManagedContainer container) {
			CDONet4jSessionConfiguration configuration = engine.remoteConfiguration(container, address, options);
			credentials.provider = configuration.getCredentialsProvider() instanceof IPasswordCredentialsProvider p
					? p
					: null;
			configuration.setCredentialsProvider(credentials);
			return configuration;
		}

		/**
		 * The workspace's configuration for a session on the server. While a Commit runs, its transaction stops the
		 * check-in if another user's commit landed between the local copy's last Update and this one
		 * ({@link OthersCommittedFirst}).
		 */
		private CDONet4jSessionConfiguration workspaceRemote() {
			CDONet4jSessionConfiguration configuration = remote();
			if (committing) {
				long taken = workspace.getTimeStamp();
				configuration.addListener(event -> {
					if (event instanceof CDOSessionConfiguration.SessionOpenedEvent opened) {
						opened.getOpenedSession().addListener(new ContainerEventAdapter<CDOView>() {
							@Override
							protected void onAdded(IContainer<CDOView> session, CDOView view) {
								if (view instanceof CDOTransaction transaction) {
									transaction.addTransactionHandler(new OthersFirst(taken));
									letGo((InternalCDOTransaction) transaction, workspace::getLocalChanges);
								}
							}
						});
					}
				});
			}
			Updating update = updating;
			if (update != null) {
				configuration.setPassiveUpdateEnabled(false); // the newest commit stays the one the Update takes
				configuration.addListener(event -> {
					if (event instanceof CDOSessionConfiguration.SessionOpenedEvent opened) {
						update.server = (InternalCDOSession) opened.getOpenedSession();
					}
				});
			}
			return configuration;
		}

		/**
		 * Runs {@link CdoMoves} in a listener, whose exceptions Net4j only logs: if it fails, closes the transaction,
		 * so that CDO can't apply the changes to it and lose what the moved elements contain.
		 */
		private void letGo(InternalCDOTransaction transaction, Supplier<CDOChangeSetData> changes) {
			try {
				CdoMoves.letGo(transaction, changes.get());
			} catch (RuntimeException e) {
				stopped = e;
				transaction.close();
			}
		}

		/** Runs an Update or Commit of the workspace; if {@link #letGo} stopped it, fails with the reason for that. */
		private <T> T applying(Supplier<T> work) {
			stopped = null;
			try {
				return work.get();
			} catch (RuntimeException e) {
				throw stopped != null ? stopped : e;
			}
		}

		void resume() throws EDocumentException {
			try {
				workspace = configuration().open();
			} catch (RuntimeException e) {
				throw engine.failure(e, address.toURI(), address.server());
			}
			prepare();
		}

		/**
		 * Checks the repository out, first making sure it is set up for offline work: object IDs made by the
		 * client, and audits and branches kept (EDOC-109).
		 */
		void checkout(Monitor monitor) throws EDocumentException {
			monitor.beginTask("Checking out " + address.repository(), 1);
			try {
				onServer(() -> {
					CDONet4jSession session = remote().openNet4jSession();
					try {
						CdoRepository repository = CdoRepository.of(address, session.getRepositoryInfo());
						if (!repository.offers(CdoRepository.Offer.OFFLINE)) {
							throw new NotSetUp(repository);
						}
					} finally {
						LifecycleUtil.deactivate(session);
					}
					return null;
				});
				deleteFolder(folder);
				try {
					workspace = asking(() -> configuration().checkout());
				} catch (RuntimeException e) {
					deleteFolder(folder);
					throw engine.failure(e, address.toURI(), address.server());
				}
				try {
					Files.writeString(new File(folder, CHECKED_OUT).toPath(), "MAIN");
				} catch (IOException e) {
					// The copy works; the next Open checks it out again.
				}
				prepare();
			} finally {
				monitor.done();
			}
		}

		/**
		 * The local session gives each element's changes to its adapters, as online (ON-03), and knows the Bindery
		 * types package (02-engines.md, The Bindery types package).
		 */
		private void prepare() {
			CDONet4jSession local = session();
			local.options().setPassiveUpdateEnabled(true);
			local.options().setPassiveUpdateMode(PassiveUpdateMode.CHANGES);
			CDOPackageRegistry packages = local.getPackageRegistry();
			packages.putEPackage(BinderyTypes.eINSTANCE);
			// CDO's workspace opens the transaction and applies the merged changes to it right after.
			local.addListener(new ContainerEventAdapter<CDOView>() {
				@Override
				protected void onAdded(IContainer<CDOView> session, CDOView view) {
					Updating update = updating;
					if (update != null && update.thread == Thread.currentThread()
							&& view instanceof InternalCDOTransaction transaction) {
						letGo(transaction, update::changes);
					}
				}
			});
		}

		CDOTransaction update(Merger merger) throws EDocumentException {
			updating = new Updating(this, merger);
			try {
				return onServer(() -> applying(() -> workspace.update(merger)));
			} finally {
				updating = null;
			}
		}

		@Override
		public CDONet4jSession session() {
			return (CDONet4jSession) ((InternalCDOWorkspace) workspace)
					.getLocalSession();
		}

		@Override
		public CDOView open(ResourceSet resourceSet, boolean readOnly) {
			return readOnly ? workspace.openView(resourceSet) : workspace.openTransaction(resourceSet);
		}

		@Override
		public Document attach(CdoDocument document) {
			OfflineDocument offline = new OfflineDocument(this, document);
			documents.add(offline);
			return offline;
		}

		@Override
		public void release() {
			synchronized (CdoOfflineSupport.this) {
				if (--users > 0) {
					return;
				}
			}
			close();
		}

		void close() {
			closed = true;
			closed(this);
			Thread watching = watcher;
			if (watching != null) {
				end(watching);
			}
			CDONet4jSession session = watch;
			watch = null;
			if (session != null) {
				LifecycleUtil.deactivate(session);
			}
			if (workspace != null) {
				workspace.close();
			}
			credentials.refused();
		}

		/**
		 * Ends the watch's wait for an answer, or else closing the engine's connection waits for it too, up to 10
		 * seconds. Net4j loses an interrupt that comes before it waits, so this tries until the watch ends, on a thread
		 * of its own.
		 */
		private static void end(Thread watching) {
			Thread ending = new Thread(() -> {
				try {
					for (int i = 0; i < 200 && watching.isAlive(); i++) {
						watching.interrupt();
						watching.join(50);
					}
				} catch (InterruptedException e) {
					// Nobody interrupts this thread.
				}
			}, "Bindery CDO offline watch ends");
			ending.setDaemon(true);
			ending.start();
		}

		boolean isOutOfDate() {
			return serverHead > workspace.getTimeStamp();
		}

		/**
		 * Watches the server for commits on {@code MAIN} the local copy hasn't taken (02-engines.md, CDO engine,
		 * Offline mode, Out of date), on a background thread, best effort: it signs in only with a password already
		 * given, so an unreachable server, or one that needs a sign-in not yet given, means no overlay.
		 */
		void startWatching() {
			if (watch != null || closed) {
				return;
			}
			IManagedContainer container = engine.container(); // one made later would outlive the engine
			Thread thread = new Thread(() -> watch(container), "Bindery CDO offline watch: " + address.repository());
			thread.setDaemon(true);
			watcher = thread;
			thread.start();
		}

		private void watch(IManagedContainer container) {
			try {
				startSession(container);
			} finally {
				watcher = null;
			}
		}

		private void startSession(IManagedContainer container) {
			if (closed) {
				return;
			}
			CDONet4jSession session;
			try {
				session = remote(container).openNet4jSession();
			} catch (RuntimeException e) {
				return;
			}
			synchronized (this) {
				if (closed || watch != null) {
					LifecycleUtil.deactivate(session);
					return;
				}
				watch = session;
			}
			IListener listener = event -> {
				if (event instanceof CDOSessionInvalidationEvent commit && commit.getLocalTransaction() == null
						&& commit.getBranch() != null && commit.getBranch().isMainBranch()) {
					heard(commit.getTimeStamp());
				}
			};
			session.addListener(listener);
			try {
				heard(session.getCommitInfoManager()
						.getLastCommitOfBranch(session.getBranchManager().getMainBranch(), true));
			} catch (RuntimeException e) {
				// Commits heard from now on still count.
			}
		}

		/** The server has a commit on {@code MAIN} at {@code time}; tells the documents if the copy fell behind. */
		void heard(long time) {
			boolean was = isOutOfDate();
			if (time > serverHead) {
				serverHead = time;
			}
			if (!was && isOutOfDate()) {
				for (OfflineDocument document : documents) {
					document.document.fire(l -> l.serverChanged(document.document));
				}
			}
		}

		/** Asks the server for its newest commit on {@code MAIN}, for Commit's check (EDOC-703). */
		long serverHead() throws EDocumentException {
			return onServer(() -> {
				CDONet4jSession session = remote().openNet4jSession();
				try {
					return session.getCommitInfoManager()
							.getLastCommitOfBranch(session.getBranchManager().getMainBranch(), true);
				} finally {
					LifecycleUtil.deactivate(session);
				}
			});
		}

		/**
		 * Runs {@code action}, which reaches the server, on this thread, which may ask for a sign-in, and maps its
		 * failures: EDOC-109 for a repository not set up, and EDOC-501, EDOC-601, EDOC-603 as the engine does.
		 */
		<T> T onServer(Action<T> action) throws EDocumentException {
			try {
				return asking(action);
			} catch (NotSetUp e) {
				throw engine.offlineUnavailable(address.toURI(), address, e);
			} catch (RuntimeException e) {
				EDocumentException failure = engine.failure(e, address.toURI(), address.server());
				if (failure.getError() == EDocumentError.SIGN_IN_NEEDED) {
					credentials.refused();
				}
				throw failure;
			}
		}

		<T> T asking(Action<T> action) {
			credentials.asking.incrementAndGet();
			try {
				return action.run();
			} finally {
				credentials.asking.decrementAndGet();
			}
		}
	}

	@FunctionalInterface
	private interface Action<T> {
		T run();
	}

	/** The repository doesn't make object IDs on the client, or doesn't keep audits and branches (EDOC-109). */
	private static final class NotSetUp extends RuntimeException {
		private static final long serialVersionUID = 1L;

		NotSetUp(CdoRepository repository) {
			super("To be used offline, the repository " + repository.uri() + " must have " + repository
					.getMissingSettings(CdoRepository.Offer.OFFLINE).entrySet().stream()
					.map(setting -> setting.getKey() + " set to " + setting.getValue()).collect(Collectors.joining(", ")));
		}
	}

	/** One offline document's actions beyond NOSSC (OFF-01), and its state against the server (SH-08, SH-09). */
	private final class OfflineDocument implements Document {
		final LocalCopy copy;
		final CdoDocument document;
		final Conflicts conflicts = new Conflicts(this);

		OfflineDocument(LocalCopy copy, CdoDocument document) {
			this.copy = copy;
			this.document = document;
		}

		private org.eclipse.emf.common.util.URI uri() {
			return document.getURI();
		}

		private void saveFirst(Map<String, ?> options, Monitor monitor) throws EDocumentException {
			if (document.isSaveNeeded()) {
				document.save(options, monitor);
			}
		}

		@Override
		public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
			saveFirst(options, monitor);
			if (!copy.workspace.isDirty()) {
				return;
			}
			if (copy.serverHead() > copy.workspace.getTimeStamp()) {
				throw engine.diagnostic(EDocumentError.OUT_OF_DATE, uri()).toException();
			}
			document.checkKeys();
			Object comment = options == null ? null : options.get(EDocument.OPTION_COMMIT_COMMENT);
			boolean othersFirst = false;
			copy.committing = true;
			try {
				copy.onServer(() -> {
					return copy.applying(() -> {
						try {
							return copy.workspace
									.checkin(comment instanceof String text && !text.isEmpty() ? text : null);
						} catch (CommitException e) {
							throw new CheckinFailed(e);
						}
					});
				});
			} catch (EDocumentException e) {
				othersFirst = cause(e, OthersCommittedFirst.class);
				if (!othersFirst) {
					throw commitFailure(e);
				}
			} finally {
				copy.committing = false;
			}
			for (OfflineDocument each : copy.documents) {
				each.conflicts.clear();
				each.document.forgetKeys();
			}
			try {
				if (othersFirst) {
					// The server has these changes, and the local copy neither knows that nor has the other commit.
					// As after a lost answer, merging the server's commits settles both.
					takeCommits(monitor);
				}
			} finally {
				for (OfflineDocument each : copy.documents) {
					each.document.fire(l -> l.committed(each.document));
				}
			}
		}

		private EDocumentException commitFailure(EDocumentException e) {
			if (cause(e, ChangeSetOutdatedException.class) || cause(e, CommitConflictException.class)) {
				return engine.diagnostic(EDocumentError.OUT_OF_DATE, uri()).cause(e).toException();
			}
			OptionalInt refused = CdoKeys.refused(e);
			if (refused.isPresent()) {
				return document.keysRefused(refused.getAsInt(), e);
			}
			if (e.getError() == EDocumentError.UNREADABLE) { // the server refused the commit: nothing was sent
				try {
					if (copy.serverHead() > copy.workspace.getTimeStamp()) {
						// Another user's commit is in the way, such as the deletion of an element changed here.
						return engine.diagnostic(EDocumentError.OUT_OF_DATE, uri()).cause(e).toException();
					}
				} catch (EDocumentException unreachable) {
					// The refusal is the news.
				}
				String detail = e.getCause() == null || e.getCause().getMessage() == null ? "the server refused it"
						: e.getCause().getMessage();
				return engine.diagnostic(EDocumentError.SAVE_FAILED, uri()).value("detail", detail).cause(e)
						.toException();
			}
			return e;
		}

		@Override
		public void update(Map<String, ?> options, Monitor monitor) throws EDocumentException {
			saveFirst(options, monitor);
			takeCommits(monitor);
		}

		private void takeCommits(Monitor monitor) throws EDocumentException {
			long before = copy.workspace.getTimeStamp();
			merge(null, monitor);
			if (copy.workspace.getTimeStamp() != before) {
				document.checkMergedKeys();
			}
		}

		/** Looks in every document of the local copy that has changes, because Commit sends them all. */
		@Override
		public List<CdoKeys.Found> findKeys(CdoKeys keys) {
			CDOView view = document.view();
			Set<Resource> documents = new LinkedHashSet<>();
			if (document.getRoot() != null) { // null if an Update brought in its deletion (SPI-11)
				documents.add(document.getRoot().eResource());
			}
			documents.addAll(changedResources());
			Set<EObject> all = new LinkedHashSet<>();
			for (Resource each : documents) {
				EcoreUtil.getAllContents(each.getContents()).forEachRemaining(element -> all.add((EObject) element));
			}
			return keys.find(view, all, all, this::committed);
		}

		@Override
		public Set<CDOResource> changedResources() {
			Set<CDOResource> resources = new LinkedHashSet<>();
			CDOChangeSetData changes = copy.workspace.getLocalChanges();
			for (List<? extends CDOIDAndVersion> changed : List.of(changes.getNewObjects(), changes.getChangedObjects())) {
				for (CDOIDAndVersion each : changed) {
					if (object(document.view(), each.getID()) instanceof CDOObject object
							&& !(object instanceof CDOResourceNode) && object.cdoResource() != null) {
						resources.add(object.cdoResource());
					}
				}
			}
			return resources;
		}

		private static CDOObject object(CDOView view, CDOID id) {
			try {
				return view.getObject(id);
			} catch (ObjectNotFoundException e) {
				return null; // deleted here, and not saved yet
			}
		}

		/** @return the element's revision as the server had it when the local copy last took its commits, or null */
		private CDORevision committed(CDOObject object) {
			return switch (copy.workspace.getState(object)) {
			case NEW -> null;
			case DIRTY -> copy.workspace.getBase().getRevision(object.cdoID());
			default -> document.committed(object);
			};
		}

		/**
		 * Merges the server's newer commits into the local copy with CDO's per-feature merger, resolving the
		 * elements {@code choices} names (SH-09); with {@code null}, conflicts fail with EDOC-702 and are listed.
		 */
		void merge(Map<CDOID, EDocumentConflict.Resolution> choices, Monitor monitor) throws EDocumentException {
			Merger merger = new Merger(copy.workspace, choices);
			CDOTransaction merged;
			try {
				merged = copy.update(merger);
			} catch (EDocumentException e) {
				if (cause(e, CDOMerger.ConflictException.class)) {
					conflicts.found(merger.getConflicts());
					int count = conflicts.getConflicts().size();
					throw engine.diagnostic(EDocumentError.MERGE_NEEDED, uri()).value("count", count).cause(e)
							.toException();
				}
				throw e;
			}
			try {
				continueVersions((InternalCDOTransaction) merged, merger.restored);
				CDOCommitInfo info = merged.commit();
				if (info != null) {
					for (OfflineDocument each : copy.documents) {
						each.document.view().waitForUpdate(info.getTimeStamp(), 5000);
					}
				}
			} catch (CommitException e) {
				throw engine.failure(e, uri(), copy.address.server());
			} finally {
				merged.close();
			}
			for (OfflineDocument each : copy.documents) {
				each.conflicts.clear();
			}
			if (copy.serverHead < copy.workspace.getTimeStamp()) {
				copy.serverHead = copy.workspace.getTimeStamp();
			}
		}

		/**
		 * The local repository has earlier versions of an element that is back, and a mark that it is deleted, which
		 * hides later versions. Removes the mark, as CDO's workspace does to revert a deletion, and has the element's
		 * next version take its number.
		 */
		private void continueVersions(InternalCDOTransaction transaction, Set<CDOID> restored) {
			if (restored.isEmpty()) {
				return;
			}
			InternalRepository repository = ((InternalCDOWorkspace) copy.workspace).getLocalRepository();
			IStoreAccessor.Raw accessor = (IStoreAccessor.Raw) repository.getStore().getWriter(null);
			StoreThreadLocal.setAccessor(accessor);
			try {
				for (CDOID id : restored) {
					SyntheticCDORevision[] deletion = { null };
					transaction.getSession().getRevisionManager().getRevision(id, transaction.getBranch().getHead(),
							CDORevision.UNCHUNKED, CDORevision.DEPTH_NONE, true, deletion);
					if (deletion[0] != null) {
						int version = deletion[0].getVersion();
						accessor.rawDelete(id, -version, transaction.getBranch(), deletion[0].getEClass(),
								new org.eclipse.net4j.util.om.monitor.Monitor());
						((InternalCDORevision) transaction.getObject(id).cdoRevision()).setVersion(version - 1);
						// Only this one: the commit tells the local session of a deletion only if the cache has the element.
						repository.getRevisionManager().getCache().removeRevision(id,
								transaction.getBranch().getVersion(version));
					}
				}
				accessor.rawCommit(1, new org.eclipse.net4j.util.om.monitor.Monitor());
			} finally {
				StoreThreadLocal.release();
			}
		}

		@Override
		public boolean isCommitNeeded() {
			return copy.workspace.isDirty();
		}

		@Override
		public boolean isOutOfDate() {
			return copy.isOutOfDate();
		}

		@Override
		public EDocumentObjectState state(CDOObject object) {
			if (conflicts.has(object.cdoID())) {
				return EDocumentObjectState.CONFLICT;
			}
			return switch (object.cdoState()) {
			case NEW -> EDocumentObjectState.NEW;
			case DIRTY -> copy.workspace.getState(object) == org.eclipse.emf.cdo.CDOState.NEW
					? EDocumentObjectState.NEW
					: EDocumentObjectState.CHANGED;
			case CLEAN -> switch (copy.workspace.getState(object)) {
				case NEW -> EDocumentObjectState.NEW;
				case DIRTY -> EDocumentObjectState.CHANGED;
				default -> EDocumentObjectState.CLEAN;
				};
			default -> null;
			};
		}

		@Override
		public EDocumentConflicts conflicts() {
			return conflicts;
		}

		@Override
		public void closed() {
			copy.documents.remove(this);
		}
	}

	/** The server took the check-in, after another commit the local copy doesn't have. */
	private static final class OthersCommittedFirst extends RuntimeException {
		private static final long serialVersionUID = 1L;
	}

	/**
	 * Stops a check-in whose commit follows one the local copy hasn't taken. CDO would otherwise record the copy as
	 * current as of its own commit, and no later Update would bring the other one in. The exception leaves the copy
	 * as it was before the check-in; CDO asks handlers not to throw here for the sake of the transaction and its
	 * session, which the workspace closes next.
	 */
	private static final class OthersFirst implements CDOTransactionHandler3 {
		private final long taken;

		OthersFirst(long taken) {
			this.taken = taken;
		}

		@Override
		public void committingTransaction(CDOTransaction transaction, CDOCommitContext commitContext) {
			// Only the server's answer says which commit came before.
		}

		@Override
		public void committedTransaction(CDOTransaction transaction, CDOCommitContext commitContext) {
			// CDO calls the method with the result instead.
		}

		@Override
		public void committedTransaction(CDOTransaction transaction, CDOCommitContext commitContext,
				CDOCommitInfo result) {
			if (result != null && result.getPreviousTimeStamp() > taken) {
				throw new OthersCommittedFirst();
			}
		}

		@Override
		public void rolledBackTransaction(CDOTransaction transaction) {
			// nothing to stop
		}
	}

	private static final class CheckinFailed extends RuntimeException {
		private static final long serialVersionUID = 1L;

		CheckinFailed(CommitException e) {
			super(e.getMessage(), e);
		}
	}

	/** An Update that is under way on the thread that made this. */
	private static final class Updating {
		final Thread thread = Thread.currentThread();
		private final LocalCopy copy;
		private final Merger merger;
		/** The workspace's session on the server. */
		InternalCDOSession server;

		Updating(LocalCopy copy, Merger merger) {
			this.copy = copy;
			this.merger = merger;
		}

		/** The changes CDO is about to apply: the merged ones or, as it doesn't merge without local ones, the server's. */
		CDOChangeSetData changes() {
			if (merger.result != null) {
				return merger.result;
			}
			CDOBranch main = server.getBranchManager().getMainBranch();
			return server.getSessionProtocol().loadChangeSets(CDOBranchUtil.createRange(
					main.getPoint(copy.workspace.getTimeStamp()), main.getPoint(server.getLastUpdateTime())))[0];
		}
	}

	/**
	 * CDO's per-feature merger, with the target being the local copy's changes and the source the server's. An
	 * element the local copy deleted and the server changed stays deleted. With choices (SH-09), an element resolved
	 * {@code KEEP_THEIRS} takes the server's version, and one resolved {@code KEEP_MINE}, or not named, takes the
	 * server's with the local changes on top; an element the server deleted is deleted.
	 */
	private static final class Merger extends DefaultCDOMerger.PerFeature.ManyValued {
		private final Map<CDOID, EDocumentConflict.Resolution> choices;
		private final CDOWorkspace workspace;
		private boolean keepingMine;
		/** The changes of both, once they are merged. */
		private CDOChangeSetData result;
		/** The elements that the local copy deleted and that are back. */
		private Set<CDOID> restored = Set.of();

		Merger(CDOWorkspace workspace, Map<CDOID, EDocumentConflict.Resolution> choices) {
			this.workspace = workspace;
			this.choices = choices;
		}

		@Override
		public synchronized CDOChangeSetData merge(CDOChangeSet target, CDOChangeSet source) throws ConflictException {
			result = null;
			super.merge(target, source); // finds the conflicts
			result = resolve(target, source);
			return result;
		}

		/** @return the changes that lead from the revisions both started from to what they become together */
		private CDOChangeSetData resolve(CDOChangeSet target, CDOChangeSet source) {
			Map<CDOID, InternalCDORevision> added = new LinkedHashMap<>();
			Map<CDOID, InternalCDORevision> changed = new LinkedHashMap<>();
			Set<CDOID> deleted = new LinkedHashSet<>();
			read(target, added, changed, deleted);
			Map<CDOID, InternalCDORevision> theirsAdded = new LinkedHashMap<>();
			Map<CDOID, InternalCDORevision> theirsChanged = new LinkedHashMap<>();
			Set<CDOID> theirsDeleted = new LinkedHashSet<>();
			read(source, theirsAdded, theirsChanged, theirsDeleted);
			Set<CDOID> keepingTheirs = new HashSet<>();
			if (choices != null) {
				choices.forEach((id, choice) -> {
					if (choice == EDocumentConflict.Resolution.KEEP_THEIRS) {
						keepingTheirs.add(id);
					}
				});
			}
			Function<CDOID, InternalCDORevision> server = id -> {
				InternalCDORevision revision = theirsAdded.containsKey(id) ? theirsAdded.get(id) : theirsChanged.get(id);
				return revision != null || added.containsKey(id) || theirsDeleted.contains(id) ? revision : base(id);
			};
			CdoResolution resolution = new CdoResolution(new CdoResolution.Mine(added, changed, deleted),
					(id, feature) -> keepingTheirs.contains(id),
					this::base, server, (id, holder) -> theirsAdded.containsKey(id) ? null : base(id));

			// The local copy has the user's changes: an element of theirs that stays as it is has to be named too.
			Map<CDOID, InternalCDORevision> goals = new LinkedHashMap<>(theirsChanged);
			changed.keySet().forEach(id -> {
				if (server.apply(id) != null) {
					goals.put(id, server.apply(id));
				}
			});
			goals.putAll(resolution.changed());
			Set<CDOID> gone = new LinkedHashSet<>(theirsDeleted);
			gone.addAll(resolution.deleted());
			gone.addAll(added.keySet());
			List<CDOIDAndVersion> newObjects = new ArrayList<>();
			List<CDORevisionKey> changes = new ArrayList<>();
			for (InternalCDORevision each : resolution.added()) {
				// The local copy has the element: CDO passes over a new one that is there already.
				changes.add(each.compare(base(each.getID())));
				gone.remove(each.getID());
			}
			Set<CDOID> again = new LinkedHashSet<>(theirsAdded.keySet());
			again.addAll(resolution.restored());
			restored = resolution.restored();
			for (CDOID id : again) {
				InternalCDORevision goal = goals.remove(id);
				if (!gone.contains(id)) {
					newObjects.add(goal != null ? goal : server.apply(id));
				}
			}
			goals.keySet().removeAll(gone);
			goals.forEach((id, goal) -> changes.add(goal.compare(base(id))));
			List<CDOIDAndVersion> detached = new ArrayList<>();
			for (CDOID id : gone) {
				detached.add(CDOIDUtil.createIDAndVersion(id, CDOBranchVersion.UNSPECIFIED_VERSION));
			}
			return CDORevisionUtil.createChangeSetData(newObjects, changes, detached);
		}

		private void read(CDOChangeSet changes, Map<CDOID, InternalCDORevision> added,
				Map<CDOID, InternalCDORevision> changed, Set<CDOID> deleted) {
			changes.getNewObjects().forEach(each -> added.put(each.getID(), (InternalCDORevision) each));
			for (CDORevisionKey each : changes.getChangedObjects()) {
				InternalCDORevision revision = base(each.getID()).copy();
				((CDORevisionDelta) each).applyTo(revision);
				changed.put(each.getID(), revision);
			}
			changes.getDetachedObjects().forEach(each -> deleted.add(each.getID()));
		}

		/** @return the revision that the local copy and the server both started from */
		private InternalCDORevision base(CDOID id) {
			CDORevision revision = workspace.getBase().getRevision(id);
			return (InternalCDORevision) (revision != null ? revision
					: ((CDORevisionProvider) workspace).getRevision(id));
		}

		@Override
		protected Object changedInSourceAndDetachedInTarget(CDORevisionDelta sourceDelta) {
			return sourceDelta.getID(); // deleted here, changed there: stays deleted
		}

		@Override
		protected Object changedInTargetAndDetachedInSource(CDORevisionDelta targetDelta) {
			if (choices != null) {
				return targetDelta.getID(); // only theirs can be kept: deleted
			}
			return super.changedInTargetAndDetachedInSource(targetDelta);
		}

		@Override
		protected Object changedInSourceAndTarget(CDORevisionDelta targetDelta, CDORevisionDelta sourceDelta) {
			if (choices == null) {
				return super.changedInSourceAndTarget(targetDelta, sourceDelta);
			}
			if (choices.get(targetDelta.getID()) == EDocumentConflict.Resolution.KEEP_THEIRS) {
				return sourceDelta;
			}
			keepingMine = true;
			try {
				return super.changedInSourceAndTarget(targetDelta, sourceDelta);
			} finally {
				keepingMine = false;
			}
		}

		@Override
		protected CDOFeatureDelta changedInSourceAndTarget(CDOFeatureDelta targetFeatureDelta,
				CDOFeatureDelta sourceFeatureDelta) {
			CDOFeatureDelta merged = super.changedInSourceAndTarget(targetFeatureDelta, sourceFeatureDelta);
			return merged == null && keepingMine ? targetFeatureDelta : merged;
		}
	}

	/**
	 * The conflicts the last Update found (SH-09): for each element, mine is the document's value and theirs the
	 * server's newest, read once from a view of the server's {@code MAIN}.
	 */
	private final class Conflicts implements EDocumentConflicts {
		private final OfflineDocument offline;
		private volatile Map<CDOID, EDocumentConflict> found = Map.of();

		Conflicts(OfflineDocument offline) {
			this.offline = offline;
		}

		boolean has(CDOID id) {
			return found.containsKey(id);
		}

		void clear() {
			found = Map.of();
		}

		void found(Map<CDOID, DefaultCDOMerger.Conflict> conflicts) throws EDocumentException {
			CdoDocument document = offline.document;
			CDOView view = document.view();
			Map<CDOID, EDocumentConflict> result = new LinkedHashMap<>();
			offline.copy.onServer(() -> {
				CDONet4jSession session = offline.copy.remote().openNet4jSession();
				try {
					CDOView server = session.openView();
					for (Map.Entry<CDOID, DefaultCDOMerger.Conflict> entry : conflicts.entrySet()) {
						EObject element = object(view, entry.getKey());
						if (element == null) {
							continue; // in another document of the local copy
						}
						if (entry.getValue() instanceof DefaultCDOMerger.ChangedInTargetAndDetachedInSourceConflict) {
							result.put(entry.getKey(), new EDocumentConflict(element, true, List.of()));
						} else if (entry.getValue() instanceof DefaultCDOMerger.ChangedInSourceAndTargetConflict both) {
							EObject theirs = object(server, entry.getKey());
							List<EDocumentConflict.FeatureConflict> features = new ArrayList<>();
							for (CDOFeatureDelta delta : both.getTargetDelta().getFeatureDeltas()) {
								EStructuralFeature feature = delta.getFeature();
								if (feature == CDOContainerFeatureDelta.CONTAINER_FEATURE) {
									continue; // a move shows in the elements it was between
								}
								features.add(new EDocumentConflict.FeatureConflict(feature, value(element, feature),
										theirs == null ? null : inView(view, value(theirs, feature))));
							}
							result.put(entry.getKey(), new EDocumentConflict(element, false, features));
						}
					}
				} finally {
					LifecycleUtil.deactivate(session);
				}
				return null;
			});
			found = result;
		}

		@Override
		public List<EDocumentConflict> getConflicts() {
			return List.copyOf(found.values());
		}

		/**
		 * Runs Update again with the user's choices: theirs for each element resolved {@code KEEP_THEIRS}, theirs
		 * with my changes on top for the rest; an element another user deleted can only be {@code KEEP_THEIRS}.
		 */
		@Override
		public void resolve(Map<? extends EObject, EDocumentConflict.Resolution> choices, Monitor monitor)
				throws EDocumentException {
			Map<CDOID, EDocumentConflict.Resolution> byId = new HashMap<>();
			for (Map.Entry<CDOID, EDocumentConflict> entry : found.entrySet()) {
				EDocumentConflict conflict = entry.getValue();
				EDocumentConflict.Resolution choice = choices == null ? null : choices.get(conflict.element());
				if (conflict.deleted() && choice == EDocumentConflict.Resolution.KEEP_MINE) {
					throw new IllegalArgumentException("Another user deleted "
							+ offline.document.labelOf(conflict.element()) + "; only theirs can be kept");
				}
				byId.put(entry.getKey(), choice == null
						? (conflict.deleted() ? EDocumentConflict.Resolution.KEEP_THEIRS
								: EDocumentConflict.Resolution.KEEP_MINE)
						: choice);
			}
			Monitor progress = CdoDocumentEngine.monitor(monitor);
			if (offline.document.isSaveNeeded()) {
				offline.document.save(offline.document.handlers(), progress);
			}
			offline.merge(byId, progress);
			offline.document.flushStack();
			offline.document.findKeyConflicts();
		}

		@Override
		public List<EDocumentKeyConflict> getKeyConflicts() {
			return offline.document.getKeyConflicts();
		}

		@Override
		public List<EDocumentKeyConflict.Difference> getKeyDifferences(EDocumentKeyConflict conflict) {
			return offline.document.getKeyDifferences(conflict);
		}

		@Override
		public void resolveKeys(Map<EDocumentKeyConflict, EDocumentKeyConflict.Resolution> choices,
				Map<EDocumentKeyConflict, ? extends Map<EDocumentKeyConflict.Difference, EObject>> values) {
			offline.document.resolveKeys(choices, values);
		}

		private EObject object(CDOView view, CDOID id) {
			try {
				return CDOUtil.getEObject(view.getObject(id));
			} catch (RuntimeException e) {
				return null;
			}
		}

		private Object value(EObject object, EStructuralFeature feature) {
			Object value = object.eGet(feature);
			return value instanceof List<?> list ? new ArrayList<>(list) : value;
		}

		/** @return {@code value} with the server's elements replaced by the document's, by ID */
		private Object inView(CDOView view, Object value) {
			if (value instanceof List<?> list) {
				List<Object> result = new ArrayList<>(list.size());
				for (Object each : list) {
					result.add(inView(view, each));
				}
				return result;
			}
			if (value instanceof EObject element) {
				CDOObject cdo = CDOUtil.getCDOObject(element);
				return cdo == null ? null : object(view, cdo.cdoID());
			}
			return value;
		}
	}
}
