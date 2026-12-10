/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.bindery.engine.cdo;

import static com.humanfactor.bindery.core.EDocumentAttachments.valuesIn;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import org.eclipse.emf.cdo.CDOState;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.ChangeSetOutdatedException;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.net4j.util.concurrent.IRWLockManager.LockType;
import com.humanfactor.bindery.core.EDocumentConflict;
import com.humanfactor.bindery.core.EDocumentConflicts;
import com.humanfactor.bindery.core.EDocumentLocks;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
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

import com.humanfactor.bindery.core.AdapterFactoryProvider;
import com.humanfactor.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.bindery.core.EDocument;
import com.humanfactor.bindery.core.EDocumentAttachments;
import com.humanfactor.bindery.core.EDocumentCommandStack;
import com.humanfactor.bindery.core.EDocumentStackOperation;
import com.humanfactor.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.bindery.core.EDocumentEngine;
import com.humanfactor.bindery.core.EDocumentError;
import com.humanfactor.bindery.core.EDocumentException;
import com.humanfactor.bindery.core.EDocumentListener;
import com.humanfactor.bindery.core.EDocumentListeners;
import com.humanfactor.bindery.core.EDocumentObjectState;
import com.humanfactor.bindery.core.EDocumentWarningHandler;
import com.humanfactor.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.MigrationCancelledException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * A document in a CDO repository (02-engines.md, CDO engine): a CDO resource, open in its own transaction (ON-01),
 * or in a view when opened read-only. Save commits the transaction (ON-09); {@link #commit} is the same action, and
 * {@link #rollback} discards every uncommitted change.
 */
public final class CdoDocument implements EDocument {

	private final CdoDocumentEngine engine;
	private CdoAddress address;
	private URI uri;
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
	private final Locks locks = new Locks();
	private final Conflicts conflicts = new Conflicts();

	private final IListener viewListener = this::viewEvent;
	private final IListener sessionListener = this::sessionEvent;

	CdoDocument(CdoDocumentEngine engine, CdoAddress address, CDONet4jSession session, Map<String, ?> options,
			boolean readOnly) {
		this.engine = engine;
		this.address = address;
		this.uri = address.toURI();
		this.session = session;
		this.options = options == null ? Map.of() : options;
		this.readOnly = readOnly;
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
		this.view = readOnly ? session.openView(resourceSet) : session.openTransaction(resourceSet);
		view.addListener(viewListener);
		configureView();
		session.addListener(sessionListener);
	}

	// --- New and Open (called by the engine) ---

	/** @return whether a resource exists at this document's path */
	boolean exists() {
		return node(view, address.path()) instanceof CDOResource;
	}

	void create(EObject root, Monitor monitor) throws EDocumentException {
		if (options.get(EDocumentAttachments.OPTION_CONTENT_SOURCE) instanceof EDocumentAttachments source) {
			// Save On... (SPI-09): the content of the model's attachments comes from the original (SH-05).
			attachments.setSource(source);
		}
		CDOTransaction transaction = transaction();
		try {
			CDOResource resource = transaction.getOrCreateResource(address.path());
			resource.getContents().clear();
			resource.getContents().add(root);
			rootResource = resource;
			commitTransaction(transaction, monitor);
		} catch (EDocumentException | RuntimeException e) {
			transaction.rollback();
			throw e;
		} finally {
			attachments.setSource(null);
		}
		open = true;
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
			rootResource = resource;
		} catch (RuntimeException e) {
			throw engine.failure(e, uri, address.server());
		} finally {
			monitor.done();
		}
		upgradeIfOlder(monitor);
		open = true;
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
		if (!readOnly) {
			EDocumentWarningHandler.confirm(options, upgradeNeededWarning(upgrade).build());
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

	private com.humanfactor.bindery.core.EDocumentDiagnostic.Builder upgradeNeededWarning(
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

	/** True while the transaction holds uncommitted changes. Never true for a read-only document. */
	@Override
	public boolean isSaveNeeded() {
		return open && !readOnly && (((CDOTransaction) view).isDirty() || stack().isSaveNeeded());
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
	 * @throws EDocumentException EDOC-402 if the document was opened read-only; EDOC-701 if the commit conflicts
	 *                            with changes another user committed first, in which case the transaction keeps
	 *                            its changes; EDOC-704 if another user holds a lock; EDOC-404 if attachment content
	 *                            is not at hand; EDOC-401 otherwise
	 */
	@Override
	public void save(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		if (readOnly) {
			throw engine.diagnostic(EDocumentError.READ_ONLY, uri).toException();
		}
		commitTransaction(transaction(), CdoDocumentEngine.monitor(monitor));
		listeners.fire(l -> l.saved(this));
		listeners.fire(l -> l.committed(this));
	}

	/** Commit (ON-09): the same action as {@link #save}. */
	public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		save(options, monitor);
	}

	/** Rollback (ON-09): discards every uncommitted change; the document shows the repository's state again. */
	public void rollback() {
		checkOpen();
		if (!readOnly) {
			rollbackTransaction(transaction());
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
		CdoAddress target = engine.checkAddress(newUri);
		if (!target.sessionKey().equals(address.sessionKey())) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, newUri).value("engine", engine.getName()).toException();
		}
		if (node(view, target.path()) instanceof CDOResource) {
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.ALREADY_EXISTS, newUri).build());
		}
		EObject copy = EcoreUtil.copy(getRoot());
		CDOTransaction other = session.openTransaction(new ResourceSetImpl());
		try {
			CDOResource resource = other.getOrCreateResource(target.path());
			resource.getContents().clear();
			resource.getContents().add(copy);
			commitTransaction(other, CdoDocumentEngine.monitor(monitor));
		} catch (EDocumentException | RuntimeException e) {
			other.rollback();
			throw e;
		} finally {
			other.close();
		}
		URI oldUri = uri;
		if (readOnly) {
			view.removeListener(viewListener);
			view.close();
			view = session.openTransaction(resourceSet);
			view.addListener(viewListener);
		configureView();
			readOnly = false;
		} else {
			rollbackTransaction(transaction());
		}
		rootResource = (CDOResource) view.getResource(target.path());
		upgradedCopy = null;
		upgradeNeeded = false;
		address = target;
		uri = target.toURI();
		stack().flush();
		engine.moved(oldUri, uri, this);
		listeners.fire(l -> l.saved(this));
	}

	/** Save On... (SPI-09): see {@link com.humanfactor.bindery.core.EDocumentEngines#saveOn}. */
	@Override
	public EDocument saveOn(URI target, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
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
		return locks;
	}

	/** Conflicts (SH-09). */
	@Override
	public EDocumentConflicts getConflicts() {
		return conflicts;
	}

	// --- For attachments and the engine ---

	CDOView view() {
		return view;
	}

	CdoAddress address() {
		return address;
	}

	void dispose() {
		open = false;
		session.removeListener(sessionListener);
		if (!view.isClosed()) {
			view.removeListener(viewListener);
			view.close();
		}
		attachments.dispose();
		if (ownsAdapterFactory && adapterFactory instanceof ComposedAdapterFactory composed) {
			composed.dispose();
		}
	}

	/**
	 * Other users' locks and unlocks reach the view's lock states (EDOC-704, ON-10, the lock overlays of
	 * 04-icons.md), and elements other users deleted notify their adapters (ON-03).
	 */
	private void configureView() {
		view.options().setLockNotificationEnabled(true);
		view.options().setDetachmentNotificationEnabled(true);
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
		try {
			transaction.commit();
		} catch (CommitException | RuntimeException e) {
			for (CDOResourceNode node : stored) {
				EcoreUtil.remove(node);
			}
			throw commitFailure(e, transaction);
		}
		if (transaction == view) {
			stack().saveIsDone();
			upgradeNeeded = false;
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
						.value("user", lockOwner(object.cdoLockState())).toException();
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
		String text = provider instanceof IItemLabelProvider p ? p.getText(object) : null;
		return text == null || text.isBlank() ? "An element" : text;
	}

	/** @return the user ID of the session that holds a lock in {@code state}, or "another user" */
	private String lockOwner(CDOLockState state) {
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
		return "another user";
	}

	/**
	 * Rolls {@code transaction} back. After the connection dropped (EDOC-602), the server has already released the
	 * old session's locks, so the rollback doesn't ask it to, and works without the server.
	 */
	private void rollbackTransaction(CDOTransaction transaction) {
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
	}

	private EDocumentException commitFailure(Exception e, CDOTransaction transaction) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof CommitConflictException) {
				String user = lastCommitter;
				return engine.diagnostic(EDocumentError.COMMIT_REFUSED, uri)
						.value("user", user == null || user.isEmpty() ? "another user" : user).cause(e).toException();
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
		String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		return engine.diagnostic(EDocumentError.SAVE_FAILED, uri).value("detail", detail).cause(e).toException();
	}

	/**
	 * Changes another user committed reached this view (ON-03, SH-06): listeners hear {@code updated}; CDO
	 * reported locks taken or released on the view's objects: listeners hear {@code locksChanged} (SPI-11).
	 */
	private void viewEvent(IEvent event) {
		// CDO invalidates the view, then notifies the adapters of each changed element, then says it has: listeners
		// hear updating before the notifications and updated after (SPI-11).
		if (open && event instanceof CDOViewInvalidationEvent) {
			incoming = true;
			listeners.fire(l -> l.updating(this));
		}
		if (event instanceof CDOViewAdaptersNotifiedEvent && incoming) {
			incoming = false;
			if (open) {
				listeners.fire(l -> l.updated(this));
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
		int me = session.getSessionID();
		for (CDOLockState state : lockStates.values()) {
			List<CDOLockOwner> owners = new ArrayList<>(state.getReadLockOwners());
			if (state.getWriteLockOwner() != null) {
				owners.add(state.getWriteLockOwner());
			}
			if (state.getWriteOptionOwner() != null) {
				owners.add(state.getWriteOptionOwner());
			}
			for (CDOLockOwner owner : owners) {
				if ((owner.getSessionID() == me) == mine) {
					return true;
				}
			}
		}
		return false;
	}

	private void sessionEvent(IEvent event) {
		if (event instanceof CDOSessionInvalidationEvent invalidation && invalidation.getLocalTransaction() == null) {
			lastCommitter = invalidation.getUserID();
		}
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
				if (owner.getSessionID() != session.getSessionID()) {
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
			return lockOwner(lockStates.get(inView(element).cdoID()));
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
					.value("user", lockOwner(cdo.cdoLockState())).toException();
		}
	}

	/** @return everyone who holds a lock in {@code state} */
	private static List<CDOLockOwner> owners(CDOLockState state) {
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
			CDOTransaction transaction = transaction();
			Set<CDOObject> objects = transaction.getConflicts();
			if (objects.isEmpty()) {
				return List.of();
			}
			Map<CDOID, CDORevisionDelta> mine = transaction.getRevisionDeltas();
			Map<InternalCDOObject, InternalCDORevision> clean = ((InternalCDOTransaction) transaction).getCleanRevisions();
			List<EDocumentConflict> result = new ArrayList<>();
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
			CDOTransaction transaction = transaction();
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
			CDOChangeSetData local = transaction.getChangeSetData();
			List<CDORevisionKey> changed = new ArrayList<>();
			for (CDORevisionKey key : local.getChangedObjects()) {
				if (!theirs.contains(key.getID())) {
					changed.add(key);
				}
			}
			List<CDOIDAndVersion> detached = new ArrayList<>();
			for (CDOIDAndVersion key : local.getDetachedObjects()) {
				if (!theirs.contains(key.getID())) {
					detached.add(key);
				}
			}
			// New elements come back as the same objects, so the user's references and adapters stay valid.
			Map<CDOID, InternalCDOObject> created = new LinkedHashMap<>();
			for (CDOObject object : transaction.getNewObjects().values()) {
				created.put(object.cdoID(), (InternalCDOObject) object);
			}
			List<CDOIDAndVersion> newObjects = local.getNewObjects();
			CDOChangeSetData keep = CDORevisionUtil.createChangeSetData(List.of(), changed, detached);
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
					reattach(internal, newObjects, created);
					Map<CDOID, CDORevision> before = new HashMap<>();
					for (CDORevisionKey key : changed) {
						before.put(key.getID(), internal.getRevision(key.getID()));
					}
					internal.applyChangeSet(keep, internal, internal, null, false);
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
		}

		/**
		 * Records the repository's revision of each element the user's changes were put back on.
		 * CDO's {@code applyChangeSet} makes them dirty without one, and CDO needs it to tell
		 * whether a later edit undoes the change: without it the next edit of the element fails.
		 */
		private void registerCleanRevisions(InternalCDOTransaction internal, Map<CDOID, CDORevision> before) {
			Map<InternalCDOObject, InternalCDORevision> clean = internal.getCleanRevisions();
			for (Map.Entry<CDOID, CDORevision> entry : before.entrySet()) {
				InternalCDOObject object = (InternalCDOObject) internal.getObject(entry.getKey(), false);
				if (object != null && object.cdoState() == CDOState.DIRTY && !clean.containsKey(object)
						&& entry.getValue() != null) {
					clean.put(object, (InternalCDORevision) entry.getValue());
				}
			}
		}

		/**
		 * Attaches the user's new elements to the transaction again after a rollback, as CDO's
		 * {@code applyChangeSet} would attach copies of them, keeping the objects themselves.
		 */
		private void reattach(InternalCDOTransaction internal, List<CDOIDAndVersion> newObjects,
				Map<CDOID, InternalCDOObject> created) {
			List<InternalCDOObject> attached = new ArrayList<>();
			for (CDOIDAndVersion key : newObjects) {
				InternalCDORevision revision = ((InternalCDORevision) key).copy();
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
