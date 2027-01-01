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

import static com.humanfactor.emf.bindery.core.EDocumentAttachments.valuesIn;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.branch.CDODuplicateBranchException;
import org.eclipse.emf.cdo.common.commit.CDOChangeSet;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.internal.common.revision.delta.CDORevisionDeltaImpl;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionManager;
import org.eclipse.emf.cdo.spi.common.revision.ManagedRevisionProvider;
import org.eclipse.emf.cdo.spi.common.revision.SyntheticCDORevision;
import org.eclipse.emf.cdo.transaction.CDOTransactionHandler1;
import org.eclipse.emf.edit.command.ChangeCommand;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger;
import org.eclipse.emf.spi.cdo.InternalCDOView;
import org.eclipse.net4j.util.collection.Pair;

import com.humanfactor.emf.bindery.core.AdapterFactoryProvider;
import com.humanfactor.emf.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentBranches;
import com.humanfactor.emf.bindery.core.EDocumentChangeThread;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler;
import com.humanfactor.emf.bindery.core.EDocumentLinks;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentListeners;
import com.humanfactor.emf.bindery.core.EDocumentLocks;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentQueries;
import com.humanfactor.emf.bindery.core.EDocumentRecoveryHandler;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;

import org.eclipse.emf.cdo.view.CDOQuery;
import org.eclipse.emf.cdo.view.CDORevisionPrefetchingPolicy;
import org.eclipse.emf.cdo.CDOState;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOContainerFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.ChangeSetOutdatedException;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.net4j.util.concurrent.IRWLockManager.LockType;
import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.session.CDOSessionInvalidationEvent;
import org.eclipse.emf.cdo.session.remote.CDORemoteSession;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitConflictException;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.cdo.util.LockTimeoutException;
import org.eclipse.emf.cdo.util.OptimisticLockingException;
import org.eclipse.emf.cdo.util.StaleRevisionLockException;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.cdo.view.CDOViewAdaptersNotifiedEvent;
import org.eclipse.emf.cdo.view.CDOViewInvalidationEvent;
import org.eclipse.emf.cdo.view.CDOViewLocksChangedEvent;
import org.eclipse.emf.common.command.CommandStack;
import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.XMIResource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.provider.IItemLabelProvider;
import org.eclipse.emf.edit.provider.ReflectiveItemProviderAdapterFactory;
import org.eclipse.net4j.util.event.IEvent;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.event.ThrowableEvent;

import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.MigrationCancelledException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * A document in a CDO repository (02-engines.md, CDO engine): a CDO resource, open in its own transaction (ON-01),
 * or in a view when opened read-only. Save commits the transaction (ON-09); {@link #commit} is the same action, and
 * {@link #rollback} discards every uncommitted change.
 */
public final class CdoDocument implements EDocument, EDocumentSynchronization {

	private final CdoDocumentEngine engine;
	private CdoAddress address;
	private URI uri;
	/** The longest first pause before Sync tries again; it doubles up to the longest one. */
	private static final long SYNC_PAUSE_MILLIS = 50;
	private static final long SYNC_LONGEST_PAUSE_MILLIS = 1000;

	private final Map<String, ?> options;
	private boolean readOnly;
	private final CDONet4jSession session;
	private final ResourceSet resourceSet = new ResourceSetImpl();
	private CDOView view;
	private final AdapterFactory adapterFactory;
	private final boolean ownsAdapterFactory;
	private final AdapterFactoryEditingDomain editingDomain;
	private final CdoAttachments attachments;
	private final EDocumentListeners<EDocumentListener> listeners = new EDocumentListeners<>();
	private CDOResource rootResource;
	/** A read-only document's upgraded copy (SPI-05), shown in place of the stored resource; else {@code null}. */
	private Resource upgradedCopy;
	/** Open upgraded the document and no commit has stored the new version yet (SPI-05). */
	private boolean upgradeNeeded;
	private boolean open;
	/** The user who made the last commit this session heard of from elsewhere, for EDOC-701. */
	private volatile String lastCommitter;
	/** The newest lock state CDO reported for each element, from this view's lock events (04-icons.md). */
	private final Map<CDOID, CDOLockState> lockStates = new ConcurrentHashMap<>();
	/** Between CDO's invalidation of the view and its adapters-notified event: listeners heard updating (SPI-11). */
	private volatile boolean incoming;
	/** Listeners heard that another user deleted the document (SPI-11). */
	private volatile boolean toldDeleted;
	private final Locks locks = new Locks();
	private final Conflicts conflicts = new Conflicts();
	/** The document shows a past commit (ON-06): read-only, with no branches. */
	private final boolean past;
	private final History history = new History();
	private final Branches branches = new Branches();
	private final Queries queries = new Queries();
	/** How many elements of a list the view fetches at once (ON-04). */
	private static final int PREFETCHED = 1000;
	private final CdoKeys keys;
	/** Whether an action found duplicates to decide (SH-10), until a commit or Rollback. */
	private volatile boolean keysToDecide;
	/** The server found a duplicate this document hadn't: search all of it, not only what is loaded, until then. */
	private volatile boolean searchAll;
	/** The duplicates to decide, while {@link #keysToDecide}; null until asked, or after a change. */
	private volatile List<CdoKeys.Found> keyConflicts;
	/** Counts what {@link #keyConflicts} depends on, so that a search a change overtook isn't remembered. */
	private final AtomicInteger changes = new AtomicInteger();
	private final CDOTransactionHandler1 changeHandler = new ChangeHandler();
	/** While the document changes branch or merges one: listeners hear updating and updated from it, not from CDO. */
	private volatile boolean moving;
	/** A merge's conflicts, until each is resolved or the merge is committed or rolled back (ON-06). */
	private PendingMerge pendingMerge;

	private final IListener viewListener = this::viewEvent;
	private final IListener sessionListener = this::sessionEvent;
	/** The local copy an offline document works on (02-engines.md, CDO engine, Offline mode), else {@code null}. */
	private final CdoOffline.Copy copy;
	/** An offline document's actions beyond NOSSC and its state against the server, else {@code null}. */
	private final CdoOffline.Document offline;
	private boolean copyReleased;
	/** Keeps the uncommitted edits in a file (EDOC-409), or {@code null}. */
	private CdoRecovery recovery;
	private volatile boolean merged;

	CdoDocument(CdoDocumentEngine engine, CdoAddress address, CDONet4jSession session, Map<String, ?> options,
			boolean readOnly) {
		this(engine, address, session, options, readOnly, session.getBranchManager().getMainBranch(),
				CDOBranchPoint.UNSPECIFIED_DATE);
	}

	/**
	 * @param branch the branch to show (ON-06)
	 * @param time   {@link CDOBranchPoint#UNSPECIFIED_DATE} for the branch as it is now, or the time of a past
	 *               commit, which makes the document read-only (ON-06)
	 */
	CdoDocument(CdoDocumentEngine engine, CdoAddress address, CDONet4jSession session, Map<String, ?> options,
			boolean readOnly, CDOBranch branch, long time) {
		this(engine, address, session, null, options, readOnly, time != CDOBranchPoint.UNSPECIFIED_DATE,
				(resources, viewOnly) -> viewOnly ? session.openView(branch, time, resources)
						: session.openTransaction(branch, resources));
	}

	/** A document in offline mode, on the local copy {@code copy}, whose last release closes it. */
	CdoDocument(CdoDocumentEngine engine, CdoAddress address, CdoOffline.Copy copy, Map<String, ?> options,
			boolean readOnly) {
		this(engine, address, copy.session(), copy, options, readOnly, false, copy::open);
	}

	private CdoDocument(CdoDocumentEngine engine, CdoAddress address, CDONet4jSession session, CdoOffline.Copy copy,
			Map<String, ?> options, boolean readOnly, boolean past,
			BiFunction<ResourceSet, Boolean, CDOView> opener) {
		this.engine = engine;
		this.address = address;
		this.uri = address.toURI();
		this.session = session;
		this.copy = copy;
		this.options = options == null ? Map.of() : options;
		this.keys = new CdoKeys(this.options);
		this.past = past;
		this.readOnly = readOnly || past;
		Object provider = this.options.get(OPTION_ADAPTER_FACTORY_PROVIDER);
		if (provider instanceof AdapterFactoryProvider p) {
			this.adapterFactory = p.getAdapterFactory();
			this.ownsAdapterFactory = false;
		} else {
			this.adapterFactory = new ComposedAdapterFactory(ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
			this.ownsAdapterFactory = true;
		}
		Object domainFactory = this.options.get(OPTION_EDITING_DOMAIN_FACTORY);
		EDocumentCommandStack supplied = domainFactory instanceof EDocumentEditingDomainFactory f
				? f.createCommandStack(EDocumentStackOperation.NONE)
				: null;
		EDocumentCommandStack commandStack = supplied != null ? supplied : new BasicEDocumentCommandStack();
		if (this.options.get(OPTION_EDITING_DOMAIN_FACTORY) instanceof EDocumentEditingDomainFactory factory) {
			this.editingDomain = factory.createEditingDomain(new EDocumentEditingDomainFactory.Parts(adapterFactory,
					commandStack, resourceSet, resource -> this.readOnly));
			if (editingDomain == null || editingDomain.getCommandStack() != commandStack
					|| editingDomain.getResourceSet() != resourceSet) {
				throw new IllegalStateException(
						"The editing domain factory must use the document's command stack and resource set (SPI-06)");
			}
		} else {
			this.editingDomain = new Domain(adapterFactory, commandStack, resourceSet);
		}
		this.attachments = new CdoAttachments(this, engine);
		this.view = open(() -> opener.apply(resourceSet, this.readOnly));
		view.addListener(viewListener);
		configureView();
		startRecovery();
		session.addListener(sessionListener);
		this.offline = copy == null ? null : copy.attach(this);
	}

	// --- New and Open (called by the engine) ---

	/** @return whether a resource exists at this document's path */
	boolean exists() {
		return node(view, address.path()) instanceof CDOResource;
	}

	void create(EObject root, Monitor monitor) throws EDocumentException {
		CDOTransaction transaction = transaction();
		try {
			EDocumentLinks.Copy copy = links(transaction, address, root, options)
					.copy(engine.diagnostic(EDocumentError.LINKED_DOCUMENTS, uri));
			// Save On... (SPI-09): the content of the model's attachments comes from the original (SH-05).
			attachments.setSource(copy.content());
			CDOResource resource = transaction.getOrCreateResource(address.path());
			List<Resource> others = new ArrayList<>(resourceSet.getResources());
			others.remove(resource);
			resource.getContents().clear();
			resource.getContents().add(copy.root());
			for (CDOResourceNode added : addLinked(copy.added(), transaction)) {
				if (added instanceof Resource other) {
					others.add(other);
				}
			}
			rootResource = resource;
			commitTransaction(transaction, monitor);
			forget(others);
		} catch (EDocumentException | RuntimeException e) {
			transaction.rollback();
			throw e;
		} finally {
			attachments.setSource(null);
		}
		open = true;
	}

	/** Adds documents this one links to (DIR-05), unless CDO can't store one (EDOC-408). */
	private List<CDOResourceNode> addLinked(List<EDocumentLinks.Addition> added, CDOTransaction transaction)
			throws EDocumentException {
		for (EDocumentLinks.Addition each : added) {
			CdoFeatureMaps.check(engine, each.target(), each.root());
		}
		return CdoProject.add(added, transaction);
	}

	/** The handlers given to New or Open, for a save that Resolve makes, which takes no options. */
	Map<String, ?> handlers() {
		Map<String, Object> handlers = new HashMap<>();
		for (String key : List.of(OPTION_WARNING_HANDLER, EDocumentLinkHandler.OPTION_LINK_HANDLER)) {
			if (options.get(key) != null) {
				handlers.put(key, options.get(key));
			}
		}
		return handlers;
	}

	/** The links of a document being stored at {@code target} (DIR-05). */
	private EDocumentLinks links(CDOTransaction transaction, CdoAddress target, EObject root, Map<String, ?> options) {
		return new EDocumentLinks(engine.getEngines(), new CdoProject(transaction, target), root, options);
	}

	/**
	 * Takes other documents out of this one's resource set, and out of the view's cache, so that a reference to one
	 * loads it again. When CDO adds a resource to a folder, it loads every resource the folder holds to see that it is
	 * new there, and the editor would show them all beside the new document.
	 */
	private void forget(List<Resource> others) {
		for (Resource other : others) {
			if (other instanceof CDOResource resource && !resource.isRoot()) {
				resourceSet.getResources().remove(resource);
				((InternalCDOView) view).deregisterObject((InternalCDOObject) resource);
			}
		}
	}

	void load(Monitor monitor) throws EDocumentException {
		monitor.beginTask("Opening " + getDisplayName(), 1);
		try {
			CDOResourceNode node = node(view, address.path());
			if (!(node instanceof CDOResource resource)) {
				throw engine.diagnostic(EDocumentError.NOT_FOUND, uri).toException();
			}
			if (resource.getContents().isEmpty()) {
				throw engine.diagnostic(EDocumentError.MISSING_ROOT, uri).toException();
			}
			if (loadsWhole(resource)) {
				resource.cdoPrefetch(CDORevision.DEPTH_INFINITE);
			}
			rootResource = resource;
		} catch (RuntimeException e) {
			throw engine.failure(e, uri, address.server());
		} finally {
			monitor.done();
		}
		if (!restoreEdits()) {
			upgradeIfOlder(monitor);
		}
		keys.report(getRoot().eResource());
		open = true;
	}

	// --- Recovery files (EDOC-409) ---

	/** Keeps the uncommitted edits in the folder of {@link #OPTION_RECOVERY_FOLDER}, if the document can have any. */
	private void startRecovery() {
		if (recovery == null && !readOnly && copy == null
				&& options.get(OPTION_RECOVERY_FOLDER) instanceof File folder) {
			recovery = new CdoRecovery(this, folder.toPath());
		}
	}

	/**
	 * Asks about edits that a program left without saving or discarding them (EDOC-409).
	 *
	 * @return whether the document has them now, upgraded if need be
	 * @throws EDocumentException EDOC-409 if the user cancelled; EDOC-301 if they can't be restored; the file stays
	 */
	private boolean restoreEdits() throws EDocumentException {
		if (recovery == null) {
			return false;
		}
		for (CdoRecovery.Leftover found = recovery.find(); found != null; found = recovery.find()) {
			boolean settled = false;
			try {
				CdoRecovery.Content content = null;
				Exception problem = null;
				try {
					content = recovery.read(found);
				} catch (IOException e) {
					problem = e;
				} catch (RuntimeException e) {
					EDocumentException failure = engine.failure(e, uri, address.server());
					if (failure.getError() != EDocumentError.UNREADABLE) {
						throw failure;
					}
					problem = e;
				}
				if (content != null && !content.unsaved) {
					recovery.discard(found); // the server has them: only its answer was lost
					settled = true;
					continue;
				}
				EDocumentDiagnostic question = engine.diagnostic(EDocumentError.UNSAVED_EDITS_FOUND, uri)
						.value("time", DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
								.withZone(ZoneId.systemDefault()).format(found.time()))
						.build();
				switch (EDocumentRecoveryHandler.ask(options, question, found.time())) {
				case RESTORE -> {
					if (content == null) {
						throw notRestored(problem);
					}
					try {
						recovery.restore(found, content);
					} catch (RuntimeException e) {
						EDocumentException failure = engine.failure(e, uri, address.server());
						throw failure.getError() == EDocumentError.UNREADABLE ? notRestored(e) : failure;
					}
					settled = true;
					Path files = recovery.restoredAttachments();
					if (files != null) {
						attachments.restored(files);
					}
					upgradeNeeded = content.upgraded;
					stack().markSaveNeeded();
					return content.upgraded;
				}
				case DISCARD -> {
					recovery.discard(found);
					settled = true;
				}
				case CANCEL -> throw new EDocumentException(question);
				}
			} finally {
				if (!settled) {
					recovery.leave(found);
				}
			}
		}
		return false;
	}

	private EDocumentException notRestored(Exception problem) {
		String detail = problem.getMessage() == null ? problem.getClass().getSimpleName() : problem.getMessage();
		return engine.diagnostic(EDocumentError.UNREADABLE, uri)
				.value("detail", "its unsaved edits can't be restored: " + detail).cause(problem).toException();
	}

	/** @return the recovery file's folder for new attachment content, or {@code null} for a temporary one */
	Path recoveryAttachments() {
		try {
			return recovery == null ? null : recovery.attachments();
		} catch (IOException e) {
			return null; // writing the edits says what is wrong with the folder
		}
	}

	CDOID resourceID() {
		return rootResource.cdoID();
	}

	/**
	 * @return whether the transaction holds a merge of another branch (ON-06), which the recovery file doesn't keep:
	 *         CDO has to commit it as one
	 */
	boolean isMerged() {
		return merged;
	}

	boolean isTaken(CdoSentCommit commit) {
		return ((CdoSession) session).isTaken(commit);
	}

	void keepSent(CdoSentCommit commit) {
		((CdoSession) session).keepSent((InternalCDOTransaction) view, commit);
	}

	/**
	 * Whether CDO loads every element of the document with its root (02-engines.md, CDO engine, Loading, ON-04). It
	 * does if the root's class is a plain EMF one: CDO wraps its objects, and filling an object's containment features
	 * loads each element in them, one request each unless their revisions were fetched before.
	 */
	private static boolean loadsWhole(CDOResource resource) {
		Object root = resource.cdoRevision().data().get(EresourcePackage.Literals.CDO_RESOURCE__CONTENTS, 0);
		if (!(root instanceof CDOID id)) {
			return false;
		}
		EClass rootClass = ((InternalCDOView) resource.cdoView()).getRevision(id, true).getEClass();
		return !(EcoreUtil.create(rootClass) instanceof CDOObject);
	}

	// --- Upgrading (SPI-05) ---

	/**
	 * If the stored model is an older version of its metamodel that a Cambium upgrader knows, asks first (EDOC-202,
	 * unless read-only), upgrades an XMI copy, and puts the upgraded objects in the transaction in place of the old
	 * ones; a read-only document shows the upgraded copy instead.
	 */
	private void upgradeIfOlder(Monitor monitor) throws EDocumentException {
		XmiUpgrading upgrading = engine.upgrading();
		if (upgrading == null || upgrading.isEmpty()) {
			return;
		}
		String contentType = getContentType();
		String newer = upgrading.newerVersion(contentType);
		if (newer != null) {
			throw engine.diagnostic(EDocumentError.NEWER_VERSION, uri).value("version", newer).toException();
		}
		XmiUpgrading.Upgrade upgrade = upgrading.find(contentType);
		if (upgrade == null) {
			return;
		}
		if (isOffline()) {
			// Upgrading happens online (02-engines.md, CDO engine, Offline mode, Not offered offline).
			throw engine.offlineUnavailable(uri, address, new IllegalStateException(
					"The document is stored under an older version of its metamodel; open it online to upgrade it"));
		}
		if (!readOnly) {
			EDocumentWarningHandler.confirm(options, upgradeNeededWarning(upgrade).build());
		}
		try {
			rootResource.cdoPrefetch(CDORevision.DEPTH_INFINITE); // the copy to upgrade reads every element
		} catch (RuntimeException e) {
			throw engine.failure(e, uri, address.server());
		}
		Resource upgraded = upgradedCopy(upgrade, monitor);
		if (readOnly) {
			upgradedCopy = upgraded;
		} else {
			// The upgraded objects are new to the repository: they get new IDs, and Save commits them (EDOC-303 for
			// references into the old ones from other documents).
			List<EObject> contents = new ArrayList<>(upgraded.getContents());
			rootResource.getContents().clear();
			rootResource.getContents().addAll(contents);
			stack().markSaveNeeded();
		}
		upgradeNeeded = true;
	}

	/** @return an XMI resource holding the model upgraded by Cambium, under the document's URI */
	private Resource upgradedCopy(XmiUpgrading.Upgrade upgrade, Monitor monitor) throws EDocumentException {
		try {
			XMIResource copy = new XMIResourceImpl(uri);
			copy.getContents().addAll(EcoreUtil.copyAll(rootResource.getContents()));
			ByteArrayOutputStream xmi = new ByteArrayOutputStream();
			copy.save(xmi, null);
			InputStream upgradedXmi = upgrade.upgrader().upgradeModel(new ByteArrayInputStream(xmi.toByteArray()), uri,
					upgrade.from(), upgrade.to(), monitor);
			Resource upgraded = new XMIResourceImpl(uri);
			new ResourceSetImpl().getResources().add(upgraded);
			try (InputStream in = upgradedXmi) {
				upgraded.load(in, null);
			}
			if (upgraded.getContents().isEmpty()) {
				throw new IOException("the upgraded model has no root element");
			}
			return upgraded;
		} catch (MigrationCancelledException e) {
			// Cancelling the upgrade's progress is declining it, as Cancel at the question is.
			throw upgradeNeededWarning(upgrade).cause(e).toException();
		} catch (NewerVersionException e) {
			throw engine.diagnostic(EDocumentError.NEWER_VERSION, uri)
					.value("version", XmiUpgrading.version(e.getContentType())).cause(e).toException();
		} catch (Exception e) {
			throw engine.diagnostic(EDocumentError.UPGRADE_FAILED, uri).value("from", upgrade.fromVersion())
					.value("to", upgrade.toVersion()).value("detail", XmiUpgrading.failureDetail(e)).cause(e)
					.toException();
		}
	}

	private com.humanfactor.emf.bindery.core.EDocumentDiagnostic.Builder upgradeNeededWarning(
			XmiUpgrading.Upgrade upgrade) {
		return engine.diagnostic(EDocumentError.UPGRADE_NEEDED, uri).value("from", upgrade.fromVersion()).value("to",
				upgrade.toVersion());
	}

	/** @return the node at {@code path} in {@code view}, or {@code null} if there is none */
	static CDOResourceNode node(CDOView view, String path) {
		return view.hasResource(path) || nodeExists(view, path) ? view.getResourceNode(path) : null;
	}

	private static boolean nodeExists(CDOView view, String path) {
		try {
			view.getResourceNode(path);
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}

	// --- EDocument ---

	@Override
	public URI getURI() {
		return uri;
	}

	@Override
	public EDocumentEngine getEngine() {
		return engine;
	}

	/** SPI-08: the root element's namespace URI, including its version. */
	@Override
	public String getContentType() {
		EObject root = getRoot();
		return root == null ? null : root.eClass().getEPackage().getNsURI();
	}

	@Override
	public Resource getRootResource() {
		return upgradedCopy != null ? upgradedCopy : rootResource;
	}

	@Override
	public EObject getRoot() {
		if (upgradedCopy == null && isDeleted()) {
			return null; // CDO can leave a stale reference in the resource's contents
		}
		Resource resource = getRootResource();
		return resource == null || resource.getContents().isEmpty() ? null : resource.getContents().get(0);
	}

	@Override
	public AdapterFactoryEditingDomain getEditingDomain() {
		return editingDomain;
	}

	@Override
	public boolean isOpen() {
		return open;
	}

	/**
	 * Whether another user deleted the open document from the repository, or, in offline mode, whether Update brought
	 * the deletion in. CDO then empties the document: {@link #getRoot} is null, uncommitted changes can't be reached,
	 * and {@link #save} fails with EDOC-101 (02-engines.md, CDO engine, Deleted by another user).
	 */
	public boolean isDeleted() {
		return open && rootResource != null && rootResource.cdoInvalid();
	}

	/** EDOC-101 if the document was deleted; a read-only upgraded copy (SPI-05) still has its content to copy. */
	private void checkHasContent() throws EDocumentException {
		if (isDeleted() && upgradedCopy == null) {
			throw engine.diagnostic(EDocumentError.NOT_FOUND, uri).toException();
		}
	}

	/** True while the transaction holds uncommitted changes. Never true for a read-only document. */
	@Override
	public boolean isSaveNeeded() {
		return open && !readOnly && (((CDOTransaction) view).isDirty() || stack().isSaveNeeded()
				|| isUnanswered(view)); // even if every change was undone: the server may have them
	}

	@Override
	public boolean isReadOnly() {
		return readOnly;
	}

	/** True from an upgrading Open until a commit stores the new version (SPI-05); a read-only document stays so. */
	@Override
	public boolean isUpgradeNeeded() {
		return open && upgradeNeeded;
	}

	@Override
	public EDocumentAttachments getAttachments() {
		return attachments;
	}

	/**
	 * Save (SPI-03, ON-09): commits the transaction, first storing the content of the model's attachment values
	 * that the repository doesn't have (SH-05).
	 *
	 * @throws EDocumentException EDOC-402 if the document was opened read-only; EDOC-101 if another user deleted the
	 *                            document; EDOC-701 if the commit conflicts
	 *                            with changes another user committed first, in which case the transaction keeps
	 *                            its changes; EDOC-704 if another user holds a lock; EDOC-404 if attachment content
	 *                            is not at hand; online, EDOC-708 if the changes make a duplicate key the policy
	 *                            doesn't let through (SH-10); EDOC-401 otherwise
	 */
	@Override
	public void save(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		if (readOnly) {
			throw engine.diagnostic(EDocumentError.READ_ONLY, uri).toException();
		}
		checkHasContent();
		CDOTransaction transaction = transaction();
		if (offline == null) { // offline, saving doesn't commit
			checkKeys();
		}
		List<EObject> changed = new ArrayList<>();
		transaction.getNewObjects().values().forEach(each -> changed.add(CDOUtil.getEObject(each)));
		transaction.getDirtyObjects().values().forEach(each -> changed.add(CDOUtil.getEObject(each)));
		EDocumentLinks.Redirection links = links(transaction, address, getRoot(), options).redirect(changed,
				engine.diagnostic(EDocumentError.LINKED_DOCUMENTS, uri));
		// The commit's comment, which the history shows (ON-06).
		Object comment = options == null ? null : options.get(OPTION_COMMIT_COMMENT);
		transaction.setCommitComment(comment instanceof String text && !text.isEmpty() ? text : null);
		List<CDOResourceNode> added = List.of();
		try {
			if (links != null) {
				links.apply();
				added = addLinked(links.getAdded(), transaction);
				attachments.setSource(links.getContent());
			}
			commitTransaction(transaction, CdoDocumentEngine.monitor(monitor));
			if (links != null) {
				stack().execute(links.toCommand());
				stack().saveIsDone();
			}
		} catch (EDocumentException | RuntimeException e) {
			if (links != null) {
				links.undo();
				added.forEach(EcoreUtil::remove);
			}
			throw e;
		} finally {
			attachments.setSource(null);
			transaction.setCommitComment(null);
		}
		endMerge(); // Commit keeps this branch's value of each conflict still open (ON-06)
		if (offline == null) {
			forgetKeys();
		} else {
			changed();
		}
		listeners.fire(l -> l.saved(this));
		listeners.fire(l -> l.committed(this));
	}

	/**
	 * Commit (ON-09): the same action as {@link #save}. In offline mode (OFF-01), saves, then sends the local copy's
	 * saved changes to the server as one commit, with {@link EDocument#OPTION_COMMIT_COMMENT}.
	 *
	 * @throws EDocumentException in offline mode, EDOC-703 if the local copy is behind the server, and nothing is
	 *                            sent; EDOC-708 if the changes make a duplicate key the policy doesn't let through
	 *                            (SH-10); EDOC-501, EDOC-601 or EDOC-603 if the server can't be used; and as
	 *                            {@link #save}
	 */
	@Override
	public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		if (offline != null) {
			checkOpen();
			offline.commit(options, CdoDocumentEngine.monitor(monitor));
		} else {
			save(options, monitor);
		}
	}

	/** @return whether the document is in offline mode, on a local copy (02-engines.md, CDO engine, Offline mode) */
	public boolean isOffline() {
		return copy != null;
	}

	/**
	 * Update (OFF-01): saves, then brings the server's newer commits into the local copy, merged with its saved
	 * changes. Listeners hear {@code updating} and {@code updated} around the changes (SPI-11). Online, a document
	 * is always current, and this does nothing.
	 *
	 * @throws EDocumentException EDOC-702 if the server's changes conflict with the local copy's, which is left
	 *                            untouched, and {@link #getConflicts()} lists the conflicts (SH-09), or if the
	 *                            merge left duplicate keys to decide (SH-10), with the changes merged; EDOC-501,
	 *                            EDOC-601 or EDOC-603 if the server can't be used; and as {@link #save}
	 */
	@Override
	public void update(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		if (offline != null) {
			offline.update(options, CdoDocumentEngine.monitor(monitor));
		}
	}

	/**
	 * Sync (OFF-01): {@link #update}, then {@link #commit}. Online, the same as Commit. In offline mode, if another
	 * user commits in between, it starts again until {@link EDocument#OPTION_SYNC_TIMEOUT}, or until {@code monitor}
	 * is canceled, which ends it with the last failure.
	 *
	 * @throws EDocumentException EDOC-703 if other users kept committing until the time limit; and as {@link #update}
	 *                            and {@link #commit}. The local copy keeps its own changes, uncommitted.
	 */
	@Override
	public void sync(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		long deadline = System.nanoTime() + syncTimeout(options).toNanos();
		long pause = SYNC_PAUSE_MILLIS;
		while (true) {
			update(options, monitor);
			try {
				commit(options, monitor);
				return;
			} catch (EDocumentException e) {
				if (e.getError() != EDocumentError.OUT_OF_DATE || System.nanoTime() - deadline >= 0
						|| monitor != null && monitor.isCanceled()) {
					throw e;
				}
				try {
					// at random, so that two clients in each other's way don't stay in step
					Thread.sleep(ThreadLocalRandom.current().nextLong(pause) + 1);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw e;
				}
				pause = Math.min(2 * pause, SYNC_LONGEST_PAUSE_MILLIS);
			}
		}
	}

	private Duration syncTimeout(Map<String, ?> options) {
		Object timeout = options == null ? null : options.get(OPTION_SYNC_TIMEOUT);
		if (timeout == null) {
			timeout = this.options.get(OPTION_SYNC_TIMEOUT);
		}
		return timeout instanceof Duration duration ? duration : DEFAULT_SYNC_TIMEOUT;
	}

	/**
	 * Share (OFF-01): a document created offline is in the local copy, and Commit publishes it, so this commits.
	 */
	@Override
	public void share(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		commit(options, monitor);
	}

	/** @return true: a CDO document is in a repository on the server, even one created offline and not committed */
	@Override
	public boolean isShared() {
		return true;
	}

	/** @return whether the document is in offline mode; an online document works in the repository itself (ON-09) */
	@Override
	public boolean hasLocalCopy() {
		return isOffline();
	}

	/** @return whether there are changes the server doesn't have: saved or unsaved, in offline mode (OFF-01) */
	@Override
	public boolean isCommitNeeded() {
		if (offline != null) {
			return open && !readOnly && (isSaveNeeded() || offline.isCommitNeeded());
		}
		return isSaveNeeded();
	}

	/** DIR-04: in offline mode, every document with saved changes in the local copy; online, this one alone. */
	@Override
	public List<URI> getPendingDocuments() {
		Set<URI> pending = new LinkedHashSet<>();
		if (isCommitNeeded() && (offline == null || isSaveNeeded())) {
			pending.add(getURI());
		}
		if (open && !readOnly && offline != null && offline.isCommitNeeded()) {
			for (CDOResource resource : offline.changedResources()) {
				pending.add(engine.getDocumentUri(
						new CdoAddress(address.server(), address.repository(), List.of(resource.getPath().substring(1).split("/")))
								.toURI()));
			}
		}
		return List.copyOf(pending);
	}

	/**
	 * @return whether the server has commits the local copy hasn't taken, in offline mode; never online, where
	 *         other users' commits arrive as they happen (ON-03)
	 */
	@Override
	public boolean isOutOfDate() {
		return open && offline != null && offline.isOutOfDate();
	}

	/** @return whether the last Update, commit or merge left conflicts to resolve (SH-09) */
	@Override
	public boolean hasConflicts() {
		return open && (!getConflicts().getConflicts().isEmpty() || !keyConflicts().isEmpty());
	}

	/** Rollback (ON-09): discards every uncommitted change; the document shows the repository's state again. */
	public void rollback() {
		checkOpen();
		if (!readOnly) {
			rollbackTransaction(transaction());
			editsSettled();
			endMerge(); // Rollback discards the merge (ON-06)
			forgetKeys();
			stack().flush();
			upgradeNeeded = false; // the stored version again
		}
	}

	/**
	 * Save As... (SPI-03): copies the model, with its uncommitted changes, into a new resource at {@code newUri} in
	 * the same repository, and commits it there; the copies get new object IDs. Then the document takes that URI
	 * and its uncommitted changes to the original are discarded, leaving the original as it was last committed.
	 * Save As... of a read-only document gives a writable one. If a resource exists at {@code newUri}, the warning
	 * handler is asked whether to replace it (EDOC-103).
	 *
	 * @throws EDocumentException EDOC-102 if {@code newUri} is not a document address in this repository (use
	 *                            Save On... for another repository); EDOC-103 if replacing was cancelled; or as
	 *                            {@link #save}, in which case the document stays as it was
	 */
	@Override
	public void saveAs(URI newUri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		checkHasContent();
		CdoAddress target = engine.checkAddress(newUri);
		if (!target.sessionKey().equals(address.sessionKey())) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, newUri).value("engine", engine.getName()).toException();
		}
		if (node(view, target.path()) instanceof CDOResource) {
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.ALREADY_EXISTS, newUri).build());
		}
		CDOTransaction other = session.openTransaction(new ResourceSetImpl());
		long committed;
		try {
			EDocumentLinks.Copy copy = links(other, target, getRoot(), options)
					.copy(engine.diagnostic(EDocumentError.LINKED_DOCUMENTS, newUri));
			CDOResource resource = other.getOrCreateResource(target.path());
			resource.getContents().clear();
			resource.getContents().add(copy.root() == getRoot() ? EcoreUtil.copy(getRoot()) : copy.root());
			addLinked(copy.added(), other);
			attachments.setSource(copy.content());
			commitTransaction(other, CdoDocumentEngine.monitor(monitor));
			committed = other.getLastCommitTime();
		} catch (EDocumentException | RuntimeException e) {
			other.rollback();
			throw e;
		} finally {
			attachments.setSource(null);
			other.close();
		}
		URI oldUri = uri;
		if (readOnly) {
			view.removeListener(viewListener);
			view.close();
			view = open(() -> session.openTransaction(resourceSet));
			view.addListener(viewListener);
			configureView();
			readOnly = false;
			startRecovery();
		} else {
			rollbackTransaction(transaction());
			editsSettled();
		}
		forgetKeys();
		// CDO tells this view about the other transaction's commit in another thread.
		view.waitForUpdate(committed, CATCH_UP_TIMEOUT);
		rootResource = (CDOResource) view.getResource(target.path());
		upgradedCopy = null;
		upgradeNeeded = false;
		toldDeleted = false;
		address = target;
		uri = target.toURI();
		stack().flush();
		engine.moved(oldUri, uri, this);
		listeners.fire(l -> l.saved(this));
	}

	/**
	 * @return the repository's version history, which Save On... leaves behind (EDOC-801)
	 */
	@Override
	public Set<com.humanfactor.emf.bindery.core.EDocumentFeature> getFeatures() {
		return Set.of(com.humanfactor.emf.bindery.core.EDocumentFeature.VERSION_HISTORY);
	}

	/** Save On... (SPI-09): see {@link com.humanfactor.emf.bindery.core.EDocumentEngines#saveOn}. */
	@Override
	public EDocument saveOn(URI target, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		checkHasContent();
		return engine.getEngines().saveOn(this, target, options, monitor);
	}

	/**
	 * Close (SPI-03), as 02-engines.md, Closing with unsaved changes, has it for CDO: SAVE commits the transaction,
	 * DISCARD rolls it back; then the transaction closes. If the commit fails, the document stays open with its
	 * changes.
	 */
	@Override
	public void close(UnsavedChanges unsavedChanges, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (!open) {
			return;
		}
		if (unsavedChanges == UnsavedChanges.SAVE && isSaveNeeded()) {
			save(options, monitor);
		} else if (!readOnly) {
			rollbackTransaction(transaction());
			editsSettled();
		}
		dispose();
		engine.closed(this, address);
		listeners.fire(l -> l.closed(this));
	}

	@Override
	public void addListener(EDocumentListener listener) {
		listeners.add(listener);
	}

	@Override
	public void removeListener(EDocumentListener listener) {
		listeners.remove(listener);
	}

	/**
	 * Element state (SH-08): CDO's new, dirty and conflict states are {@code NEW}, {@code CHANGED} and
	 * {@code CONFLICT}; a proxy not yet fetched is {@code NOT_LOADED}; other loaded objects are {@code CLEAN}.
	 *
	 * @return the state, or null if {@code object} is not in this document's view
	 */
	@Override
	public EDocumentObjectState getObjectState(EObject object) {
		if (!open || object == null) {
			return null;
		}
		CDOObject cdo = CDOUtil.getCDOObject(object);
		if (cdo == null || cdo.cdoView() != view) {
			return null;
		}
		if (pendingMerge != null && pendingMerge.deleted.containsKey(cdo.cdoID())) {
			return EDocumentObjectState.CONFLICT; // a merge conflict (ON-06), which CDO doesn't mark
		}
		if (keysToDecide && keyConflicts().stream().anyMatch(f -> f.duplicate().elements().contains(object))) {
			return EDocumentObjectState.CONFLICT; // it shares a key (SH-10)
		}
		if (offline != null) {
			EDocumentObjectState state = offline.state(cdo); // against the server, not the local copy
			if (state != null) {
				return state;
			}
		}
		return switch (cdo.cdoState()) {
		case NEW -> EDocumentObjectState.NEW;
		case DIRTY -> EDocumentObjectState.CHANGED;
		case CONFLICT -> EDocumentObjectState.CONFLICT;
		case PROXY -> EDocumentObjectState.NOT_LOADED;
		case CLEAN -> EDocumentObjectState.CLEAN;
		default -> null;
		};
	}

	/** Element locks (ON-10). */
	@Override
	public EDocumentLocks getLocks() {
		return offline == null ? locks : null; // locks belong to the online mode
	}

	/** Share, Commit, Update and Sync (OFF-01): this document itself. */
	@Override
	public EDocumentSynchronization getSynchronization() {
		return this;
	}

	/** Conflicts (SH-09), from commits and from merges (ON-06). */
	@Override
	public EDocumentConflicts getConflicts() {
		return offline == null ? conflicts : offline.conflicts();
	}

	/**
	 * Tells what the document's repository offers, and which settings it lacks for the rest (ON-11), without asking the
	 * server.
	 *
	 * @return the repository, or {@code null} for a closed document, and for an offline one, whose local copy doesn't
	 *         say: {@link CdoDocumentEngine#getRepository} asks the server
	 */
	public CdoRepository getRepository() {
		return open && offline == null ? CdoRepository.of(address, session.getRepositoryInfo()) : null;
	}

	/** History (ON-06), or null if the repository keeps none. */
	@Override
	public EDocumentHistory getHistory() {
		return open && offline == null && session.getRepositoryInfo().isSupportingAudits() ? history : null;
	}

	/** Branches (ON-06), or null if the repository keeps none, and for a document showing a past commit. */
	@Override
	public EDocumentBranches getBranches() {
		return open && !past && offline == null && session.getRepositoryInfo().isSupportingBranches() ? branches
				: null;
	}

	/** Queries run on the server (ON-05), or null for a document showing an upgraded copy (SPI-05). */
	@Override
	public EDocumentQueries getQueries() {
		return open && upgradedCopy == null && offline == null ? queries : null;
	}

	// --- For attachments and the engine ---

	CDOView view() {
		return view;
	}

	CdoAddress address() {
		return address;
	}

	void dispose() {
		if (open && recovery != null) {
			recovery.flush(); // not closed by the user: the edits are found at the next Open
		}
		open = false;
		endMerge();
		if (offline != null) {
			offline.closed();
		}
		session.removeListener(sessionListener);
		if (!view.isClosed()) {
			view.removeListener(viewListener);
			view.close();
		}
		attachments.dispose();
		if (recovery != null) {
			recovery.close();
		}
		if (ownsAdapterFactory && adapterFactory instanceof ComposedAdapterFactory composed) {
			composed.dispose();
		}
		if (copy != null && !copyReleased) {
			copyReleased = true;
			copy.release();
		}
	}

	// --- For the offline mode ---

	/** Tells the listeners, such as {@code serverChanged} when the local copy falls behind (SPI-11). */
	void fire(Consumer<EDocumentListener> event) {
		if (open) {
			listeners.fire(event);
		}
	}

	/** Empties the command stack, after conflicts are resolved (SH-09). */
	void flushStack() {
		stack().flush();
	}

	/** @return the element's item label, as the editor shows it */
	String labelOf(EObject object) {
		return label(object);
	}

	/** @return the engine */
	CdoDocumentEngine engine() {
		return engine;
	}

	/**
	 * Other users' locks and unlocks reach the view's lock states (EDOC-704, ON-10, the lock overlays of
	 * 04-icons.md), and elements other users deleted notify their adapters (ON-03).
	 */
	/** Opens the document's view, which takes other users' changes on the thread the application named (SPI-11). */
	private CDOView open(Supplier<CDOView> opener) {
		return CdoSession.open(options.get(OPTION_CHANGE_THREAD) instanceof EDocumentChangeThread t ? t : null, opener);
	}

	private void configureView() {
		// ON-04: an element of a list that isn't loaded yet is fetched with those after it, which are likely next.
		CDORevisionPrefetchingPolicy next = CDOUtil.createRevisionPrefetchingPolicy(PREFETCHED);
		view.options().setRevisionPrefetchingPolicy((revisions, point, owner, feature, list, index, id) -> {
			if (isLoaded(id)) {
				return List.of(); // as the next case
			}
			// ON-03: the server has no element any more whose deletion is on the way, and would be asked at every read.
			List<CDOID> ids = next.loadAhead(revisions, point, owner, feature, list, index, id);
			ids.removeIf(this::isLoaded);
			return ids;
		});
		view.options().setLockNotificationEnabled(true);
		view.options().setDetachmentNotificationEnabled(true);
		if (view instanceof CDOTransaction transaction) {
			transaction.addTransactionHandler(changeHandler);
		}
	}

	private boolean isLoaded(CDOID id) {
		InternalCDOObject object = (InternalCDOObject) view.getObject(id, false);
		return object != null && object.cdoState() != CDOState.PROXY;
	}

	// --- Business keys (SH-10) ---

	/** Tells that the model isn't as it was when {@link #keyConflicts} were found. */
	private final class ChangeHandler implements CDOTransactionHandler1.WithUndo {

		@Override
		public void attachingObject(CDOTransaction transaction, CDOObject object) {
			changed();
		}

		@Override
		public void detachingObject(CDOTransaction transaction, CDOObject object) {
			changed();
		}

		@Override
		public void modifyingObject(CDOTransaction transaction, CDOObject object, CDOFeatureDelta featureDelta) {
			changed();
		}

		@Override
		public void undoingObject(CDOTransaction transaction, CDOObject object, CDOFeatureDelta featureDelta) {
			changed();
		}
	}

	private void changed() {
		changes.incrementAndGet();
		keyConflicts = null;
		if (open && recovery != null) {
			recovery.changed();
		}
	}

	/** The uncommitted edits were committed or discarded. */
	private void editsSettled() {
		merged = false;
		if (recovery != null) {
			recovery.clear();
		}
	}

	/** The duplicates to decide (SH-10): none until an action found some, and then as the model is now. */
	private List<CdoKeys.Found> keyConflicts() {
		if (!open || readOnly || !keysToDecide) {
			return List.of();
		}
		if (isDeleted()) {
			// By another user (SPI-11): there is nothing left to compare. What was found before says otherwise until
			// CDO reports the deletion, which is after the document is invalid.
			return List.of();
		}
		List<CdoKeys.Found> found = keyConflicts;
		if (found == null) {
			int before = changes.get();
			found = offline == null ? locked(this::findOnline) : offline.findKeys(keys);
			if (changes.get() == before) {
				keyConflicts = found;
			}
		}
		return found;
	}

	/** Runs {@code work} while no other user's commit changes the view. */
	private <T> T locked(Supplier<T> work) {
		InternalCDOView internal = (InternalCDOView) view;
		synchronized (internal.getViewMonitor()) {
			internal.lockView();
			try {
				return work.get();
			} finally {
				internal.unlockView();
			}
		}
	}

	/**
	 * Looks in the lists of the elements this transaction changed and of those that contain them, and otherwise only
	 * in elements that are loaded (ON-04), unless the server found a duplicate that this didn't.
	 */
	private List<CdoKeys.Found> findOnline() {
		CDOTransaction transaction = transaction();
		Set<EObject> touched = new LinkedHashSet<>();
		for (Collection<CDOObject> objects : List.of(transaction.getNewObjects().values(),
				transaction.getDirtyObjects().values())) {
			for (CDOObject object : List.copyOf(objects)) {
				if (object.cdoState() == CDOState.INVALID_CONFLICT) {
					continue; // another user deleted it (SH-09)
				}
				EObject element = CDOUtil.getEObject(object);
				touched.add(element);
				if (element.eContainer() != null) {
					touched.add(element.eContainer());
				}
			}
		}
		if (touched.isEmpty()) {
			return List.of();
		}
		Set<EObject> owners = new LinkedHashSet<>(touched);
		for (InternalCDOObject object : ((InternalCDOTransaction) transaction).getObjectsList()) {
			if (switch (object.cdoState()) {
			case CLEAN, DIRTY, NEW, CONFLICT -> true;
			default -> false;
			}) {
				owners.add(CDOUtil.getEObject(object));
			}
		}
		if (searchAll) {
			EcoreUtil.getAllContents(rootResource.getContents()).forEachRemaining(e -> owners.add((EObject) e));
		}
		return keys.find(view, owners, touched, this::committed);
	}

	/** @return the element's revision without this transaction's changes, or null if they add it */
	CDORevision committed(CDOObject object) {
		return switch (object.cdoState()) {
		case NEW, TRANSIENT, PREPARED -> null;
		case CLEAN, PROXY -> object.cdoRevision(true);
		default -> ((InternalCDOTransaction) view).getCleanRevisions().get(object);
		};
	}

	/** Looks for duplicates to decide, which {@link #getConflicts()} then lists; @return whether there are any */
	boolean findKeyConflicts() {
		if (readOnly) {
			return false;
		}
		keysToDecide = true;
		changed();
		return !keyConflicts().isEmpty();
	}

	/** @throws EDocumentException EDOC-708 if there are duplicates to decide */
	void checkKeys() throws EDocumentException {
		if (findKeyConflicts()) {
			throw keysNeeded(EDocumentError.DUPLICATE_KEY);
		}
	}

	/** @throws EDocumentException EDOC-702 if an Update left duplicates to decide */
	void checkMergedKeys() throws EDocumentException {
		if (findKeyConflicts()) {
			throw keysNeeded(EDocumentError.MERGE_NEEDED);
		}
	}

	/** EDOC-702 counts the duplicates; EDOC-708, which says that nothing was sent, counts my elements in them. */
	private EDocumentException keysNeeded(EDocumentError error) {
		List<CdoKeys.Found> found = keyConflicts();
		long count = error == EDocumentError.MERGE_NEEDED ? found.size()
				: found.stream().flatMap(f -> f.conflict().mine().stream()).distinct().count();
		return engine.diagnostic(error, uri).value("count", (int) count).toException();
	}

	/** The server's check refused {@code count} elements (EDOC-708): {@link #getConflicts()} lists what it can. */
	EDocumentException keysRefused(int count, Throwable cause) {
		keysToDecide = true;
		searchAll = true;
		changed();
		return engine.diagnostic(EDocumentError.DUPLICATE_KEY, uri).value("count", count).cause(cause).toException();
	}

	/** The changes were committed or discarded: there is nothing to decide, and nothing kept. */
	void forgetKeys() {
		keysToDecide = false;
		searchAll = false;
		keys.forget();
		changed();
	}

	/** Decides duplicates (SH-10), with one command for those whose elements are not all kept. */
	void resolveKeys(Map<EDocumentKeyConflict, EDocumentKeyConflict.Resolution> choices,
			Map<EDocumentKeyConflict, ? extends Map<EDocumentKeyConflict.Difference, EObject>> values) {
		checkOpen();
		Map<CdoKeys.Found, EDocumentKeyConflict.Resolution> chosen = new LinkedHashMap<>();
		for (CdoKeys.Found found : keyConflicts()) {
			EDocumentKeyConflict.Resolution choice = choices.get(found.conflict());
			if (choice != null) {
				chosen.put(found, choice);
			}
		}
		List<Runnable> commands = new ArrayList<>();
		for (Map.Entry<CdoKeys.Found, EDocumentKeyConflict.Resolution> each : chosen.entrySet()) {
			EDocumentKeyConflict conflict = each.getKey().conflict();
			if (each.getValue() == EDocumentKeyConflict.Resolution.KEEP_ALL) {
				continue;
			}
			Map<EDocumentKeyConflict.Difference, EObject> decided = values.containsKey(conflict) ? values.get(conflict)
					: Map.of();
			conflict.check(each.getValue(), each.getValue() == EDocumentKeyConflict.Resolution.COMBINE
					? each.getKey().differences() : List.of(), decided);
			EObject kept = conflict.getKept(each.getValue());
			List<EObject> dropped = conflict.getDropped(each.getValue());
			commands.add(() -> {
				// Another choice may have deleted some of them, or something they were in.
				List<EObject> left = dropped.stream().filter(e -> e.eResource() != null).toList();
				if (kept.eResource() != null) {
					each.getKey().settle(each.getValue(), kept, left, decided, rootResource.getContents());
				}
			});
		}
		if (!commands.isEmpty()) {
			stack().execute(new ChangeCommand(rootResource) {
				@Override
				protected void doExecute() {
					commands.forEach(Runnable::run);
				}
			});
		}
		chosen.forEach((found, choice) -> {
			if (choice == EDocumentKeyConflict.Resolution.KEEP_ALL) {
				keys.keep(found);
			}
		});
		changed();
	}

	List<EDocumentKeyConflict.Difference> getKeyDifferences(EDocumentKeyConflict conflict) {
		return keyConflicts().stream().filter(found -> found.conflict().equals(conflict)).findFirst()
				.map(CdoKeys.Found::differences).orElse(List.of());
	}

	List<EDocumentKeyConflict> getKeyConflicts() {
		return keyConflicts().stream().map(CdoKeys.Found::conflict).toList();
	}

	// --- Internals ---

	private CDOTransaction transaction() {
		return (CDOTransaction) view;
	}

	private EDocumentCommandStack stack() {
		return (EDocumentCommandStack) editingDomain.getCommandStack();
	}

	private void checkOpen() {
		if (!open) {
			throw new IllegalStateException("The document is closed: " + uri);
		}
	}

	/**
	 * Stores the attachment content the model needs in {@code transaction}, then commits it. If the commit fails,
	 * the binary resources this call added are taken out again, and the transaction keeps the model's changes.
	 */
	private void commitTransaction(CDOTransaction transaction, Monitor monitor) throws EDocumentException {
		CdoFeatureMaps.check(engine, uri, transaction.getNewObjects().values().iterator());
		// Only new and changed objects can hold values whose content the repository doesn't have yet; reading
		// them all would load the whole model (ON-04).
		EDocumentException locked;
		try {
			locked = lockedByOthers(transaction);
		} catch (RuntimeException e) {
			throw commitFailure(e, transaction); // reading lock states needs the server too (EDOC-602)
		}
		if (locked != null) {
			throw locked;
		}
		List<EObject> changed = new ArrayList<>();
		transaction.getNewObjects().values().forEach(changed::add);
		transaction.getDirtyObjects().values().forEach(changed::add);
		List<CDOResourceNode> stored = attachments.store(valuesIn(changed.iterator()), transaction);
		boolean recorded = transaction == view && open && recovery != null && recovery.saving();
		try {
			transaction.commit();
		} catch (CommitException | RuntimeException e) {
			if (recorded && !isUnanswered(transaction)) {
				recovery.refused();
			}
			if (!isUnanswered(transaction)) { // or the server may have them
				for (CDOResourceNode node : stored) {
					EcoreUtil.remove(node);
				}
			}
			throw commitFailure(e, transaction);
		}
		if (session instanceof CdoSession s) {
			s.catchUp(transaction);
		}
		if (transaction == view) {
			stack().saveIsDone();
			upgradeNeeded = false;
			editsSettled();
		}
		attachments.saved();
	}

	/**
	 * EDOC-704 (ON-02): a changed element that another user holds a lock on, which would make the commit wait for
	 * the lock and then fail. The element is named by its item label, as the editor shows it, and the user by the
	 * user ID their session signed in with.
	 *
	 * @return the failure to report, or {@code null} if no changed element is locked by another user
	 */
	private EDocumentException lockedByOthers(CDOTransaction transaction) {
		for (CDOObject object : transaction.getDirtyObjects().values()) {
			if (object.cdoWriteLock().isLockedByOthers() || object.cdoWriteOption().isLockedByOthers()
					|| object.cdoReadLock().isLockedByOthers()) {
				return engine.diagnostic(EDocumentError.LOCKED, uri).value("element", label(object))
						.value("user", lockOwner(session, object.cdoLockState())).toException();
			}
		}
		return null;
	}

	/** Labels elements whose model has no item providers, as EMF's reflective editor does. */
	private static final AdapterFactory REFLECTIVE = new ReflectiveItemProviderAdapterFactory();

	/** @return the element's item label, as the editor shows it, or "An element" if it has none */
	private String label(EObject object) {
		Object provider = adapterFactory.adapt(object, IItemLabelProvider.class);
		if (!(provider instanceof IItemLabelProvider)) {
			provider = REFLECTIVE.adapt(object, IItemLabelProvider.class);
		}
		return text(provider, object);
	}

	/** @return {@link #label} for an element of a document that isn't open, as EMF's reflective editor shows it */
	static String reflectiveLabel(EObject object) {
		return text(REFLECTIVE.adapt(object, IItemLabelProvider.class), object);
	}

	private static String text(Object provider, EObject object) {
		String text = provider instanceof IItemLabelProvider p ? p.getText(object) : null;
		return text == null || text.isBlank() ? "An element" : text;
	}

	/** @return the user ID of the session that holds a lock in {@code state}, or "another user" */
	static String lockOwner(CDONet4jSession session, CDOLockState state) {
		List<CDOLockOwner> owners = new ArrayList<>();
		if (state != null) {
			if (state.getWriteLockOwner() != null) {
				owners.add(state.getWriteLockOwner());
			}
			if (state.getWriteOptionOwner() != null) {
				owners.add(state.getWriteOptionOwner());
			}
			owners.addAll(state.getReadLockOwners());
		}
		for (CDOLockOwner owner : owners) {
			if (owner.getSessionID() == session.getSessionID()) {
				continue;
			}
			try {
				for (CDORemoteSession remote : session.getRemoteSessionManager().getRemoteSessions()) {
					if (remote.getSessionID() == owner.getSessionID() && remote.getUserID() != null
							&& !remote.getUserID().isEmpty()) {
						return remote.getUserID();
					}
				}
			} catch (RuntimeException e) {
				// The lock is the news; who holds it is a courtesy.
			}
		}
		return UNKNOWN_USER;
	}

	/** For the user of a session that signed in without one. */
	static final String UNKNOWN_USER = "another user";

	/**
	 * Rolls {@code transaction} back. After the connection dropped (EDOC-602), the server has already released the
	 * old session's locks, so the rollback doesn't ask it to, and works without the server.
	 */
	private void rollbackTransaction(CDOTransaction transaction) {
		if (session instanceof CdoSession s) {
			s.forget(transaction);
		}
		if (session instanceof CdoSession s && !s.isConnected()) {
			boolean release = transaction.options().isAutoReleaseLocksEnabled();
			transaction.options().setAutoReleaseLocksEnabled(false);
			try {
				transaction.rollback();
			} finally {
				transaction.options().setAutoReleaseLocksEnabled(release);
			}
		} else {
			transaction.rollback();
		}
		if (session instanceof CdoSession s) {
			s.catchUp(transaction); // with the commit whose answer was lost, if the server took it
		}
	}

	/** @return whether the last commit's answer was lost, and the server may have it (EDOC-602) */
	private boolean isUnanswered(CDOView transaction) {
		return session instanceof CdoSession s && transaction instanceof CDOTransaction t && s.isUnanswered(t);
	}

	private EDocumentException commitFailure(Exception e, CDOTransaction transaction) {
		OptionalInt refused = CdoKeys.refused(e);
		if (refused.isPresent()) {
			if (transaction != view) {
				return engine.diagnostic(EDocumentError.DUPLICATE_KEY, uri).value("count", refused.getAsInt()).cause(e)
						.toException();
			}
			catchUp();
			return keysRefused(refused.getAsInt(), e);
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof CdoSession.ConnectionLostException) {
				return engine.failure(t, uri, address.server()); // CDO wraps one found during the commit itself
			}
			if (t instanceof CommitConflictException) {
				if (transaction == view) {
					catchUp(); // the refusal may be faster than the commit it is for, which getConflicts() needs
				}
				return refused(e, transaction);
			}
			if (t instanceof LockTimeoutException || t instanceof StaleRevisionLockException
					|| t instanceof OptimisticLockingException) {
				// Another user locked a changed element after the check before the commit.
				EDocumentException locked = lockedByOthers(transaction);
				return locked != null ? locked
						: engine.diagnostic(EDocumentError.LOCKED, uri).value("element", "An element")
								.value("user", "another user").cause(e).toException();
			}
		}
		if (e instanceof RuntimeException runtime) {
			EDocumentException failure = engine.failure(runtime, uri, address.server());
			if (failure.getError() != EDocumentError.UNREADABLE) {
				return failure;
			}
		}
		if (transaction == view) {
			catchUp();
			if (transaction.hasConflict() || isDeleted()) {
				return refused(e, transaction); // the server only says that it lacks an element, if a user deleted it
			}
		}
		String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		return engine.diagnostic(EDocumentError.SAVE_FAILED, uri).value("detail", detail).cause(e).toException();
	}

	private EDocumentException refused(Exception e, CDOTransaction transaction) {
		if (transaction == view && isDeleted()) {
			// The deletion arrived after Save looked for it.
			return engine.diagnostic(EDocumentError.NOT_FOUND, uri).cause(e).toException();
		}
		String user = isUnanswered(transaction) ? session.getUserID() : lastCommitter;
		return engine.diagnostic(EDocumentError.COMMIT_REFUSED, uri)
				.value("user", user == null || user.isEmpty() ? "another user" : user).cause(e).toException();
	}

	/** Waits a moment for the server's last commit to reach the view, so that the user sees what the changes conflict with. */
	private void catchUp() {
		try {
			view.waitForUpdate(newestCommit(view.getBranch()), 2000);
		} catch (RuntimeException e) {
			// It arrives by itself later.
		}
	}

	/**
	 * Changes another user committed reached this view (ON-03, SH-06): listeners hear {@code updated}; CDO
	 * reported locks taken or released on the view's objects: listeners hear {@code locksChanged} (SPI-11).
	 */
	private void viewEvent(IEvent event) {
		// CDO invalidates the view, then notifies the adapters of each changed element, then says it has: listeners
		// hear updating before the notifications and updated after (SPI-11).
		if (moving) {
			// Changing branch or merging: the document tells its listeners itself.
		} else if (open && event instanceof CDOViewInvalidationEvent) {
			incoming = true;
			listeners.fire(l -> l.updating(this));
		}
		// CDO stops notifying when it fails part way, such as CDO 4.28 on a single reference to a class of a dynamic
		// model, and then reports the failure instead of saying the adapters were notified: the update has ended all
		// the same, so listeners aren't left waiting for updated.
		if (event instanceof CDOViewInvalidationEvent || event instanceof CDOViewAdaptersNotifiedEvent) {
			changed();
		}
		if ((event instanceof CDOViewAdaptersNotifiedEvent || event instanceof ThrowableEvent) && incoming && !moving) {
			incoming = false;
			if (open) {
				listeners.fire(l -> l.updated(this));
				if (isDeleted() && !toldDeleted) {
					toldDeleted = true;
					listeners.fire(l -> l.deleted(this));
				}
			}
		}
		if (event instanceof CDOViewLocksChangedEvent locks) {
			if (locks.isInvalidateAll()) {
				lockStates.clear();
			}
			for (CDOLockState state : locks.getLockStates()) {
				if (state.getID() != null) {
					lockStates.put(state.getID(), state);
				}
			}
			if (open) {
				listeners.fire(l -> l.locksChanged(this));
			}
		}
	}

	/**
	 * The Locked by you overlay (04-icons.md): whether this user's session holds a lock on an element of the
	 * document that it has seen locked since Open. Bindery takes no locks; the application takes them through CDO.
	 */
	public boolean isLockedByYou() {
		return open && hasLock(true);
	}

	/**
	 * The Locked by someone else overlay (04-icons.md): whether another user holds a lock on an element of the
	 * document that CDO reported since Open, which would refuse a commit of changes to it (EDOC-704). Answers from
	 * CDO's lock notifications, without asking the server.
	 */
	public boolean isLockedByOthers() {
		return open && hasLock(false);
	}

	private boolean hasLock(boolean mine) {
		for (CDOLockState state : lockStates.values()) {
			List<CDOLockOwner> owners = new ArrayList<>(state.getReadLockOwners());
			if (state.getWriteLockOwner() != null) {
				owners.add(state.getWriteLockOwner());
			}
			if (state.getWriteOptionOwner() != null) {
				owners.add(state.getWriteOptionOwner());
			}
			for (CDOLockOwner owner : owners) {
				if (isMine(owner) == mine) {
					return true;
				}
			}
		}
		return false;
	}

	private boolean isMine(CDOLockOwner owner) {
		return session instanceof CdoSession s ? s.isMine(owner) : owner.getSessionID() == session.getSessionID();
	}

	private void sessionEvent(IEvent event) {
		if (event instanceof CDOSessionInvalidationEvent invalidation && invalidation.getLocalTransaction() == null) {
			lastCommitter = invalidation.getUserID();
		}
		if (event instanceof CdoKeeper.ConnectionEvent) {
			fire(l -> l.connectionChanged(this));
		}
		if (event instanceof CdoLostLocks.LocksEvent locks && locks.view == view) {
			Set<CDOID> ids = new HashSet<>(lockStates.keySet());
			ids.addAll(locks.locked);
			for (CDOID id : ids) {
				lockStates.put(id, locks.view.getSession().getLockStateCache().getLockState(view.getBranch(), id));
			}
			fire(l -> l.locksChanged(this));
			if (!locks.lost.isEmpty()) {
				fire(l -> l.locksLost(this, locks.lost));
			}
		}
	}

	/** Whether the document has its connection to the server (EDOC-602); an offline document needs none. */
	@Override
	public boolean isConnected() {
		return !(session instanceof CdoSession s) || s.isConnected();
	}

	/** @return the CDO object of {@code element} in this document's view, or null */
	private CDOObject inView(EObject element) {
		CDOObject cdo = element == null ? null : CDOUtil.getCDOObject(element);
		return cdo != null && cdo.cdoView() == view ? cdo : null;
	}

	/** Element locks (ON-10), answered from the lock states CDO reported to the view since Open. */
	private final class Locks implements EDocumentLocks {

		/** How long {@link #lock} waits for a lock another user holds (02-engines.md, Locks). */
		private static final long TIMEOUT = 5000;

		@Override
		public LockState getLockState(EObject element) {
			CDOObject cdo = open ? inView(element) : null;
			CDOLockState state = cdo == null ? null : lockStates.get(cdo.cdoID());
			if (state == null) {
				return LockState.NONE;
			}
			boolean yours = false;
			for (CDOLockOwner owner : owners(state)) {
				if (!isMine(owner)) {
					return LockState.OTHERS;
				}
				yours = true;
			}
			return yours ? LockState.YOURS : LockState.NONE;
		}

		@Override
		public String getLockHolder(EObject element) {
			if (getLockState(element) != LockState.OTHERS) {
				return null;
			}
			return lockOwner(session, lockStates.get(inView(element).cdoID()));
		}

		@Override
		public void lock(Collection<? extends EObject> elements, Monitor monitor) throws EDocumentException {
			checkOpen();
			if (readOnly) {
				throw new IllegalStateException("A read-only document takes no locks: " + uri);
			}
			List<CDOObject> objects = new ArrayList<>();
			for (EObject element : elements) {
				CDOObject cdo = inView(element);
				if (cdo == null) {
					throw new IllegalArgumentException("Not an element of " + uri + ": " + element);
				}
				if (getLockState(element) == LockState.OTHERS) {
					throw locked(cdo);
				}
				objects.add(cdo);
			}
			if (objects.isEmpty()) {
				return;
			}
			try {
				view.lockObjects(objects, LockType.WRITE, TIMEOUT);
			} catch (LockTimeoutException | StaleRevisionLockException e) {
				for (CDOObject cdo : objects) {
					if (cdo.cdoWriteLock().isLockedByOthers()) {
						throw locked(cdo);
					}
				}
				throw engine.diagnostic(EDocumentError.LOCKED, uri).value("element", label(objects.get(0)))
						.value("user", "another user").cause(e).toException();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw engine.diagnostic(EDocumentError.LOCKED, uri).value("element", label(objects.get(0)))
						.value("user", "another user").cause(e).toException();
			} catch (RuntimeException e) {
				throw engine.failure(e, uri, address.server());
			}
		}

		@Override
		public void unlock(Collection<? extends EObject> elements) {
			checkOpen();
			List<CDOObject> objects = new ArrayList<>();
			for (EObject element : elements) {
				CDOObject cdo = inView(element);
				if (cdo != null && session instanceof CdoSession s && view instanceof CDOTransaction transaction) {
					s.unlocking(transaction, cdo.cdoID());
				}
				if (cdo != null && getLockState(element) == LockState.YOURS) {
					objects.add(cdo);
				}
			}
			if (!objects.isEmpty()) {
				view.unlockObjects(objects, LockType.WRITE);
			}
		}

		private EDocumentException locked(CDOObject cdo) {
			return engine.diagnostic(EDocumentError.LOCKED, uri).value("element", label(cdo))
					.value("user", lockOwner(session, cdo.cdoLockState())).toException();
		}
	}

	/** @return everyone who holds a lock in {@code state} */
	static List<CDOLockOwner> owners(CDOLockState state) {
		List<CDOLockOwner> owners = new ArrayList<>(state.getReadLockOwners());
		if (state.getWriteLockOwner() != null) {
			owners.add(state.getWriteLockOwner());
		}
		if (state.getWriteOptionOwner() != null) {
			owners.add(state.getWriteOptionOwner());
		}
		return owners;
	}

	/**
	 * Conflicts (SH-09): resolved by keeping the transaction's change set, rolling back to the repository's current
	 * state, and applying the change set again without the changes to elements kept as theirs.
	 */
	private final class Conflicts implements EDocumentConflicts {

		@Override
		public List<EDocumentConflict> getConflicts() {
			if (!open || readOnly) {
				return List.of();
			}
			List<EDocumentConflict> result = new ArrayList<>(mergeConflicts());
			CDOTransaction transaction = transaction();
			Set<CDOObject> objects = transaction.getConflicts();
			if (objects.isEmpty()) {
				return result;
			}
			Map<CDOID, CDORevisionDelta> mine = transaction.getRevisionDeltas();
			Map<InternalCDOObject, InternalCDORevision> clean = ((InternalCDOTransaction) transaction).getCleanRevisions();
			// Their values, read as EMF values from a view of the repository's current state.
			CDOView head = session.openView();
			try {
				for (CDOObject object : objects) {
					boolean deleted = object.cdoState() == CDOState.INVALID_CONFLICT;
					List<EDocumentConflict.FeatureConflict> features = new ArrayList<>();
					CDORevisionDelta delta = mine.get(object.cdoID());
					InternalCDORevision base = clean.get(object);
					if (!deleted && delta != null && base != null) {
						CDORevision current = session.getRevisionManager().getRevision(object.cdoID(),
								view.getBranch().getHead(), CDORevision.UNCHUNKED, CDORevision.DEPTH_NONE, true);
						EObject theirs = head.getObject(object.cdoID());
						for (CDOFeatureDelta change : delta.getFeatureDeltas()) {
							EStructuralFeature feature = change.getFeature();
							if (feature == CDOContainerFeatureDelta.CONTAINER_FEATURE) {
								continue; // a move shows in the elements it was between
							}
							if (current == null || Objects.equals(value(base, feature),
									value((InternalCDORevision) current, feature))) {
								continue; // only I changed it
							}
							features.add(new EDocumentConflict.FeatureConflict(feature, emfValue(object, feature),
									inThisView(emfValue(theirs, feature))));
						}
					}
					result.add(new EDocumentConflict(object, deleted, features));
				}
			} finally {
				head.close();
			}
			return result;
		}

		@Override
		public void resolve(Map<? extends EObject, EDocumentConflict.Resolution> choices, Monitor monitor)
				throws EDocumentException {
			checkOpen();
			if (readOnly) {
				return;
			}
			resolveMerge(choices);
			CDOTransaction transaction = transaction();
			if (transaction.getConflicts().isEmpty()) {
				stack().flush();
				findKeyConflicts();
				return;
			}
			Set<CDOID> theirs = new HashSet<>();
			for (CDOObject object : transaction.getConflicts()) {
				EDocumentConflict.Resolution choice = choices.get(object);
				if (choice == null) {
					choice = choices.get(CDOUtil.getEObject(object));
				}
				boolean deleted = object.cdoState() == CDOState.INVALID_CONFLICT;
				if (deleted && choice == EDocumentConflict.Resolution.KEEP_MINE) {
					throw new IllegalArgumentException("Another user deleted " + label(object) + "; only theirs can be kept");
				}
				if (deleted || choice == EDocumentConflict.Resolution.KEEP_THEIRS) {
					theirs.add(object.cdoID());
				}
			}
			InternalCDOTransaction internal = (InternalCDOTransaction) transaction;
			// New elements come back as the same objects, so the user's references and adapters stay valid.
			Map<CDOID, InternalCDOObject> created = new LinkedHashMap<>();
			for (CDOObject object : transaction.getNewObjects().values()) {
				created.put(object.cdoID(), (InternalCDOObject) object);
			}
			CdoResolution.Mine mine = mine(internal);
			Map<CDOID, InternalCDORevision> origins = new HashMap<>();
			internal.getCleanRevisions().forEach((object, revision) -> origins.put(object.cdoID(), revision));
			for (int attempt = 0;; attempt++) {
				// The user's locks outlast the rollback: it only takes the repository's state again.
				boolean release = transaction.options().isAutoReleaseLocksEnabled();
				transaction.options().setAutoReleaseLocksEnabled(false);
				try {
					transaction.rollback();
				} finally {
					transaction.options().setAutoReleaseLocksEnabled(release);
				}
				try {
					takeNewest(internal, mine.deleted());
					CdoResolution resolution = new CdoResolution(mine, (id, feature) -> theirs.contains(id), origins::get,
							id -> (InternalCDORevision) internal.getRevision(id),
							(id, holder) -> before(internal, id, origins.get(holder), holder));
					Map<CDOID, CDORevision> before = new HashMap<>();
					List<CDORevisionKey> changed = new ArrayList<>();
					resolution.changed().forEach((id, revision) -> {
						InternalCDORevision current = (InternalCDORevision) internal.getRevision(id);
						CDORevisionDelta delta = revision.compare(current);
						if (!delta.isEmpty()) {
							before.put(id, current);
							changed.add(delta);
						}
					});
					List<CDOIDAndVersion> detached = new ArrayList<>();
					for (CDOID id : resolution.deleted()) {
						detached.add(CDOIDUtil.createIDAndVersion(id, CDOBranchVersion.UNSPECIFIED_VERSION));
					}
					reattach(internal, resolution.added(), created);
					internal.applyChangeSet(CDORevisionUtil.createChangeSetData(List.of(), changed, detached), internal,
							internal, null, false);
					registerCleanRevisions(internal, before);
					break;
				} catch (ChangeSetOutdatedException e) {
					if (attempt > 0) {
						String user = lastCommitter;
						throw engine.diagnostic(EDocumentError.COMMIT_REFUSED, uri)
								.value("user", user == null || user.isEmpty() ? "another user" : user).cause(e)
								.toException();
					}
				} catch (RuntimeException e) {
					throw engine.failure(e, uri, address.server());
				}
			}
			stack().flush();
			changed();
			findKeyConflicts();
		}

		/**
		 * @return the element with {@code id} as it was before another user put it into {@code holder}; its newest
		 *         revision if the repository keeps no history to tell; or null if the other user created it
		 */
		private static InternalCDORevision before(InternalCDOTransaction transaction, CDOID id,
				InternalCDORevision origin, CDOID holder) {
			InternalCDORevision newest = (InternalCDORevision) transaction.getRevision(id);
			if (!transaction.getSession().getRepositoryInfo().isSupportingAudits()) {
				return newest.getVersion() == CDOBranchVersion.FIRST_VERSION ? null : newest;
			}
			long time = origin == null ? CDOBranchPoint.UNSPECIFIED_DATE : origin.getRevised();
			if (time == CDOBranchPoint.UNSPECIFIED_DATE) {
				time = transaction.getRevision(holder).getTimeStamp() - 1;
			}
			CDOBranch branch = transaction.getBranch();
			CDOBranchPoint base = branch.getBase();
			CDOBranchPoint point = !branch.isMainBranch() && time < base.getTimeStamp() ? base : branch.getPoint(time);
			return (InternalCDORevision) transaction.getSession().getRevisionManager().getRevision(id, point,
					CDORevision.UNCHUNKED, CDORevision.DEPTH_NONE, true);
		}

		/** A rollback brings a deleted element back as it was when the user deleted it, not as the repository has it. */
		private static void takeNewest(InternalCDOTransaction transaction, Collection<CDOID> ids) {
			for (CDOID id : ids) {
				InternalCDORevision newest = (InternalCDORevision) transaction.getRevision(id);
				InternalCDOObject object = (InternalCDOObject) transaction.getObject(id, false);
				if (object != null && newest != null && object.cdoState() == CDOState.CLEAN
						&& object.cdoRevision() != newest) {
					object.cdoInternalSetRevision(newest);
					object.cdoInternalPostLoad();
				}
			}
		}

		private CdoResolution.Mine mine(InternalCDOTransaction transaction) {
			Map<CDOID, InternalCDORevision> added = new LinkedHashMap<>();
			Map<CDOID, InternalCDORevision> changed = new LinkedHashMap<>();
			transaction.getNewObjects().values().forEach(each -> added.put(each.cdoID(), revision(each, transaction)));
			transaction.getDirtyObjects().values()
					.forEach(each -> changed.put(each.cdoID(), revision(each, transaction)));
			changed.keySet().retainAll(transaction.getRevisionDeltas().keySet());
			return new CdoResolution.Mine(added, changed, new LinkedHashSet<>(transaction.getDetachedObjects().keySet()));
		}

		private static InternalCDORevision revision(CDOObject object, InternalCDOTransaction transaction) {
			InternalCDORevision revision = ((InternalCDORevision) object.cdoRevision()).copy();
			revision.convertEObjects(transaction);
			return revision;
		}

		@Override
		public List<EDocumentKeyConflict> getKeyConflicts() {
			return CdoDocument.this.getKeyConflicts();
		}

		@Override
		public List<EDocumentKeyConflict.Difference> getKeyDifferences(EDocumentKeyConflict conflict) {
			return CdoDocument.this.getKeyDifferences(conflict);
		}

		@Override
		public void resolveKeys(Map<EDocumentKeyConflict, EDocumentKeyConflict.Resolution> choices,
				Map<EDocumentKeyConflict, ? extends Map<EDocumentKeyConflict.Difference, EObject>> values) {
			CdoDocument.this.resolveKeys(choices, values);
		}

		/**
		 * A merge's conflicts (ON-06): each element both branches changed, with the features both changed, this
		 * branch's value as mine and the merged branch's as theirs; and each element this branch changed that the
		 * merged branch deleted.
		 */
		private List<EDocumentConflict> mergeConflicts() {
			PendingMerge merge = pendingMerge;
			if (merge == null) {
				return List.of();
			}
			List<EDocumentConflict> result = new ArrayList<>();
			for (Map.Entry<CDOID, Boolean> entry : merge.deleted.entrySet()) {
				CDOObject object = mine(entry.getKey());
				if (object == null) {
					continue;
				}
				List<EDocumentConflict.FeatureConflict> features = new ArrayList<>();
				if (!entry.getValue()) {
					EObject theirs = theirs(merge, entry.getKey());
					for (EStructuralFeature feature : merge.features.getOrDefault(entry.getKey(), List.of())) {
						features.add(new EDocumentConflict.FeatureConflict(feature, emfValue(object, feature),
								inThisView(emfValue(theirs, feature))));
					}
				}
				result.add(new EDocumentConflict(object, entry.getValue(), features));
			}
			return result;
		}

		/**
		 * Resolves the merge conflicts {@code choices} names (ON-06). Keeping theirs sets the merged branch's values,
		 * or deletes the element if the merged branch deleted it; keeping mine leaves the element as it is, even one
		 * the merged branch deleted. Unnamed conflicts stay open.
		 */
		private void resolveMerge(Map<? extends EObject, EDocumentConflict.Resolution> choices)
				throws EDocumentException {
			PendingMerge merge = pendingMerge;
			if (merge == null) {
				return;
			}
			Set<CDOID> theirs = new LinkedHashSet<>();
			Set<CDOID> decided = new LinkedHashSet<>();
			for (CDOID id : merge.deleted.keySet()) {
				CDOObject object = mine(id);
				EDocumentConflict.Resolution choice = object == null ? null : choices.get(object);
				if (object != null && choice == null) {
					choice = choices.get(CDOUtil.getEObject(object));
				}
				if (object == null || choice != null) {
					decided.add(id);
				}
				if (choice == EDocumentConflict.Resolution.KEEP_THEIRS) {
					theirs.add(id);
				}
			}
			if (!theirs.isEmpty()) {
				keepTheirs(merge, theirs);
			}
			merge.deleted.keySet().removeAll(decided);
			if (merge.deleted.isEmpty()) {
				endMerge();
			}
		}

		/** Merges again with theirs for these elements too, and makes the edits since the merge in the result. */
		private void keepTheirs(PendingMerge merge, Set<CDOID> theirs) throws EDocumentException {
			InternalCDOTransaction internal = (InternalCDOTransaction) transaction();
			Map<CDOID, InternalCDOObject> created = new LinkedHashMap<>();
			for (CDOObject object : internal.getNewObjects().values()) {
				created.put(object.cdoID(), (InternalCDOObject) object);
			}
			CdoResolution.Mine mine = mine(internal);
			Map<CDOID, InternalCDORevision> now = new LinkedHashMap<>();
			Set<CDOID> ids = merge.ids();
			ids.addAll(mine.added().keySet());
			ids.addAll(mine.changed().keySet());
			ids.addAll(mine.deleted());
			ids.forEach(id -> now.put(id, mine.added().containsKey(id) ? mine.added().get(id)
					: mine.changed().containsKey(id) ? mine.changed().get(id)
							: mine.deleted().contains(id) ? null : merge.before.get(id)));
			CdoStates edited = merge.before.with(now);
			merge.keepingTheirs.addAll(theirs);
			CdoStates result = merge.result();
			merge.result = result.plus(merge.result, edited, ids,
					(id, feature) -> theirs.contains(id) && feature != null && merge.isTheirs(id, feature));
			moving = true;
			listeners.fire(l -> l.updating(CdoDocument.this));
			try {
				boolean release = internal.options().isAutoReleaseLocksEnabled();
				internal.options().setAutoReleaseLocksEnabled(false);
				try {
					internal.rollback();
				} finally {
					internal.options().setAutoReleaseLocksEnabled(release);
				}
				takeNewest(internal, mine.deleted());
				internal.merge(merge.source, CdoDocument::nothing);
				merged = true;
				apply(merge, created);
			} catch (RuntimeException e) {
				throw engine.failure(e, uri, address.server());
			} finally {
				moving = false;
				stack().flush();
				listeners.fire(l -> l.updated(CdoDocument.this));
			}
		}

		/** Changes the document, which has no changes, to the merge's result. */
		private void apply(PendingMerge merge, Map<CDOID, InternalCDOObject> created) {
			InternalCDOTransaction internal = (InternalCDOTransaction) transaction();
			// Commits may have arrived since the merge began.
			CdoStates newest = CdoStates.at(internal.getSession().getRevisionManager(), internal.getBranch().getHead());
			CdoStates result = newest.plus(merge.before, merge.result, merge.ids(), (id, feature) -> false);
			List<CDOIDAndVersion> added = new ArrayList<>();
			List<InternalCDORevision> again = new ArrayList<>();
			List<CDORevisionKey> changed = new ArrayList<>();
			List<CDOIDAndVersion> detached = new ArrayList<>();
			Map<CDOID, CDORevision> clean = new HashMap<>();
			for (CDOID id : result.changed()) {
				InternalCDORevision revision = result.get(id);
				InternalCDORevision current = newest.get(id);
				if (revision != null && current == null) {
					revision = revision.copy();
					revision.setRevised(CDOBranchPoint.UNSPECIFIED_DATE); // it may come from an old state
				}
				if (revision == null) {
					if (current != null) {
						detached.add(CDOIDUtil.createIDAndVersion(id, CDOBranchVersion.UNSPECIFIED_VERSION));
					}
				} else if (current == null) {
					if (created.containsKey(id)) {
						again.add(revision);
					} else {
						added.add(revision);
					}
				} else {
					CDORevisionDelta delta = revision.compare(current);
					if (!delta.isEmpty()) {
						clean.put(id, current);
						changed.add(delta);
					}
				}
			}
			ManagedRevisionProvider head = new ManagedRevisionProvider(internal.getSession().getRevisionManager(),
					internal.getBranch().getHead());
			reattach(internal, again, created);
			continueVersions(head, again, created);
			CDOChangeSetData changes = CDORevisionUtil.createChangeSetData(added, changed, detached);
			internal.applyChangeSet(changes, head.withSynthetics(), head, null, false);
			// As after resolving a commit's conflicts: CDO leaves the changed elements dirty without the revision a
			// later edit compares with, so record this branch's committed one (SH-09).
			registerCleanRevisions(internal, clean);
		}

		/** An element that was deleted on this branch, and is back, goes on with the versions it had. */
		private void continueVersions(ManagedRevisionProvider head, List<InternalCDORevision> added,
				Map<CDOID, InternalCDOObject> created) {
			if (added.isEmpty()) {
				return;
			}
			SyntheticCDORevision[] deletions = new SyntheticCDORevision[added.size()];
			((InternalCDORevisionManager) head.getRevisionManager()).getRevisions(
					added.stream().map(InternalCDORevision::getID).toList(), head.getBranchPoint(), CDORevision.UNCHUNKED,
					CDORevision.DEPTH_NONE, true, deletions);
			for (int i = 0; i < deletions.length; i++) {
				if (deletions[i] != null) {
					created.get(added.get(i).getID()).cdoRevision().setVersion(deletions[i].getVersion());
				}
			}
		}

		/** @return this view's element with {@code id}, or null if it has none */
		private CDOObject mine(CDOID id) {
			try {
				CDOObject object = view.getObject(id, true);
				return object == null || object.cdoState() == CDOState.TRANSIENT ? null : object;
			} catch (RuntimeException e) {
				return null;
			}
		}

		/** @return the merged branch's element with {@code id}, or null if it has none */
		private EObject theirs(PendingMerge merge, CDOID id) {
			try {
				return CDOUtil.getEObject(merge.theirs.getObject(id));
			} catch (RuntimeException e) {
				return null;
			}
		}

		/**
		 * Records the repository's revision of each element the user's changes were put back on.
		 * CDO's {@code applyChangeSet} makes them dirty without one, and CDO needs it to tell
		 * whether a later edit undoes the change: without it the next edit of the element fails.
		 * On a branch, CDO also takes an element that the branch hadn't changed yet for one that it had, and counts
		 * its versions from there, so that the server refuses a later edit.
		 */
		private void registerCleanRevisions(InternalCDOTransaction internal, Map<CDOID, CDORevision> before) {
			Map<InternalCDOObject, InternalCDORevision> clean = internal.getCleanRevisions();
			for (Map.Entry<CDOID, CDORevision> entry : before.entrySet()) {
				InternalCDOObject object = (InternalCDOObject) internal.getObject(entry.getKey(), false);
				if (object != null && object.cdoState() == CDOState.DIRTY && !clean.containsKey(object)
						&& entry.getValue() != null) {
					InternalCDORevision revision = (InternalCDORevision) entry.getValue();
					registerCleanRevision(internal, object, revision);
				}
			}
		}

		/**
		 * Attaches the user's new elements to the transaction again after a rollback, as CDO's
		 * {@code applyChangeSet} would attach copies of them, keeping the objects themselves.
		 */
		private void reattach(InternalCDOTransaction internal, List<InternalCDORevision> newObjects,
				Map<CDOID, InternalCDOObject> created) {
			List<InternalCDOObject> attached = new ArrayList<>();
			for (InternalCDORevision each : newObjects) {
				InternalCDORevision revision = each.copy();
				InternalCDOObject object = created.get(revision.getID());
				if (object == null) {
					continue;
				}
				revision.setBranchPoint(internal.getBranch().getHead());
				revision.setVersion(0);
				object.cdoInternalSetView(internal);
				object.cdoInternalSetID(revision.getID());
				object.cdoInternalSetRevision(revision);
				object.cdoInternalSetState(CDOState.NEW);
				internal.registerObject(object);
				attached.add(object);
			}
			for (InternalCDOObject object : attached) {
				object.cdoInternalPostLoad();
				internal.registerAttached(object, true);
			}
			CdoEdits.skipIds(internal);
		}

		/** @return the raw value of {@code feature} in {@code revision}, for comparing */
		private Object value(InternalCDORevision revision, EStructuralFeature feature) {
			Object value = revision.getValue(feature);
			return value instanceof List<?> list ? new ArrayList<>(list) : value;
		}

		/** @return the EMF value of {@code feature}, a list copy if it is many-valued */
		private Object emfValue(EObject object, EStructuralFeature feature) {
			if (object == null) {
				return null;
			}
			Object value = object.eGet(feature);
			return value instanceof List<?> list ? List.copyOf(list) : value;
		}

		/** @return {@code value} with each element of another view replaced by this view's element */
		private Object inThisView(Object value) {
			if (value instanceof EObject element) {
				CDOObject cdo = CDOUtil.getCDOObject(element);
				return cdo == null ? element : CDOUtil.getEObject(view.getObject(cdo.cdoID()));
			}
			if (value instanceof List<?> list) {
				List<Object> mapped = new ArrayList<>();
				for (Object item : list) {
					mapped.add(inThisView(item));
				}
				return List.copyOf(mapped);
			}
			return value;
		}
	}

	// --- History and branches (ON-06) ---

	/** Ends a pending merge: its conflicts are no longer reported. */
	private void endMerge() {
		PendingMerge merge = pendingMerge;
		pendingMerge = null;
		if (merge != null && !merge.theirs.isClosed()) {
			merge.theirs.close();
		}
	}

	/** Records that {@code before} is what the changes to {@code object}, which CDO applied, started from. */
	static void registerCleanRevision(InternalCDOTransaction transaction, InternalCDOObject object,
			InternalCDORevision before) {
		transaction.getCleanRevisions().put(object, before);
		InternalCDORevision now = object.cdoRevision();
		if (now != null && before.getBranch() != transaction.getBranch()) {
			now.setBranchPoint(before);
			now.setVersion(before.getVersion());
		}
	}

	/** A merge of branches (ON-06), until its conflicts are decided. */
	private static final class PendingMerge {
		/** What was merged: the newest state of the other branch then. */
		final CDOBranchPoint source;
		/** Each conflict's element that is still open, and whether the merged branch deleted it. */
		final Map<CDOID, Boolean> deleted;
		/** The features both branches changed, for each element both changed. */
		final Map<CDOID, List<EStructuralFeature>> features;
		/** This branch when the merge began, and its changes since the branches last met. */
		final CdoStates before;
		/** Where the branches last met. */
		private final CdoStates base;
		private final Set<CDOID> changes;
		private final Set<CDOID> theirChanges;
		private final CdoStates theirState;
		/** The elements that the merged branch deleted and this one changed. */
		private final Set<CDOID> gone = new LinkedHashSet<>();
		private final Set<CDOID> keepingTheirs = new HashSet<>();
		/** The document as the merge left it, without later edits. */
		CdoStates result;
		/** The merged branch as it was merged, for their values. */
		CDOView theirs;

		PendingMerge(CDOSession session, CDOBranchPoint target, CDOBranchPoint source) {
			this.source = source;
			before = CdoStates.at(session.getRevisionManager(), target);
			theirState = CdoStates.at(session.getRevisionManager(), source);
			CdoMergeBase met = new CdoMergeBase(session);
			base = met.find(target, source);
			changes = met.differing(base, before);
			Merger merger = new Merger();
			theirChanges = met.differing(base, theirState);
			merger.merge(base.changes(before, changes), base.changes(theirState, theirChanges));
			deleted = merger.deleted;
			features = merger.features;
			deleted.forEach((id, isGone) -> {
				if (isGone) {
					gone.add(id);
				}
			});
			result = result();
		}

		/** Whether the merged branch's value of {@code feature}, or its place if null, is taken for the element. */
		boolean isTheirs(CDOID id, EStructuralFeature feature) {
			return keepingTheirs.contains(id) && (feature == null || gone.contains(id)
					|| features.getOrDefault(id, List.of()).contains(feature));
		}

		/** @return the elements that the merge, or an edit that is in its result, may have changed */
		Set<CDOID> ids() {
			Set<CDOID> ids = new LinkedHashSet<>(theirChanges);
			ids.addAll(result.changed());
			return ids;
		}

		/** @return both branches' changes together */
		CdoStates result() {
			Set<CDOID> kept = new LinkedHashSet<>(gone);
			kept.removeAll(keepingTheirs);
			return theirState.keeping(kept, base, before).plus(base, before, changes, this::isTheirs);
		}
	}

	/**
	 * Finds the conflicts of a merge of branches as CDO's many-valued merger does, for {@link EDocument#getConflicts()}
	 * (ON-06). It changes nothing: {@link PendingMerge} merges, by values instead of positions.
	 */
	private static final class Merger extends DefaultCDOMerger.PerFeature.ManyValued {
		final Map<CDOID, Boolean> deleted = new LinkedHashMap<>();
		final Map<CDOID, List<EStructuralFeature>> features = new HashMap<>();

		@Override
		public synchronized CDOChangeSetData merge(CDOChangeSet target, CDOChangeSet source) {
			try {
				return super.merge(target, source);
			} catch (ConflictException e) {
				return e.getResult(); // recorded above
			}
		}

		@Override
		protected Object changedInSourceAndTarget(CDORevisionDelta targetDelta, CDORevisionDelta sourceDelta) {
			Object merged = super.changedInSourceAndTarget(targetDelta, sourceDelta);
			Object conflict = merged instanceof Pair<?, ?> pair ? pair.getElement2() : merged;
			if (!(conflict instanceof DefaultCDOMerger.ChangedInSourceAndTargetConflict both)) {
				return merged;
			}
			InternalCDORevisionDelta result = merged instanceof Pair<?, ?> pair
					? (InternalCDORevisionDelta) pair.getElement1()
					: new CDORevisionDeltaImpl(targetDelta, false);
			List<EStructuralFeature> changed = new ArrayList<>();
			for (CDOFeatureDelta mine : both.getTargetDelta().getFeatureDeltas()) {
				result.addFeatureDelta(mine, null); // this branch's value is kept
				if (mine.getFeature() != CDOContainerFeatureDelta.CONTAINER_FEATURE) { // a move shows in the lists
					changed.add(mine.getFeature());
				}
			}
			deleted.put(targetDelta.getID(), false);
			features.put(targetDelta.getID(), changed);
			return result;
		}

		@Override
		protected Object changedInTargetAndDetachedInSource(CDORevisionDelta targetDelta) {
			deleted.put(targetDelta.getID(), true);
			return targetDelta; // this branch's element is kept until the conflict is resolved
		}

		@Override
		protected Object changedInSourceAndDetachedInTarget(CDORevisionDelta sourceDelta) {
			return sourceDelta.getID(); // deleted on this branch: it stays deleted
		}
	}

	/** For CDO to record what the next commit merges: {@link PendingMerge} makes the changes. */
	private static CDOChangeSetData nothing(CDOChangeSet target, CDOChangeSet source) {
		return CDORevisionUtil.createChangeSetData(List.of(), List.of(), List.of());
	}

	/** @return the commit's ID, which names its branch and time */
	private static String commitId(CDOCommitInfo info) {
		return info.getBranch().getID() + ":" + info.getTimeStamp();
	}

	/** @return the branch point a commit ID names */
	private CDOBranchPoint commitPoint(EDocumentCommit commit) {
		String id = commit.id();
		int colon = id.indexOf(':');
		CDOBranch branch = colon < 0 ? null
				: session.getBranchManager().getBranch(Integer.parseInt(id.substring(0, colon)));
		if (branch == null) {
			throw new IllegalArgumentException("Not a commit of " + uri + ": " + id);
		}
		return branch.getPoint(Long.parseLong(id.substring(colon + 1)));
	}

	private static EDocumentCommit commit(CDOCommitInfo info) {
		CDOBranchPoint merged = info.getMergeSource();
		return new EDocumentCommit(commitId(info), Instant.ofEpochMilli(info.getTimeStamp()), info.getUserID(),
				info.getComment(), merged == null ? null : merged.getBranch().getID() + ":" + merged.getTimeStamp());
	}

	/** The document's past commits, from CDO's commit infos and audit views (ON-06). */
	private final class History implements EDocumentHistory {

		@Override
		public List<EDocumentCommit> getCommits(Monitor monitor) throws EDocumentException {
			return commits(null);
		}

		@Override
		public List<EDocumentCommit> getCommits(EObject element, Monitor monitor) throws EDocumentException {
			CDOObject cdo = inView(element);
			if (cdo == null || cdo.cdoState() == CDOState.NEW || cdo.cdoState() == CDOState.TRANSIENT) {
				return List.of();
			}
			return commits(cdo.cdoID());
		}

		/** @return the commits of the document, or those that added or changed {@code element}, newest first */
		private List<EDocumentCommit> commits(CDOID element) throws EDocumentException {
			checkOpen();
			try {
				List<CDOCommitInfo> infos = new ArrayList<>();
				CDOBranch branch = view.getBranch();
				long newest = past ? view.getTimeStamp() : CDOBranchPoint.UNSPECIFIED_DATE;
				while (branch != null) {
					// CDO lists them from the newest time given back to the oldest.
					session.getCommitInfoManager().getCommitInfos(branch, newest, CDOBranchPoint.UNSPECIFIED_DATE,
							infos::add);
					if (branch.isMainBranch()) {
						break;
					}
					// Before the branch was created: the branch it came from, up to that time.
					CDOBranchPoint base = branch.getBase();
					branch = base.getBranch();
					newest = base.getTimeStamp();
				}
				infos.sort(Comparator.comparingLong(CDOCommitInfo::getTimeStamp).reversed());
				Map<CDOID, Boolean> belonging = new HashMap<>();
				List<EDocumentCommit> result = new ArrayList<>();
				for (CDOCommitInfo info : infos) {
					if (element == null ? touches(info, belonging) : adds(info, element)) {
						result.add(commit(info));
					}
				}
				return result;
			} catch (RuntimeException e) {
				throw engine.failure(e, uri, address.server());
			}
		}

		/** @return whether {@code info} added or changed {@code element} */
		private boolean adds(CDOCommitInfo info, CDOID element) {
			for (CDOIDAndVersion key : info.getNewObjects()) {
				if (element.equals(key.getID())) {
					return true;
				}
			}
			for (CDORevisionKey key : info.getChangedObjects()) {
				if (element.equals(key.getID())) {
					return true;
				}
			}
			return false;
		}

		/** @return whether {@code info} added, changed or deleted an element of the document */
		private boolean touches(CDOCommitInfo info, Map<CDOID, Boolean> belonging) {
			CDOBranchPoint at = info.getBranch().getPoint(info.getTimeStamp());
			for (CDOIDAndVersion key : info.getNewObjects()) {
				if (belongs(key.getID(), at, belonging)) {
					return true;
				}
			}
			for (CDORevisionKey key : info.getChangedObjects()) {
				if (belongs(key.getID(), at, belonging)) {
					return true;
				}
			}
			CDOBranchPoint before = info.getBranch().getPoint(info.getTimeStamp() - 1);
			for (CDOIDAndVersion key : info.getDetachedObjects()) {
				if (belongs(key.getID(), before, belonging)) {
					return true;
				}
			}
			return false;
		}

		/**
		 * @return whether the element with {@code id} was in the document at {@code point}: the document's resource
		 *         itself, or contained, directly or not, in it
		 */
		private boolean belongs(CDOID id, CDOBranchPoint point, Map<CDOID, Boolean> belonging) {
			CDOID root = rootResource.cdoID();
			List<CDOID> path = new ArrayList<>();
			Boolean answer = null;
			while (answer == null) {
				if (id == null || id.isNull()) {
					answer = false;
				} else if (id.equals(root)) {
					answer = true;
				} else if (belonging.containsKey(id)) {
					answer = belonging.get(id);
				} else if (path.contains(id)) {
					answer = false;
				} else {
					path.add(id);
					CDORevision revision = session.getRevisionManager().getRevision(id, point, CDORevision.UNCHUNKED,
							CDORevision.DEPTH_NONE, true);
					if (revision == null) {
						answer = false;
					} else {
						Object container = revision.data().getContainerID();
						id = container instanceof CDOID c && !c.isNull() ? c : revision.data().getResourceID();
					}
				}
			}
			for (CDOID step : path) {
				belonging.put(step, answer);
			}
			return answer;
		}

		@Override
		public List<EObject> getChanged(EDocumentCommit commit, Monitor monitor) throws EDocumentException {
			checkOpen();
			try {
				CDOBranchPoint point = commitPoint(commit);
				CDOCommitInfo info = session.getCommitInfoManager().getCommitInfo(point.getBranch(),
						point.getTimeStamp(), true);
				if (info == null) {
					return List.of();
				}
				Set<CDOID> ids = new java.util.LinkedHashSet<>();
				info.getNewObjects().forEach(key -> ids.add(key.getID()));
				info.getChangedObjects().forEach(key -> ids.add(key.getID()));
				List<EObject> result = new ArrayList<>();
				for (CDOID id : ids) {
					EObject element = element(id);
					if (element != null) {
						result.add(element);
					}
				}
				return result;
			} catch (RuntimeException e) {
				throw engine.failure(e, uri, address.server());
			}
		}

		/** @return the document's element with {@code id}, as it is now, or null if it has none */
		private EObject element(CDOID id) {
			CDOObject object;
			try {
				object = view.getObject(id);
			} catch (RuntimeException e) {
				return null; // deleted since
			}
			if (object == null || object instanceof CDOResourceNode || object.cdoState() == CDOState.TRANSIENT
					|| object.cdoState() == CDOState.INVALID) {
				return null;
			}
			EObject element = CDOUtil.getEObject(object);
			return element.eResource() == rootResource ? element : null;
		}

		@Override
		public EDocument open(EDocumentCommit commit, Map<String, ?> options, Monitor monitor)
				throws EDocumentException {
			checkOpen();
			CDOBranchPoint point = commitPoint(commit);
			Map<String, Object> pastOptions = new HashMap<>(options == null ? Map.of() : options);
			pastOptions.put(OPTION_READ_ONLY, Boolean.TRUE);
			return engine.openPast(address, point.getBranch(), point.getTimeStamp(), pastOptions, monitor);
		}

		@Override
		public EObject getCounterpart(EObject element, EDocument other) {
			if (!(other instanceof CdoDocument document) || !document.open || document.session != session) {
				return null;
			}
			CDOObject cdo = element == null ? null : CDOUtil.getCDOObject(element);
			if (cdo == null || cdo.cdoView() == null || cdo.cdoView().getSession() != session
					|| cdo.cdoState() == CDOState.NEW || cdo.cdoState() == CDOState.TRANSIENT) {
				return null;
			}
			if (cdo.cdoView() == document.view) {
				return element;
			}
			try {
				CDOObject counterpart = document.view.getObject(cdo.cdoID());
				if (counterpart == null || counterpart.cdoState() == CDOState.NEW) {
					return null;
				}
				EObject result = CDOUtil.getEObject(counterpart);
				return result.eResource() == document.rootResource ? result : null;
			} catch (RuntimeException e) {
				return null;
			}
		}
	}

	/** The repository's branches, and moving the document between them (ON-06). */
	/** Queries run on the server (ON-05), with CDO's OCL query handler. */
	private final class Queries implements EDocumentQueries {

		/** CDO's name for its OCL query language. */
		private static final String OCL = "ocl";

		/** How CDO's OCL query handler begins the message of an expression it can't parse or evaluate. */
		private static final String OCL_FAILURE = "Problem executing OCL query";

		@Override
		public List<EObject> query(String expression, EObject context, Map<String, ?> parameters, Monitor monitor)
				throws EDocumentException {
			checkOpen();
			Objects.requireNonNull(expression, "expression");
			CDOObject self = null;
			if (context != null) {
				self = inView(context);
				if (self == null) {
					throw new IllegalArgumentException("Not an element of " + uri + ": " + context);
				}
			}
			try {
				// A transaction sends its uncommitted changes, so the server sees the document as the user does.
				CDOQuery query = view instanceof CDOTransaction transaction
						? transaction.createQuery(OCL, expression, self, true)
						: view.createQuery(OCL, expression, self);
				if (parameters != null) {
					parameters.forEach(query::setParameter);
				}
				List<EObject> result = new ArrayList<>();
				for (Object value : query.getResult(Object.class)) {
					if (value instanceof EObject element && inDocument(element)) {
						result.add(element);
					}
				}
				return result;
			} catch (RuntimeException e) {
				EDocumentException failure = engine.failure(e, uri, address.server());
				if (failure.getError() != EDocumentError.UNREADABLE) {
					throw failure;
				}
				throw engine.diagnostic(EDocumentError.QUERY_FAILED, uri).value("detail", queryDetail(e)).cause(e)
						.toException();
			} catch (Error e) {
				// CDO answers a result that isn't an element, such as a count, with an Error.
				throw engine.diagnostic(EDocumentError.QUERY_FAILED, uri)
						.value("detail", "it doesn't evaluate to elements").cause(e).toException();
			}
		}

		/** @return whether {@code element} is in this document's resource, not another in the repository */
		private boolean inDocument(EObject element) {
			CDOObject cdo = inView(element);
			return cdo != null && cdo.cdoResource() == rootResource && cdo.cdoState() != CDOState.TRANSIENT;
		}

		/**
		 * @return what in the expression failed: the innermost message of {@code e}, or, for a failure the server
		 *         sends back with its stack trace in the message, the message of its last cause; for a failure
		 *         that isn't the OCL query handler's, that the server doesn't run OCL queries
		 */
		private String queryDetail(Throwable e) {
			String detail = null;
			boolean ocl = false;
			for (Throwable t = e; t != null && t != t.getCause(); t = t.getCause()) {
				if (t.getMessage() != null && !t.getMessage().isBlank()) {
					detail = t.getMessage();
					ocl |= detail.contains(OCL_FAILURE);
				}
			}
			if (!ocl) {
				// Not from CDO's OCL query handler: the server has none for the document's repository.
				return "the server doesn't run OCL queries";
			}
			String line = detail.lines().filter(l -> l.startsWith("Caused by: ")).reduce((a, b) -> b)
					.map(l -> l.substring("Caused by: ".length())).orElse(detail.lines().findFirst().orElse(detail));
			// Drop the exception's class name, so the message names the problem only.
			int colon = line.indexOf(": ");
			if (colon > 0 && line.substring(0, colon).matches("[\\w.$]+")) {
				line = line.substring(colon + 2);
			}
			return line.strip();
		}
	}

	private final class Branches implements EDocumentBranches {

		@Override
		public String getBranch() {
			return view.getBranch().getPathName();
		}

		@Override
		public List<String> getBranches(Monitor monitor) throws EDocumentException {
			checkOpen();
			try {
				List<String> paths = new ArrayList<>();
				collect(session.getBranchManager().getMainBranch(), paths);
				paths.sort(Comparator.comparing((String path) -> !path.equals(MAIN))
						.thenComparing(Comparator.naturalOrder()));
				return paths;
			} catch (RuntimeException e) {
				throw engine.failure(e, uri, address.server());
			}
		}

		private void collect(CDOBranch branch, List<String> paths) {
			paths.add(branch.getPathName());
			for (CDOBranch child : branch.getBranches()) {
				collect(child, paths);
			}
		}

		@Override
		public String createBranch(String name, EDocumentCommit from, Monitor monitor) throws EDocumentException {
			checkOpen();
			if (name == null || name.isBlank() || name.contains("/")) {
				throw new IllegalArgumentException("Not a branch name: " + name);
			}
			try {
				if (from == null) {
					return view.getBranch().createBranch(name).getPathName();
				}
				// Under the branch the commit was made on, as that commit left it.
				CDOBranchPoint point = commitPoint(from);
				return point.getBranch().createBranch(name, point.getTimeStamp()).getPathName();
			} catch (CDODuplicateBranchException e) {
				throw engine.diagnostic(EDocumentError.BRANCH_EXISTS, uri).value("branch", name).cause(e)
						.toException();
			} catch (RuntimeException e) {
				if (cause(e, CDODuplicateBranchException.class)) {
					throw engine.diagnostic(EDocumentError.BRANCH_EXISTS, uri).value("branch", name).cause(e)
							.toException();
				}
				throw engine.failure(e, uri, address.server());
			}
		}

		@Override
		public void switchTo(String path, Monitor monitor) throws EDocumentException {
			checkOpen();
			if (isSaveNeeded()) {
				throw new IllegalStateException("Commit or roll back the changes to " + uri + " first");
			}
			CDOBranch branch = engine.branch(session, path, uri);
			if (branch == view.getBranch()) {
				return;
			}
			catchUp(view.getBranch()); // a change that came after the switch would be for neither branch
			catchUp(branch);
			CDOView probe = session.openView(branch, CDOBranchPoint.UNSPECIFIED_DATE, new ResourceSetImpl());
			try {
				if (!(node(probe, address.path()) instanceof CDOResource resource) || resource.getContents().isEmpty()) {
					throw engine.diagnostic(EDocumentError.NOT_FOUND, uri).toException();
				}
			} catch (RuntimeException e) {
				throw engine.failure(e, uri, address.server());
			} finally {
				probe.close();
			}
			moving = true;
			listeners.fire(l -> l.updating(CdoDocument.this));
			try {
				view.setBranch(branch);
				rootResource = (CDOResource) view.getResource(address.path());
				upgradedCopy = null;
				lockStates.clear();
			} catch (RuntimeException e) {
				throw engine.failure(e, uri, address.server());
			} finally {
				moving = false;
				stack().flush();
				listeners.fire(l -> l.updated(CdoDocument.this));
			}
		}

		@Override
		public void merge(String path, Monitor monitor) throws EDocumentException {
			checkOpen();
			if (readOnly) {
				throw engine.diagnostic(EDocumentError.READ_ONLY, uri).toException();
			}
			CDOBranch source = engine.branch(session, path, uri);
			if (source == view.getBranch()) {
				return;
			}
			catchUp(view.getBranch()); // the merge starts from what the document shows
			catchUp(source);
			endMerge();
			moving = true;
			listeners.fire(l -> l.updating(CdoDocument.this));
			try {
				CDOTransaction transaction = transaction();
				long now = session.getLastUpdateTime();
				PendingMerge merge = new PendingMerge(session, view.getBranch().getPoint(now), source.getPoint(now));
				transaction.merge(merge.source, CdoDocument::nothing);
				merged = true;
				conflicts.apply(merge, Map.of());
				if (!merge.deleted.isEmpty()) {
					merge.theirs = session.openView(merge.source, new ResourceSetImpl());
					pendingMerge = merge;
				}
			} catch (RuntimeException e) {
				throw engine.failure(e, uri, address.server());
			} finally {
				moving = false;
				stack().flush();
				listeners.fire(l -> l.updated(CdoDocument.this));
			}
		}
	}

	/**
	 * Waits until this session has heard of the newest commit on {@code branch}, which another session may have made
	 * a moment ago: CDO reads a branch's head as of the last commit the session heard of.
	 */
	private void catchUp(CDOBranch branch) throws EDocumentException {
		try {
			long last = newestCommit(branch);
			if (last > 0) {
				session.waitForUpdate(last, CATCH_UP_TIMEOUT);
			}
		} catch (RuntimeException e) {
			throw engine.failure(e, uri, address.server());
		}
	}

	/** Asks the server: CDO's own record of a branch's last commit is the last one that the session heard of. */
	private long newestCommit(CDOBranch branch) {
		CDOCommitInfo newest = session.getCommitInfoManager().getCommitInfo(branch, Long.MAX_VALUE, false);
		return newest == null ? CDOBranchPoint.UNSPECIFIED_DATE : newest.getTimeStamp();
	}

	/** How long {@link #catchUp} waits for a commit to reach the session, in milliseconds. */
	private static final long CATCH_UP_TIMEOUT = 10000;

	private static boolean cause(Throwable e, Class<? extends Throwable> type) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (type.isInstance(t)) {
				return true;
			}
		}
		return false;
	}

	/** Every resource of a read-only document is read-only (SPI-03). */
	private final class Domain extends AdapterFactoryEditingDomain {

		Domain(AdapterFactory adapterFactory, CommandStack commandStack, ResourceSet resourceSet) {
			super(adapterFactory, commandStack, resourceSet);
		}

		@Override
		public boolean isReadOnly(Resource resource) {
			return readOnly || super.isReadOnly(resource);
		}
	}
}
