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

import org.eclipse.emf.cdo.server.ocl.OCLQueryHandler;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import java.util.Collections;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.cdo.server.CDOServerUtil;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfoHandler;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.ISession;
import org.eclipse.emf.cdo.server.ITransaction;
import org.eclipse.emf.cdo.server.IStoreAccessor;
import org.eclipse.emf.cdo.server.mem.MEMStoreUtil;
import org.eclipse.emf.cdo.server.net4j.CDONet4jServerUtil;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.InternalSessionManager;
import org.eclipse.emf.common.util.URI;
import org.eclipse.net4j.Net4jUtil;
import org.eclipse.net4j.jvm.JVMUtil;
import org.eclipse.net4j.tcp.TCPUtil;
import org.eclipse.net4j.channel.IChannel;
import org.eclipse.net4j.protocol.IProtocol;
import org.eclipse.net4j.signal.SignalProtocol;
import org.eclipse.net4j.util.concurrent.ConcurrencyUtil;
import org.eclipse.net4j.util.container.ContainerUtil;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.monitor.OMMonitor;
import org.eclipse.net4j.util.security.UserManager;
import org.eclipse.net4j.util.security.UserManagerAuthenticator;

import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;

/**
 * A CDO server in memory for the tests: repositories in CDO's MEMStore, reached over Net4j's in-process (JVM)
 * transport under a server name of its own, so tests don't share state. With users, it asks for a sign-in.
 */
final class CdoTestServer implements AutoCloseable {

	private static final AtomicInteger COUNT = new AtomicInteger();
	private static final Set<IManagedContainer> PREPARED = Collections.newSetFromMap(new WeakHashMap<>());

	/** Connects engines to in-memory servers by name. */
	static final CdoDocumentEngine.Connector JVM = (container, server) -> {
		synchronized (PREPARED) {
			if (PREPARED.add(container)) {
				JVMUtil.prepareContainer(container);
			}
		}
		return JVMUtil.getConnector(container, server);
	};

	final String name = "server" + COUNT.incrementAndGet();
	private final IManagedContainer container = ContainerUtil.createContainer();
	private volatile CountDownLatch back;
	private final CountDownLatch late = new CountDownLatch(1);

	/**
	 * @param users        user names and passwords the server accepts, or empty for no sign-in
	 * @param repositories the repository names
	 */
	CdoTestServer(Map<String, String> users, String... repositories) {
		this(users, false, repositories);
	}

	/** @param history whether the repositories keep past revisions and branches (ON-06) */
	CdoTestServer(Map<String, String> users, boolean history, String... repositories) {
		this(users, history, true, repositories);
	}

	/**
	 * @param history whether the repositories keep past revisions and branches (ON-06)
	 * @param queries whether the server runs OCL queries (ON-05), with CDO's OCL query handler
	 */
	CdoTestServer(Map<String, String> users, boolean history, boolean queries, String... repositories) {
		this(users, history, queries, false, repositories);
	}

	/**
	 * @param history   whether the repositories keep past revisions and branches (ON-06)
	 * @param queries   whether the server runs OCL queries (ON-05), with CDO's OCL query handler
	 * @param workspaces whether clients may check the repositories out into offline workspaces, which needs IDs
	 *                   made by clients
	 */
	CdoTestServer(Map<String, String> users, boolean history, boolean queries, boolean workspaces,
			String... repositories) {
		this(users, history, queries, workspaces, false, repositories);
	}

	/** @return a server whose repositories refuse to delete what other elements refer to */
	static CdoTestServer keepingReferences(Map<String, String> users, String... repositories) {
		return new CdoTestServer(users, false, true, false, true, repositories);
	}

	private CdoTestServer(Map<String, String> users, boolean history, boolean queries, boolean workspaces,
			boolean keepingReferences, String... repositories) {
		Net4jUtil.prepareContainer(container);
		JVMUtil.prepareContainer(container);
		CDONet4jServerUtil.prepareContainer(container);
		if (queries) {
			OCLQueryHandler.prepareContainer(container);
		}
		LifecycleUtil.activate(container);
		for (String repository : repositories) {
			Map<String, String> props = new java.util.HashMap<>(Map.of(IRepository.Props.OVERRIDE_UUID, repository,
					IRepository.Props.SUPPORTING_AUDITS, String.valueOf(history || workspaces),
					IRepository.Props.SUPPORTING_BRANCHES, String.valueOf(history || workspaces)));
			if (keepingReferences) {
				props.put(IRepository.Props.ENSURE_REFERENTIAL_INTEGRITY, "true");
			}
			if (workspaces) {
				props.put(IRepository.Props.ID_GENERATION_LOCATION, "CLIENT");
			}
			IRepository repo = CDOServerUtil.createRepository(repository, MEMStoreUtil.createMEMStore(), props);
			if (!queries) {
				// Under OSGi, CDO finds its OCL query handler through the extension registry: offer none.
				((InternalRepository) repo).setQueryHandlerProvider(info -> null);
			}
			CDOServerUtil.addRepository(container, repo);
			if (!users.isEmpty()) {
				// The session manager exists once the repository is active.
				UserManager userManager = new UserManager();
				users.forEach((user, password) -> userManager.addUser(user, password.toCharArray()));
				LifecycleUtil.activate(userManager);
				((InternalSessionManager) repo.getSessionManager()).setUserManager(userManager);
			}
		}
		JVMUtil.getAcceptor(container, name);
	}

	/** Gives a user another password, for the next sign-in to {@code repository}. */
	void changePassword(String repository, String user, String password) {
		UserManager users = (UserManager) ((UserManagerAuthenticator) ((InternalSessionManager) ((InternalRepository) CDOServerUtil
				.getRepository(container, repository)).getSessionManager()).getAuthenticator()).getUserManager();
		users.removeUser(user);
		users.addUser(user, password.toCharArray());
	}

	CdoTestServer(String... repositories) {
		this(Map.of(), repositories);
	}

	/** @return a URI on this server */
	URI uri(String repositoryAndPath) {
		return URI.createURI("cdo://" + name + "/" + repositoryAndPath);
	}

	/** @return the time of the repository's last commit */
	long lastCommit(String repository) {
		return ((InternalRepository) CDOServerUtil.getRepository(container, repository)).getLastCommitTimeStamp();
	}

	/** @return a new engine, as another client would have, registered for cdo: in {@code engines} */
	static CdoDocumentEngine engine(EDocumentEngines engines) {
		CdoDocumentEngine engine = new CdoDocumentEngine(() -> engines, JVM);
		engines.register(engine, "cdo");
		return engine;
	}

	/**
	 * @param before runs before each connection, with the server's name
	 * @return a new engine that runs something before it connects, such as another user's commit
	 */
	static CdoDocumentEngine engine(EDocumentEngines engines, java.util.function.Consumer<String> before) {
		Thread test = Thread.currentThread();
		CdoDocumentEngine engine = new CdoDocumentEngine(() -> engines, (container, server) -> {
			if (Thread.currentThread() == test) { // not the engine's own watch for other users' commits
				before.accept(server);
			}
			return JVM.connect(container, server);
		});
		engines.register(engine, "cdo");
		return engine;
	}

	/**
	 * Ends the session of {@code user} at their next commit: once the server has it and has told the other sessions,
	 * and before its answer leaves.
	 */
	void loseNextCommitAnswer(String repository, String user) {
		InternalRepository repo = (InternalRepository) CDOServerUtil.getRepository(container, repository);
		repo.getCommitInfoManager().addCommitInfoHandler(new CDOCommitInfoHandler() {
			@Override
			public void handleCommitInfo(CDOCommitInfo commit) {
				if (user.equals(commit.getUserID())) {
					repo.getCommitInfoManager().removeCommitInfoHandler(this);
					for (InternalSession session : repo.getSessionManager().getSessions()) {
						if (user.equals(session.getUserID())) {
							LifecycleUtil.deactivate(session);
						}
					}
				}
			}
		});
	}

	/** When the connection is lost, for the server's side of a commit. */
	enum Cut {
		/** Before the server takes the commit, which it then doesn't. */
		BEFORE,
		/** After it, and before its answer leaves. */
		AFTER,
		/** While the server is still busy with the commit, which it takes once the user has connected again. */
		DURING,
		/** While the server is still busy with the commit, which it takes only after {@link CdoTestServer#takeLate}. */
		LATE
	}

	/**
	 * Cuts the connections to the server as it handles the next commit of {@code user}. New ones are accepted soon: see
	 * {@link #awaitBack}.
	 */
	void cutAtNextCommit(String repository, String user, Cut when) {
		InternalRepository repo = (InternalRepository) CDOServerUtil.getRepository(container, repository);
		repo.addHandler(new IRepository.WriteAccessHandler() {
			@Override
			public void handleTransactionBeforeCommitting(ITransaction transaction,
					IStoreAccessor.CommitContext commit, OMMonitor monitor) {
				if (when != Cut.AFTER && user.equals(commit.getUserID())) {
					cut(transaction.getSession());
					if (when == Cut.BEFORE) {
						throw new IllegalStateException("Cut before the commit");
					}
					if (when == Cut.LATE) {
						awaitLate();
						return;
					}
					while (Stream.of(repo.getSessionManager().getSessions())
							.noneMatch(s -> s != transaction.getSession() && user.equals(s.getUserID()))) {
						ConcurrencyUtil.sleep(1);
					}
					ConcurrencyUtil.sleep(500); // so that the user asks for the commit, and sends it again
				}
			}

			@Override
			public void handleTransactionAfterCommitted(ITransaction transaction,
					IStoreAccessor.CommitContext commit, OMMonitor monitor) {
				if (when == Cut.AFTER && user.equals(commit.getUserID())) {
					cut(transaction.getSession());
				}
			}

			private void cut(ISession session) {
				repo.removeHandler(this);
				CountDownLatch cut = new CountDownLatch(1);
				back = cut;
				IChannel channel = ((IProtocol<?>) session.getProtocol()).getChannel();
				if (when == Cut.DURING || when == Cut.LATE) {
					waitForRunningCalls(false); // or nobody could connect before this commit is over
				}
				// Elsewhere: closing the connection waits for the calls on it, this one included. Once its channel is
				// closed, the answer can't leave.
				new Thread(() -> {
					disconnect();
					reconnect();
					waitForRunningCalls(true);
					cut.countDown();
				}, "Cut connection").start();
				while (LifecycleUtil.isActive(channel)) {
					ConcurrencyUtil.sleep(1);
				}
			}
		});
	}

	/**
	 * Net4j gives calls that are running up to 10 seconds to end before it closes their connection.
	 *
	 * @param wait {@code false} to skip that, with the switch Net4j has for its own tests
	 */
	static void waitForRunningCalls(boolean wait) {
		try {
			Field testing = SignalProtocol.class.getDeclaredField("testing");
			testing.setAccessible(true);
			testing.setBoolean(null, !wait);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	private void awaitLate() {
		try {
			late.await(60, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			throw new AssertionError(e);
		}
	}

	/** Lets the server take the commit of {@link Cut#LATE}. */
	void takeLate() {
		late.countDown();
	}

	/** Waits until the server accepts connections again after {@link #cutAtNextCommit}, if it cut one. */
	void awaitBack() {
		CountDownLatch cut = back;
		try {
			if (cut != null && !cut.await(30, TimeUnit.SECONDS)) {
				throw new AssertionError("The server is not back");
			}
		} catch (InterruptedException e) {
			throw new AssertionError(e);
		}
	}

	/** @return the users who commit to the repository from now on, one entry for each commit, in order */
	List<String> commits(String repository) {
		List<String> users = new CopyOnWriteArrayList<>();
		CDOServerUtil.getRepository(container, repository).addHandler(new IRepository.WriteAccessHandler() {
			@Override
			public void handleTransactionBeforeCommitting(ITransaction transaction,
					IStoreAccessor.CommitContext commit, OMMonitor monitor) {
				// Only those that succeed count.
			}

			@Override
			public void handleTransactionAfterCommitted(ITransaction transaction,
					IStoreAccessor.CommitContext commit, OMMonitor monitor) {
				users.add(commit.getUserID());
			}
		});
		return users;
	}

	/** Lets {@code user} read the repository and change nothing in it. */
	void allowOnlyReading(String repository, String user) {
		((InternalRepository) CDOServerUtil.getRepository(container, repository)).getSessionManager()
				.setPermissionManager(new IPermissionManager() {
					@Override
					public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext,
							ISession session) {
						return user.equals(session.getUserID()) ? CDOPermission.READ : CDOPermission.WRITE;
					}

					@Override
					@Deprecated
					public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext,
							String userID) {
						return user.equals(userID) ? CDOPermission.READ : CDOPermission.WRITE;
					}

					@Override
					public boolean hasAnyRule(ISession session, java.util.Set<? extends Object> rules) {
						return false;
					}
				});
	}

	/** Ends {@code user}'s sessions, as an administrator can. */
	void endSessions(String repository, String user) {
		for (InternalSession session : ((InternalRepository) CDOServerUtil.getRepository(container, repository))
				.getSessionManager().getSessions()) {
			if (user.equals(session.getUserID())) {
				LifecycleUtil.deactivate(session);
			}
		}
	}

	/** @return ends the session that now has {@code id}, as the server does once it notices that nobody is there */
	Runnable ending(String repository, int id) {
		InternalSession session = ((InternalRepository) CDOServerUtil.getRepository(container, repository))
				.getSessionManager().getSession(id);
		return () -> LifecycleUtil.deactivate(session);
	}

	/** @return how many sessions the repository has open */
	int sessions(String repository) {
		return ((InternalRepository) CDOServerUtil.getRepository(container, repository)).getSessionManager()
				.getSessions().length;
	}

	/** Drops every client's connection and accepts no new ones, keeping the repositories (EDOC-602). */
	void disconnect() {
		LifecycleUtil.deactivate(JVMUtil.getAcceptor(container, name));
	}

	/** Accepts connections again after {@link #disconnect()}. */
	void reconnect() {
		JVMUtil.getAcceptor(container, name);
	}

	/** Accepts TCP connections too. @return the port */
	int listen() {
		TCPUtil.prepareContainer(container);
		for (int port = 20000 + ThreadLocalRandom.current().nextInt(10000);; port++) {
			try {
				TCPUtil.getAcceptor(container, "localhost:" + port);
				return port;
			} catch (RuntimeException e) {
				if (port > 31000) {
					throw e;
				}
			}
		}
	}

	/** Accepts TCP connections on this port too. */
	void listen(int port) {
		TCPUtil.prepareContainer(container);
		TCPUtil.getAcceptor(container, "localhost:" + port);
	}

	@Override
	public void close() {
		LifecycleUtil.deactivate(container);
	}
}
