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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.eclipse.emf.common.CommonPlugin;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.URIConverter;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;

/**
 * The Bindery XMI engine: stores each document as XMI files on disk with EMF's own serialization
 * (FS-01). It is the default engine and always available (FS-02). Its namespace is the file system's
 * directory tree, and its URIs use the {@code file:} and {@code platform:/resource} schemes (SPI-01,
 * SPI-02).
 * <p>
 * Documents whose content type has boundaries in {@link XmiPartitioning} are partitioned with Tessera
 * (FS-03): see 02-engines.md, Partitioning. Attachment content (FS-04) is kept in a folder beside the
 * document: see 02-engines.md, Attachments.
 */
public class XmiDocumentEngine implements EDocumentEngine {

	/** The engine's short ID. */
	public static final String ID = "xmi";

	/**
	 * Option for New, Save As... and Save On... (FS-03): {@link Boolean#FALSE} writes one XMI file even when
	 * the content type has partition boundaries. Save As... of a partitioned document with this option loads
	 * every partition, so it needs memory for the whole model. Absent or {@link Boolean#TRUE}, a content
	 * type with boundaries is written partitioned.
	 */
	public static final String OPTION_PARTITIONED = "com.humanfactor.emf.bindery.engine.xmi.partitioned";

	/**
	 * Option for Save As... and Save On... to XMI (FS-04, Export): {@link Boolean#TRUE} writes every attachment
	 * value in the {@code data:} form, with its content, instead of as a reference, for one self-contained
	 * file to hand to another tool. It applies when the result is one XMI file; a partitioned result keeps
	 * references. The content is written in memory, so it suits small attachments.
	 */
	public static final String OPTION_INLINE_ATTACHMENTS = "com.humanfactor.emf.bindery.engine.xmi.inlineAttachments";

	/**
	 * Option for New and Open of a partitioned document (FS-03, Eviction): an {@link Integer}, the number of
	 * partitions Tessera keeps in memory. Partitions beyond it are unloaded as the model is used, except those with
	 * unsaved changes, which stay until Save. Absent or {@code 0}, nothing is unloaded. Ignored for a document
	 * that is one XMI file.
	 */
	public static final String OPTION_EVICTION_BUDGET = "com.humanfactor.emf.bindery.engine.xmi.evictionBudget";

	/**
	 * Option for New and Open with {@link #OPTION_EVICTION_BUDGET} (FS-03, Eviction): an {@link Integer}, the most
	 * partitions the undo history keeps in memory so that Undo and Redo still work after other partitions are
	 * unloaded. When a command would take it past that, the oldest commands leave the history, and the command
	 * stack's execution listeners hear {@code historyShortened}. Absent, the eviction budget.
	 */
	public static final String OPTION_UNDO_PARTITIONS = "com.humanfactor.emf.bindery.engine.xmi.undoPartitions";

	private final Supplier<EDocumentEngines> engines;
	private final Supplier<XmiPartitioning> partitioning;
	private final Supplier<XmiUpgrading> upgrading;
	private final Map<URI, XmiDocument> openDocuments = new HashMap<>();
	private final XmiNamespace namespace = new XmiNamespace(this);

	/** Creates the engine for the shared registry; this is what the extension point does. */
	public XmiDocumentEngine() {
		this(EDocumentEngines::getDefault);
	}

	/** Creates the engine for a given registry, which Save On... uses to find the target engine. */
	public XmiDocumentEngine(Supplier<EDocumentEngines> engines) {
		this(engines, XmiPartitioning::getDefault);
	}

	/**
	 * Creates the engine for a given registry and given partition boundaries (FS-03).
	 */
	public XmiDocumentEngine(Supplier<EDocumentEngines> engines, Supplier<XmiPartitioning> partitioning) {
		this(engines, partitioning, XmiUpgrading::getDefault);
	}

	/**
	 * Creates the engine for a given registry, partition boundaries (FS-03) and Cambium upgraders (SPI-05).
	 */
	public XmiDocumentEngine(Supplier<EDocumentEngines> engines, Supplier<XmiPartitioning> partitioning,
			Supplier<XmiUpgrading> upgrading) {
		this.engines = engines;
		this.partitioning = partitioning;
		this.upgrading = upgrading;
	}

	@Override
	public String getId() {
		return ID;
	}

	@Override
	public String getName() {
		return "XMI";
	}

	/** Accepts absolute {@code file:} URIs and {@code platform:/resource} URIs (SPI-02). */
	@Override
	public boolean canHandle(URI uri) {
		return uri != null && (uri.isFile() && !uri.isRelative() || uri.isPlatformResource());
	}

	@Override
	public EDocumentNamespace getNamespace() {
		return namespace;
	}

	/** The descriptor, for a file in a partition folder (FS-03). */
	@Override
	public URI getDocumentUri(URI uri) {
		for (int i = uri.segmentCount() - 2; i >= 0; i--) {
			String folder = URI.decode(uri.segment(i));
			if (PartitionDescriptor.isPartitionFolderName(folder)) {
				String name = folder.substring(0, folder.lastIndexOf(PartitionDescriptor.FOLDER_SUFFIX));
				return uri.trimSegments(uri.segmentCount() - i).appendSegment(URI.encodeSegment(name, false));
			}
		}
		return uri;
	}

	@Override
	public EDocumentAttachments getStoredAttachments(URI uri) {
		return canHandle(uri) ? new XmiStoredAttachments(this, uri) : null;
	}

	/**
	 * New (SPI-03): writes a new XMI document holding {@code root} and opens it. If a document already
	 * exists at {@code uri}, the warning handler is asked whether to replace it (EDOC-103).
	 * <p>
	 * If the root's content type has partition boundaries, the document is written partitioned (FS-03):
	 * a descriptor at {@code uri} and its partitions in the sibling folder named after it, which replacing
	 * empties first.
	 *
	 * @throws EDocumentException EDOC-103 if replacing was cancelled, which leaves the existing document
	 *                            as it was; EDOC-102 if this engine does not take {@code uri}
	 */
	@Override
	public synchronized EDocument create(URI uri, EObject root, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		if (root == null) {
			throw new IllegalArgumentException("A new document needs a root element");
		}
		checkAddress(uri);
		String contentType = root.eClass().getEPackage().getNsURI();
		TesseraModel model = partitionedOption(options) && partitioning.get().isPartitioned(contentType)
				? newModel(PartitionDescriptor.folderFor(uri), contentType)
				: null;
		if (exists(uri) || model != null && exists(model.folder())) {
			EDocumentWarningHandler.confirm(options, diagnostic(EDocumentError.ALREADY_EXISTS, uri).build());
		}
		XmiDocument document = new XmiDocument(this, uri, options, model, upgrading.get());
		document.create(root, monitor(monitor));
		openDocuments.put(uri, document);
		return document;
	}

	/**
	 * Open (SPI-03). If the document is already open, returns the open document (EDOC-105).
	 * <p>
	 * A file whose root element is in the descriptor namespace opens as a partitioned document (FS-03),
	 * found by reading the first lines of the file. Any other file opens as one XMI file, and stays one
	 * until Save As....
	 * <p>
	 * If the document's content type is an older version of a metamodel that a Cambium upgrader in
	 * {@link XmiUpgrading} knows (SPI-05), the warning handler is asked first (EDOC-202). If it continues,
	 * Cambium upgrades the document in memory, and the document needs a save; nothing is written until
	 * then. With {@link EDocument#OPTION_READ_ONLY}, the document is upgraded without asking and opens
	 * read-only. A partitioned document is loaded whole at its old version and upgraded at once; the first
	 * Save partitions it again (02-engines.md, Upgrading). Referenced files of older versions are upgraded
	 * in memory without asking, and are read-only.
	 *
	 * @throws EDocumentException EDOC-202 if the document needs an upgrade and the warning handler or
	 *                            the progress monitor cancelled; EDOC-203 if Cambium failed; EDOC-204 if
	 *                            the document is newer than every version Cambium knows;
	 *                            EDOC-101, EDOC-201, EDOC-301, EDOC-302 or EDOC-502; EDOC-303 if
	 *                            references could not be resolved and the warning handler cancelled;
	 *                            EDOC-304 if the root partition of a partitioned document is missing
	 */
	@Override
	public synchronized EDocument open(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		checkAddress(uri);
		XmiDocument open = openDocuments.get(uri);
		if (open != null) {
			return open;
		}
		if (!exists(uri)) {
			throw diagnostic(EDocumentError.NOT_FOUND, uri).toException();
		}
		XmiDocument document;
		if (PartitionDescriptor.isDescriptor(URIConverter.INSTANCE, uri)) {
			PartitionDescriptor.Contents contents;
			try {
				contents = PartitionDescriptor.read(uri);
			} catch (IOException | RuntimeException e) {
				throw diagnostic(EDocumentError.UNREADABLE, uri).value("detail", "its partition descriptor is not valid")
						.cause(e).toException();
			}
			XmiUpgrading upgraders = upgrading.get();
			XmiUpgrading.Upgrade upgrade = checkVersion(uri, contents.contentType(), upgraders, options);
			URI folder = PartitionDescriptor.folderOf(uri, contents);
			if (upgrade == null) {
				document = new XmiDocument(this, uri, options, newModel(folder, contents.contentType()), upgraders);
				document.loadPartitioned(contents.rootPartition(), monitor(monitor));
			} else {
				// The upgrade folder: written by Open only if Cambium can upgrade one partition at a time; else
				// the first Save partitions the whole upgraded model there under the new version's boundaries.
				TesseraModel model = newModel(PartitionDescriptor.upgradingFolderFor(uri), upgrade.to());
				document = new XmiDocument(this, uri, options, model, upgraders);
				OutOfCoreUpgrade outOfCore = OutOfCoreUpgrade.plan(upgrade, upgraders.undeclaredSteps(upgrade));
				if (outOfCore != null) {
					document.loadPartitionedOutOfCore(folder, contents.rootPartition(), upgrade, outOfCore,
							monitor(monitor));
				} else {
					document.loadPartitionedUpgrade(newModel(folder, upgrade.from()), contents.rootPartition(),
							upgrade, monitor(monitor));
				}
			}
		} else {
			XmiUpgrading upgraders = upgrading.get();
			String contentType = RootNamespace.of(URIConverter.INSTANCE, uri);
			XmiUpgrading.Upgrade upgrade = checkVersion(uri, contentType, upgraders, options);
			if (upgrade != null) {
				contentType = upgrade.to();
			}
			TesseraModel model = contentType != null && partitioning.get().isPartitioned(contentType)
					? newModel(PartitionDescriptor.folderFor(uri), contentType)
					: null;
			document = new XmiDocument(this, uri, options, model, upgraders);
			document.load(upgrade, monitor(monitor));
		}
		openDocuments.put(uri, document);
		return document;
	}

	/** @return whether {@code options} let a content type with boundaries be written partitioned */
	static boolean partitionedOption(Map<String, ?> options) {
		return options == null || !Boolean.FALSE.equals(options.get(OPTION_PARTITIONED));
	}

	/**
	 * Before loading (SPI-05): fails with EDOC-204 if {@code contentType} is newer than every version Cambium
	 * knows, and asks about an upgrade (EDOC-202) if it is older, unless the document opens read-only.
	 *
	 * @return the upgrade to make, or {@code null}
	 */
	private XmiUpgrading.Upgrade checkVersion(URI uri, String contentType, XmiUpgrading upgraders,
			Map<String, ?> options) throws EDocumentException {
		if (upgraders.isEmpty()) {
			return null;
		}
		String newer = upgraders.newerVersion(contentType);
		if (newer != null) {
			throw diagnostic(EDocumentError.NEWER_VERSION, uri).value("version", newer).toException();
		}
		XmiUpgrading.Upgrade upgrade = upgraders.find(contentType);
		if (upgrade != null && !readOnlyOption(options)) {
			EDocumentWarningHandler.confirm(options, upgradeNeeded(uri, upgrade).build());
		}
		return upgrade;
	}

	/** @return {@link #OPTION_EVICTION_BUDGET}: the partitions to keep in memory, or {@code 0} for no limit */
	static int evictionBudgetOption(Map<String, ?> options) {
		return positiveOption(options, OPTION_EVICTION_BUDGET, 0);
	}

	/** @return {@link #OPTION_UNDO_PARTITIONS}, which defaults to {@code budget} */
	static int undoPartitionsOption(Map<String, ?> options, int budget) {
		int limit = positiveOption(options, OPTION_UNDO_PARTITIONS, budget);
		if (limit < 1) {
			throw new IllegalArgumentException(OPTION_UNDO_PARTITIONS + " must be at least 1: " + limit);
		}
		return limit;
	}

	private static int positiveOption(Map<String, ?> options, String name, int absent) {
		Object value = options == null ? null : options.get(name);
		if (value == null) {
			return absent;
		}
		if (!(value instanceof Integer i) || i < 0) {
			throw new IllegalArgumentException(name + " must be an Integer of 0 or more: " + value);
		}
		return i;
	}

	static boolean inlineAttachmentsOption(Map<String, ?> options) {
		return options != null && Boolean.TRUE.equals(options.get(OPTION_INLINE_ATTACHMENTS));
	}

	static boolean readOnlyOption(Map<String, ?> options) {
		return options != null && Boolean.TRUE.equals(options.get(EDocument.OPTION_READ_ONLY));
	}

	/** EDOC-202: the document at {@code uri} uses an older version of its metamodel. */
	EDocumentDiagnostic.Builder upgradeNeeded(URI uri, XmiUpgrading.Upgrade upgrade) {
		return diagnostic(EDocumentError.UPGRADE_NEEDED, uri).value("from", upgrade.fromVersion())
				.value("to", upgrade.toVersion());
	}

	TesseraModel newModel(URI folder, String contentType) {
		return new TesseraModel(folder, partitioning.get().getBoundaries(contentType));
	}

	/** @return the registry that Save On... uses to find the target engine */
	EDocumentEngines getEngines() {
		return engines.get();
	}

	synchronized void moved(URI from, URI to, XmiDocument document) {
		openDocuments.remove(from, document);
		openDocuments.put(to, document);
	}

	synchronized void closed(URI uri, XmiDocument document) {
		// Only this document: New or Save As... may have replaced it at the same URI.
		openDocuments.remove(uri, document);
	}

	boolean exists(URI uri) {
		return URIConverter.INSTANCE.exists(uri, null);
	}

	/** Deletes a partition folder and everything in it, if it exists. */
	void deleteFolder(URI folder) throws IOException {
		Path path = path(folder);
		if (path == null || !Files.exists(path)) {
			return;
		}
		try (Stream<Path> files = Files.walk(path)) {
			for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(file);
			}
		}
	}

	void deleteFolderQuietly(URI folder) {
		try {
			deleteFolder(folder);
		} catch (IOException e) {
			// Best effort, after a failed Save As...: the error that caused it is what gets reported.
		}
	}

	/** Renames a partition folder to {@code to}, which must not exist. */
	void moveFolder(URI from, URI to) throws IOException {
		Path source = path(from);
		Path target = path(to);
		if (source == null || target == null) {
			throw new IOException("Partition folders must be files: " + from + ", " + to);
		}
		Files.move(source, target);
	}

	/** Copies a partition folder and everything in it to {@code to}, which must not exist. */
	void copyFolder(URI from, URI to) throws IOException {
		Path source = path(from);
		Path target = path(to);
		if (source == null || target == null) {
			throw new IOException("Partition folders must be files: " + from + ", " + to);
		}
		try (Stream<Path> files = Files.walk(source)) {
			for (Path file : files.toList()) {
				Files.copy(file, target.resolve(source.relativize(file).toString()), StandardCopyOption.COPY_ATTRIBUTES);
			}
		}
	}

	/** @return the file system path of a {@code file:} or {@code platform:/resource} URI, or {@code null} */
	static Path path(URI uri) {
		URI file = uri.isFile() ? uri : CommonPlugin.resolve(uri);
		return file.isFile() ? Paths.get(file.toFileString()) : null;
	}

	void checkAddress(URI uri) throws EDocumentException {
		if (!canHandle(uri)) {
			throw diagnostic(EDocumentError.INVALID_URI, uri).value("engine", getName()).toException();
		}
	}

	EDocumentDiagnostic.Builder diagnostic(EDocumentError error, URI uri) {
		return EDocumentDiagnostic.of(error).document(uri, getDisplayName(uri)).engine(ID);
	}

	private static Monitor monitor(Monitor monitor) {
		return monitor != null ? monitor : new BasicMonitor();
	}
}
