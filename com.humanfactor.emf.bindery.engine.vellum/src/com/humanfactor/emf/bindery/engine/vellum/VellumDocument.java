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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.emf.common.command.CommandStack;
import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.EContentAdapter;
import org.eclipse.emf.ecore.xmi.XMIResource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.edit.command.ChangeCommand;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;

import com.humanfactor.emf.bindery.core.AdapterFactoryProvider;
import com.humanfactor.emf.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentBranches;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.core.EDocumentLinks;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentListeners;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.MigrationCancelledException;
import com.humanfactor.emf.upgrade.NewerVersionException;
import com.humanfactor.emf.repository.api.AlreadyExistsException;
import com.humanfactor.emf.repository.api.LockUnavailableException;
import com.humanfactor.emf.repository.client.SyncLeaseExpiredException;
import com.humanfactor.emf.repository.client.SyncOutcomeException;
import com.humanfactor.emf.repository.client.SyncResults.CommitResult;
import com.humanfactor.emf.repository.client.SyncResults.SyncResult;
import com.humanfactor.emf.repository.client.SyncResults.UpdateResult;
import com.humanfactor.emf.repository.client.workspace.SyncRetry;
import com.humanfactor.emf.repository.clientkit.emf.EmfConflict;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspaceProject;
import com.humanfactor.emf.repository.event.VersionEvent;
import com.humanfactor.emf.repository.transport.VersionSummary;
import com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient;
import com.humanfactor.emf.repository.validate.Violation;
import com.humanfactor.emf.repository.version.VersionId;
import com.humanfactor.emf.repository.merge.MergeAbortedException;
import com.humanfactor.emf.repository.merge.MergeResult;
import com.humanfactor.emf.repository.model.ModelElement;
import com.humanfactor.emf.repository.operation.AbstractOperation;
import com.humanfactor.emf.repository.operation.CompositeOperation;
import com.humanfactor.emf.repository.operation.CreateDeleteOperation;

/**
 * A document on a Vellum server (02-engines.md, Vellum engine): a whole project, open through a Vellum EMF
 * client handle, with a local copy in the engine's workspace. Save writes the local copy and commits nothing;
 * {@link #commit}, {@link #update} and {@link #sync} are the actions beyond NOSSC (OFF-01).
 */
public final class VellumDocument implements EDocument, EDocumentSynchronization {

	/** The waits between Sync's tries start short, since a lock is held for milliseconds, and double up to a limit. */
	private static final Duration SYNC_MIN_WAIT = Duration.ofMillis(5);
	private static final Duration SYNC_MAX_WAIT = Duration.ofMillis(200);

	private final VellumDocumentEngine engine;
	private VellumAddress address;
	private EmfWorkspaceProject handle;
	private String nsURI;
	private final Map<String, ?> options;
	private final boolean readOnly;
	/** The upgrade Open found the project needs (SPI-05), or {@code null}; the document is then read-only. */
	private XmiUpgrading.Upgrade upgrade;
	/**
	 * The upgraded copy shown in place of the checked-out model while {@link #upgrade} is set; it keeps the elements'
	 * Vellum element IDs.
	 */
	private XMIResource upgradedCopy;
	/** The first handle's resource set; Save As... moves the new handle's resource into it. */
	private final ResourceSet resourceSet;
	private final AdapterFactory adapterFactory;
	private final boolean ownsAdapterFactory;
	private final AdapterFactoryEditingDomain editingDomain;
	private final VellumAttachments attachments;
	private final EDocumentListeners<EDocumentListener> listeners = new EDocumentListeners<>();
	private boolean open = true;
	/** Element states by element ID, worked out from the pending operations; null until asked, or after a change. */
	private Map<String, EDocumentObjectState> states;
	/** The elements the last Update or Sync conflicted over (SH-09), until they are resolved or the copy moves on. */
	private List<EmfConflict> conflicts = List.of();
	/** The branch whose merge met {@link #conflicts} (ON-06), or null if an Update or Sync did. */
	private String conflictsWith;
	private final Conflicts conflictsView = new Conflicts();
	private final VellumKeys keys;
	/** Whether an Update, Sync, Commit or resolution found duplicates to decide (SH-10), until there are none left. */
	private boolean keysToDecide;
	/** The duplicates to decide, while {@link #keysToDecide}; null until asked, or after a change. */
	private List<VellumKeys.Found> keyConflicts;
	private final History history = new History();
	private final Branches branches = new Branches();
	/** Whether the document shows a past version of its project (ON-06), from {@link EDocumentHistory#open}. */
	private boolean past;
	/** Change notification: the project being watched, or null; set before its stream connects. */
	private VellumAddress watched;
	/** The version-event stream of {@link #watched} once connected, or null. */
	private AutoCloseable watch;
	/** The newest version of the watched project's branch the server announced, or null. */
	private volatile VersionId announced;
	/** Counts announcements, so the head asked for after connecting doesn't replace a newer announcement. */
	private long announcements;
	/** Commits, Updates, Syncs and resolutions under way: they move the version the local copy is based on. */
	private int acting;
	/** Whether listeners heard {@code serverChanged} for the document being out of date as it is now. */
	private boolean reportedOutOfDate;
	/** Drops {@link #states} when the model changes, since each edit adds a pending operation. */
	private final EContentAdapter stateWatcher = new EContentAdapter() {
		@Override
		public void notifyChanged(Notification notification) {
			super.notifyChanged(notification);
			if (!notification.isTouch()) {
				forgetStates();
			}
		}
	};

	VellumDocument(VellumDocumentEngine engine, VellumAddress address, EmfWorkspaceProject handle, String nsURI,
			Map<String, ?> options, boolean readOnly) {
		this.engine = engine;
		this.address = address;
		this.handle = handle;
		this.nsURI = nsURI;
		this.options = options == null ? Map.of() : options;
		this.readOnly = readOnly;
		this.resourceSet = handle.resource().getResourceSet();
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
		this.attachments = new VellumAttachments(this);
		this.keys = new VellumKeys(this.options);
		if (handle.mergedFrom() != null) {
			keys.setBrought(engine.workspace().keptMerge(address, handle.mergedFrom()));
		}
		keys.report(handle.resource());
		track(handle.resource());
		handle.resource().eAdapters().add(stateWatcher);
	}

	@Override
	public URI getURI() {
		return address.toURI();
	}

	@Override
	public EDocumentEngine getEngine() {
		return engine;
	}

	/** SPI-08: the root element's namespace URI, including its version. */
	@Override
	public String getContentType() {
		EObject root = getRoot();
		return root == null ? nsURI : root.eClass().getEPackage().getNsURI();
	}

	/**
	 * The checked-out model, or for a project stored under an older version of its metamodel, the upgraded copy
	 * (SPI-05).
	 */
	@Override
	public Resource getRootResource() {
		return shown();
	}

	/** @return the model the document shows: the upgraded copy if there is one (SPI-05), else the checked-out one */
	private XMIResource shown() {
		return upgradedCopy != null ? upgradedCopy : handle.resource();
	}

	@Override
	public EObject getRoot() {
		Resource resource = getRootResource();
		return resource.getContents().isEmpty() ? null : resource.getContents().get(0);
	}

	/**
	 * SPI-05: whether the project is stored under an older version of its metamodel, so the document shows an
	 * upgraded copy, read-only, until the server's project is migrated (02-engines.md, Vellum engine, Upgrading).
	 */
	@Override
	public boolean isUpgradeNeeded() {
		return upgradedCopy != null;
	}

	/**
	 * Shows the model upgraded by Cambium in place of the checked-out one, which stays as the server holds it. The
	 * copy given to Cambium names each element by its Vellum element ID ({@code xmi:id}), and the upgraded copy keeps
	 * the IDs Cambium keeps, so a past version shown upgraded still pairs its elements by ID (ON-06, getCounterpart).
	 *
	 * @throws EDocumentException EDOC-202 if the upgrade's progress was cancelled; EDOC-204 if Cambium finds the
	 *                            version newer than any it knows; EDOC-203 if the upgrade failed
	 */
	void showUpgraded(XmiUpgrading.Upgrade upgrade, Monitor monitor) throws EDocumentException {
		URI uri = getURI();
		try {
			XMIResource source = handle.resource();
			XMIResource copy = new XMIResourceImpl(uri);
			EcoreUtil.Copier copier = new EcoreUtil.Copier();
			copy.getContents().addAll(copier.copyAll(source.getContents()));
			copier.copyReferences();
			for (Map.Entry<EObject, EObject> copied : copier.entrySet()) {
				String id = source.getID(copied.getKey());
				if (id != null) {
					copy.setID(copied.getValue(), id);
				}
			}
			ByteArrayOutputStream xmi = new ByteArrayOutputStream();
			copy.save(xmi, null);
			InputStream upgradedXmi = upgrade.upgrader().upgradeModel(new ByteArrayInputStream(xmi.toByteArray()), uri,
					upgrade.from(), upgrade.to(), monitor);
			XMIResource upgraded = new XMIResourceImpl(uri);
			new ResourceSetImpl().getResources().add(upgraded);
			try (InputStream in = upgradedXmi) {
				upgraded.load(in, null);
			}
			if (upgraded.getContents().isEmpty()) {
				throw new IOException("the upgraded model has no root element");
			}
			this.upgrade = upgrade;
			this.upgradedCopy = upgraded;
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

	/** True while there are edits not yet saved to the local copy. Never true for a read-only document. */
	@Override
	public boolean isSaveNeeded() {
		return open && !readOnly && (stack().isSaveNeeded() || handle.resource().isModified());
	}

	@Override
	public boolean isReadOnly() {
		return readOnly;
	}

	/**
	 * The Pending commit overlay (04-icons.md): true while the local copy holds changes the server hasn't
	 * received, saved or not. Answers from the local copy, without asking the server.
	 */
	@Override
	public boolean isCommitNeeded() {
		return open && handle.space().hasSomethingToCommit(); // a merge that brought nothing, too (ON-06)
	}

	/** DIR-04: this document, if it has changes to commit, since its project holds no other. */
	@Override
	public List<URI> getPendingDocuments() {
		return isCommitNeeded() ? List.of(getURI()) : List.of();
	}

	/**
	 * The Out of date overlay (04-icons.md): true while the server has announced a version of the project the local
	 * copy isn't based on, such as another user's commit, until Update or Sync brings it in. Only a document watching
	 * its project can tell, while connected (02-engines.md, Vellum engine, Change notification); answers without
	 * asking the server.
	 */
	@Override
	public boolean isOutOfDate() {
		VersionId latest = announced;
		return open && !past && latest != null && handle.isShared() && !latest.equals(handle.baseVersion());
	}

	/**
	 * The Conflict overlay (04-icons.md): true from an Update or Sync that failed with EDOC-702 until the
	 * conflicts are resolved (SH-09) or another Commit, Update or Sync clears them, and while there are duplicates to
	 * decide (SH-10).
	 */
	@Override
	public boolean hasConflicts() {
		return open && (!conflicts.isEmpty() || !keyConflicts().isEmpty());
	}

	/**
	 * Whether the server holds the document's project: false for a document New made without sharing until
	 * {@link #share} (02-engines.md, Vellum engine, Checkout and Share). Answers without asking the server.
	 */
	@Override
	public boolean isShared() {
		return handle.isShared();
	}

	/** @return true: every Vellum document works on a copy in the local workspace (OFF-01) */
	@Override
	public boolean hasLocalCopy() {
		return true;
	}

	/**
	 * Share (OFF-01): publishes a document that exists only in the local workspace to its server, as the project's
	 * first version, with its attachment content (SH-05), and keeps the local copy. If the server already has a
	 * project of that name, the warning handler is asked whether to replace its content (EDOC-103); replacing
	 * commits the document as that project's next version. Does nothing for a document that is already shared.
	 *
	 * @throws EDocumentException EDOC-402 if read-only; EDOC-103 if replacing was cancelled; EDOC-501, EDOC-502,
	 *                            EDOC-601 or EDOC-603 if the server can't be used; EDOC-401 otherwise. The document
	 *                            stays local, with its changes, in every case.
	 */
	@Override
	public void share(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		if (handle.isShared()) {
			return;
		}
		leaveOutLinks(options);
		keep();
		connect(options);
		boolean exists;
		try {
			exists = engine.server(address, options).client.listProjects().contains(address.project());
		} catch (RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
		if (exists) {
			Map<String, Object> withContent = new HashMap<>(options == null ? this.options : options);
			withContent.put(EDocumentAttachments.OPTION_CONTENT_SOURCE, attachments);
			adopt(engine.publish(address, getRoot(), withContent, monitor));
		} else {
			upload();
			try {
				onServer(() -> handle.share("Shared by Bindery"));
			} catch (RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.SAVE_FAILED, "write");
			}
			forgetSharing();
			sent();
			keep();
			watch();
		}
		listeners.fire(l -> l.committed(this));
	}

	@Override
	public EDocumentAttachments getAttachments() {
		return attachments;
	}

	/**
	 * Save (SPI-03): writes the local copy and the operations it holds that the server hasn't received
	 * ({@code keepWithPending}); commits nothing, so it works without the server (02-engines.md, Vellum engine,
	 * Actions).
	 *
	 * @throws EDocumentException EDOC-402 if the document was opened read-only; EDOC-401 if the copy could not be
	 *                            written
	 */
	@Override
	public void save(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		leaveOutLinks(options);
		keep();
		listeners.fire(l -> l.saved(this));
	}

	/**
	 * Save As... (SPI-03): shares a copy of the model, with its unsaved and uncommitted changes, as a new project on
	 * the same server, or replaces an existing project's content after asking (EDOC-103). The document then shows
	 * the new project; the original's local copy keeps its last save.
	 *
	 * @throws EDocumentException EDOC-102 if {@code newUri} is not a Vellum address on this document's server (that
	 *                            is Save On...); EDOC-103 if replacing was cancelled; EDOC-501, EDOC-502, EDOC-601 or
	 *                            EDOC-603 if the server can't be used; EDOC-401 otherwise
	 */
	@Override
	public void saveAs(URI newUri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		VellumAddress target = engine.checkAddress(newUri);
		if (!target.server().equals(address.server())) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, newUri).value("engine", engine.getName()).toException();
		}
		if (target.toURI().equals(getURI())) {
			save(options, monitor);
			return;
		}
		if (engine.isOpen(target.toURI())) {
			throw new IllegalStateException("The target document is open: " + newUri);
		}
		Map<String, Object> withContent = new HashMap<>(options == null ? this.options : options);
		withContent.put(EDocumentAttachments.OPTION_CONTENT_SOURCE, attachments);
		EDocument created = engine.create(target.toURI(), getRoot(), withContent, monitor);
		adopt((VellumDocument) created);
		listeners.fire(l -> l.saved(this));
	}

	/**
	 * Takes over {@code copy}'s project, or its branch of this one, and {@code copy} then closes: the editors keep the
	 * same document object, now showing the copy's project.
	 */
	private void adopt(VellumDocument copy) {
		URI from = getURI();
		VellumAddress target = copy.address;
		EmfWorkspaceProject old = handle;
		Resource oldResource = old.resource();
		handle = copy.handle;
		nsURI = copy.nsURI;
		keys.forget();
		keys.setBrought(handle.mergedFrom() == null ? Set.of()
				: engine.workspace().keptMerge(target, handle.mergedFrom()));
		address = target;
		upgrade = null; // Save As... stored the upgraded copy: the new project is at the current version
		upgradedCopy = null;
		copy.handOver();
		oldResource.eAdapters().remove(stateWatcher);
		resourceSet.getResources().remove(oldResource);
		resourceSet.getResources().add(handle.resource());
		track(handle.resource());
		handle.resource().eAdapters().add(stateWatcher);
		forgetSharing();
		stack().flush();
		old.close();
		engine.moved(from, this);
	}

	/**
	 * @return the project's version history once it is shared, which Save On... leaves behind (EDOC-801)
	 */
	@Override
	public Set<com.humanfactor.emf.bindery.core.EDocumentFeature> getFeatures() {
		return open && handle.isShared() ? Set.of(com.humanfactor.emf.bindery.core.EDocumentFeature.VERSION_HISTORY) : Set.of();
	}

	/** Save On... (SPI-09): see {@link com.humanfactor.emf.bindery.core.EDocumentEngines#saveOn}. */
	@Override
	public EDocument saveOn(URI target, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		return engine.getEngines().saveOn(this, target, options, monitor);
	}

	/**
	 * Close (SPI-03), as 02-engines.md, Closing with unsaved changes, has it for offline engines: SAVE writes the
	 * local copy, DISCARD writes nothing, so the next Open resumes the last save. Close never commits. If saving
	 * fails, the document stays open with its changes.
	 */
	@Override
	public void close(UnsavedChanges unsavedChanges, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (!open) {
			return;
		}
		if (unsavedChanges == UnsavedChanges.SAVE && isSaveNeeded()) {
			save(options, monitor);
		}
		dispose();
		engine.closed(this);
		listeners.fire(l -> l.closed(this));
	}

	/**
	 * Commit (OFF-01): saves, then sends the pending changes to the server as a new version. The first Commit after
	 * an offline Open confirms the copy's history first (EDOC-705).
	 *
	 * @throws EDocumentException EDOC-402 if read-only; EDOC-703 if the server has newer versions, so the user runs
	 *                            Update first; EDOC-708 if the changes make a duplicate key the policy doesn't let
	 *                            through (SH-10), with nothing sent; EDOC-405 if the server found the model invalid; EDOC-705 if the local
	 *                            copy is from another history; EDOC-706 if the document was never shared; EDOC-501,
	 *                            EDOC-502, EDOC-503, EDOC-601 or EDOC-603; EDOC-401 otherwise. The changes stay
	 *                            pending in every case.
	 */
	@Override
	public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		checkShared();
		leaveOutLinks(options);
		checkKeys();
		keep();
		connect(options);
		upload();
		CommitResult result;
		try {
			String comment = comment(options);
			result = onServer(() -> handle.commit(comment));
		} catch (RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
		switch (result.status()) {
		case COMMITTED -> {
			keys.forget();
			forgetSharing();
			sent();
			keep();
			listeners.fire(l -> l.committed(this));
		}
		case NOTHING_TO_COMMIT -> {
			// nothing pending
		}
		case REJECTED -> {
			if (result.isStaleBase()) {
				throw engine.diagnostic(EDocumentError.OUT_OF_DATE, getURI()).toException();
			}
			if (result.isLockedByOther()) {
				throw engine.diagnostic(EDocumentError.BUSY, getURI()).toException();
			}
			throw engine.diagnostic(EDocumentError.SAVE_FAILED, getURI())
					.value("detail", "the server refused the commit (" + result.rejectionReason() + ")").toException();
		}
		case INVALID -> throw engine.diagnostic(EDocumentError.INVALID_MODEL, getURI())
				.value("count", result.violations().size()).toException();
		}
	}

	/**
	 * Update (OFF-01): brings in the server's newer versions and saves the local copy. A conflict with pending
	 * changes leaves the copy untouched and fails with EDOC-702; {@link #getConflicts()} then lists them, and
	 * resolving them merges the newer versions in (SH-09). When the merge leaves duplicate keys to decide (SH-10), it
	 * fails with EDOC-702 too, with the newer versions already in the document.
	 *
	 * @throws EDocumentException EDOC-702 on conflicts; EDOC-706 if the document was never shared; EDOC-705,
	 *                            EDOC-501, EDOC-502, EDOC-503, EDOC-601 or EDOC-603; EDOC-301 otherwise
	 */
	@Override
	public void update(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		if (past) {
			return; // a document showing a past version stays at it (ON-06)
		}
		checkShared();
		connect(options);
		UpdateResult result;
		try {
			result = onServer(() -> handle.update());
		} catch (MergeAbortedException e) {
			throw mergeNeeded(e);
		} catch (RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
		switch (result.status()) {
		case CONFLICT -> throw mergeNeeded(null);
		case UP_TO_DATE -> {
			// nothing new
		}
		case UPDATED, MERGED -> {
			forgetSharing();
			stack().flush();
			if (!readOnly) {
				keep();
			}
			if (upgrade != null) {
				showUpgraded(upgrade, monitor); // the newer versions, upgraded in turn
			}
			listeners.fire(l -> l.updated(this));
			if (findKeyConflicts()) {
				throw keysNeeded(EDocumentError.MERGE_NEEDED);
			}
		}
		}
	}

	/**
	 * @return the comment the commit records (ON-06, Commit comments): {@link EDocument#OPTION_COMMIT_COMMENT} from
	 *         the action's options, else from the options the document was opened with, else "Committed by Bindery"
	 */
	private String comment(Map<String, ?> options) {
		Object comment = options == null ? null : options.get(OPTION_COMMIT_COMMENT);
		if (comment == null) {
			comment = this.options.get(OPTION_COMMIT_COMMENT);
		}
		return comment instanceof String s && !s.isBlank() ? s : "Committed by Bindery";
	}

	/**
	 * Sync (OFF-01): Update, then Commit, while the server holds the project. When another user is syncing or commits
	 * first, it tries again until {@link EDocument#OPTION_SYNC_TIMEOUT}, or until {@code monitor} is canceled, which
	 * fails with the error Sync was waiting on. After a failure, other users' changes may already be in the document,
	 * and listeners have then heard {@code updated}; the document's own changes stay pending.
	 *
	 * @throws EDocumentException EDOC-702 on conflicts, with nothing committed; EDOC-708 if the changes make a
	 *                            duplicate key the policy doesn't let through before anything is merged; EDOC-707 if another user still held
	 *                            the project, or EDOC-703 if others kept committing first; otherwise as {@link #commit}
	 */
	@Override
	public void sync(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		checkShared();
		leaveOutLinks(options);
		checkKeys();
		keep();
		connect(options);
		upload();
		VersionId before = handle.baseVersion();
		boolean pending = isCommitNeeded();
		String comment = comment(options);
		Duration timeout = syncTimeout(options);
		SyncResult result;
		try {
			result = onServer(() -> syncWhenFree(comment, timeout, VellumDocumentEngine.monitor(monitor)));
		} catch (MergeAbortedException e) {
			updatedBeforeFailing(before);
			throw mergeNeeded(e);
		} catch (RuntimeException e) {
			updatedBeforeFailing(before);
			if (invalid(e) && findKeyConflicts()) {
				throw keysNeeded(EDocumentError.MERGE_NEEDED);
			}
			if (committedFirst(e)) {
				throw engine.diagnostic(EDocumentError.OUT_OF_DATE, getURI()).cause(e).toException();
			}
			throw engine.failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
		if (result.status() == SyncResult.Status.CONFLICT) {
			updatedBeforeFailing(before);
			forgetSharing();
			throw mergeNeeded(null);
		}
		keys.forget();
		forgetSharing();
		sent();
		stack().flush();
		keep();
		if (result.status() == SyncResult.Status.MERGED || !pending && !Objects.equals(before, handle.baseVersion())) {
			listeners.fire(l -> l.updated(this));
		}
		listeners.fire(l -> l.committed(this));
	}

	/** Syncs, trying again while other users get in the way; past the time limit, throws what they last did. */
	private SyncResult syncWhenFree(String comment, Duration timeout, Monitor monitor) {
		SyncRetry.Budget budget = SyncRetry.defaults().withDeadline(timeout).withBackoff(SYNC_MIN_WAIT, SYNC_MAX_WAIT)
				.begin();
		VersionId before = handle.baseVersion();
		boolean merged = false;
		// The merge and the commit are one step on the server, so the check between them runs as Vellum's own does.
		handle.sync().controller().withPreCommitValidator(project -> keys.find(handle).stream().map(found -> Violation
				.element(EDocumentError.DUPLICATE_KEY.getCode(), handle.resource().getID(found.conflict().mine().get(0)),
						"duplicate key"))
				.toList());
		try {
			return syncWhenFree(comment, budget, before, merged, monitor);
		} finally {
			handle.sync().controller().withPreCommitValidator(null);
		}
	}

	private SyncResult syncWhenFree(String comment, SyncRetry.Budget budget, VersionId before, boolean merged,
			Monitor monitor) {
		while (true) {
			try {
				// The policy-taking sync merges changes that don't conflict; the plain one reports any divergence as one.
				SyncResult result = handle.sync(comment, EmfWorkspaceProject.DEFAULT_MERGE_POLICY);
				// A failed try may have merged the others' changes in already.
				return result.status() == SyncResult.Status.SYNCED && merged
						? new SyncResult(SyncResult.Status.MERGED, result.version())
						: result;
			} catch (LockUnavailableException | SyncLeaseExpiredException | SyncOutcomeException e) {
				merged = !Objects.equals(before, handle.baseVersion());
				boolean othersInTheWay = !(e instanceof SyncOutcomeException) || committedFirst(e);
				if (!othersInTheWay || !budget.mayAttempt() || monitor.isCanceled() || !budget.pause()
						|| monitor.isCanceled()) {
					throw e;
				}
			}
		}
	}

	/** @return whether Sync failed because another client committed between its Update and its Commit */
	private static boolean committedFirst(RuntimeException e) {
		// Vellum has no type for it: the other outcome that throws this is an invalid model, which has violations.
		return e instanceof SyncOutcomeException outcome && outcome.violations().isEmpty();
	}

	/** @return whether Sync failed because a check refused the merged model */
	private static boolean invalid(RuntimeException e) {
		return e instanceof SyncOutcomeException outcome && !outcome.violations().isEmpty();
	}

	/** Keeps and announces what a failed Sync had already brought in, if anything. */
	private void updatedBeforeFailing(VersionId before) throws EDocumentException {
		if (Objects.equals(before, handle.baseVersion())) {
			return;
		}
		forgetSharing();
		stack().flush();
		keep();
		listeners.fire(l -> l.updated(this));
	}

	/** @return how long Sync may wait: from the action's options, else the document's, else the default */
	private Duration syncTimeout(Map<String, ?> options) {
		Object timeout = options == null ? null : options.get(OPTION_SYNC_TIMEOUT);
		if (timeout == null) {
			timeout = this.options.get(OPTION_SYNC_TIMEOUT);
		}
		return timeout instanceof Duration duration ? duration : DEFAULT_SYNC_TIMEOUT;
	}

	/**
	 * Element state (SH-08), from the operations the server hasn't received, saved or not: an element a pending
	 * operation created is {@code NEW}, one a pending operation changed is {@code CHANGED}, and the rest are
	 * {@code CLEAN}. An element the last Update or Sync conflicted over is {@code CONFLICT} until the conflicts are
	 * resolved (SH-09). Never {@code NOT_LOADED}, because the whole model is loaded (02-engines.md, Vellum engine,
	 * Element state).
	 *
	 * @return the state, or null if the document is closed or {@code object} is not in it
	 */
	@Override
	public synchronized EDocumentObjectState getObjectState(EObject object) {
		if (!open || object == null || object.eResource() != handle.resource()) {
			return null;
		}
		String id = handle.resource().getID(object);
		if (id == null) {
			return EDocumentObjectState.CLEAN;
		}
		if (states == null) {
			states = new HashMap<>();
			for (AbstractOperation operation : handle.space().pendingOperations()) {
				record(operation);
			}
			for (EmfConflict conflict : conflicts) {
				String conflictId = handle.resource().getID(conflict.element());
				if (conflictId != null) {
					states.put(conflictId, EDocumentObjectState.CONFLICT);
				}
			}
			for (VellumKeys.Found duplicate : keyConflicts()) {
				for (EObject element : duplicate.duplicate().elements()) {
					states.put(handle.resource().getID(element), EDocumentObjectState.CONFLICT);
				}
			}
		}
		return states.getOrDefault(id, EDocumentObjectState.CLEAN);
	}

	/** Marks the elements {@code operation} creates as new, and the one it changes as changed unless new. */
	private void record(AbstractOperation operation) {
		if (operation instanceof CompositeOperation) {
			for (AbstractOperation sub : operation.subOperations()) {
				record(sub);
			}
		} else if (operation instanceof CreateDeleteOperation createDelete) {
			for (ModelElement element : createDelete.elements()) {
				if (createDelete.isDelete()) {
					states.remove(element.id().value());
				} else {
					states.put(element.id().value(), EDocumentObjectState.NEW);
				}
			}
		} else if (operation.modelElementId() != null) {
			states.putIfAbsent(operation.modelElementId().value(), EDocumentObjectState.CHANGED);
		}
	}

	private synchronized void forgetStates() {
		states = null;
		keyConflicts = null;
	}

	/** The duplicates to decide (SH-10): none until an action found some, and then as the model is now. */
	private synchronized List<VellumKeys.Found> keyConflicts() {
		if (!open || readOnly || !keysToDecide) {
			return List.of();
		}
		if (keyConflicts == null) {
			keyConflicts = keys.find(handle);
		}
		return keyConflicts;
	}

	/** Looks for duplicates to decide, which {@link #getConflicts()} then lists; @return whether there are any */
	private synchronized boolean findKeyConflicts() {
		forgetStates();
		keysToDecide = true;
		return !keyConflicts().isEmpty();
	}

	/** @throws EDocumentException EDOC-708 if there are duplicates to decide */
	private void checkKeys() throws EDocumentException {
		if (findKeyConflicts()) {
			throw keysNeeded(EDocumentError.DUPLICATE_KEY);
		}
	}

	/** EDOC-702 counts the duplicates; EDOC-708, which says that nothing was sent, counts my elements in them. */
	private EDocumentException keysNeeded(EDocumentError error) {
		List<VellumKeys.Found> found = keyConflicts();
		long count = error == EDocumentError.MERGE_NEEDED ? found.size()
				: found.stream().flatMap(f -> f.conflict().mine().stream()).distinct().count();
		return engine.diagnostic(error, getURI()).value("count", (int) count).toException();
	}

	/** Remembers what a merge of another branch wrote (ON-06), for the duplicates that it makes (SH-10). */
	private void remember(MergeResult merged) {
		Set<String> written = keys.addBrought(merged.mergedPending());
		try {
			engine.workspace().keepMerge(address, handle.mergedFrom(), written);
		} catch (IOException e) {
			// After a Close, a duplicate this merge made is then all mine, and still asked about.
		}
	}

	/** After the copy moved on (Commit, Update, Sync, Save As..., resolving): states and conflicts are stale. */
	private synchronized void forgetSharing() {
		forgetStates();
		conflicts = List.of();
		conflictsWith = null;
		keysToDecide = false;
	}

	/** Share, Commit, Update and Sync (OFF-01): this document itself. */
	@Override
	public EDocumentSynchronization getSynchronization() {
		return this;
	}

	/** Conflicts (SH-09), from the last Update or Sync that met them. */
	@Override
	public EDocumentConflicts getConflicts() {
		return conflictsView;
	}

	/**
	 * History (ON-06, OFF-05): the server's versions of the project, from the one the local copy is based on back to
	 * the first (02-engines.md, Vellum engine, History). Null for a closed document, for a document never shared,
	 * whose project the server doesn't hold yet, and for a read-only document Open shows as an upgraded copy (SPI-05),
	 * whose elements aren't the project's. A past version shown upgraded has its history, which stops at it.
	 */
	@Override
	public EDocumentHistory getHistory() {
		return open && (upgradedCopy == null || past) && handle.isShared() ? history : null;
	}

	/**
	 * Branches (ON-06) of the project, each with a local copy once the document has been on it (02-engines.md, Vellum
	 * engine, Branches). Null for a closed document, for one never shared, for a past version, and for a read-only
	 * document Open shows as an upgraded copy (SPI-05).
	 */
	@Override
	public EDocumentBranches getBranches() {
		return open && !past && upgradedCopy == null && handle.isShared() ? branches : null;
	}

	@Override
	public void addListener(EDocumentListener listener) {
		listeners.add(listener);
	}

	@Override
	public void removeListener(EDocumentListener listener) {
		listeners.remove(listener);
	}

	// --- For the engine and attachments ---

	VellumAddress address() {
		return address;
	}

	/** The server's client, for attachment content; null if there is none. */
	com.humanfactor.emf.repository.transport.http.client.RepositoryHttpClient client() {
		try {
			return engine.server(address, options).client;
		} catch (RuntimeException e) {
			return null;
		}
	}

	VellumAttachments attachments() {
		return attachments;
	}

	/**
	 * Asks about links to other documents, which a project here can't hold yet, and takes them out (DIR-05).
	 *
	 * @throws EDocumentException EDOC-804 if the user doesn't agree
	 */
	private void leaveOutLinks(Map<String, ?> options) throws EDocumentException {
		EDocumentLinks.leaveOut(engine.getEngines(), this, Set.of(), options,
				engine.diagnostic(EDocumentError.LINKED_DOCUMENTS, getURI()));
	}

	/** Marks the document as showing a past version (ON-06): read-only, and Update leaves it where it is. */
	void showPast() {
		past = true;
	}

	/** @return whether {@code element} is in the model this document shows */
	boolean holds(EObject element) {
		return open && element != null && element.eResource() == shown();
	}

	/**
	 * Writes the local copy and marks the document saved, after naming each new attachment digest with a File node
	 * (SH-05).
	 */
	void keep() throws EDocumentException {
		if (!readOnly) {
			attachments.name(handle);
		}
		try {
			engine.workspace().keep(address, handle, nsURI);
		} catch (IOException | RuntimeException e) {
			String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			throw engine.diagnostic(EDocumentError.SAVE_FAILED, getURI()).value("detail", detail).cause(e)
					.toException();
		}
		stack().saveIsDone();
		handle.resource().setModified(false);
		keys.report(handle.resource());
	}

	/**
	 * Removing unused content (FS-04, SH-05): removes the File nodes of content no value uses and writes the
	 * local copy, then empties the command stack.
	 */
	EDocumentAttachments.Removed removeUnused() throws EDocumentException {
		checkOpen();
		if (readOnly) {
			throw new IllegalStateException(getURI() + " is read-only");
		}
		if (isSaveNeeded()) {
			throw new IllegalStateException(getURI() + " has unsaved changes");
		}
		EDocumentAttachments.Removed removed = attachments.removeUnused(handle);
		if (removed.count() > 0) {
			keep();
		}
		// No Undo may bring back a value whose content is gone.
		stack().flush();
		return removed;
	}

	/** Commit and Sync: uploads the attachment content the server hasn't received (SH-05). */
	private void upload() throws EDocumentException {
		try {
			attachments.upload(handle, engine.server(address, options).client);
		} catch (EDocumentException e) {
			throw e; // EDOC-404: an attachment the server refuses as too large
		} catch (IOException e) {
			String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			throw engine.diagnostic(EDocumentError.SAVE_FAILED, getURI()).value("detail", detail).cause(e)
					.toException();
		} catch (RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.SAVE_FAILED, "write");
		}
	}

	/** Once committed: the uploaded content moves to the local cache. Best effort: it is uploaded again if not. */
	private void sent() {
		try {
			attachments.sent(handle);
		} catch (IOException e) {
			// The content stays pending and is uploaded again with the next Commit, which the server ignores.
		}
	}

	/**
	 * Change notification: starts watching the project's version events on a background thread, unless the document
	 * is already watching it or was never shared. Best effort: if the server can't be reached, or wants a sign-in the
	 * document hasn't made yet, the document isn't watching, and the next action that reaches the server tries again.
	 * Once connected, it asks the server's head once, so a version committed before the stream connected, or while
	 * the document was offline, is seen too.
	 */
	void watch() {
		VellumAddress target;
		synchronized (this) {
			if (!open || past || !handle.isShared() || address.equals(watched)) {
				return;
			}
			stopWatching();
			watched = address;
			target = address;
		}
		Thread.ofVirtual().name("Vellum change notification " + target.toURI()).start(() -> subscribe(target));
	}

	private void subscribe(VellumAddress target) {
		RepositoryHttpClient client;
		AutoCloseable stream;
		try {
			client = engine.server(target, options).client;
			stream = client.subscribeVersionEvents(target.project(), event -> announce(target, event),
					new RepositoryHttpClient.SubscriptionListener() {
						@Override
						public void reconnected() {
							askHead(target, client); // for what was committed while the stream was gone
						}

						@Override
						public void ended() {
							// Such as when the session expired: the next action that reaches the server watches again.
							synchronized (VellumDocument.this) {
								if (target.equals(watched)) {
									watched = null;
								}
							}
						}
					});
		} catch (RuntimeException e) {
			synchronized (this) {
				if (target.equals(watched)) {
					watched = null; // not connected: the next action that reaches the server tries again
				}
			}
			return;
		}
		synchronized (this) {
			if (!open || !target.equals(watched)) {
				closeQuietly(stream);
				return;
			}
			watch = stream;
		}
		askHead(target, client);
	}

	/** Asks for the project's newest version, for one committed while no stream announced it. Best effort. */
	private void askHead(VellumAddress target, RepositoryHttpClient client) {
		long before;
		VersionId base;
		synchronized (this) {
			if (!open) {
				return;
			}
			before = announcements;
			base = handle.baseVersion();
		}
		VersionId head;
		try {
			head = client.headOf(target.project(), target.branch());
		} catch (RuntimeException e) {
			return; // the stream still announces what comes next
		}
		synchronized (this) {
			if (announcements != before) {
				return; // a newer announcement arrived meanwhile
			}
			if (acting > 0 || !Objects.equals(base, handle.baseVersion())) {
				// The local copy moved while headOf ran, so the head may be older than the version it is now
				// based on; the stream announces every version after that one.
				return;
			}
		}
		announce(target, head);
	}

	private void announce(VellumAddress target, VersionEvent event) {
		if (target.branch().equals(event.branch())) {
			synchronized (this) {
				announcements++;
			}
			announce(target, event.version());
		}
	}

	private void announce(VellumAddress target, VersionId version) {
		synchronized (this) {
			if (!open || version == null || !target.equals(watched)) {
				return;
			}
			announced = version;
		}
		settleOutOfDate();
	}

	/**
	 * Runs a call that moves the version the local copy is based on. Announcements that arrive meanwhile, such
	 * as the server announcing the document's own commit before the call returns, are weighed only after it, so
	 * the document's own Commit doesn't make it out of date (SPI-11).
	 */
	private <T> T onServer(Supplier<T> call) {
		VersionId base;
		long before;
		synchronized (this) {
			acting++;
			base = handle.baseVersion();
			before = announcements;
		}
		try {
			return call.get();
		} finally {
			synchronized (this) {
				acting--;
				if (announced != null && announcements == before && !Objects.equals(base, handle.baseVersion())) {
					// The local copy moved past what was announced earlier, and nothing was announced since, as
					// when the stream has dropped: the earlier announcement no longer says anything newer exists.
					announced = handle.baseVersion();
				}
			}
			settleOutOfDate();
		}
	}

	/** Tells listeners {@code serverChanged} as the document becomes out of date, unless a server call is under way. */
	private void settleOutOfDate() {
		boolean becameOutOfDate;
		synchronized (this) {
			if (acting > 0) {
				return;
			}
			boolean now = isOutOfDate();
			becameOutOfDate = now && !reportedOutOfDate;
			reportedOutOfDate = now;
		}
		if (becameOutOfDate) {
			listeners.fire(l -> l.serverChanged(this));
		}
	}

	private synchronized void stopWatching() {
		closeQuietly(watch);
		watch = null;
		watched = null;
		announced = null;
		reportedOutOfDate = false;
	}

	private static void closeQuietly(AutoCloseable stream) {
		if (stream == null) {
			return;
		}
		try {
			stream.close();
		} catch (Exception e) {
			// closing a stream that already ended
		}
	}

	/** Closes the handle without writing the local copy. */
	void dispose() {
		if (!open) {
			return;
		}
		stopWatching();
		open = false;
		handle.close();
		if (ownsAdapterFactory && adapterFactory instanceof ComposedAdapterFactory composed) {
			composed.dispose();
		}
	}

	/** Save As...: this document's handle now belongs to another document; release the rest without closing it. */
	private void handOver() {
		stopWatching();
		open = false;
		engine.closed(this);
		if (ownsAdapterFactory && adapterFactory instanceof ComposedAdapterFactory composed) {
			composed.dispose();
		}
	}

	// --- Internals ---

	private static void track(XMIResource resource) {
		resource.setTrackingModification(true);
		resource.setModified(false);
	}

	/** Signs in, if the server asks for it, before a call that needs the server. */
	private void connect(Map<String, ?> options) throws EDocumentException {
		engine.signIn(address, EDocumentCredentialProvider.from(options) != null ? options : this.options);
		watch(); // signed in: watching works now if it didn't before
	}

	/** @return the failure of a call to the server that only reads */
	EDocumentException unreadable(RuntimeException e) {
		return engine.failure(e, address, EDocumentError.UNREADABLE, "read");
	}

	/**
	 * EDOC-702, counting the elements in conflict between the pending changes and the server's newer versions, which
	 * {@link #getConflicts()} then lists (SH-09).
	 */
	private EDocumentException mergeNeeded(Throwable cause) {
		return mergeNeeded(cause, null);
	}

	/** @param branch the branch being merged (ON-06), or null for the server's newer versions of the document's own */
	private EDocumentException mergeNeeded(Throwable cause, String branch) {
		List<EmfConflict> found;
		try {
			found = branch == null ? handle.conflicts() : handle.conflictsWith(branch);
		} catch (RuntimeException e) {
			return unreadable(e);
		}
		synchronized (this) {
			conflicts = found;
			conflictsWith = branch;
			states = null;
		}
		var diagnostic = engine.diagnostic(EDocumentError.MERGE_NEEDED, getURI()).value("count", Math.max(1, found.size()));
		return (cause == null ? diagnostic : diagnostic.cause(cause)).toException();
	}

	/**
	 * Conflicts (SH-09). Resolving merges the server's newer versions in through Vellum, keeping theirs for each
	 * element resolved {@code KEEP_THEIRS} or deleted by another user, and mine, on top of theirs, for the rest.
	 * Vellum decides changes that conflict with the same incoming change together, so keeping theirs for one
	 * element of such a group keeps theirs for the whole group (02-engines.md, Vellum engine, Conflict resolution).
	 */
	private final class Conflicts implements EDocumentConflicts {

		@Override
		public List<EDocumentConflict> getConflicts() {
			List<EmfConflict> found;
			synchronized (VellumDocument.this) {
				found = conflicts;
			}
			if (!open || readOnly) {
				return List.of();
			}
			List<EDocumentConflict> result = new ArrayList<>();
			for (EmfConflict conflict : found) {
				List<EDocumentConflict.FeatureConflict> features = new ArrayList<>();
				for (EmfConflict.Feature feature : conflict.features()) {
					features.add(new EDocumentConflict.FeatureConflict(feature.feature(), feature.mine(), feature.theirs()));
				}
				result.add(new EDocumentConflict(conflict.element(), conflict.deletedByThem(), features,
						conflict.linked()));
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
			Set<EObject> theirs = new HashSet<>();
			for (EDocumentConflict conflict : getConflicts()) {
				EDocumentConflict.Resolution choice = choices.get(conflict.element());
				if (conflict.deleted() && choice == EDocumentConflict.Resolution.KEEP_MINE) {
					throw new IllegalArgumentException(
							"Another user deleted " + conflict.element() + "; only theirs can be kept");
				}
				if (conflict.deleted() || choice == EDocumentConflict.Resolution.KEEP_THEIRS) {
					theirs.add(conflict.element());
				}
			}
			connect(options);
			String branch = conflictsWith;
			try {
				if (branch != null) {
					handle.mergeBranchKeepingTheirs(branch, theirs).ifPresent(VellumDocument.this::remember);
				} else {
					onServer(() -> handle.resolveKeepingTheirs(theirs));
				}
			} catch (RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
			}
			forgetSharing();
			stack().flush();
			keep();
			findKeyConflicts();
			listeners.fire(l -> l.updated(VellumDocument.this));
		}

		@Override
		public List<EDocumentKeyConflict> getKeyConflicts() {
			return keyConflicts().stream().map(VellumKeys.Found::conflict).toList();
		}

		@Override
		public List<EDocumentKeyConflict.Difference> getKeyDifferences(EDocumentKeyConflict conflict) {
			return keyConflicts().stream().filter(found -> found.conflict().equals(conflict)).findFirst()
					.map(VellumKeys.Found::differences).orElse(List.of());
		}

		@Override
		public void resolveKeys(Map<EDocumentKeyConflict, EDocumentKeyConflict.Resolution> choices,
				Map<EDocumentKeyConflict, ? extends Map<EDocumentKeyConflict.Difference, EObject>> values) {
			Map<VellumKeys.Found, EDocumentKeyConflict.Resolution> chosen = new LinkedHashMap<>();
			for (VellumKeys.Found found : keyConflicts()) {
				EDocumentKeyConflict.Resolution choice = choices.get(found.conflict());
				if (choice != null) {
					chosen.put(found, choice);
				}
			}
			List<Runnable> changes = new ArrayList<>();
			for (Map.Entry<VellumKeys.Found, EDocumentKeyConflict.Resolution> each : chosen.entrySet()) {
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
				changes.add(() -> {
					// Another choice may have deleted some of them, or something they were in.
					List<EObject> left = dropped.stream().filter(e -> e.eResource() == handle.resource()).toList();
					if (kept.eResource() == handle.resource()) {
						each.getKey().settle(each.getValue(), kept, left, decided, handle.resource().getContents());
					}
				});
			}
			if (!changes.isEmpty()) {
				stack().execute(new ChangeCommand(handle.resource()) {
					@Override
					protected void doExecute() {
						changes.forEach(Runnable::run);
					}
				});
			}
			chosen.forEach((found, choice) -> {
				if (choice == EDocumentKeyConflict.Resolution.KEEP_ALL) {
					keys.keep(found, handle.resource());
				}
			});
			forgetStates();
		}
	}

	/**
	 * History (ON-06, OFF-05), from the server's versions of the project (02-engines.md, Vellum engine, History).
	 * Every version changes the project, which is the document, so each is a commit: from the version the local copy
	 * is based on back to the first, the one New or Share made, following each version's parent. A commit's ID is
	 * its Vellum version ID. Each call asks the server.
	 */
	private final class History implements EDocumentHistory {

		/**
		 * @throws EDocumentException EDOC-501, EDOC-502, EDOC-503, EDOC-601 or EDOC-603 if the server can't be used;
		 *                            EDOC-705 if the server's history doesn't hold the local copy's version; EDOC-301
		 *                            otherwise
		 */
		@Override
		public List<EDocumentCommit> getCommits(Monitor monitor) throws EDocumentException {
			List<EDocumentCommit> result = new ArrayList<>();
			for (VersionSummary version : versions()) {
				result.add(commit(version));
			}
			return result;
		}

		/**
		 * The versions whose operations created {@code element} or changed one of its features, which fetches each
		 * version's operations. The first version holds the project as it was shared, with no operations, so it
		 * added each element no later version created. An element only uncommitted operations created has none.
		 *
		 * @throws EDocumentException as {@link #getCommits(Monitor)}
		 */
		@Override
		public List<EDocumentCommit> getCommits(EObject element, Monitor monitor) throws EDocumentException {
			checkOpen();
			String id = committedId(element);
			if (id == null) {
				return List.of();
			}
			List<EDocumentCommit> result = new ArrayList<>();
			boolean created = false;
			for (VersionSummary version : versions()) {
				if (version.isRoot()) {
					if (!created) {
						result.add(commit(version));
					}
					continue;
				}
				Set<String> added = new HashSet<>();
				Set<String> changed = new HashSet<>();
				collect(operations(version), added, changed);
				created |= added.contains(id);
				if (added.contains(id) || changed.contains(id)) {
					result.add(commit(version));
				}
			}
			return result;
		}

		/**
		 * @throws EDocumentException as {@link #getCommits(Monitor)}
		 * @throws IllegalArgumentException if {@code commit} isn't one of this document's
		 */
		@Override
		public List<EObject> getChanged(EDocumentCommit commit, Monitor monitor) throws EDocumentException {
			checkOpen();
			List<VersionSummary> versions = versions();
			VersionSummary version = find(versions, commit);
			Set<String> ids = new LinkedHashSet<>();
			if (version.isRoot()) {
				// The project as it was shared: every element now in the document that no later version created.
				Set<String> later = new HashSet<>();
				for (VersionSummary other : versions) {
					if (!other.isRoot()) {
						collect(operations(other), later, new HashSet<>());
					}
				}
				for (Iterator<EObject> contents = EcoreUtil.getAllContents(shown(), false); contents.hasNext();) {
					EObject element = contents.next();
					String id = shown().getID(element);
					if (id != null && !later.contains(id) && getObjectState(element) != EDocumentObjectState.NEW) {
						ids.add(id);
					}
				}
			} else {
				collect(operations(version), ids, ids);
			}
			List<EObject> result = new ArrayList<>();
			for (String id : ids) {
				EObject element = element(VellumDocument.this, id);
				if (element != null) {
					result.add(element);
				}
			}
			return result;
		}

		/**
		 * Checks the version out from the server into memory, not into the local workspace, and opens it read-only;
		 * Open of the same URI still returns this document (EDOC-105). A version stored under an older version of the
		 * metamodel, such as one from before an operator migrated the project, opens upgraded (SPI-05), without
		 * asking.
		 *
		 * @throws EDocumentException as {@link VellumDocumentEngine#openPast}, and EDOC-301 if the server recorded no
		 *                            metamodel for the version and the project was upgraded since
		 * @throws IllegalArgumentException if {@code commit} isn't one of this document's
		 */
		@Override
		public EDocument open(EDocumentCommit commit, Map<String, ?> options, Monitor monitor)
				throws EDocumentException {
			checkOpen();
			List<VersionSummary> versions = versions();
			VersionSummary version = find(versions, commit);
			if (version.metamodel() == null
					&& versions.subList(0, versions.indexOf(version)).stream().anyMatch(this::isUpgrade)) {
				// Read with the document's metamodel, values of renamed features would be missing.
				throw engine.diagnostic(EDocumentError.UNREADABLE, getURI())
						.value("detail", "the model was upgraded since this version, and the server didn't record which"
								+ " version of its metamodel this one uses")
						.toException();
			}
			// Without options of its own, the past document signs in as this one does.
			Map<String, Object> pastOptions = new HashMap<>(
					options == null || options.isEmpty() ? VellumDocument.this.options : options);
			pastOptions.put(OPTION_READ_ONLY, Boolean.TRUE);
			// The metamodel the server recorded for the version (Vellum 1.3.0), or null if it recorded none.
			return engine.openPast(address, version.id(), nsURI, version.metamodel(), pastOptions, monitor);
		}

		/**
		 * Elements keep their Vellum element ID, the resource's XMI ID, in every version of the project, and in a past
		 * version shown upgraded (SPI-05). A document Open shows as an upgraded copy has no counterparts.
		 */
		@Override
		public EObject getCounterpart(EObject element, EDocument other) {
			if (!(other instanceof VellumDocument document) || !document.open || element == null
					|| !document.pairsById()) {
				return null;
			}
			VellumDocument owner = document.holds(element) ? document
					: holds(element) ? VellumDocument.this : engine.documentOf(element);
			if (owner == null || !owner.pairsById() || !owner.sameProject(document)) {
				return null;
			}
			if (owner == document) {
				return element;
			}
			String id = owner.shown().getID(element);
			return id == null ? null : element(document, id);
		}

		/**
		 * @return the element of {@code document} with the ID {@code id}, or null if it has none; an element removed
		 *         from the model may keep its ID in the resource, so it must still be in the model
		 */
		private EObject element(VellumDocument document, String id) {
			EObject element = document.upgradedCopy != null ? document.upgradedCopy.getEObject(id)
					: document.handle.eObject(id);
			return document.holds(element) ? element : null;
		}

		/** @return the ID of {@code element}, if it is in the document and some commit holds it; else null */
		private String committedId(EObject element) {
			if (!holds(element) || getObjectState(element) == EDocumentObjectState.NEW) {
				return null;
			}
			return shown().getID(element);
		}

		/** @return the versions from the one the local copy is based on back to the first, newest first */
		private List<VersionSummary> versions() throws EDocumentException {
			checkOpen();
			connect(null);
			List<VersionSummary> all;
			try {
				all = engine.server(address, options).client.history(address.project(), address.branch());
			} catch (RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
			}
			Map<VersionId, VersionSummary> byId = new HashMap<>();
			for (VersionSummary version : all) {
				byId.put(version.id(), version);
			}
			List<VersionSummary> chain = new ArrayList<>();
			for (VersionId at = handle.baseVersion(); at != null;) {
				VersionSummary version = byId.remove(at); // removed, so a malformed history can't loop
				if (version == null) {
					throw engine.diagnostic(EDocumentError.DIFFERENT_HISTORY, getURI())
							.value("server", address.server()).toException();
				}
				chain.add(version);
				at = version.previous();
			}
			return chain;
		}

		/** @return whether {@code version} is a migration: Vellum stores one whole, with no operations leading to it */
		private boolean isUpgrade(VersionSummary version) {
			return version.operations() == 0 && version.hasSnapshot() && version.previous() != null
					&& version.mergedFrom() == null;
		}

		/** @return the operations {@code version} committed on top of its parent */
		private List<AbstractOperation> operations(VersionSummary version) throws EDocumentException {
			try {
				return engine.server(address, options).client.getChanges(address.project(), version.previous(),
						version.id());
			} catch (RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
			}
		}

		/** Adds the IDs of the elements {@code operations} create to {@code added}, of those they change to {@code changed}. */
		private void collect(List<AbstractOperation> operations, Set<String> added, Set<String> changed) {
			for (AbstractOperation operation : operations) {
				collect(operation, added, changed);
			}
		}

		private void collect(AbstractOperation operation, Set<String> added, Set<String> changed) {
			if (operation instanceof CompositeOperation) {
				collect(operation.subOperations(), added, changed);
			} else if (operation instanceof CreateDeleteOperation createDelete) {
				if (!createDelete.isDelete()) {
					for (ModelElement element : createDelete.elements()) {
						added.add(element.id().value());
					}
				}
			} else if (operation.modelElementId() != null) {
				changed.add(operation.modelElementId().value());
			}
		}

		/** The commit for a version: its time, author and log message; a server older than commit times gives none. */
		private EDocumentCommit commit(VersionSummary version) {
			return new EDocumentCommit(version.id().value(), version.time() == null ? Instant.EPOCH : version.time(),
					version.author(), version.message(),
					version.mergedFrom() == null ? null : version.mergedFrom().value());
		}

		/** @throws IllegalArgumentException if {@code commit} isn't one of {@code versions} */
		private VersionSummary find(List<VersionSummary> versions, EDocumentCommit commit) {
			for (VersionSummary version : versions) {
				if (version.id().value().equals(commit.id())) {
					return version;
				}
			}
			throw new IllegalArgumentException("Not a commit of " + getURI() + ": " + commit.id());
		}
	}

	/**
	 * Branches (ON-06) of the project. The local copy of each is a handle of its own, so switching shows another handle,
	 * as Save As... does, and the copy of the branch left keeps its uncommitted changes.
	 */
	private final class Branches implements EDocumentBranches {

		@Override
		public String getBranch() {
			return address.branch();
		}

		@Override
		public boolean isKeptPerBranch() {
			return true;
		}

		/**
		 * @throws EDocumentException EDOC-501, EDOC-502, EDOC-503 or EDOC-604 if the server refuses; EDOC-301 otherwise
		 */
		@Override
		public List<String> getBranches(Monitor monitor) throws EDocumentException {
			checkOpen();
			try {
				connect(null);
				return engine.server(address, options).workspace(address, nsURI).branches(address.project());
			} catch (EDocumentException e) {
				return ofLocalCopies(e);
			} catch (RuntimeException e) {
				return ofLocalCopies(unreadable(e));
			}
		}

		/** @throws EDocumentException {@code failure}, unless it is that the server can't be reached */
		private List<String> ofLocalCopies(EDocumentException failure) throws EDocumentException {
			if (failure.getError() != EDocumentError.SERVER_UNREACHABLE
					&& failure.getError() != EDocumentError.TIMED_OUT) {
				throw failure;
			}
			try {
				return engine.workspace().branches(address);
			} catch (UncheckedIOException e) {
				throw failure;
			}
		}

		/**
		 * Starts the branch at {@code from}, or at the version the local copy is based on.
		 *
		 * @throws EDocumentException EDOC-107 if the project has a branch of that name; EDOC-501, EDOC-502, EDOC-503,
		 *                            EDOC-601, EDOC-603 or EDOC-604 if the server can't be used; EDOC-705 if its history
		 *                            isn't the local copy's; EDOC-401 otherwise
		 * @throws IllegalArgumentException if the name is blank, or {@code from} isn't a commit of this document
		 */
		@Override
		public String createBranch(String name, EDocumentCommit from, Monitor monitor) throws EDocumentException {
			checkOpen();
			if (name == null || name.isBlank() || !name.equals(name.strip())) {
				throw new IllegalArgumentException("Not a branch name: '" + name + "'");
			}
			List<VersionSummary> versions = history.versions();
			VersionId start = from == null ? handle.baseVersion() : history.find(versions, from).id();
			try {
				engine.server(address, options).workspace(address, nsURI).createBranch(address.project(), name, start);
			} catch (RuntimeException e) {
				for (Throwable t = e; t != null; t = t.getCause()) {
					if (t instanceof AlreadyExistsException) {
						throw engine.diagnostic(EDocumentError.BRANCH_EXISTS, getURI()).value("branch", name).cause(e)
								.toException();
					}
				}
				throw engine.failure(e, address, EDocumentError.SAVE_FAILED, "write");
			}
			return name;
		}

		/**
		 * Saves the document, then shows {@code branch} as Open would: its local copy if there is one, which needs no
		 * server, or else checked out.
		 *
		 * @throws EDocumentException EDOC-106 if the project has no such branch; EDOC-202 or EDOC-206 if the branch is
		 *                            of an older version of the metamodel or was upgraded on the server, which Open asks
		 *                            about; EDOC-401 if the document can't be saved; otherwise as Open
		 */
		@Override
		public void switchTo(String branch, Monitor monitor) throws EDocumentException {
			checkOpen();
			if (branch.equals(address.branch())) {
				return;
			}
			if (isSaveNeeded()) {
				save(null, monitor);
			}
			Map<String, Object> asOpened = new HashMap<>(options);
			asOpened.put(OPTION_READ_ONLY, readOnly);
			asOpened.put(VellumDocumentEngine.OPTION_CHECKOUT_ON_OPEN, Boolean.TRUE);
			asOpened.remove(OPTION_WARNING_HANDLER); // the document can't become read-only, which is all it could agree to
			VellumDocument copy = engine.load(address.onBranch(branch), asOpened, monitor);
			if (copy.upgrade != null) {
				XmiUpgrading.Upgrade needed = copy.upgrade; // a read-only document isn't asked about it
				copy.dispose();
				throw engine.diagnostic(EDocumentError.UPGRADE_NEEDED, getURI()).value("from", needed.fromVersion())
						.value("to", needed.toVersion()).toException();
			}
			adopt(copy);
			listeners.fire(l -> l.updated(VellumDocument.this));
		}

		/**
		 * Merges what {@code branch} did since the two last met into the uncommitted changes, and saves the local copy.
		 * Does nothing if there is nothing new, or if it is the document's own branch.
		 *
		 * @throws EDocumentException EDOC-402 if read-only; EDOC-106 if the project has no such branch; EDOC-702 on
		 *                            conflicts, with nothing changed, or on duplicate keys to decide (SH-10), with the
		 *                            branch's changes in the document; EDOC-709 if a merge of another branch waits to be
		 *                            committed; EDOC-501, EDOC-502, EDOC-503, EDOC-601 or EDOC-603 if the server can't be
		 *                            used; EDOC-301 otherwise
		 */
		@Override
		public void merge(String branch, Monitor monitor) throws EDocumentException {
			checkWritable();
			if (branch.equals(address.branch())) {
				return;
			}
			connect(null);
			boolean aborted;
			try {
				Optional<MergeResult> merged = handle.mergeBranch(branch, EmfWorkspaceProject.DEFAULT_MERGE_POLICY);
				if (merged.isEmpty()) {
					return;
				}
				aborted = merged.get().isAborted();
				if (!aborted) {
					remember(merged.get());
				}
			} catch (IllegalStateException e) {
				if (handle.mergedFrom() != null) {
					throw engine.diagnostic(EDocumentError.MERGE_NOT_COMMITTED, getURI()).cause(e).toException();
				}
				throw engine.failure(e, address.onBranch(branch), EDocumentError.UNREADABLE, "read");
			} catch (RuntimeException e) {
				throw engine.failure(e, address.onBranch(branch), EDocumentError.UNREADABLE, "read");
			}
			if (aborted) {
				throw mergeNeeded(null, branch);
			}
			forgetSharing();
			stack().flush();
			keep();
			listeners.fire(l -> l.updated(VellumDocument.this));
			if (findKeyConflicts()) {
				throw keysNeeded(EDocumentError.MERGE_NEEDED);
			}
		}
	}

	/**
	 * @return whether this document's elements are the project's, by Vellum element ID: false for a document Open
	 *         shows as an upgraded copy (SPI-05), true for a past version shown upgraded (ON-06)
	 */
	private boolean pairsById() {
		return upgradedCopy == null || past;
	}

	/** @return whether {@code other} shows a version of this document's project */
	private boolean sameProject(VellumDocument other) {
		return handle.isShared() && other.handle.isShared() && getURI().equals(other.getURI());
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
		if (!handle.isShared()) {
			throw engine.diagnostic(EDocumentError.NOT_SHARED, getURI()).value("server", address.server()).toException();
		}
	}

	private void checkWritable() throws EDocumentException {
		checkOpen();
		if (readOnly) {
			throw engine.diagnostic(EDocumentError.READ_ONLY, getURI()).toException();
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
