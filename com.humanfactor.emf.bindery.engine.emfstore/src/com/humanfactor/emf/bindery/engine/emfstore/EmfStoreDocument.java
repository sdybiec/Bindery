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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.command.CommandStack;
import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.util.BasicEList;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.ECollections;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceImpl;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.xmi.XMIResource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESUsersession;
import org.eclipse.emf.emfstore.client.callbacks.ESCommitCallback;
import org.eclipse.emf.emfstore.client.callbacks.ESUpdateCallback;
import org.eclipse.emf.emfstore.client.observer.ESMergeObserver;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdToEObjectMapping;
import org.eclipse.emf.emfstore.internal.client.model.ESWorkspaceProviderImpl;
import org.eclipse.emf.emfstore.internal.client.model.ProjectSpace;
import org.eclipse.emf.emfstore.internal.client.model.exceptions.ChangeConflictException;
import org.eclipse.emf.emfstore.internal.client.model.impl.api.ESLocalProjectImpl;
import org.eclipse.emf.emfstore.internal.common.model.ModelElementId;
import org.eclipse.emf.emfstore.internal.server.model.versioning.AbstractChangePackage;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.AbstractOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.CompositeOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.CreateDeleteOperation;
import org.eclipse.emf.emfstore.internal.server.conflictDetection.ChangeConflictSet;
import org.eclipse.emf.emfstore.server.ESConflictSet;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.exceptions.ESUpdateRequiredException;
import org.eclipse.emf.emfstore.server.model.ESChangePackage;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;
import org.eclipse.core.runtime.IProgressMonitor;

import com.humanfactor.emf.bindery.core.AdapterFactoryProvider;
import com.humanfactor.emf.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentListeners;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.MigrationCancelledException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * A document on an EMFStore server (02-engines.md, EMFStore engine): a whole project, held in EMFStore's client
 * workspace as its local copy. Save writes the local copy and commits nothing; {@link #commit}, {@link #update},
 * {@link #sync} and {@link #share} are the actions beyond NOSSC (OFF-01).
 * <p>
 * EMFStore records every change to the project as an operation, whichever command stack makes it. The document
 * counts the operations at each Save, so Close with Discard undoes those recorded since (02-engines.md, Closing with
 * unsaved changes).
 */
public final class EmfStoreDocument implements EDocument {

	private final EmfStoreDocumentEngine engine;
	private EmfStoreAddress address;
	private ESLocalProject project;
	private final Map<String, ?> options;
	private boolean readOnly;
	/** The upgrade shown in place of the project, when the server holds an older version (SPI-05); or null. */
	private XmiUpgrading.Upgrade upgrade;
	/** The project's model upgraded by Cambium, which the document shows read-only while {@link #upgrade} is set. */
	private Resource upgradedCopy;
	/** Whether the local copy was checked out only to be upgraded, and so goes when the document closes. */
	private boolean temporaryCopy;
	/** The document's root resource: a view of the project's root element, under the document's URI. */
	private final RootView rootView = new RootView();
	/** EMFStore's one resource set, which holds every project in the client workspace. */
	private final ResourceSet resourceSet;
	private final AdapterFactory adapterFactory;
	private final boolean ownsAdapterFactory;
	private final AdapterFactoryEditingDomain editingDomain;
	/** Tells EMF which domain edits the project's resource, since the resource set is shared. */
	private AdapterFactoryEditingDomain.EditingDomainProvider domainProvider;
	private final EmfStoreAttachments attachments;
	private final Conflicts conflictsView = new Conflicts();
	private final EDocumentListeners<EDocumentListener> listeners = new EDocumentListeners<>();
	private boolean open = true;
	/** The number of operations recorded when the local copy was last saved. */
	private int savedOperations;
	/** Element states by element ID, and the operation count they were worked out at; null until asked. */
	private Map<String, EDocumentObjectState> states;
	private int statesAt = -1;
	/** The elements the last Update or Sync conflicted over (SH-09), until they are resolved or the copy moves on. */
	private List<EmfStoreConflicts.Found> conflicts = List.of();
	/** Whether the server holds a version the local copy isn't based on, as last polled or refused. */
	private boolean outOfDate;
	/** Whether listeners heard {@code serverChanged} for the document being out of date as it is now. */
	private boolean reportedOutOfDate;
	/** Commits, Updates, Syncs and Shares under way: polling waits for them. */
	private int acting;

	EmfStoreDocument(EmfStoreDocumentEngine engine, EmfStoreAddress address, ESLocalProject project,
			Map<String, ?> options, boolean readOnly) {
		this.engine = engine;
		this.address = address;
		this.project = project;
		this.options = options == null ? Map.of() : options;
		this.readOnly = readOnly;
		this.resourceSet = space().getResourceSet();
		this.attachments = new EmfStoreAttachments(engine, () -> this.project, this::getURI, () -> this.readOnly);
		if (this.options.get(EDocumentAttachments.OPTION_CONTENT_SOURCE) instanceof EDocumentAttachments source) {
			attachments.setSource(source);
		}
		Object provider = this.options.get(OPTION_ADAPTER_FACTORY_PROVIDER);
		if (provider instanceof AdapterFactoryProvider p) {
			this.adapterFactory = p.getAdapterFactory();
			this.ownsAdapterFactory = false;
		} else {
			this.adapterFactory = new ComposedAdapterFactory(ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
			this.ownsAdapterFactory = true;
		}
		// The factory may supply the stack, such as a transactional one (SPI-06).
		Object domainFactory = this.options.get(OPTION_EDITING_DOMAIN_FACTORY);
		EDocumentCommandStack supplied = domainFactory instanceof EDocumentEditingDomainFactory f
				? f.createCommandStack(EDocumentStackOperation.NONE)
				: null;
		EDocumentCommandStack commandStack = supplied != null ? supplied : new BasicEDocumentCommandStack();
		if (domainFactory instanceof EDocumentEditingDomainFactory factory) {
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
		provide();
		this.savedOperations = operationCount();
	}

	@Override
	public URI getURI() {
		return address.toURI();
	}

	/** The project's name. */
	@Override
	public String getDisplayName() {
		return projectName();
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

	/**
	 * A resource whose one element is the project's root element, under the document's URI (02-engines.md, EMFStore
	 * engine, Root resource). The root element itself stays in the project's resource, in EMFStore's workspace.
	 */
	@Override
	public Resource getRootResource() {
		return rootView;
	}

	/** The project's root element, or the upgraded copy's while the document shows one (SPI-05). */
	@Override
	public EObject getRoot() {
		if (upgradedCopy != null) {
			return upgradedCopy.getContents().get(0);
		}
		return storedRoot();
	}

	/** The project's own root element, as the local copy holds it. */
	private EObject storedRoot() {
		EList<EObject> elements = project.getModelElements();
		return elements.isEmpty() ? null : elements.get(0);
	}

	/**
	 * SPI-05: true while the document shows its project upgraded by Cambium, because the server holds an older
	 * version than this application's. The document is then read-only until Save As... stores the upgraded model
	 * as a new project.
	 */
	@Override
	public boolean isUpgradeNeeded() {
		return open && upgradedCopy != null;
	}

	/**
	 * Shows the project upgraded by Cambium in place of the local copy, which stays as the server holds it
	 * (02-engines.md, EMFStore engine, Upgrading).
	 *
	 * @param temporary whether the local copy was checked out only for this, and so goes when the document closes
	 * @throws EDocumentException EDOC-202 if the upgrade's progress was cancelled; EDOC-204 if Cambium finds the
	 *                            version newer than any it knows; EDOC-203 if the upgrade failed
	 */
	void showUpgraded(XmiUpgrading.Upgrade upgrade, boolean temporary, Monitor monitor) throws EDocumentException {
		this.temporaryCopy = temporary;
		URI uri = getURI();
		try {
			XMIResource copy = new XMIResourceImpl(uri);
			copy.getContents().add(EcoreUtil.copy(storedRoot()));
			ByteArrayOutputStream xmi = new ByteArrayOutputStream();
			copy.save(xmi, null);
			InputStream upgradedXmi = upgrade.upgrader().upgradeModel(new ByteArrayInputStream(xmi.toByteArray()), uri,
					upgrade.from(), upgrade.to(), monitor == null ? new BasicMonitor() : monitor);
			Resource upgraded = new XMIResourceImpl(uri);
			new ResourceSetImpl().getResources().add(upgraded);
			try (InputStream in = upgradedXmi) {
				upgraded.load(in, null);
			}
			if (upgraded.getContents().isEmpty()) {
				throw new IOException("the upgraded model has no root element");
			}
			if (upgradedCopy != null && domainProvider != null) {
				upgradedCopy.eAdapters().remove(domainProvider);
			}
			this.upgrade = upgrade;
			this.upgradedCopy = upgraded;
			this.readOnly = true;
			if (domainProvider != null) {
				upgraded.eAdapters().add(domainProvider);
			}
		} catch (MigrationCancelledException e) {
			// Cancelling the upgrade's progress is declining it, as Cancel at the question is.
			throw engine.diagnostic(EDocumentError.UPGRADE_NEEDED, uri).value("from", upgrade.fromVersion())
					.value("to", upgrade.toVersion()).cause(e).toException();
		} catch (NewerVersionException e) {
			throw engine.diagnostic(EDocumentError.NEWER_VERSION, uri)
					.value("version", XmiUpgrading.version(e.getContentType())).cause(e).toException();
		} catch (Exception e) {
			throw engine.diagnostic(EDocumentError.UPGRADE_FAILED, uri).value("from", upgrade.fromVersion())
					.value("to", upgrade.toVersion()).value("detail", XmiUpgrading.failureDetail(e)).cause(e)
					.toException();
		}
	}

	@Override
	public AdapterFactoryEditingDomain getEditingDomain() {
		return editingDomain;
	}

	@Override
	public boolean isOpen() {
		return open;
	}

	/** True while there are changes not yet saved to the local copy. Never true for a read-only document. */
	@Override
	public boolean isSaveNeeded() {
		return open && !readOnly && (operationCount() != savedOperations || stack().isSaveNeeded());
	}

	@Override
	public boolean isReadOnly() {
		return readOnly;
	}

	/**
	 * The Pending commit overlay (04-icons.md): true while the local copy holds changes the server hasn't received,
	 * saved or not. Answers without asking the server.
	 */
	public boolean isCommitNeeded() {
		return open && operationCount() > 0;
	}

	/**
	 * The Out of date overlay (04-icons.md): true once the engine's polling found a version on the server the local
	 * copy isn't based on, or the server refused a Commit for it (EDOC-703), until Update, Sync or Commit succeeds
	 * (02-engines.md, EMFStore engine, Change notification). Answers without asking the server.
	 */
	public synchronized boolean isOutOfDate() {
		return open && outOfDate;
	}

	/**
	 * The Conflict overlay (04-icons.md): true from an Update or Sync that failed with EDOC-702 until another Commit,
	 * Update or Sync succeeds.
	 */
	public synchronized boolean hasConflicts() {
		return open && !conflicts.isEmpty();
	}

	/**
	 * Whether the server holds the document's project: false for a document New made without sharing until
	 * {@link #share}. Answers without asking the server.
	 */
	public boolean isShared() {
		return project.isShared();
	}

	@Override
	public EDocumentAttachments getAttachments() {
		return attachments;
	}

	/** Conflicts (SH-09), from the last Update or Sync that met them. */
	@Override
	public EDocumentConflicts getConflicts() {
		return conflictsView;
	}

	/**
	 * Save (SPI-03): writes the local copy and the operations it holds that the server hasn't received; commits
	 * nothing, so it works without the server. Attachment content the model uses is handed to EMFStore first (SH-05).
	 *
	 * @throws EDocumentException EDOC-402 if the document was opened read-only; EDOC-404 if some attachment content
	 *                            isn't at hand, with nothing saved; EDOC-401 if the copy could not be written
	 */
	@Override
	public void save(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		attachments.store(getRoot());
		keep();
		listeners.fire(l -> l.saved(this));
	}

	/**
	 * Save As... (SPI-03): creates a project named by {@code emfstore://<host>[:port]/new/<name>} on the same server
	 * holding a copy of the model with its unsaved and uncommitted changes, and shares it unless sharing on New is
	 * off. The document then shows the new project; the original's local copy keeps its last save.
	 *
	 * @throws EDocumentException EDOC-102 if {@code newUri} doesn't name a new project on this document's server
	 *                            (another server's is Save On...); otherwise as New
	 */
	@Override
	public void saveAs(URI newUri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		EmfStoreAddress target = EmfStoreAddress.parse(newUri);
		if (target != null && target.equals(address)) {
			save(options, monitor);
			return;
		}
		if (target == null || target.kind() != EmfStoreAddress.Kind.NEW
				|| !target.serverName().equalsIgnoreCase(address.serverName())) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, newUri).value("engine", engine.getName())
					.toException();
		}
		EmfStoreDocument copy = engine.createProject(target, EcoreUtil.copy(getRoot()),
				options == null ? this.options : options, attachments, monitor);
		adopt(copy);
		listeners.fire(l -> l.saved(this));
	}

	/**
	 * Takes over {@code copy}'s project, after discarding this project's unsaved changes: the editors keep the same
	 * document object, now showing the copy's project.
	 */
	private void adopt(EmfStoreDocument copy) {
		URI from = getURI();
		discard();
		unprovide();
		ESLocalProject left = temporaryCopy ? project : null;
		upgrade = null;
		upgradedCopy = null;
		temporaryCopy = false;
		readOnly = false;
		copy.handOver();
		project = copy.project;
		address = copy.address;
		provide();
		stack().flush();
		savedOperations = operationCount();
		attachments.setSource(copy.attachments);
		forgetSharing();
		synchronized (this) {
			conflicts = List.of();
		}
		engine.moved(from, this);
		if (left != null) {
			EmfStoreDocumentEngine.deleteQuietly(left);
		}
	}

	/**
	 * @return the project's version history once it is shared, which Save On... leaves behind (EDOC-801)
	 */
	@Override
	public Set<com.humanfactor.emf.bindery.core.EDocumentFeature> getFeatures() {
		return open && project.isShared() ? Set.of(com.humanfactor.emf.bindery.core.EDocumentFeature.VERSION_HISTORY) : Set.of();
	}

	/** Save On... (SPI-09): see {@link com.humanfactor.emf.bindery.core.EDocumentEngines#saveOn}. */
	@Override
	public EDocument saveOn(URI target, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		return engine.getEngines().saveOn(this, target, options, monitor);
	}

	/**
	 * Close (SPI-03), as 02-engines.md, Closing with unsaved changes, has it for offline engines: SAVE writes the
	 * local copy, DISCARD undoes the changes made since the last Save, so the local copy is as last saved. Close
	 * never commits. If saving fails, the document stays open with its changes.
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
			discard();
		}
		dispose();
		engine.closed(this);
		listeners.fire(l -> l.closed(this));
	}

	/**
	 * Share (OFF-01): publishes a document that exists only in the local workspace to its server, as a new project,
	 * and keeps the local copy. The document's URI then names the project by the global ID the server gave it. Does
	 * nothing for a document that is already shared.
	 *
	 * @throws EDocumentException EDOC-402 if read-only; EDOC-501, EDOC-502, EDOC-601 or EDOC-603 if the server can't
	 *                            be used; EDOC-401 otherwise. The document stays local, with its changes, in every
	 *                            case.
	 */
	public void share(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		if (project.isShared()) {
			return;
		}
		attachments.store(getRoot());
		keep();
		ESUsersession session = connect(options);
		try {
			onServer(() -> project.shareProject(session, EmfStoreDocumentEngine.progress(monitor)));
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
		URI from = getURI();
		address = address.project(project.getGlobalProjectId().getId());
		keep();
		forgetSharing();
		engine.moved(from, this);
		listeners.fire(l -> l.committed(this));
	}

	/**
	 * Commit (OFF-01): saves, then sends the pending changes to the server as a new version, with the comment
	 * {@link EDocument#OPTION_COMMIT_COMMENT} gives.
	 *
	 * @throws EDocumentException EDOC-402 if read-only; EDOC-703 if the server has newer versions, so the user runs
	 *                            Update first; EDOC-706 if the document was never shared; EDOC-501, EDOC-502,
	 *                            EDOC-503, EDOC-601 or EDOC-603; EDOC-401 otherwise. The changes stay pending in
	 *                            every case.
	 */
	public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		checkShared();
		attachments.store(getRoot());
		keep();
		connect(options);
		send(options, monitor);
	}

	private void send(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		attachments.upload();
		boolean pending = operationCount() > 0;
		String comment = comment(options);
		try {
			onServer(() -> project.commit(comment, COMMIT, EmfStoreDocumentEngine.progress(monitor)));
		} catch (ESException | RuntimeException e) {
			EDocumentException failure = engine.failure(e, address, EDocumentError.SAVE_FAILED, "write");
			if (failure.getError() == EDocumentError.OUT_OF_DATE) {
				becameOutOfDate();
			}
			throw failure;
		}
		synchronized (this) {
			outOfDate = false;
			reportedOutOfDate = false;
			conflicts = List.of();
		}
		keep();
		forgetSharing();
		if (pending) {
			listeners.fire(l -> l.committed(this));
		}
	}

	/**
	 * Update (OFF-01): brings in the server's newer versions and saves the local copy. Listeners hear
	 * {@code updating} before the first change is applied and {@code updated} after the last (SPI-11). A conflict
	 * with pending changes leaves the copy untouched and fails with EDOC-702.
	 *
	 * @throws EDocumentException EDOC-702 on conflicts; EDOC-706 if the document was never shared; EDOC-501,
	 *                            EDOC-502, EDOC-503, EDOC-601 or EDOC-603; EDOC-301 otherwise
	 */
	public void update(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		checkShared();
		connect(options);
		receive(monitor, null);
	}

	/**
	 * Brings in the server's newer versions. With {@code keepTheirs}, conflicts are resolved as it says rather than
	 * failing (SH-09).
	 */
	private void receive(Monitor monitor, Set<String> keepTheirs) throws EDocumentException {
		Incoming incoming = new Incoming(keepTheirs);
		ESWorkspaceProviderImpl.getObserverBus().register(incoming, ESMergeObserver.class);
		try {
			onServer(() -> project.update(ESVersionSpec.FACTORY.createHEAD(), incoming,
					EmfStoreDocumentEngine.progress(monitor)));
		} catch (ChangeConflictException e) {
			incoming.end();
			throw mergeNeeded(incoming, e);
		} catch (ESException | RuntimeException e) {
			incoming.end();
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		} finally {
			ESWorkspaceProviderImpl.getObserverBus().unregister(incoming, ESMergeObserver.class);
		}
		if (incoming.found != null) {
			incoming.end();
			throw mergeNeeded(incoming, null);
		}
		synchronized (this) {
			outOfDate = false;
			reportedOutOfDate = false;
			conflicts = List.of();
		}
		if (incoming.started) {
			stack().flush();
			if (!readOnly) {
				try {
					keep();
				} finally {
					incoming.end();
				}
			} else {
				incoming.end();
			}
		}
		forgetSharing();
		if (upgrade != null && incoming.started) {
			showUpgraded(upgrade, temporaryCopy, monitor);
		}
	}

	/**
	 * Sync (OFF-01): Update, then Commit, while the server holds the project. EMFStore refuses a commit from a copy
	 * that is behind the server, so Update always runs first.
	 *
	 * @throws EDocumentException EDOC-702 on conflicts, with nothing committed; otherwise as {@link #commit}
	 */
	public void sync(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		checkShared();
		attachments.store(getRoot());
		keep();
		connect(options);
		receive(monitor, null);
		send(options, monitor);
	}

	/**
	 * Element state (SH-08), from the operations the server hasn't received, saved or not: an element a pending
	 * operation created is {@code NEW}, one a pending operation changed is {@code CHANGED}, and the rest are
	 * {@code CLEAN}. Never {@code NOT_LOADED}, because the whole project is loaded.
	 *
	 * @return the state, or null if the document is closed or {@code object} is not in it
	 */
	@Override
	public synchronized EDocumentObjectState getObjectState(EObject object) {
		if (!open || object == null) {
			return null;
		}
		if (upgradedCopy != null) {
			return object.eResource() == upgradedCopy ? EDocumentObjectState.CLEAN : null;
		}
		if (!project.contains(object)) {
			return null;
		}
		ESModelElementId id = project.getModelElementId(object);
		if (id == null) {
			return EDocumentObjectState.CLEAN;
		}
		for (EmfStoreConflicts.Found conflict : conflicts) {
			if (conflict.id().equals(id.getId())) {
				return EDocumentObjectState.CONFLICT;
			}
		}
		int count = operationCount();
		if (states == null || statesAt != count) {
			states = new HashMap<>();
			AbstractChangePackage pending = space().getLocalChangePackage();
			for (int i = 0; i < pending.size(); i++) {
				record(pending.get(i));
			}
			statesAt = count;
		}
		return states.getOrDefault(id.getId(), EDocumentObjectState.CLEAN);
	}

	/** Marks the elements {@code operation} creates as new, and the one it changes as changed unless new. */
	private void record(AbstractOperation operation) {
		if (operation instanceof CreateDeleteOperation createDelete) {
			for (ModelElementId element : createDelete.getEObjectToIdMap().values()) {
				if (createDelete.isDelete()) {
					states.remove(element.getId());
				} else {
					states.put(element.getId(), EDocumentObjectState.NEW);
				}
			}
			ModelElementId main = createDelete.getModelElementId();
			if (main != null) {
				if (createDelete.isDelete()) {
					states.remove(main.getId());
				} else {
					states.put(main.getId(), EDocumentObjectState.NEW);
				}
			}
			for (AbstractOperation sub : createDelete.getSubOperations()) {
				record(sub);
			}
		} else if (operation instanceof CompositeOperation composite) {
			for (AbstractOperation sub : composite.getSubOperations()) {
				record(sub);
			}
		} else if (operation.getModelElementId() != null) {
			states.putIfAbsent(operation.getModelElementId().getId(), EDocumentObjectState.CHANGED);
		}
	}

	@Override
	public void addListener(EDocumentListener listener) {
		listeners.add(listener);
	}

	@Override
	public void removeListener(EDocumentListener listener) {
		listeners.remove(listener);
	}

	// --- For the engine ---

	EmfStoreAddress address() {
		return address;
	}

	String projectName() {
		String name = project.getProjectName();
		return name != null ? name : address.id();
	}

	/**
	 * Change notification: asks the server whether a newer version exists, once signed in, and tells listeners
	 * {@code serverChanged} as the document becomes out of date. Best effort; skipped while an action that reaches
	 * the server is under way.
	 */
	void poll() {
		synchronized (this) {
			if (!open || acting > 0 || !project.isShared()) {
				return;
			}
		}
		ESUsersession session = project.getUsersession();
		if (session == null || !session.isLoggedIn()) {
			return;
		}
		boolean current;
		try {
			current = project.isUpdated();
		} catch (ESException | RuntimeException e) {
			return; // the next poll asks again
		}
		if (!current) {
			becameOutOfDate();
		}
	}

	private void becameOutOfDate() {
		boolean tell;
		synchronized (this) {
			if (!open || acting > 0) {
				outOfDate = true;
				return;
			}
			outOfDate = true;
			tell = !reportedOutOfDate;
			reportedOutOfDate = true;
		}
		if (tell) {
			listeners.fire(l -> l.serverChanged(this));
		}
	}

	/** Releases the document without changing the local copy. */
	void dispose() {
		if (!open) {
			return;
		}
		open = false;
		unprovide();
		if (ownsAdapterFactory && adapterFactory instanceof ComposedAdapterFactory composed) {
			composed.dispose();
		}
		if (temporaryCopy) {
			EmfStoreDocumentEngine.deleteQuietly(project);
		}
	}

	/** Save As...: this document's project now belongs to another document; release the rest. */
	private void handOver() {
		open = false;
		unprovide();
		if (ownsAdapterFactory && adapterFactory instanceof ComposedAdapterFactory composed) {
			composed.dispose();
		}
	}

	// --- Internals ---

	private ProjectSpace space() {
		return ((ESLocalProjectImpl) project).toInternalAPI();
	}

	private int operationCount() {
		return space().getLocalChangePackage().size();
	}

	/** Writes the local copy, and marks the document saved. */
	private void keep() throws EDocumentException {
		try {
			project.save();
		} catch (RuntimeException e) {
			String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			throw engine.diagnostic(EDocumentError.SAVE_FAILED, getURI()).value("detail", detail).cause(e)
					.toException();
		}
		savedOperations = operationCount();
		stack().saveIsDone();
	}

	/** Undoes the operations recorded since the last Save, so the project is as last saved. */
	private void discard() {
		int unsaved = operationCount() - savedOperations;
		if (unsaved > 0) {
			project.undoLastOperations(unsaved);
		}
		attachments.forgetPending();
		stack().flush();
		savedOperations = operationCount();
	}

	private void provide() {
		domainProvider = new AdapterFactoryEditingDomain.EditingDomainProvider(editingDomain);
		Resource resource = projectResource();
		if (resource != null) {
			resource.eAdapters().add(domainProvider);
		}
	}

	private void unprovide() {
		Resource resource = projectResource();
		if (resource != null && domainProvider != null) {
			resource.eAdapters().remove(domainProvider);
		}
		if (upgradedCopy != null && domainProvider != null) {
			upgradedCopy.eAdapters().remove(domainProvider);
		}
		domainProvider = null;
	}

	/** The resource of the project in EMFStore's workspace. */
	private Resource projectResource() {
		EObject root = storedRoot();
		return root == null ? null : root.eResource();
	}

	/** The resource the document shows: the upgraded copy's, or the project's. */
	private Resource shownResource() {
		return upgradedCopy != null ? upgradedCopy : projectResource();
	}

	private synchronized void forgetSharing() {
		states = null;
		statesAt = -1;
	}

	private String comment(Map<String, ?> options) {
		Object comment = options == null ? null : options.get(OPTION_COMMIT_COMMENT);
		if (comment == null) {
			comment = this.options.get(OPTION_COMMIT_COMMENT);
		}
		return comment instanceof String s && !s.isBlank() ? s : "Committed by Bindery";
	}

	/** Signs in, if needed, and makes the project's calls use the session. */
	private ESUsersession connect(Map<String, ?> options) throws EDocumentException {
		EmfStoreDocumentEngine.Server server = engine.signIn(address,
				options != null && !options.isEmpty() ? options : this.options);
		server.assign(project);
		return server.session;
	}

	@FunctionalInterface
	private interface Call<T> {
		T run() throws ESException;
	}

	/** Runs a call that reaches the server; polling waits for it. */
	private <T> T onServer(Call<T> call) throws ESException {
		synchronized (this) {
			acting++;
		}
		try {
			return call.run();
		} finally {
			synchronized (this) {
				acting--;
			}
		}
	}

	/**
	 * EDOC-702, counting the elements in conflict between the pending changes and the server's newer versions, which
	 * {@link #getConflicts()} then lists (SH-09).
	 */
	private EDocumentException mergeNeeded(Incoming incoming, Throwable cause) {
		List<EmfStoreConflicts.Found> found = incoming.found == null ? List.of() : incoming.found;
		synchronized (this) {
			conflicts = found;
			states = null;
		}
		var diagnostic = engine.diagnostic(EDocumentError.MERGE_NEEDED, getURI()).value("count",
				Math.max(1, found.size()));
		return (cause == null ? diagnostic : diagnostic.cause(cause)).toException();
	}

	private EDocumentCommandStack stack() {
		return (EDocumentCommandStack) editingDomain.getCommandStack();
	}

	private void checkOpen() {
		if (!open) {
			throw new IllegalStateException("The document is closed: " + getURI());
		}
	}

	/** EDOC-706 for Commit, Update and Sync of a document the server doesn't hold yet. */
	private void checkShared() throws EDocumentException {
		if (!project.isShared()) {
			throw engine.diagnostic(EDocumentError.NOT_SHARED, getURI()).value("server", address.serverName())
					.toException();
		}
	}

	private void checkWritable() throws EDocumentException {
		checkOpen();
		if (readOnly) {
			throw engine.diagnostic(EDocumentError.READ_ONLY, getURI()).toException();
		}
	}

	/** Commit refuses a copy behind the server (EDOC-703) rather than updating it. */
	private static final ESCommitCallback COMMIT = new ESCommitCallback() {
		@Override
		public boolean baseVersionOutOfDate(ESLocalProject project, IProgressMonitor monitor) {
			return false;
		}

		@Override
		public boolean inspectChanges(ESLocalProject project, ESChangePackage changePackage,
				ESModelElementIdToEObjectMapping idToEObjectMapping) {
			return true;
		}

		@Override
		public void noLocalChanges(ESLocalProject project) {
			// nothing to send
		}
	};

	/**
	 * Update's callback: records conflicts, which cancel the update so the copy stays untouched, or, when resolving,
	 * decides them; and, as a merge observer, tells listeners {@code updating} when EMFStore starts changing the
	 * copy, which it does only after its conflict check, so an Update that conflicts tells them nothing (SPI-11).
	 */
	private final class Incoming implements ESUpdateCallback, ESMergeObserver {
		private final Set<String> keepTheirs;
		boolean started;
		List<EmfStoreConflicts.Found> found;
		private boolean ended;

		Incoming(Set<String> keepTheirs) {
			this.keepTheirs = keepTheirs;
		}

		@Override
		public boolean inspectChanges(ESLocalProject project, List<ESChangePackage> changes,
				ESModelElementIdToEObjectMapping idToEObjectMapping) {
			return true;
		}

		/** EMFStore reverts the copy's pending changes first, whether there are any or not, then applies theirs. */
		@Override
		public void preRevertMyChanges(ESLocalProject changed, ESChangePackage changePackage) {
			if (!started && changed.getLocalProjectId().getId().equals(project.getLocalProjectId().getId())) {
				started = true;
				listeners.fire(l -> l.updating(EmfStoreDocument.this));
			}
		}

		@Override
		public void postRevertMyChanges(ESLocalProject changed) {
			// started already
		}

		@Override
		public void postApplyTheirChanges(ESLocalProject changed, List<ESChangePackage> theirChangePackages) {
			// started already
		}

		@Override
		public void postApplyMergedChanges(ESLocalProject changed, ESChangePackage changePackage) {
			// ended by receive, once the copy is saved
		}

		@Override
		public void noChangesOnServer() {
			// up to date
		}

		@Override
		public boolean conflictOccurred(ESConflictSet changeConflict, IProgressMonitor monitor) {
			ChangeConflictSet set = EmfStoreConflicts.internal(changeConflict);
			if (keepTheirs != null) {
				EmfStoreConflicts.resolve(set, keepTheirs);
				return true;
			}
			try {
				found = EmfStoreConflicts.find(space().getProject(), space().getLocalChangePackage(), set);
			} catch (RuntimeException e) {
				found = List.of();
			}
			return false;
		}

		/** Ends an update listeners were told of, however it ended. */
		void end() {
			if (started && !ended) {
				ended = true;
				listeners.fire(l -> l.updated(EmfStoreDocument.this));
			}
		}
	}

	/**
	 * Conflicts (SH-09). Resolving runs Update again and decides each group of conflicting changes EMFStore found:
	 * theirs where an element of the group is resolved {@code KEEP_THEIRS} or deleted by another user, and mine, on top
	 * of theirs, for the rest (02-engines.md, EMFStore engine, Conflict resolution).
	 */
	private final class Conflicts implements EDocumentConflicts {

		@Override
		public List<EDocumentConflict> getConflicts() {
			List<EmfStoreConflicts.Found> found;
			synchronized (EmfStoreDocument.this) {
				found = conflicts;
			}
			if (!open || readOnly) {
				return List.of();
			}
			Map<String, EObject> elements = new HashMap<>();
			for (EmfStoreConflicts.Found conflict : found) {
				elements.put(conflict.id(), conflict.element());
			}
			List<EDocumentConflict> result = new ArrayList<>();
			for (EmfStoreConflicts.Found conflict : found) {
				Set<EObject> linked = new LinkedHashSet<>();
				for (String id : conflict.linked()) {
					EObject element = elements.get(id);
					if (element != null) {
						linked.add(element);
					}
				}
				result.add(new EDocumentConflict(conflict.element(), conflict.deleted(), conflict.features(), linked));
			}
			return result;
		}

		/**
		 * @throws EDocumentException EDOC-501, EDOC-502, EDOC-503, EDOC-601 or EDOC-603 if the server can't be
		 *                            reached; EDOC-301 otherwise
		 * @throws IllegalArgumentException if {@code choices} keeps mine for an element another user deleted
		 */
		@Override
		public void resolve(Map<? extends EObject, EDocumentConflict.Resolution> choices, Monitor monitor)
				throws EDocumentException {
			checkOpen();
			if (readOnly) {
				return;
			}
			List<EmfStoreConflicts.Found> found;
			synchronized (EmfStoreDocument.this) {
				found = conflicts;
			}
			Set<String> theirs = new HashSet<>();
			for (EmfStoreConflicts.Found conflict : found) {
				EDocumentConflict.Resolution choice = choices.get(conflict.element());
				if (conflict.deleted() && choice == EDocumentConflict.Resolution.KEEP_MINE) {
					throw new IllegalArgumentException(
							"Another user deleted " + conflict.element() + "; only theirs can be kept");
				}
				if (conflict.deleted() || choice == EDocumentConflict.Resolution.KEEP_THEIRS) {
					theirs.add(conflict.id());
				}
			}
			connect(options);
			receive(monitor, theirs);
			stack().flush();
			keep();
			forgetSharing();
		}
	}

	/** The document's root resource: its contents are the project's root element, which it doesn't contain. */
	private final class RootView extends ResourceImpl {

		@Override
		public URI getURI() {
			return address.toURI();
		}

		@Override
		public EList<EObject> getContents() {
			EObject root = getRoot();
			return ECollections.unmodifiableEList(root == null ? new BasicEList<>() : new BasicEList<>(List.of(root)));
		}

		@Override
		public boolean isLoaded() {
			return true;
		}

		@Override
		public String getURIFragment(EObject object) {
			Resource resource = shownResource();
			return resource == null ? null : resource.getURIFragment(object);
		}

		@Override
		public EObject getEObject(String uriFragment) {
			Resource resource = shownResource();
			return resource == null ? null : resource.getEObject(uriFragment);
		}
	}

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
