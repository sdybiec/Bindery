/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;

import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.command.CommandStack;
import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.URIConverter;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.PackageNotFoundException;
import org.eclipse.emf.ecore.xmi.XMIException;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.domain.IEditingDomainProvider;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.provider.IDisposable;
import org.eclipse.emf.edit.provider.IItemLabelProvider;

import com.humanfactor.emf.bindery.core.AdapterFactoryProvider;
import com.humanfactor.emf.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentListeners;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentCommandStack;
import com.humanfactor.emf.bindery.core.EDocumentStackOperation;
import com.humanfactor.emf.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentUnloading;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;
import com.humanfactor.emf.partitioning.concurrency.ConflictException;
import com.humanfactor.emf.partitioning.core.DefaultPartitionManager;
import com.humanfactor.emf.partitioning.core.PartitionReadException;
import com.humanfactor.emf.partitioning.core.PartitionManager;
import com.humanfactor.emf.partitioning.core.StaleObjectException;
import com.humanfactor.emf.partitioning.edit.EvictionRefresher;
import com.humanfactor.emf.partitioning.edit.ShownPartitions;
import com.humanfactor.emf.partitioning.edit.TesseraEditingDomain;
import com.humanfactor.emf.partitioning.eviction.DefaultEvictionManager;
import com.humanfactor.emf.partitioning.eviction.DirtyPolicy;
import com.humanfactor.emf.upgrade.MigrationCancelledException;
import com.humanfactor.emf.upgrade.ModelEvolutionException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * A document stored by the {@link XmiDocumentEngine}: a root XMI resource (SPI-04) and any resources
 * it references, loaded into one editing domain (SPI-06).
 * <p>
 * A document whose content type has partition boundaries (FS-03) lives in a {@link TesseraModel}: its
 * editing domain uses the Tessera manager's resource set and runs commands in Tessera operations. It is
 * partitioned when New or Save As... wrote it, or Open read a descriptor; one opened from a plain XMI
 * file stays one file until Save As....
 */
final class XmiDocument implements EDocument, EDocumentUnloading {

	private static final Map<String, Object> SAVE_OPTIONS = Map.of(
			Resource.OPTION_SAVE_ONLY_IF_CHANGED, Resource.OPTION_SAVE_ONLY_IF_CHANGED_MEMORY_BUFFER,
			Resource.OPTION_LINE_DELIMITER, Resource.OPTION_LINE_DELIMITER_UNSPECIFIED);

	private final XmiDocumentEngine engine;
	/** The document's Tessera model if its content type has partition boundaries (FS-03), else {@code null}. */
	private final TesseraModel model;
	/** The options New or Open was given; Open asks their warning handler about EDOC-303. */
	private final Map<String, ?> options;
	private final AdapterFactory adapterFactory;
	private final boolean ownsAdapterFactory;
	private final AdapterFactoryEditingDomain editingDomain;
	/** Upgrades files with Cambium as they load (SPI-05), or {@code null} if no upgrader is known. */
	private final UpgradingURIHandler upgrader;
	/** What the views show, unloaded last; {@code null} without an eviction budget (FS-03, Eviction). */
	private final ShownPartitions shown;
	/** The partitions of what the views select, kept loaded until the selection changes (Editors). */
	private DefaultEvictionManager.Hold selectionHold;
	/**
	 * A partitioned document Open upgraded (SPI-05): the folder its old partitions are in and the upgrade.
	 * The first Save partitions it again; {@code null} otherwise.
	 */
	private PendingUpgrade pendingUpgrade;
	/** Whether the document is read-only ({@link EDocument#OPTION_READ_ONLY}) until Save As.... */
	private boolean readOnly;
	/** Open upgraded the document and no save has written it at the new version yet (SPI-05). */
	private boolean upgradeNeeded;
	/** The document's attachment content (FS-04). */
	private final XmiAttachments attachments;
	/** Whether the save in progress writes attachment values in the {@code data:} form (FS-04, Export). */
	private boolean inlineAttachments;
	/**
	 * Partitions that loaded with attachment values in the {@code data:} form: the next Save writes them, so
	 * their values become references (FS-04, Text form).
	 */
	private final Set<Resource> inlineResources = new HashSet<>();

	/**
	 * @param outOfCore whether Cambium's out-of-core driver already upgraded the partitions in the upgrade
	 *                  folder, which the first Save then only saves; otherwise it partitions the model there
	 */
	private record PendingUpgrade(URI oldFolder, XmiUpgrading.Upgrade upgrade, boolean outOfCore) {
	}
	/** When each file was last read or written by this document, to detect changes on disk (EDOC-403). */
	private final Map<URI, Long> timeStamps = new HashMap<>();
	private URI uri;
	private Resource rootResource;
	private boolean open;
	private final EDocumentListeners<EDocumentListener> listeners = new EDocumentListeners<>();

	XmiDocument(XmiDocumentEngine engine, URI uri, Map<String, ?> options, TesseraModel model,
			XmiUpgrading upgrading) {
		this.engine = engine;
		this.model = model;
		this.uri = uri;
		this.options = options == null ? Map.of() : options;
		this.readOnly = XmiDocumentEngine.readOnlyOption(options);
		this.attachments = new XmiAttachments(this, engine);
		Object provider = options == null ? null : options.get(OPTION_ADAPTER_FACTORY_PROVIDER);
		if (provider instanceof AdapterFactoryProvider p) {
			this.adapterFactory = p.getAdapterFactory();
			this.ownsAdapterFactory = false;
		} else {
			this.adapterFactory = new ComposedAdapterFactory(ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
			this.ownsAdapterFactory = true;
		}
		this.upgrader = upgrading == null || upgrading.isEmpty() ? null
				: new UpgradingURIHandler(upgrading, () -> this.uri);
		ResourceSet resourceSet = model == null ? null : model.resourceSet();
		Object factory = options == null ? null : options.get(OPTION_EDITING_DOMAIN_FACTORY);
		EDocumentStackOperation stackOperation = model == null ? EDocumentStackOperation.NONE
				: partitionOperation(model.manager());
		EDocumentCommandStack supplied = factory instanceof EDocumentEditingDomainFactory f
				? f.createCommandStack(stackOperation)
				: null;
		int budget = model == null ? 0 : XmiDocumentEngine.evictionBudgetOption(options);
		if (budget > 0) {
			// Only Save writes: a partition with unsaved changes stays until Save (FS-03, Eviction).
			DefaultEvictionManager eviction = new DefaultEvictionManager();
			eviction.setResidentBudget(budget);
			eviction.setDirtyPolicy(DirtyPolicy.REFUSE_DIRTY);
			// What the views show goes last (Editors).
			shown = new ShownPartitions(model.manager());
			eviction.setAdvisor(shown);
			model.manager().installEviction(eviction);
		} else {
			shown = null;
		}
		EDocumentCommandStack commandStack = supplied != null ? supplied
				: budget > 0
						? new XmiHoldingCommandStack(model.manager(),
								XmiDocumentEngine.undoPartitionsOption(options, budget), stackOperation,
								this::commandFailure)
						: new BasicEDocumentCommandStack(stackOperation);
		if (factory instanceof EDocumentEditingDomainFactory f) {
			this.editingDomain = f.createEditingDomain(
					new EDocumentEditingDomainFactory.Parts(adapterFactory, commandStack, resourceSet, this::isReadOnlyHere));
			if (editingDomain == null || editingDomain.getCommandStack() != commandStack
					|| resourceSet != null && editingDomain.getResourceSet() != resourceSet) {
				throw new IllegalStateException(
						"The editing domain factory must use the document's command stack and resource set (SPI-06)");
			}
		} else if (resourceSet == null) {
			this.editingDomain = new Domain(adapterFactory, commandStack);
		} else {
			// Commands act on live objects, should their partitions have been unloaded (FS-03, Eviction).
			this.editingDomain = new PartitionedDomain(adapterFactory, commandStack, model.manager());
		}
		if (resourceSet != null && EcoreUtil.getExistingAdapter(resourceSet, IEditingDomainProvider.class) == null) {
			// The Properties view finds the editing domain from the element's resource set, and changes the element
			// directly if it finds none: no undo, no Unsaved marker (SPI-06).
			resourceSet.eAdapters().add(new AdapterFactoryEditingDomain.EditingDomainProvider(editingDomain));
		}
		if (model != null) {
			// Partitions load as they are navigated to: note when each was read, for EDOC-403.
			model.resourceSet().eAdapters().add(new LoadRecorder());
		}
		if (upgrader != null) {
			upgrader.install(editingDomain.getResourceSet().getURIConverter());
		}
	}

	/**
	 * A partitioned document's stack runs each Execute, Undo and Redo in one Tessera operation, so Tessera
	 * maintains the partitions when it ends (FS-03). A partition that cannot be read while a command runs
	 * leaves an unresolved proxy, which Tessera reports as a {@code PartitionReadException} when the operation
	 * ends; it propagates from the stack's Execute, Undo or Redo.
	 */
	private static EDocumentStackOperation partitionOperation(DefaultPartitionManager manager) {
		return action -> {
			try (DefaultEvictionManager.Operation operation = manager.operation()) {
				action.run();
			}
		};
	}

	// --- New and Open (called by the engine) ---

	void create(EObject root, Monitor monitor) throws EDocumentException {
		readOnly = false; // an Open option only
		if (options.get(EDocumentAttachments.OPTION_CONTENT_SOURCE) instanceof EDocumentAttachments source) {
			// Save On... (SPI-09): the content of the model's attachments comes from the original (FS-04).
			try {
				attachments.hold(XmiAttachments.valuesIn(root), source, uri);
			} catch (EDocumentException e) {
				attachments.dispose();
				throw e;
			}
		}
		if (model != null) {
			createPartitioned(root, monitor);
			return;
		}
		rootResource = newResource(uri);
		rootResource.getContents().add(root);
		open = true;
		inlineAttachments = XmiDocumentEngine.inlineAttachmentsOption(options);
		try {
			saveResources(monitor);
		} catch (EDocumentException e) {
			unload();
			throw e;
		} finally {
			inlineAttachments = false;
		}
	}

	/** New, partitioned (FS-03): fragments the model into the partition folder, then writes the descriptor. */
	private void createPartitioned(EObject root, Monitor monitor) throws EDocumentException {
		try {
			attachments.beginStore();
			attachments.store(XmiAttachments.valuesIn(root), uri);
		} catch (EDocumentException e) {
			unload();
			throw e;
		}
		monitor.beginTask("Saving " + getDisplayName(), 1);
		try {
			engine.deleteFolder(model.folder());
			Resource monolith = new XMIResourceImpl(model.folder().appendSegment("new.xmi"));
			model.resourceSet().getResources().add(monolith);
			monolith.getContents().add(root);
			model.partition(monolith);
			rootResource = model.root().resource();
			writeDescriptor(uri, model.folder());
		} catch (IOException | RuntimeException e) {
			EDocumentException failure = saveFailure(e);
			unload();
			throw failure;
		} finally {
			monitor.done();
		}
		recordLoadedTimeStamps();
		open = true;
	}

	/**
	 * Open, one XMI file.
	 *
	 * @param upgrade the Cambium upgrade the user agreed to (SPI-05, EDOC-202), or {@code null}; Cambium
	 *                reports its progress to {@code monitor}
	 */
	void load(XmiUpgrading.Upgrade upgrade, Monitor monitor) throws EDocumentException {
		if (!engine.exists(uri)) {
			throw engine.diagnostic(EDocumentError.NOT_FOUND, uri).toException();
		}
		monitor.beginTask("Opening " + getDisplayName(), 1);
		if (upgrader != null) {
			upgrader.agree(upgrade, monitor);
		}
		try {
			rootResource = newResource(uri);
			rootResource.load(null);
		} catch (IOException | RuntimeException e) {
			EDocumentException failure = loadFailure(e);
			unload();
			throw failure;
		} finally {
			if (upgrader != null) {
				upgrader.loaded();
			}
			monitor.done();
		}
		if (rootResource.getContents().isEmpty()) {
			unload();
			throw engine.diagnostic(EDocumentError.MISSING_ROOT, uri).toException();
		}
		// A model that may be partitioned later is still one file: resolving everything loads nothing more.
		int unresolved = resolveReferences();
		if (unresolved > 0) {
			try {
				EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.UNRESOLVED_REFERENCES, uri)
						.value("count", unresolved).build());
			} catch (EDocumentException cancelled) {
				unload();
				throw cancelled;
			}
		}
		recordLoadedTimeStamps();
		if (upgrade != null) {
			upgraded();
		}
		open = true;
	}

	/**
	 * Open, partitioned (FS-03): attaches the model whose root partition the descriptor names. The other
	 * partitions load as they are navigated to, so their references are not resolved here.
	 *
	 * @throws EDocumentException EDOC-304 if the root partition's file is missing; EDOC-201, EDOC-301 or
	 *                            EDOC-302 if it cannot be read
	 */
	void loadPartitioned(String rootPartition, Monitor monitor) throws EDocumentException {
		monitor.beginTask("Opening " + getDisplayName(), 1);
		try {
			model.attach(rootPartition);
		} catch (RuntimeException e) {
			EDocumentException failure = find(e, FileNotFoundException.class) != null
					|| find(e, NoSuchFileException.class) != null
							? engine.diagnostic(EDocumentError.MISSING_PARTITION, uri).value("partition", rootPartition)
									.cause(e).toException()
							: loadFailure(e);
			unload();
			throw failure;
		} finally {
			monitor.done();
		}
		if (model.root() == null || model.root().root() == null) {
			unload();
			throw engine.diagnostic(EDocumentError.MISSING_ROOT, uri).toException();
		}
		rootResource = model.root().resource();
		recordTimeStamp(uri);
		recordLoadedTimeStamps();
		open = true;
	}

	/**
	 * Open, partitioned, when the document needs a Cambium upgrade (SPI-05): loads every partition at the
	 * old version with {@code old}, a Tessera model over the old folder, and has Cambium upgrade the whole
	 * model in memory. The upgraded model is one resource in this document's model, whose folder is the
	 * upgrade folder; nothing is written until the first Save partitions it there
	 * ({@link #writeUpgrade}). Releasing {@code old} leaves the old folder as it was.
	 *
	 * @throws EDocumentException EDOC-304 if a partition is missing; EDOC-202 if the monitor cancelled the
	 *                            upgrade; EDOC-203 if Cambium failed; EDOC-201, EDOC-301 or EDOC-302 if
	 *                            the model cannot be read
	 */
	void loadPartitionedUpgrade(TesseraModel old, String rootPartition, XmiUpgrading.Upgrade upgrade,
			Monitor monitor) throws EDocumentException {
		monitor.beginTask("Opening " + getDisplayName(), 2);
		URI oldFolder = old.folder();
		// The whole model as one XMI stream, named as a sibling of the new folder, and upgraded under that name,
		// so its relative references to other documents still resolve after the upgrade.
		URI wholeUri = oldFolder.appendSegment("upgrade.xmi");
		byte[] whole;
		try {
			upgrade.registerSourcePackages(old.resourceSet().getPackageRegistry());
			old.attach(rootPartition);
			if (old.root() == null || old.root().root() == null) {
				throw engine.diagnostic(EDocumentError.MISSING_ROOT, uri).toException();
			}
			EObject oldRoot = old.root().root();
			try (DefaultEvictionManager.Operation operation = old.manager().operation()) {
				EcoreUtil.resolveAll(oldRoot);
			}
			Resource copy = new XMIResourceImpl(wholeUri);
			copy.getContents().add(EcoreUtil.copy(oldRoot));
			java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
			copy.save(out, null);
			whole = out.toByteArray();
		} catch (EDocumentException e) {
			old.release();
			unload();
			throw e;
		} catch (PartitionReadException e) {
			old.release();
			unload();
			throw engine.diagnostic(EDocumentError.MISSING_PARTITION, uri)
					.value("partition", old.partitionId(e.partitionUri())).cause(e).toException();
		} catch (ModelEvolutionException e) {
			old.release();
			unload();
			throw loadFailure(new UpgradingURIHandler.UpgradeFailedException(upgrade, uri, e));
		} catch (IOException | RuntimeException e) {
			EDocumentException failure = find(e, FileNotFoundException.class) != null
					|| find(e, NoSuchFileException.class) != null
							? engine.diagnostic(EDocumentError.MISSING_PARTITION, uri).value("partition", rootPartition)
									.cause(e).toException()
							: loadFailure(e);
			old.release();
			unload();
			throw failure;
		}
		old.release();
		monitor.worked(1);
		try {
			InputStream upgraded = upgrade.upgrader().upgradeModel(new java.io.ByteArrayInputStream(whole), wholeUri,
					upgrade.from(), upgrade.to(), monitor);
			rootResource = newResource(model.folder().appendSegment(wholeUri.lastSegment()));
			rootResource.load(upgraded, null);
		} catch (IOException | RuntimeException e) {
			EDocumentException failure = loadFailure(e);
			unload();
			throw failure;
		} catch (Exception e) {
			EDocumentException failure = loadFailure(new UpgradingURIHandler.UpgradeFailedException(upgrade, uri, e));
			unload();
			throw failure;
		} finally {
			monitor.done();
		}
		if (rootResource.getContents().isEmpty()) {
			unload();
			throw engine.diagnostic(EDocumentError.MISSING_ROOT, uri).toException();
		}
		pendingUpgrade = new PendingUpgrade(oldFolder, upgrade, false);
		upgraded();
		recordTimeStamp(uri);
		open = true;
	}

	/**
	 * Open, partitioned, when Cambium can upgrade the document one partition at a time (FS-03, SPI-05):
	 * copies the old folder to the upgrade folder, has Cambium's out-of-core driver upgrade the copy there,
	 * and attaches the upgraded root partition. The old folder and the descriptor are left as they are until
	 * the first Save ({@link #writeUpgrade}); Close without saving deletes the upgrade folder.
	 *
	 * @throws EDocumentException EDOC-304 if a partition is missing; EDOC-202 if the monitor cancelled the
	 *                            upgrade; EDOC-203 if Cambium failed; EDOC-201, EDOC-301 or EDOC-302 if
	 *                            the model cannot be read or copied
	 */
	void loadPartitionedOutOfCore(URI oldFolder, String rootPartition, XmiUpgrading.Upgrade upgrade,
			OutOfCoreUpgrade plan, Monitor monitor) throws EDocumentException {
		URI scratch = model.folder();
		URI work = workFolderFor(scratch);
		monitor.beginTask("Opening " + getDisplayName(), 1);
		try {
			engine.deleteFolder(work);
			engine.deleteFolder(scratch);
			engine.copyFolder(oldFolder, scratch);
			plan.run(XmiDocumentEngine.path(scratch), XmiDocumentEngine.path(work), monitor);
			engine.deleteFolderQuietly(work);
		} catch (IOException | ModelEvolutionException | RuntimeException e) {
			engine.deleteFolderQuietly(work);
			engine.deleteFolderQuietly(scratch);
			unload();
			if (find(e, FileNotFoundException.class) != null || find(e, NoSuchFileException.class) != null) {
				throw engine.diagnostic(EDocumentError.MISSING_PARTITION, uri).value("partition", rootPartition)
						.cause(e).toException();
			}
			throw e instanceof IOException ? loadFailure(e)
					: loadFailure(new UpgradingURIHandler.UpgradeFailedException(upgrade, uri, e));
		} finally {
			monitor.done();
		}
		loadPartitioned(rootPartition, new BasicMonitor());
		if (!open) {
			engine.deleteFolderQuietly(scratch);
			return;
		}
		pendingUpgrade = new PendingUpgrade(oldFolder, upgrade, true);
		upgraded();
	}

	/** @return the folder Cambium's driver works in beside {@code scratch}, which the namespace hides */
	private static URI workFolderFor(URI scratch) {
		return scratch.trimSegments(1).appendSegment(scratch.lastSegment() + ".work");
	}

	/**
	 * Loads every resource the document references and counts the references that still point nowhere
	 * (EDOC-303), such as those into a file that was moved or deleted.
	 */
	private int resolveReferences() {
		ResourceSet resourceSet = editingDomain.getResourceSet();
		EcoreUtil.resolveAll(resourceSet);
		int count = 0;
		for (Collection<EStructuralFeature.Setting> settings : EcoreUtil.UnresolvedProxyCrossReferencer
				.find(resourceSet).values()) {
			count += settings.size();
		}
		return count;
	}

	// --- EDocument ---

	@Override
	public URI getURI() {
		return uri;
	}

	@Override
	public XmiDocumentEngine getEngine() {
		return engine;
	}

	/** SPI-08: the nsURI, with its version, of the root element's EPackage. */
	@Override
	public String getContentType() {
		return getRoot().eClass().getEPackage().getNsURI();
	}

	@Override
	public Resource getRootResource() {
		checkOpen();
		return rootResource;
	}

	@Override
	public EObject getRoot() {
		return getRootResource().getContents().get(0);
	}

	@Override
	public AdapterFactoryEditingDomain getEditingDomain() {
		checkOpen();
		return editingDomain;
	}

	@Override
	public boolean isOpen() {
		return open;
	}

	/**
	 * Also true after Open upgraded the document with Cambium, until it is saved (SPI-05). Never true for a
	 * read-only document, which Save cannot write.
	 */
	@Override
	public boolean isSaveNeeded() {
		return open && !readOnly && stack().isSaveNeeded();
	}

	@Override
	public boolean isReadOnly() {
		return readOnly;
	}

	/** True from an upgrading Open until a save writes the document at the new version (SPI-05). */
	@Override
	public boolean isUpgradeNeeded() {
		return open && upgradeNeeded;
	}

	/** The document's attachments (FS-04, XMI storage). */
	@Override
	public EDocumentAttachments getAttachments() {
		return attachments;
	}

	/**
	 * Save (SPI-03): writes every changed resource of the document. If a file changed on disk after it
	 * was read, the warning handler is asked whether to overwrite it (EDOC-403).
	 *
	 * @throws EDocumentException EDOC-403 if overwriting was cancelled, in which case nothing is written;
	 *                            EDOC-402 if the document was opened read-only or a file is read-only;
	 *                            EDOC-401 otherwise
	 */
	@Override
	public void save(Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		if (readOnly) {
			throw engine.diagnostic(EDocumentError.READ_ONLY, uri).toException();
		}
		if (changedOnDisk()) {
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.CHANGED_ELSEWHERE, uri).build());
		}
		saveResources(monitor);
		listeners.fire(l -> l.saved(this));
	}

	@Override
	public void addListener(EDocumentListener listener) {
		listeners.add(listener);
	}

	@Override
	public void removeListener(EDocumentListener listener) {
		listeners.remove(listener);
	}

	/** @return whether the document is stored partitioned (FS-03) */
	boolean isPartitioned() {
		return model != null && model.isPartitioned();
	}

	/**
	 * Save As... (SPI-03): writes the document to {@code newUri} on this engine and takes that URI. The
	 * file at the old URI is left as it was. If a document already exists at {@code newUri}, the warning
	 * handler is asked whether to replace it (EDOC-103).
	 *
	 * @throws EDocumentException EDOC-102 if {@code newUri} is not an XMI address (use Save On... for
	 *                            another engine); EDOC-103 if replacing was cancelled
	 */
	@Override
	public void saveAs(URI newUri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		engine.checkAddress(newUri);
		boolean partition = model != null && XmiDocumentEngine.partitionedOption(options);
		if (engine.exists(newUri) || partition && engine.exists(PartitionDescriptor.folderFor(newUri))) {
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.ALREADY_EXISTS, newUri).build());
		}
		// The new document is writable, and an upgraded partitioned document is written whole to it: its old
		// folder, like the original document, is left as it was (SPI-05).
		boolean wasReadOnly = readOnly;
		PendingUpgrade wasPending = pendingUpgrade;
		URI scratch = wasPending != null && wasPending.outOfCore() ? model.folder() : null;
		// Attachments (FS-04): the folder as last saved goes with the document, unless the values are
		// written in the data: form, whose content this document then holds apart.
		boolean inline = !partition && XmiDocumentEngine.inlineAttachmentsOption(options);
		URI oldUri = uri;
		boolean createdFolder = false;
		if (inline) {
			if (!isPartitioned()) {
				attachments.hold(XmiAttachments.valuesIn(savableResources()), attachments, newUri);
			}
		} else {
			try {
				createdFolder = attachments.copyFolder(uri, newUri, usedDigests());
			} catch (IOException | UncheckedIOException e) {
				engine.deleteFolderQuietly(XmiAttachments.folderFor(newUri));
				throw engine.diagnostic(EDocumentError.SAVE_FAILED, newUri)
						.value("detail", "its attachments could not be copied").cause(e).toException();
			}
		}
		readOnly = false;
		pendingUpgrade = null;
		inlineAttachments = inline;
		try {
			saveAsWritable(newUri, partition, monitor);
		} catch (EDocumentException | RuntimeException e) {
			readOnly = wasReadOnly;
			pendingUpgrade = wasPending;
			if (createdFolder) {
				engine.deleteFolderQuietly(XmiAttachments.folderFor(newUri));
			}
			throw e;
		} finally {
			inlineAttachments = false;
		}
		if (!inline) {
			// Content left behind stays readable, so an Undo that brings a value back can save it (FS-04).
			attachments.moved(oldUri);
		}
		if (scratch != null) {
			// The upgraded partitions are in the new document now: their upgrade folder is not needed.
			engine.deleteFolderQuietly(scratch);
		}
		listeners.fire(l -> l.saved(this));
	}

	private void saveAsWritable(URI newUri, boolean partition, Monitor monitor) throws EDocumentException {
		if (partition) {
			saveAsPartitioned(newUri, monitor);
			return;
		}
		if (isPartitioned()) {
			saveAsOneFile(newUri, monitor);
			return;
		}
		URI oldUri = uri;
		Long oldTimeStamp = timeStamps.remove(oldUri);
		rootResource.setURI(newUri);
		uri = newUri;
		try {
			saveResources(monitor);
		} catch (EDocumentException e) {
			rootResource.setURI(oldUri);
			uri = oldUri;
			if (oldTimeStamp != null) {
				timeStamps.put(oldUri, oldTimeStamp);
			}
			throw e;
		}
		engine.moved(oldUri, newUri, this);
	}

	/**
	 * Save As... for a content type with partition boundaries (FS-03). A partitioned document's folder, as
	 * last saved, is copied to the new document's folder, and the unsaved changes are written there; a
	 * document that is still one file is fragmented into the new folder. Then the new descriptor is
	 * written. The original descriptor and folder are left as they were.
	 */
	private void saveAsPartitioned(URI newUri, Monitor progress) throws EDocumentException {
		URI oldUri = uri;
		URI oldFolder = model.folder();
		URI newFolder = PartitionDescriptor.folderFor(newUri);
		boolean wasPartitioned = model.isPartitioned();
		storeAttachments(savableResources(), newUri);
		Monitor monitor = progress != null ? progress : new BasicMonitor();
		monitor.beginTask("Saving " + getDisplayName(), 1);
		try {
			engine.deleteFolder(newFolder);
			if (wasPartitioned) {
				engine.copyFolder(oldFolder, newFolder);
				model.moveTo(newFolder);
				model.manager().save();
			} else {
				model.moveTo(newFolder);
				// Tessera takes the objects out of this resource and drops it; the file is left as it was.
				model.partition(rootResource);
				rootResource = model.root().resource();
			}
			writeDescriptor(newUri, newFolder);
		} catch (IOException | RuntimeException e) {
			if (wasPartitioned) {
				model.moveTo(oldFolder);
			}
			engine.deleteFolderQuietly(newFolder);
			throw saveFailure(e);
		} finally {
			monitor.done();
		}
		uri = newUri;
		timeStamps.clear();
		recordTimeStamp(uri);
		recordLoadedTimeStamps();
		saveIsDone();
		engine.moved(oldUri, newUri, this);
	}

	/**
	 * Save As... with {@link XmiDocumentEngine#OPTION_PARTITIONED} {@code false}, for a partitioned document
	 * (FS-03, unpartitioning): loads every partition and writes the whole model to one XMI file at
	 * {@code newUri}. The open document then follows that file with the same objects, so its editors and
	 * command history stay valid, and Tessera releases the model. The original descriptor and folder are
	 * left as they were. This needs memory for the whole model.
	 * <p>
	 * The file is written from a copy first, so a failure leaves the open document as it was.
	 */
	private void saveAsOneFile(URI newUri, Monitor progress) throws EDocumentException {
		Monitor monitor = progress != null ? progress : new BasicMonitor();
		monitor.beginTask("Saving " + getDisplayName(), 2);
		EObject root = getRoot();
		try (DefaultEvictionManager.Operation operation = model.manager().operation()) {
			EcoreUtil.resolveAll(root);
		} catch (PartitionReadException e) {
			monitor.done();
			throw engine.diagnostic(EDocumentError.MISSING_PARTITION, uri)
					.value("partition", model.partitionId(e.partitionUri())).cause(e).toException();
		}
		monitor.worked(1);
		try {
			storeAttachments(savableResources(), newUri);
		} catch (EDocumentException e) {
			monitor.done();
			throw e;
		}
		Resource copy = createFromGlobalRegistry(newUri);
		if (copy == null) {
			copy = new XMIResourceImpl(newUri);
		}
		copy.getContents().add(EcoreUtil.copy(root));
		try {
			saveResource(copy);
		} catch (IOException | RuntimeException e) {
			throw saveFailure(e);
		} finally {
			copy.getContents().clear();
			monitor.done();
		}

		// Move the model's own objects out of their partitions into one resource, as the file holds them.
		List<EObject> fragmentRoots = new ArrayList<>();
		for (java.util.Iterator<EObject> all = root.eAllContents(); all.hasNext();) {
			EObject object = all.next();
			if (((InternalEObject) object).eDirectResource() != null) {
				fragmentRoots.add(object);
			}
		}
		Resource single = newResource(newUri);
		for (EObject fragmentRoot : fragmentRoots) {
			((InternalEObject) fragmentRoot).eDirectResource().getContents().remove(fragmentRoot);
		}
		single.getContents().add(root);
		single.setModified(false);
		model.release();

		URI oldUri = uri;
		rootResource = single;
		uri = newUri;
		timeStamps.clear();
		recordLoadedTimeStamps();
		saveIsDone();
		engine.moved(oldUri, newUri, this);
	}

	/**
	 * Open upgraded the document with Cambium (SPI-05): its files stay unwritten until the next save, so the
	 * document needs saving, unless it is read-only.
	 */
	private void upgraded() {
		upgradeNeeded = true;
		if (!readOnly) {
			stack().markSaveNeeded();
		}
	}

	/** Removing unused content (FS-04): empties the command stack, which leaves nothing unsaved. */
	void flushStack() {
		stack().flush();
	}

	/**
	 * @return the digests the document uses (FS-04): those of the values in its loaded objects, with their
	 *         unsaved changes, and in a partitioned document those named in the text of its stored partitions
	 *         that aren't loaded, which are read as files, so no partition is loaded
	 * @throws IOException if the stored document cannot be read
	 */
	Set<String> usedDigests() throws IOException {
		Set<String> used = new HashSet<>();
		List<Resource> loaded = savableResources();
		for (EDocumentAttachment value : XmiAttachments.valuesIn(loaded)) {
			used.add(value.getDigest());
		}
		// A one-file document has all its objects loaded; a partitioned one may not (FS-03, Eviction). The
		// loaded partitions' own objects, with their unsaved changes, stand for their files.
		if (isPartitioned()) {
			Set<Path> skip = new HashSet<>();
			for (Resource resource : loaded) {
				Path file = XmiDocumentEngine.path(resource.getURI());
				if (file != null) {
					skip.add(file.toAbsolutePath().normalize());
				}
			}
			XmiAttachments.scanDigests(XmiDocumentEngine.path(model.folder()), skip, used);
		}
		return used;
	}

	/** The command stack (SPI-06), also while Open is still loading the document. */
	private EDocumentCommandStack stack() {
		return (EDocumentCommandStack) editingDomain.getCommandStack();
	}

	private void saveIsDone() {
		stack().saveIsDone();
		upgradeNeeded = false;
		attachments.saved();
		inlineResources.clear();
	}

	private void writeDescriptor(URI descriptor, URI folder) throws IOException {
		String contentType = model.root().root().eClass().getEPackage().getNsURI();
		PartitionDescriptor.write(descriptor, new PartitionDescriptor.Contents(contentType,
				URI.decode(folder.lastSegment()), model.root().id()));
	}

	/** Save On... (SPI-09): see {@link com.humanfactor.emf.bindery.core.EDocumentEngines#saveOn}. */
	@Override
	public EDocument saveOn(URI target, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkOpen();
		return engine.getEngines().saveOn(this, target, options, monitor);
	}

	/**
	 * Close (SPI-03), as 02-engines.md, Closing with unsaved changes, proposes for the filesystem
	 * engine: SAVE writes every changed resource, then unloads; DISCARD unloads and leaves the files as
	 * they are. If saving fails or a warning is cancelled, the document stays open with its changes.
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
		unload();
		engine.closed(uri, this);
		listeners.fire(l -> l.closed(this));
	}

	// --- Attachments (FS-04) ---

	/**
	 * Save, before the model is written: stores the content of the attachment values in {@code resources}
	 * (FS-04, XMI storage), or with {@link XmiDocumentEngine#OPTION_INLINE_ATTACHMENTS}, makes sure this
	 * document holds it for the {@code data:} form. In a plain document, a file it references keeps its
	 * values' content in its own folder; a partitioned document keeps all of it in the document's.
	 *
	 * @param documentUri the document's URI after this save
	 * @throws EDocumentException EDOC-404 if content is not at hand or cannot be written
	 */
	private void storeAttachments(Collection<Resource> resources, URI documentUri) throws EDocumentException {
		if (inlineAttachments) {
			attachments.hold(XmiAttachments.valuesIn(resources), attachments, documentUri);
			return;
		}
		Map<URI, List<Resource>> byOwner = new LinkedHashMap<>();
		for (Resource resource : resources) {
			URI owner = isPartitioned() || resource == rootResource ? documentUri : resource.getURI();
			byOwner.computeIfAbsent(owner, key -> new ArrayList<>()).add(resource);
		}
		attachments.beginStore();
		for (Map.Entry<URI, List<Resource>> entry : byOwner.entrySet()) {
			attachments.store(XmiAttachments.valuesIn(entry.getValue()), entry.getKey());
		}
	}

	/**
	 * @return the documents whose attachment folders hold this document's content: this document, and in a
	 *         plain document, the other files it has loaded
	 */
	List<URI> attachmentOwners() {
		List<URI> owners = new ArrayList<>();
		owners.add(uri);
		if (!isPartitioned()) {
			for (Resource resource : editingDomain.getResourceSet().getResources()) {
				if (resource != rootResource && resource.isLoaded() && engine.canHandle(resource.getURI())) {
					owners.add(resource.getURI());
				}
			}
		}
		return owners;
	}

	/** Writes {@code resource}, with attachment values in the {@code data:} form if this save inlines them. */
	private void saveResource(Resource resource) throws IOException {
		if (inlineAttachments) {
			BinderyTypes.writeInline(attachments::contentForExport, () -> resource.save(SAVE_OPTIONS));
		} else {
			resource.save(SAVE_OPTIONS);
		}
	}

	// --- Resources ---

	private Resource newResource(URI resourceUri) {
		ResourceSet resourceSet = editingDomain.getResourceSet();
		// Tessera's resource set makes every resource a partition: a plain file uses the global registry.
		Resource resource;
		if (model == null) {
			resource = resourceSet.createResource(resourceUri);
		} else {
			resource = createFromGlobalRegistry(resourceUri);
			if (resource != null) {
				resourceSet.getResources().add(resource);
			}
		}
		if (resource == null) {
			// No factory registered for the extension or content type: FS-01, plain XMI.
			resource = new XMIResourceFactoryImpl().createResource(resourceUri);
			resourceSet.getResources().add(resource);
		}
		return resource;
	}

	private static Resource createFromGlobalRegistry(URI resourceUri) {
		Resource.Factory factory = Resource.Factory.Registry.INSTANCE.getFactory(resourceUri);
		return factory == null ? null : factory.createResource(resourceUri);
	}

	private List<Resource> savableResources() {
		List<Resource> resources = new ArrayList<>();
		for (Resource resource : editingDomain.getResourceSet().getResources()) {
			// A resource that failed to load, such as the target of an unresolved reference, is never
			// written: saving it would replace the file with an empty one.
			if (resource.isLoaded() && resource.getErrors().isEmpty() && !editingDomain.isReadOnly(resource)
					&& engine.canHandle(resource.getURI())) {
				resources.add(resource);
			}
		}
		return resources;
	}

	private void saveResources(Monitor progress) throws EDocumentException {
		Monitor monitor = progress != null ? progress : new BasicMonitor();
		if (pendingUpgrade != null) {
			writeUpgrade(monitor);
			return;
		}
		if (isPartitioned()) {
			savePartitions(monitor);
			return;
		}
		List<Resource> resources = savableResources();
		for (Resource resource : resources) {
			if (isReadOnlyOnDisk(resource.getURI())) {
				throw engine.diagnostic(EDocumentError.READ_ONLY, uri).toException();
			}
		}
		storeAttachments(resources, uri);
		monitor.beginTask("Saving " + getDisplayName(), resources.size());
		try {
			for (Resource resource : resources) {
				try {
					saveResource(resource);
				} catch (IOException | RuntimeException e) {
					throw saveFailure(e);
				}
				recordTimeStamp(resource);
				monitor.worked(1);
			}
		} finally {
			monitor.done();
		}
		saveIsDone();
	}

	/**
	 * The first Save of a partitioned document Open upgraded (SPI-05). The upgraded model is partitioned
	 * under the new version's boundaries into the upgrade folder, and the descriptor is rewritten with the
	 * new content type and that folder: up to here, a failure leaves the original document as it was. Then
	 * the old folder is renamed as a backup named after the old version, such as
	 * {@code Orders.library.partitions.1.0.0}, the upgrade folder takes the usual name, and the descriptor
	 * is rewritten again. If a rename fails, the document stays valid in the upgrade folder.
	 */
	private void writeUpgrade(Monitor monitor) throws EDocumentException {
		storeAttachments(savableResources(), uri);
		URI upgradingFolder = model.folder();
		URI usual = PartitionDescriptor.folderFor(uri);
		monitor.beginTask("Saving " + getDisplayName(), 1);
		boolean outOfCore = pendingUpgrade.outOfCore();
		try {
			if (outOfCore) {
				// The partitions are upgraded already: only the ones edited since Open are written.
				model.manager().save();
			} else {
				engine.deleteFolder(upgradingFolder);
				model.partition(rootResource);
				rootResource = model.root().resource();
			}
			writeDescriptor(uri, upgradingFolder);
		} catch (IOException | RuntimeException e) {
			if (!outOfCore) {
				engine.deleteFolderQuietly(upgradingFolder);
			}
			throw saveFailure(e);
		} finally {
			monitor.done();
		}
		URI oldFolder = pendingUpgrade.oldFolder();
		String oldVersion = pendingUpgrade.upgrade().fromVersion();
		pendingUpgrade = null;
		try {
			if (engine.exists(oldFolder) && !oldFolder.equals(upgradingFolder)) {
				engine.moveFolder(oldFolder, PartitionDescriptor.backupFolderFor(uri, oldVersion, engine::exists));
			}
			if (!engine.exists(usual)) {
				engine.moveFolder(upgradingFolder, usual);
				model.moveTo(usual);
				writeDescriptor(uri, usual);
			}
		} catch (IOException | RuntimeException e) {
			// The descriptor names the folder the document is in, whichever it is.
		}
		timeStamps.clear();
		recordTimeStamp(uri);
		recordLoadedTimeStamps();
		saveIsDone();
	}

	/**
	 * Save, partitioned (FS-03): Tessera writes the changed partitions and its index files.
	 *
	 * @throws EDocumentException EDOC-403 if Tessera found a partition changed on disk, in which case it
	 *                            wrote nothing; EDOC-304 if a partition it needed could not be read;
	 *                            EDOC-402 or EDOC-401 if writing failed
	 */
	private void savePartitions(Monitor monitor) throws EDocumentException {
		storeAttachments(savableResources(), uri);
		for (Resource resource : inlineResources) {
			if (resource.isLoaded() && resource.getResourceSet() != null) {
				resource.setModified(true);
			}
		}
		monitor.beginTask("Saving " + getDisplayName(), 1);
		try {
			model.manager().save();
		} catch (ConflictException e) {
			throw engine.diagnostic(EDocumentError.CHANGED_ELSEWHERE, uri).cause(e).toException();
		} catch (PartitionReadException e) {
			throw engine.diagnostic(EDocumentError.MISSING_PARTITION, uri)
					.value("partition", model.partitionId(e.partitionUri())).cause(e).toException();
		} catch (RuntimeException e) {
			throw saveFailure(e);
		} finally {
			monitor.done();
		}
		recordLoadedTimeStamps();
		saveIsDone();
	}

	private boolean changedOnDisk() {
		for (Map.Entry<URI, Long> entry : timeStamps.entrySet()) {
			Long now = timeStamp(entry.getKey());
			if (now != null && !now.equals(entry.getValue())) {
				return true;
			}
		}
		return false;
	}

	private void recordTimeStamp(Resource resource) {
		recordTimeStamp(resource.getURI());
	}

	private void recordTimeStamp(URI resourceUri) {
		Long timeStamp = timeStamp(resourceUri);
		if (timeStamp != null) {
			timeStamps.put(resourceUri, timeStamp);
		}
	}

	/** Records when every loaded resource that read without errors was last written. */
	private void recordLoadedTimeStamps() {
		for (Resource resource : List.copyOf(editingDomain.getResourceSet().getResources())) {
			if (resource.isLoaded() && resource.getErrors().isEmpty()) {
				recordTimeStamp(resource);
			}
		}
	}

	/**
	 * Records the time stamp of each partition as Tessera loads it while the model is navigated, so Save
	 * can tell whether it changed on disk since (EDOC-403).
	 */
	private final class LoadRecorder extends AdapterImpl {

		@Override
		public void notifyChanged(Notification notification) {
			Object notifier = notification.getNotifier();
			if (notifier instanceof ResourceSet
					&& notification.getFeatureID(ResourceSet.class) == ResourceSet.RESOURCE_SET__RESOURCES) {
				if (notification.getNewValue() instanceof Resource resource) {
					resource.eAdapters().add(this);
				} else if (notification.getNewValue() instanceof Collection<?> added) {
					for (Object resource : added) {
						if (resource instanceof Resource r) {
							r.eAdapters().add(this);
						}
					}
				}
			} else if (notifier instanceof Resource resource
					&& notification.getFeatureID(Resource.class) == Resource.RESOURCE__IS_LOADED) {
				if (!notification.getNewBooleanValue()) {
					// Unloaded to save memory (FS-03, Eviction): unchanged, so Save need not write it; if it loads
					// again, it is noted again below.
					inlineResources.remove(resource);
					return;
				}
				if (open) {
					recordTimeStamp(resource);
				}
				if (XmiAttachments.anyInline(XmiAttachments.valuesIn(List.of(resource)))) {
					inlineResources.add(resource);
				}
			}
		}
	}

	private Long timeStamp(URI resourceUri) {
		Object value = attributes(resourceUri).get(URIConverter.ATTRIBUTE_TIME_STAMP);
		return value instanceof Long l && l != URIConverter.NULL_TIME_STAMP ? l : null;
	}

	private boolean isReadOnlyOnDisk(URI resourceUri) {
		return Boolean.TRUE.equals(attributes(resourceUri).get(URIConverter.ATTRIBUTE_READ_ONLY));
	}

	private Map<String, ?> attributes(URI resourceUri) {
		URIConverter converter = editingDomain.getResourceSet().getURIConverter();
		if (!converter.exists(resourceUri, null)) {
			return Map.of();
		}
		return converter.getAttributes(resourceUri, Map.of(URIConverter.OPTION_REQUESTED_ATTRIBUTES,
				Set.of(URIConverter.ATTRIBUTE_TIME_STAMP, URIConverter.ATTRIBUTE_READ_ONLY)));
	}

	private void unload() {
		releaseSelection();
		if (model != null) {
			try {
				model.release();
			} catch (RuntimeException e) {
				// Releasing drops the model from memory; the resources below are unloaded either way.
			}
			if (pendingUpgrade != null && pendingUpgrade.outOfCore()) {
				// Closed without saving an out-of-core upgrade: the original document is as it was (SPI-05).
				engine.deleteFolderQuietly(model.folder());
				pendingUpgrade = null;
			}
		}
		for (Resource resource : List.copyOf(editingDomain.getResourceSet().getResources())) {
			resource.unload();
		}
		editingDomain.getResourceSet().getResources().clear();
		editingDomain.getCommandStack().flush();
		if (ownsAdapterFactory && adapterFactory instanceof IDisposable disposable) {
			disposable.dispose();
		}
		timeStamps.clear();
		attachments.dispose();
		inlineResources.clear();
		open = false;
	}

	void checkOpen() {
		if (!open) {
			throw new IllegalStateException(uri + " is not open");
		}
	}

	// --- Error mapping (SPI-07) ---

	private EDocumentException loadFailure(Exception e) {
		UpgradingURIHandler.UpgradeFailedException upgradeFailed = find(e,
				UpgradingURIHandler.UpgradeFailedException.class);
		if (upgradeFailed != null) {
			XmiUpgrading.Upgrade upgrade = upgradeFailed.upgrade;
			Throwable cause = upgradeFailed.getCause();
			if (cause instanceof NewerVersionException newer) {
				return engine.diagnostic(EDocumentError.NEWER_VERSION, upgradeFailed.uri)
						.value("version", XmiUpgrading.version(newer.getContentType())).cause(e).toException();
			}
			if (cause instanceof MigrationCancelledException) {
				// Cancelling the upgrade's progress is declining it, as Cancel at the question is.
				return engine.upgradeNeeded(upgradeFailed.uri, upgrade).cause(e).toException();
			}
			return engine.diagnostic(EDocumentError.UPGRADE_FAILED, upgradeFailed.uri)
					.value("from", upgrade.fromVersion()).value("to", upgrade.toVersion())
					.value("detail", upgradeDetail(cause)).cause(e).toException();
		}
		PackageNotFoundException unknownPackage = find(e, PackageNotFoundException.class);
		if (unknownPackage == null && rootResource != null) {
			for (Resource.Diagnostic error : rootResource.getErrors()) {
				if (error instanceof PackageNotFoundException p) {
					unknownPackage = p;
				}
			}
		}
		if (unknownPackage != null) {
			return engine.diagnostic(EDocumentError.UNKNOWN_CONTENT_TYPE, uri).value("nsUri", unknownPackage.uri())
					.cause(e).toException();
		}
		if (find(e, FileNotFoundException.class) != null || find(e, NoSuchFileException.class) != null) {
			return engine.diagnostic(EDocumentError.NOT_FOUND, uri).cause(e).toException();
		}
		if (find(e, AccessDeniedException.class) != null) {
			return engine.diagnostic(EDocumentError.ACCESS_DENIED, uri).value("permission", "read").cause(e)
					.toException();
		}
		XMIException parseError = find(e, XMIException.class);
		String detail = parseError != null && parseError.getLine() > 0
				? "the content at line " + parseError.getLine() + " is not valid XMI"
				: "the file is not valid XMI";
		return engine.diagnostic(EDocumentError.UNREADABLE, uri).value("detail", detail).cause(e).toException();
	}

	/**
	 * EDOC-203's {detail}: Cambium's reason, which ends with the failing step since Cambium 1.1, such as
	 * {@code (step 1.0.0 -> 1.1.0, com.acme.MigratorV1_0_0)}; or how many problems validating the upgraded model
	 * found.
	 */
	private static String upgradeDetail(Throwable cause) {
		return XmiUpgrading.failureDetail(cause);
	}

	private EDocumentException saveFailure(Exception e) {
		if (find(e, AccessDeniedException.class) != null) {
			return engine.diagnostic(EDocumentError.READ_ONLY, uri).cause(e).toException();
		}
		String detail;
		if (find(e, FileNotFoundException.class) != null || find(e, NoSuchFileException.class) != null) {
			detail = "its folder does not exist";
		} else if (String.valueOf(e.getMessage()).contains("No space left")) {
			detail = "the disk is full";
		} else {
			detail = "the file could not be written";
		}
		return engine.diagnostic(EDocumentError.SAVE_FAILED, uri).value("detail", detail).cause(e).toException();
	}

	/**
	 * The document's editing domain (SPI-06). A file the document references that Cambium upgraded in
	 * memory is read-only (SPI-05): it belongs to another document, so this one never writes it. Other
	 * files are read-only as EMF finds them on disk only if a read-only map is set, which it is not:
	 * Save reports read-only files instead (EDOC-402).
	 */
	private final class Domain extends AdapterFactoryEditingDomain {

		Domain(AdapterFactory adapterFactory, CommandStack commandStack) {
			super(adapterFactory, commandStack);
		}

		@Override
		public boolean isReadOnly(Resource resource) {
			return isReadOnlyHere(resource) || super.isReadOnly(resource);
		}
	}

	/**
	 * A partitioned document's editing domain: Tessera's, which gives each command the live objects for elements
	 * whose partitions were unloaded (FS-03, Eviction), with the document's read-only rule.
	 */
	private final class PartitionedDomain extends TesseraEditingDomain {

		PartitionedDomain(AdapterFactory adapterFactory, CommandStack commandStack, PartitionManager manager) {
			super(adapterFactory, commandStack, manager);
		}

		@Override
		public boolean isReadOnly(Resource resource) {
			return isReadOnlyHere(resource) || super.isReadOnly(resource);
		}
	}

	/**
	 * What the execution listeners hear when a command throws (SPI-06): a change to an element that was unloaded
	 * is EDOC-307, naming the element; anything else as it was thrown.
	 */
	@Override
	public boolean isUnloading() {
		return shown != null;
	}

	@Override
	public void show(Collection<?> elements) {
		if (shown != null) {
			shown.show(elements);
		}
	}

	@Override
	public void select(Collection<?> selected) {
		if (shown == null) {
			return;
		}
		DefaultEvictionManager.Hold next = null;
		synchronized (this) {
			if (model != null && open) {
				List<EObject> live = new ArrayList<>();
				for (Object element : selected) {
					if (element instanceof EObject object && !object.eIsProxy() && object.eResource() != null
							&& model.manager().partitionOf(object) != null) {
						live.add(object);
					}
				}
				if (!live.isEmpty()) {
					next = model.manager().hold(live.toArray(EObject[]::new));
				}
			}
			// The new selection is held before the old one is let go, so what both select stays loaded.
			releaseSelection();
			selectionHold = next;
		}
	}

	private synchronized void releaseSelection() {
		if (selectionHold != null) {
			selectionHold.close();
			selectionHold = null;
		}
	}

	@Override
	public Object current(Object element) {
		TesseraModel live = model;
		return element instanceof EObject object && live != null && object.eIsProxy() && open
				? live.manager().current(object)
				: element;
	}

	@Override
	public boolean isPart(Resource resource) {
		return model != null && resource != null && resource != rootResource
				&& resource.getResourceSet() == model.resourceSet();
	}

	@Override
	public AutoCloseable onUnloaded(Executor executor, Runnable refresh) {
		Objects.requireNonNull(executor, "executor");
		Objects.requireNonNull(refresh, "refresh");
		if (shown == null) {
			return () -> {
			};
		}
		EvictionRefresher refresher = new EvictionRefresher(executor, refresh);
		DefaultPartitionManager manager = model.manager();
		manager.addLifecycleListener(refresher);
		return () -> manager.removeLifecycleListener(refresher);
	}

	private Exception commandFailure(Exception thrown, Command command) {
		StaleObjectException stale = find(thrown, StaleObjectException.class);
		if (stale == null) {
			return thrown;
		}
		return engine.diagnostic(EDocumentError.ELEMENT_UNLOADED, uri).value("element", unloadedElement(stale, command))
				.cause(thrown).toException();
	}

	/**
	 * @return the label, as the editor shows it, of the unloaded element the change was written to: the one Tessera
	 *         names, by its live copy; else the first element {@code command} acted on that has a label
	 */
	private String unloadedElement(StaleObjectException stale, Command command) {
		if (stale.object() != null) {
			String text = label(model == null ? stale.object() : model.manager().current(stale.object()));
			if (text != null) {
				return text;
			}
		}
		if (command != null) {
			for (Object affected : command.getAffectedObjects()) {
				if (affected instanceof EObject object) {
					String text = label(object);
					if (text != null) {
						return text;
					}
				}
			}
		}
		return "An element";
	}

	/** @return {@code object}'s label as the editor shows it, or null if it has none */
	private String label(EObject object) {
		if (object == null) {
			return null;
		}
		Object provider = adapterFactory.adapt(object, IItemLabelProvider.class);
		String text = provider instanceof IItemLabelProvider p ? p.getText(object) : null;
		return text == null || text.isBlank() ? null : text;
	}

	/**
	 * Whether this document treats a resource as read-only, whatever EMF finds on disk: every resource of a
	 * read-only document (SPI-03), and a referenced file Cambium upgraded in memory (SPI-05).
	 */
	private boolean isReadOnlyHere(Resource resource) {
		return readOnly || upgrader != null && resource != null && upgrader.isUpgradedReference(resource.getURI());
	}

	/** @return the first throwable of {@code type} in {@code e}'s cause chain, or {@code null} */
	private static <T extends Throwable> T find(Throwable e, Class<T> type) {
		for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
			if (type.isInstance(t)) {
				return type.cast(t);
			}
		}
		return null;
	}
}
