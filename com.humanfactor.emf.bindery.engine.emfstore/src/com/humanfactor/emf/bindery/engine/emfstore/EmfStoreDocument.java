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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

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
import org.eclipse.emf.edit.command.ChangeCommand;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.domain.EditingDomain;
import org.eclipse.emf.edit.domain.IEditingDomainProvider;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.directory.Element;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.server.ESCloseableIterable;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.model.ESHistoryInfo;
import org.eclipse.emf.emfstore.server.model.query.ESHistoryQuery;
import org.eclipse.emf.emfstore.server.model.versionspec.ESPrimaryVersionSpec;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdFactory;
import org.eclipse.emf.emfstore.server.model.ESElementChange;
import org.eclipse.emf.emfstore.server.model.ESElementChange.Kind;
import org.eclipse.emf.emfstore.server.model.ESLogMessage;
import org.eclipse.emf.emfstore.server.model.ESOperation;

import com.humanfactor.emf.bindery.core.AdapterFactoryProvider;
import com.humanfactor.emf.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentCommit;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentHistory;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentConflicts;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentLinks;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentListeners;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;
import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.MigrationCancelledException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * A document on an EMFStore server (02-engines.md, EMFStore engine): a root element in a project, which may hold
 * others in folders (DIR-02). EMFStore's client workspace holds the whole project as its local copy. Save writes the local copy and commits nothing; {@link #commit}, {@link #update},
 * {@link #sync} and {@link #share} are the actions beyond NOSSC (OFF-01).
 * <p>
 * What the documents of a project share, such as Commit and Update, is in {@link EmfStoreProject}.
 */
public final class EmfStoreDocument implements EDocument, EDocumentSynchronization {

	private final EmfStoreDocumentEngine engine;
	private EmfStoreAddress address;
	/** The project the document is in, with the other documents open in it. */
	private EmfStoreProject shared;
	private ESLocalProject project;
	/** The document's root element, by its ID, and its node in the folder tree, if it is in one. */
	private String rootId;
	private String entryId;
	/** Whether another user deleted the document. */
	private boolean deleted;
	private final Map<String, ?> options;
	private boolean readOnly;
	/** The upgrade shown in place of the project, when the server holds an older version (SPI-05); or null. */
	private XmiUpgrading.Upgrade upgrade;
	/** The project's model upgraded by Cambium, which the document shows read-only while {@link #upgrade} is set. */
	private Resource upgradedCopy;
	/** The document's root resource: a view of the project's root element, under the document's URI. */
	private final RootView rootView = new RootView();
	/** EMFStore's one resource set, which holds every project in the client workspace. */
	private final ResourceSet resourceSet;
	private final AdapterFactory adapterFactory;
	private final boolean ownsAdapterFactory;
	private final AdapterFactoryEditingDomain editingDomain;
	/** Tells EMF which domain edits {@link #upgradedCopy}. */
	private AdapterFactoryEditingDomain.EditingDomainProvider domainProvider;
	private final EmfStoreAttachments attachments;
	private final Conflicts conflictsView = new Conflicts();
	private final History history = new History();
	/** Whether the document shows a past version of its project (ON-06), from {@link EDocumentHistory#open}. */
	private boolean past;
	private final EDocumentListeners<EDocumentListener> listeners = new EDocumentListeners<>();
	private boolean open = true;
	private final EmfStoreKeys keys;
	/** The addresses outside the project it stores since before Bindery asked about them (DIR-05). */
	private final Set<URI> storedLinks;
	/** @param address the document's own address, with its folders and name */
	EmfStoreDocument(EmfStoreDocumentEngine engine, EmfStoreProject shared, EmfStoreAddress address, EObject root,
			Map<String, ?> options, boolean readOnly) {
		this.engine = engine;
		this.address = address;
		this.shared = shared;
		this.project = shared.local;
		locate(root);
		this.options = options == null ? Map.of() : options;
		this.readOnly = readOnly;
		this.resourceSet = project.getResourceSet();
		this.attachments = new EmfStoreAttachments(engine, () -> this.project, this::getURI, () -> this.readOnly);
		if (this.options.get(EDocumentAttachments.OPTION_CONTENT_SOURCE) instanceof EDocumentAttachments source) {
			attachments.setSource(source);
		}
		Object provider = this.options.get(OPTION_ADAPTER_FACTORY_PROVIDER);
		if (provider instanceof AdapterFactoryProvider p) {
			this.adapterFactory = p.getAdapterFactory();
			this.ownsAdapterFactory = false;
		} else {
			this.adapterFactory = new OwnAdapterFactory();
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
		this.keys = new EmfStoreKeys(this.options);
		keys.report(rootView);
		this.domainProvider = new AdapterFactoryEditingDomain.EditingDomainProvider(editingDomain);
		editingDomain.getCommandStack().addCommandStackListener(event -> this.shared.look(this));
		keys.share(shared.keptKeys());
		shared.add(this);
		this.storedLinks = EDocumentLinks.addresses(storedRoot());
	}

	@Override
	public URI getURI() {
		return address.toURI();
	}

	/** The document's name in its folder; the project's name if it is the only document of a project without folders. */
	@Override
	public String getDisplayName() {
		return entryId == null ? projectName() : address.path().get(address.path().size() - 1);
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

	/** The document's root element, or the upgraded copy's while the document shows one (SPI-05). */
	@Override
	public EObject getRoot() {
		if (upgradedCopy != null) {
			return upgradedCopy.getContents().get(0);
		}
		return storedRoot();
	}

	/** @return the addresses outside the project it stored already when it was opened, which are part of its saved state */
	Set<URI> storedLinks() {
		return storedLinks;
	}

	/** The document's own root element, as the local copy holds it; null if another user deleted it. */
	private EObject storedRoot() {
		if (entryId != null && element(entryId) instanceof Element entry) {
			return entry.getContent();
		}
		return element(rootId);
	}

	private EObject element(String id) {
		return project.getModelElement(ESModelElementIdFactory.fromString(id));
	}

	private void locate(EObject root) {
		rootId = project.getModelElementId(root).getId();
		entryId = root.eContainer() instanceof Element entry ? project.getModelElementId(entry).getId() : null;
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
	void showUpgraded(XmiUpgrading.Upgrade upgrade, Monitor monitor) throws EDocumentException {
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
		return open && !readOnly && (shared.isSaveNeeded(this) || stack().isSaveNeeded());
	}

	@Override
	public boolean isReadOnly() {
		return readOnly;
	}

	/**
	 * The Pending commit overlay (04-icons.md): true while Commit has something to send: this document's changes, saved
	 * or not, or the saved changes of other documents in the project ({@link #getPendingDocuments}). Answers without asking the server.
	 */
	@Override
	public boolean isCommitNeeded() {
		return open && shared.isCommitNeeded(this);
	}

	/**
	 * The Out of date overlay (04-icons.md): true once the server has a version the local
	 * copy isn't based on, or the server refused a Commit for it (EDOC-703), until Update, Sync or Commit succeeds
	 * (02-engines.md, EMFStore engine, Change notification). Answers without asking the server.
	 */
	@Override
	public boolean isOutOfDate() {
		return open && shared.isOutOfDate();
	}

	/**
	 * The Conflict overlay (04-icons.md): true from an Update or Sync that failed with EDOC-702 until another Commit,
	 * Update or Sync succeeds, and while there are duplicates to decide (SH-10).
	 */
	@Override
	public boolean hasConflicts() {
		return open && (!shared.conflicts().isEmpty() || !readOnly && !shared.keyConflicts().isEmpty());
	}

	/** DIR-04: the documents of the project, open or not, with changes that Commit would send, this one's unsaved too. */
	@Override
	public List<URI> getPendingDocuments() {
		return open && upgradedCopy == null ? shared.getPendingDocuments(this) : List.of();
	}

	/**
	 * Whether the server holds the document's project: false for a document New made without sharing until
	 * {@link #share}. Answers without asking the server.
	 */
	@Override
	public boolean isShared() {
		return project.isShared();
	}

	/** @return true: every EMFStore document works on a copy in the local workspace (OFF-01) */
	@Override
	public boolean hasLocalCopy() {
		return true;
	}

	@Override
	public EDocumentAttachments getAttachments() {
		return attachments;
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
	 * History (ON-06, OFF-05): the server's versions of the project, up to the one the local copy is based on. Null
	 * for a closed document, for a document never shared, whose project the server doesn't hold yet, and for a
	 * read-only document showing an upgraded copy (SPI-05), whose elements aren't the project's.
	 */
	@Override
	public EDocumentHistory getHistory() {
		return open && upgradedCopy == null && project.isShared() ? history : null;
	}

	/**
	 * Save (SPI-03): writes the local copy and the operations it holds that the server hasn't received; commits
	 * nothing, so it works without the server. Attachment content the model uses is handed to EMFStore first (SH-05).
	 * Other documents open in the project keep their unsaved changes. If this one links to something another added and
	 * hasn't saved, that document has to be saved too, after asking (EDOC-407, DIR-04).
	 *
	 * @throws EDocumentException EDOC-402 if the document was opened read-only; EDOC-404 if some attachment content
	 *                            isn't at hand, with nothing saved; EDOC-401 if the copy could not be written
	 */
	@Override
	public void save(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		store(options, false).forEach(document -> document.fire(EDocumentListener::saved));
	}

	/** Saves this document, and others of the project after asking ({@link EmfStoreProject#saveWith}). */
	private Set<EmfStoreDocument> store(Map<String, ?> options, boolean all) throws EDocumentException {
		prepare(options);
		return shared.saveWith(List.of(this), all, getURI(), asking(options));
	}

	/** An action's own options if they have a warning handler, or those of New or Open. */
	private Map<String, ?> asking(Map<String, ?> options) {
		return options != null && options.get(OPTION_WARNING_HANDLER) != null ? options : this.options;
	}

	/** Before the document is saved: settles its links (DIR-05) and hands EMFStore its attachments' content. */
	void prepare(Map<String, ?> options) throws EDocumentException {
		if (storedRoot() == null) {
			throw engine.diagnostic(EDocumentError.NOT_FOUND, getURI()).toException(); // another user deleted it
		}
		settleLinks(options);
		attachments.store(getRoot());
	}

	/**
	 * Save As... (SPI-03): stores a copy of the model with its unsaved and uncommitted changes, and the document then
	 * shows the copy; the original keeps its last save. {@code newUri} is a document in this project, or in another on
	 * the same server, which the next Commit sends; or {@code emfstore://<host>[:port]/new/<project>[/<path>]} for a new
	 * project, which is shared unless sharing on New is off.
	 *
	 * @throws EDocumentException EDOC-102 if {@code newUri} doesn't name a document on this document's server
	 *                            (another server's is Save On...); EDOC-407 if another document's unsaved changes need
	 *                            the ones this would discard, and the user doesn't agree; otherwise as New
	 */
	@Override
	public void saveAs(URI newUri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		EmfStoreAddress target = EmfStoreAddress.parse(newUri);
		if (target != null && target.equals(address)) {
			save(options, monitor);
			return;
		}
		if (target == null || !target.serverName().equalsIgnoreCase(address.serverName())) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, newUri).value("engine", engine.getName())
					.toException();
		}
		List<EmfStoreDocument> discarded = discarding(options);
		Map<String, Object> own = new HashMap<>(options == null ? this.options : options);
		own.put(EDocumentAttachments.OPTION_CONTENT_SOURCE, attachments);
		own.put(EDocumentLinks.OPTION_ORIGINAL, this);
		EmfStoreDocument copy = engine.store(target, getRoot(), own, monitor);
		adopt(copy, discarded);
		listeners.fire(l -> l.saved(this));
	}

	/**
	 * Takes over {@code copy}'s place, after discarding this document's unsaved changes: the editors keep the same
	 * document object, now showing the copy.
	 */
	private void adopt(EmfStoreDocument copy, List<EmfStoreDocument> discarded) {
		URI from = getURI();
		if (!readOnly) {
			shared.discard(discarded);
		}
		upgrade = null;
		upgradedCopy = null;
		readOnly = false;
		past = false;
		EmfStoreProject old = shared;
		shared = copy.shared;
		project = copy.project;
		rootId = copy.rootId;
		entryId = copy.entryId;
		address = copy.address;
		shared.add(this);
		copy.handOver();
		old.remove(this);
		stack().flush();
		attachments.setSource(copy.attachments);
		keys.share(shared.keptKeys());
		keys.report(rootView);
		engine.moved(from, this);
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
	 * never commits. If saving fails, the document stays open with its changes. DISCARD asks first if another document
	 * has unsaved changes that need the ones discarded, such as a link to an element added here (EDOC-407).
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
			shared.discard(discarding(options));
		}
		dispose();
		engine.closed(this);
		listeners.fire(l -> l.closed(this));
	}

	/**
	 * Share (OFF-01): publishes a project that exists only in the local workspace to its server, with every document in
	 * it, and keeps the local copy. The documents' URIs then name the project by the global ID the server gave it. Does
	 * nothing for a project that is already shared.
	 *
	 * @throws EDocumentException EDOC-402 if read-only; EDOC-407 if other documents have unsaved changes and the user
	 *                            doesn't agree to save them; EDOC-501, EDOC-502, EDOC-601 or EDOC-603 if the server
	 *                            can't be used; EDOC-401 otherwise. The project stays local, with its changes, in
	 *                            every case.
	 */
	@Override
	public void share(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		if (project.isShared()) {
			return;
		}
		store(options, true);
		shared.share(this, options, monitor);
	}

	/**
	 * Commit (OFF-01): saves the document, then sends the saved changes of every document in the project
	 * ({@link #getPendingDocuments}) to the server as a new version, with the comment
	 * {@link EDocument#OPTION_COMMIT_COMMENT} gives. Unsaved changes of other open documents aren't sent.
	 *
	 * @throws EDocumentException EDOC-402 if read-only; EDOC-703 if the server has newer versions, so the user runs
	 *                            Update first; EDOC-708 if the changes make a duplicate key the policy doesn't let
	 *                            through (SH-10), with nothing sent; EDOC-706 if the document was never shared;
	 *                            EDOC-501, EDOC-502, EDOC-503, EDOC-601 or EDOC-603; EDOC-401 otherwise; and as
	 *                            {@link #save}. The changes stay pending in every case.
	 */
	@Override
	public void commit(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		checkShared();
		store(options, false);
		shared.checkKeys(this);
		shared.commit(this, options, monitor);
	}

	/**
	 * Update (OFF-01): brings the server's newer versions into every document of the project and saves the local copy.
	 * Listeners of each open one hear {@code updating} before the first change is applied and {@code updated} after the
	 * last (SPI-11). A conflict with pending changes leaves the copy untouched and fails with EDOC-702. When the merge
	 * leaves duplicate keys to decide (SH-10), it fails with EDOC-702 too, with the newer versions already in the
	 * document. If other open documents have unsaved changes, they are saved first, after asking (EDOC-407), since a
	 * merge can't keep them apart. A document showing a past version (ON-06) stays at it: Update does nothing.
	 *
	 * @throws EDocumentException EDOC-702 on conflicts; EDOC-407 if other documents have unsaved changes and the user
	 *                            doesn't agree to save them; EDOC-706 if the document was never shared; EDOC-501,
	 *                            EDOC-502, EDOC-503, EDOC-601 or EDOC-603; EDOC-301 otherwise
	 */
	@Override
	public void update(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		if (past) {
			return; // a document showing a past version stays at it (ON-06)
		}
		checkShared();
		saveOthers(options);
		shared.update(this, options, monitor);
	}

	/** Before a merge, which leaves no change unsaved: saves the other documents of the project, after asking. */
	private void saveOthers(Map<String, ?> options) throws EDocumentException {
		List<EmfStoreDocument> others = shared.othersUnsaved(List.of(this));
		if (others.isEmpty()) {
			return;
		}
		shared.confirm(others, "saved", getURI(), asking(options));
		Set<EmfStoreDocument> saving = new LinkedHashSet<>(others);
		for (EmfStoreDocument other : others) {
			other.prepare(options);
		}
		if (shared.neededToSave(saving).contains(this)) {
			saving.add(this); // Update would save it in any case
			prepare(options);
		}
		shared.save(saving, getURI());
		saving.forEach(document -> document.fire(EDocumentListener::saved));
	}

	/**
	 * Sync (OFF-01): Update, then Commit, while the server holds the project for this user, so no other user's commit
	 * comes in between. While another user holds it, Sync waits in line until {@link EDocument#OPTION_SYNC_TIMEOUT}, or
	 * until {@code monitor} is canceled, which it asks in the calling thread. Listeners hear {@code updated} once, when
	 * Sync ends. If other open documents have unsaved changes, they are saved first, after asking (EDOC-407), and so are
	 * sent too.
	 *
	 * @throws EDocumentException EDOC-702 on conflicts, with nothing committed; EDOC-708 if the changes make a
	 *                            duplicate key the policy doesn't let through before anything is merged, and EDOC-702 if
	 *                            only the merge does (SH-10); EDOC-707 if another user still holds the project when the
	 *                            wait ends; EDOC-407 as {@link #update}; otherwise as {@link #commit}
	 */
	@Override
	public void sync(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkWritable();
		checkShared();
		store(options, true);
		shared.checkKeys(this);
		shared.sync(this, options, monitor);
	}

	Duration syncTimeout(Map<String, ?> options) {
		Object timeout = options == null ? null : options.get(OPTION_SYNC_TIMEOUT);
		if (timeout == null) {
			timeout = this.options.get(OPTION_SYNC_TIMEOUT);
		}
		return timeout instanceof Duration duration ? duration : DEFAULT_SYNC_TIMEOUT;
	}

	/**
	 * Element state (SH-08), from the operations the server hasn't received, saved or not: an element a pending
	 * operation created is {@code NEW}, one a pending operation changed is {@code CHANGED}, and the rest are
	 * {@code CLEAN}. Never {@code NOT_LOADED}, because the whole project is loaded.
	 *
	 * @return the state, or null if the document is closed or {@code object} is not in it
	 */
	@Override
	public EDocumentObjectState getObjectState(EObject object) {
		if (!open || object == null) {
			return null;
		}
		if (upgradedCopy != null) {
			return object.eResource() == upgradedCopy ? EDocumentObjectState.CLEAN : null;
		}
		return holds(object) ? shared.getObjectState(object) : null;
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

	/** Marks the document as showing a past version (ON-06): read-only, and Update leaves it where it is. */
	void showPast() {
		past = true;
		readOnly = true;
	}

	boolean isPast() {
		return past;
	}

	/** @return whether the document is open and holds {@code element} */
	boolean holds(EObject element) {
		EObject root = open && element != null ? storedRoot() : null;
		return root != null && EcoreUtil.isAncestor(root, element);
	}

	ESLocalProject project() {
		return project;
	}

	EmfStoreAttachments attachments() {
		return attachments;
	}

	EmfStoreKeys keys() {
		return keys;
	}

	boolean ownsAdapterFactory() {
		return ownsAdapterFactory;
	}

	/** Tells listeners. */
	void fire(BiConsumer<EDocumentListener, EDocument> event) {
		listeners.fire(listener -> event.accept(listener, this));
	}

	/** The document's changes are written. */
	void isSaved() {
		stack().saveIsDone();
	}

	/** The document's unsaved changes are undone. */
	void isDiscarded() {
		attachments.forgetPending();
		stack().flush();
	}

	/** Undo can't go back past this: the commands before may hold elements that aren't in the project any more. */
	void forgetHistory() {
		stack().flush();
	}

	/** @return whether the last merge deleted the document, once */
	boolean becameDeleted() {
		boolean gone = storedRoot() == null;
		boolean became = gone && !deleted;
		deleted = gone;
		return became;
	}

	/** Takes the address the project's folders give the document now; @return whether it is another */
	boolean relocate(EmfStoreFolders folders) {
		EObject root = storedRoot();
		EmfStoreFolders.Item item = past || root == null ? null : folders.documentOf(root);
		if (item == null) {
			return false;
		}
		locate(root);
		EmfStoreAddress now = shared.address().at(item.path());
		if (now.equals(address)) {
			return false;
		}
		URI from = getURI();
		address = now;
		engine.moved(from, this);
		return true;
	}

	/** After an Update: upgrades the server's newer state again, if the document shows an upgraded copy (SPI-05). */
	void upgradeAgain(Monitor monitor) throws EDocumentException {
		if (upgrade != null && storedRoot() != null) {
			showUpgraded(upgrade, monitor);
		}
	}

	EmfStoreAddress address() {
		return address;
	}

	String projectName() {
		String name = project.getProjectName();
		return name != null ? name : address.id();
	}

	/** Releases the document without changing the local copy. */
	void dispose() {
		if (!open) {
			return;
		}
		handOver();
	}

	/** Releases everything but the project; also when another document takes this one's place (Save As...). */
	private void handOver() {
		open = false;
		shared.remove(this);
		if (upgradedCopy != null) {
			upgradedCopy.eAdapters().remove(domainProvider);
		}
		if (ownsAdapterFactory && adapterFactory instanceof ComposedAdapterFactory composed) {
			composed.dispose();
		}
	}

	// --- Internals ---

	/**
	 * Asks about links to documents outside the project (DIR-05), and adds copies of them to it or takes the links out,
	 * in a step that Undo takes back.
	 *
	 * @throws EDocumentException EDOC-804 if the user doesn't agree; EDOC-404 if the content of an added document's
	 *                            attachment isn't at hand. Nothing is changed then
	 */
	private void settleLinks(Map<String, ?> options) throws EDocumentException {
		EObject root = getRoot();
		Map<String, Object> own = new HashMap<>(options == null ? Map.of() : options);
		own.remove(EDocumentLinks.OPTION_ORIGINAL); // set when Save On... shares what it has just stored
		List<EObject> elements = new ArrayList<>();
		EcoreUtil.<EObject>getAllContents(Set.of(root)).forEachRemaining(elements::add);
		EDocumentLinks.Redirection links = new EDocumentLinks(engine.getEngines(),
				new EmfStoreLinks(engine, project, address, storedLinks), root, own)
				.redirect(elements, engine.diagnostic(EDocumentError.LINKED_DOCUMENTS, getURI()));
		if (links == null) {
			return;
		}
		if (!links.getAdded().isEmpty()) {
			engine.storeAttachments(project, getURI(), links.getAdded(), links.getContent());
			shared.change(this, () -> EmfStoreDocumentEngine.addAll(project, links.getAdded()), () -> { });
		}
		stack().execute(links.toCommand());
	}

	/** @return this document, and those whose unsaved changes can't stay without its own, once the user agrees */
	private List<EmfStoreDocument> discarding(Map<String, ?> options) throws EDocumentException {
		List<EmfStoreDocument> discarded = new ArrayList<>(shared.neededToDiscard(this));
		if (!discarded.isEmpty()) {
			shared.confirm(discarded, "discarded", getURI(), asking(options));
		}
		discarded.add(this);
		return discarded;
	}

	/** The resource of the project in EMFStore's workspace. */
	private Resource projectResource() {
		return shared.resource();
	}

	/** The resource the document shows: the upgraded copy's, or the project's. */
	private Resource shownResource() {
		return upgradedCopy != null ? upgradedCopy : projectResource();
	}

	String comment(Map<String, ?> options) {
		Object comment = options == null ? null : options.get(OPTION_COMMIT_COMMENT);
		if (comment == null) {
			comment = this.options.get(OPTION_COMMIT_COMMENT);
		}
		return comment instanceof String s && !s.isBlank() ? s : "Committed by Bindery";
	}

	/** The options to sign in with: an action's own if they have a credential provider, or those of New or Open. */
	Map<String, ?> signInOptions(Map<String, ?> options) {
		return EDocumentCredentialProvider.from(options) != null ? options : this.options;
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

	/**
	 * Conflicts (SH-09). Resolving runs Update again and decides each group of conflicting changes EMFStore found:
	 * theirs where an element of the group is resolved {@code KEEP_THEIRS} or deleted by another user, and mine, on top
	 * of theirs, for the rest (02-engines.md, EMFStore engine, Conflict resolution).
	 */
	private final class Conflicts implements EDocumentConflicts {

		@Override
		public List<EDocumentConflict> getConflicts() {
			List<EmfStoreConflicts.Found> found = shared.conflicts();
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
			List<EmfStoreConflicts.Found> found = shared.conflicts();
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
			saveOthers(options);
			shared.resolve(EmfStoreDocument.this, theirs, monitor);
		}

		private List<EmfStoreKeys.Found> keysToDecide() {
			return open && !readOnly ? shared.keyConflicts() : List.of();
		}

		@Override
		public List<EDocumentKeyConflict> getKeyConflicts() {
			return keysToDecide().stream().map(EmfStoreKeys.Found::conflict).toList();
		}

		@Override
		public List<EDocumentKeyConflict.Difference> getKeyDifferences(EDocumentKeyConflict conflict) {
			return keysToDecide().stream().filter(found -> found.conflict().equals(conflict)).findFirst()
					.map(EmfStoreKeys.Found::differences).orElse(List.of());
		}

		@Override
		public void resolveKeys(Map<EDocumentKeyConflict, EDocumentKeyConflict.Resolution> choices,
				Map<EDocumentKeyConflict, ? extends Map<EDocumentKeyConflict.Difference, EObject>> values) {
			Map<EmfStoreKeys.Found, EDocumentKeyConflict.Resolution> chosen = new LinkedHashMap<>();
			for (EmfStoreKeys.Found found : keysToDecide()) {
				EDocumentKeyConflict.Resolution choice = choices.get(found.conflict());
				if (choice != null) {
					chosen.put(found, choice);
				}
			}
			Resource resource = projectResource();
			List<Runnable> changes = new ArrayList<>();
			for (Map.Entry<EmfStoreKeys.Found, EDocumentKeyConflict.Resolution> each : chosen.entrySet()) {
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
					List<EObject> left = dropped.stream().filter(project::contains).toList();
					if (project.contains(kept)) {
						each.getKey().settle(each.getValue(), kept, left, decided, project.getModelElements());
					}
				});
			}
			if (!changes.isEmpty()) {
				stack().execute(new ChangeCommand(resource) {
					@Override
					protected void doExecute() {
						changes.forEach(Runnable::run);
					}
				});
			}
			chosen.forEach((found, choice) -> {
				if (choice == EDocumentKeyConflict.Resolution.KEEP_ALL) {
					keys.keep(found, project);
				}
			});
			shared.lookForKeyConflictsAgain();
		}
	}

	/**
	 * History (ON-06, OFF-05), from the server's versions of the project (02-engines.md, EMFStore engine, History).
	 * Each version that changed the document is a commit: from the version the local copy is based on back to the one
	 * that added the document. A commit's ID is its version number.
	 */
	private final class History implements EDocumentHistory {

		@Override
		public List<EDocumentCommit> getCommits(Monitor monitor) throws EDocumentException {
			List<EDocumentCommit> result = new ArrayList<>();
			// Without folders, every version changed the one document, and EMFStore needn't send the changes.
			EmfStoreVersions versions = entryId == null ? null : new EmfStoreVersions(project, storedRoot());
			for (ESHistoryInfo info : infos(versions != null, monitor)) {
				if (versions == null || versions.changed(info)) {
					result.add(commit(info));
				}
			}
			return result;
		}

		/**
		 * The versions whose operations created {@code element} or changed one of its features. The first version
		 * holds the project as it was shared, with no operations, so it added each element no later version created.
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
			ESHistoryInfo first = null;
			for (ESHistoryInfo info : infos(true, monitor)) {
				if (isFirst(info)) {
					first = info;
					continue;
				}
				Set<String> added = new HashSet<>();
				Set<String> changed = new LinkedHashSet<>();
				collect(info, added, changed);
				created |= added.contains(id);
				if (added.contains(id) || changed.contains(id)) {
					result.add(commit(info));
				}
			}
			if (!created && first != null) {
				result.add(commit(first));
			}
			return result;
		}

		@Override
		public List<EObject> getChanged(EDocumentCommit commit, Monitor monitor) throws EDocumentException {
			checkOpen();
			int number = number(commit);
			Set<String> ids = new LinkedHashSet<>();
			if (number == 0) {
				// The project as it was shared: every element now in the document that no later version created.
				Set<String> later = new HashSet<>();
				for (ESHistoryInfo info : infos(true, monitor)) {
					if (!isFirst(info)) {
						collect(info, later, new HashSet<>());
					}
				}
				for (var contents = EcoreUtil.<EObject>getAllContents(List.of(storedRoot()), false); contents
						.hasNext();) {
					EObject element = contents.next();
					ESModelElementId id = project.getModelElementId(element);
					if (id != null && !later.contains(id.getId())
							&& getObjectState(element) != EDocumentObjectState.NEW) {
						ids.add(id.getId());
					}
				}
			} else {
				ESPrimaryVersionSpec version = version(number);
				for (ESHistoryInfo info : query(version, 0, true, monitor)) {
					if (info.getPrimarySpec().getIdentifier() == number) {
						collect(info, ids, ids);
					}
				}
			}
			List<EObject> result = new ArrayList<>();
			for (String id : ids) {
				EObject element = element(EmfStoreDocument.this, id);
				if (holds(element)) {
					result.add(element);
				}
			}
			return result;
		}

		/**
		 * Fetches the version's state from the server into a project outside the client workspace, and opens it
		 * read-only; Open of the same URI still returns this document.
		 */
		@Override
		public EDocument open(EDocumentCommit commit, Map<String, ?> options, Monitor monitor)
				throws EDocumentException {
			checkOpen();
			ESPrimaryVersionSpec version = version(number(commit));
			Map<String, Object> pastOptions = new HashMap<>(options == null ? Map.of() : options);
			pastOptions.put(OPTION_READ_ONLY, Boolean.TRUE);
			return engine.openPast(address, version, rootId, entryId, pastOptions, monitor);
		}

		/** Elements keep their EMFStore model element ID in every version of the project. */
		@Override
		public EObject getCounterpart(EObject element, EDocument other) {
			if (!(other instanceof EmfStoreDocument document) || !document.open || element == null
					|| document.upgradedCopy != null || !sameProject(document)) {
				return null;
			}
			if (document.holds(element)) {
				return element;
			}
			EmfStoreDocument owner = holds(element) ? EmfStoreDocument.this : engine.documentOf(element);
			if (owner == null || owner.upgradedCopy != null || !sameProject(owner)) {
				return null;
			}
			ESModelElementId id = owner.project.getModelElementId(element);
			return id == null ? null : element(document, id.getId());
		}

		/** @return whether {@code document} shows a version of this document's project */
		private boolean sameProject(EmfStoreDocument document) {
			return document.project.isShared() && project.isShared() && document.project.getGlobalProjectId().getId()
					.equals(project.getGlobalProjectId().getId());
		}

		/** @return the ID of {@code element}, if it is in the document and some commit holds it; else null */
		private String committedId(EObject element) {
			if (!holds(element) || getObjectState(element) == EDocumentObjectState.NEW) {
				return null;
			}
			ESModelElementId id = project.getModelElementId(element);
			return id == null ? null : id.getId();
		}

		/** @return the element of {@code document} with the model element ID {@code id}, or null if it has none */
		private EObject element(EmfStoreDocument document, String id) {
			return document.element(id);
		}

		/** @return the versions from the one the local copy is based on back to the first, newest first */
		private List<ESHistoryInfo> infos(boolean withChanges, Monitor monitor) throws EDocumentException {
			checkOpen();
			ESPrimaryVersionSpec base = project.getBaseVersion();
			return query(base, base.getIdentifier(), withChanges, monitor);
		}

		/** @return {@code version} and up to {@code older} versions before it, newest first */
		private List<ESHistoryInfo> query(ESPrimaryVersionSpec version, int older, boolean withChanges,
				Monitor monitor) throws EDocumentException {
			shared.connect(EmfStoreDocument.this, null);
			List<ESHistoryInfo> found;
			try {
				found = shared.onServer(() -> project.getHistoryInfos(
						ESHistoryQuery.FACTORY.rangeQuery(version, 0, older, false, false, false, withChanges),
						EmfStoreDocumentEngine.progress(monitor)));
			} catch (ESException | RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
			}
			List<ESHistoryInfo> infos = new ArrayList<>(found);
			infos.sort((a, b) -> Integer.compare(b.getPrimarySpec().getIdentifier(),
					a.getPrimarySpec().getIdentifier()));
			return infos;
		}

		private boolean isFirst(ESHistoryInfo info) {
			return info.getPrimarySpec().getIdentifier() == 0;
		}

		/** Adds the IDs of the elements the version's operations create to {@code added}, of those they change to {@code changed}. */
		private void collect(ESHistoryInfo info, Set<String> added, Set<String> changed) {
			if (info.getChangePackage() == null) {
				return;
			}
			ESCloseableIterable<ESOperation> operations = info.getChangePackage().operations();
			try {
				for (ESOperation operation : operations.iterable()) {
					for (ESElementChange change : operation.getElementChanges()) {
						if (change.getKind() == Kind.CREATED) {
							added.add(change.getElementId().getId());
						} else if (change.getKind() == Kind.CHANGED) {
							changed.add(change.getElementId().getId());
						}
					}
				}
			} finally {
				operations.close();
			}
		}

		/** The commit for a version: the server's time, or the client's if the server recorded none. */
		private EDocumentCommit commit(ESHistoryInfo info) {
			ESLogMessage log = info.getLogMessage();
			Date date = log == null ? null : log.getDate() != null ? log.getDate() : log.getClientDate();
			return new EDocumentCommit(String.valueOf(info.getPrimarySpec().getIdentifier()),
					date == null ? Instant.EPOCH : date.toInstant(), log == null ? "" : log.getAuthor(),
					log == null ? "" : log.getMessage());
		}

		/** @throws IllegalArgumentException if {@code commit} isn't one of this document's */
		private int number(EDocumentCommit commit) {
			try {
				int number = Integer.parseInt(commit.id());
				if (number >= 0 && number <= project.getBaseVersion().getIdentifier()) {
					return number;
				}
			} catch (NumberFormatException e) {
				// below
			}
			throw new IllegalArgumentException("Not a commit of " + getURI() + ": " + commit.id());
		}

		private ESPrimaryVersionSpec version(int number) {
			return ESVersionSpec.FACTORY.createPRIMARY(project.getBaseVersion().getBranch(), number);
		}
	}

	/** The document's own adapter factory, which tells EMF the domain to edit with when several documents are open. */
	private final class OwnAdapterFactory extends ComposedAdapterFactory implements IEditingDomainProvider {

		OwnAdapterFactory() {
			super(ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
		}

		@Override
		public EditingDomain getEditingDomain() {
			return editingDomain;
		}
	}

	/** The document's root resource: its contents are the document's root element, which it doesn't contain. */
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
