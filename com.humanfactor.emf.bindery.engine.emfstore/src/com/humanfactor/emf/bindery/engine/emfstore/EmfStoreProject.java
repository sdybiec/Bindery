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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.domain.EditingDomain;
import org.eclipse.emf.edit.domain.IEditingDomainProvider;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESProjectWatch;
import org.eclipse.emf.emfstore.client.ESSyncOptions;
import org.eclipse.emf.emfstore.client.ESSyncResult;
import org.eclipse.emf.emfstore.client.ESUsersession;
import org.eclipse.emf.emfstore.client.ESWorkspaceProvider;
import org.eclipse.emf.emfstore.client.callbacks.ESCommitCallback;
import org.eclipse.emf.emfstore.client.callbacks.ESUpdateCallback;
import org.eclipse.emf.emfstore.client.exceptions.ESCommitRefusedException;
import org.eclipse.emf.emfstore.client.exceptions.ESConflictException;
import org.eclipse.emf.emfstore.client.exceptions.ESDependentOperationsException;
import org.eclipse.emf.emfstore.client.observer.ESMergeObserver;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdFactory;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdToEObjectMapping;
import org.eclipse.emf.emfstore.server.ESConflictSet;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.exceptions.ESLockExpiredException;
import org.eclipse.emf.emfstore.server.exceptions.ESNotLockOwnerException;
import org.eclipse.emf.emfstore.server.exceptions.ESUpdateRequiredException;
import org.eclipse.emf.emfstore.server.model.ESChangePackage;
import org.eclipse.emf.emfstore.server.model.ESElementChange;
import org.eclipse.emf.emfstore.server.model.ESElementChange.Kind;
import org.eclipse.emf.emfstore.server.model.ESOperation;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;

import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;

/**
 * The local copy of a project, shared by the documents open in it (DIR-04, One local copy). Commit, Update, Sync,
 * Share, conflicts and change notification are the project's; saving and discarding are each document's.
 * <p>
 * EMFStore records every change to the project as an operation. This remembers which document made each one that isn't
 * saved: the one whose command stack ran it, or, for a change made without a command, the one the changed element is
 * in. EMFStore can only write the whole project, so when a document is saved while another has unsaved changes, their
 * operations are written too, and listed in a file beside it. After a crash, the next Open undoes them.
 */
final class EmfStoreProject {

	final ESLocalProject local;
	private final EmfStoreDocumentEngine engine;
	private EmfStoreAddress address;
	private final List<EmfStoreDocument> documents = new CopyOnWriteArrayList<>();
	private final DomainProvider domainProvider = new DomainProvider();
	/** Duplicates the user chose to keep (SH-10), for every document. */
	private final Set<EmfStoreKeys.Kept> keptKeys = new HashSet<>();
	/** Whether the local copy was checked out only to be upgraded, and so goes when its last document closes. */
	private boolean temporary;

	/** How many operations {@link #look} has seen. */
	private int seen;
	/** Who made each operation that isn't saved, by the operation's ID. */
	private final Map<String, EmfStoreDocument> unsaved = new LinkedHashMap<>();

	/** Element states by element ID, and the operation count they were worked out at; null until asked. */
	private Map<String, EDocumentObjectState> states;
	private int statesAt = -1;
	/** The elements the last Update or Sync conflicted over (SH-09), until they are resolved or the copy moves on. */
	private List<EmfStoreConflicts.Found> conflicts = List.of();
	/** The key policies of the document whose action found duplicates to decide (SH-10), until there are none left. */
	private EmfStoreKeys keysToDecide;
	/** The duplicates to decide, and the operation count they were worked out at; null until asked. */
	private List<EmfStoreKeys.Found> keyConflicts;
	private int keyConflictsAt = -1;

	/** Whether the server holds a version the local copy isn't based on, as last announced, polled or refused. */
	private boolean outOfDate;
	/** Whether listeners heard {@code serverChanged} for the project being out of date as it is now. */
	private boolean reportedOutOfDate;
	/** Guards {@link #watch}; never held while calling the engine. */
	private final Object watchLock = new Object();
	/** Hears of new versions from the server; null while nobody wants to know. */
	private ESProjectWatch watch;
	/** The version the server announced during an action, or -1. */
	private int announced = -1;
	/** Commits, Updates, Syncs and Shares under way: polling waits for them. */
	private int acting;

	/** @param address any address in the project */
	EmfStoreProject(EmfStoreDocumentEngine engine, ESLocalProject local, EmfStoreAddress address) {
		this.engine = engine;
		this.local = local;
		this.address = address.at(List.of());
		this.seen = local.getUncommittedOperationCount();
		local.setLinksToOtherResourcesAllowed(true); // EMFStore would move the other document into the project
	}

	// --- Documents ---

	void setTemporary(boolean temporary) {
		this.temporary = temporary;
	}

	Set<EmfStoreKeys.Kept> keptKeys() {
		return keptKeys;
	}

	/** @return the project's own address */
	EmfStoreAddress address() {
		return address;
	}

	EmfStoreFolders folders() {
		return EmfStoreFolders.of(local);
	}

	List<EmfStoreDocument> documents() {
		return List.copyOf(documents);
	}

	void add(EmfStoreDocument document) {
		documents.add(document);
		Resource resource = resource();
		if (resource != null && !resource.eAdapters().contains(domainProvider)) {
			resource.eAdapters().add(domainProvider);
		}
	}

	/** The document closed, or shows another project. Its changes that aren't saved were saved or undone before. */
	void remove(EmfStoreDocument document) {
		documents.remove(document);
		synchronized (this) {
			unsaved.values().removeIf(document::equals);
		}
		if (documents.isEmpty()) {
			Resource resource = resource();
			if (resource != null) {
				resource.eAdapters().remove(domainProvider);
			}
			engine.released(this);
			updateWatch();
			if (temporary && !local.hasUncommitedChanges()) {
				EmfStoreDocumentEngine.deleteQuietly(local);
			}
		}
	}

	/** The resource of the project in EMFStore's workspace. */
	Resource resource() {
		return local.getModelElements().isEmpty() ? null : local.getModelElements().get(0).eResource();
	}

	/**
	 * Tells EMF which domain edits the project's resource. Several open documents share the resource, but not a
	 * domain. EMF then asks the adapter factory it edits with, and each document's own names its domain.
	 */
	private final class DomainProvider extends AdapterImpl implements IEditingDomainProvider {

		@Override
		public boolean isAdapterForType(Object type) {
			return type == IEditingDomainProvider.class;
		}

		@Override
		public EditingDomain getEditingDomain() {
			List<EmfStoreDocument> open = documents();
			if (open.isEmpty() || open.size() > 1 && open.stream().allMatch(EmfStoreDocument::ownsAdapterFactory)) {
				return null;
			}
			return open.get(open.size() - 1).getEditingDomain();
		}
	}

	/** After folders may have changed: gives each open document its address; @return those that have another now */
	private List<EmfStoreDocument> relocate() {
		EmfStoreFolders folders = folders();
		return documents().stream().filter(document -> document.relocate(folders)).toList();
	}

	// --- Whose changes ---

	/**
	 * Notes which document made the operations recorded since the last call.
	 *
	 * @param by the document whose command stack made them, or null if none did
	 */
	synchronized void look(EmfStoreDocument by) {
		int count = local.getUncommittedOperationCount();
		if (count == seen) {
			return;
		}
		if (count < seen) {
			forgetUndone();
			return;
		}
		for (ESOperation operation : local.getUncommittedOperations(seen)) {
			EmfStoreDocument owner = by != null ? by : owner(operation);
			if (owner != null) {
				unsaved.put(operation.getId(), owner);
			}
		}
		seen = count;
	}

	/** @return the open document that a change made without a command belongs to */
	private EmfStoreDocument owner(ESOperation operation) {
		if (documents.size() > 1) {
			for (ESElementChange change : operation.getElementChanges()) {
				EObject element = local.getModelElement(change.getElementId());
				for (EmfStoreDocument document : documents) {
					if (document.holds(element)) {
						return document;
					}
				}
			}
		}
		return documents.isEmpty() ? null : documents.get(0);
	}

	private Set<String> operationIds() {
		Set<String> ids = new LinkedHashSet<>();
		local.getUncommittedOperations(0).forEach(operation -> ids.add(operation.getId()));
		return ids;
	}

	private void forgetUndone() {
		unsaved.keySet().retainAll(unsaved.isEmpty() ? Set.of() : operationIds());
		seen = local.getUncommittedOperationCount();
	}

	private synchronized Set<String> unsaved(Collection<EmfStoreDocument> of) {
		look(null);
		Set<String> ids = new LinkedHashSet<>();
		unsaved.forEach((id, owner) -> {
			if (of.contains(owner)) {
				ids.add(id);
			}
		});
		return ids;
	}

	synchronized boolean isSaveNeeded(EmfStoreDocument document) {
		look(null);
		return unsaved.containsValue(document);
	}

	/** @return whether Commit from {@code document}, which saves it first, has anything to send */
	synchronized boolean isCommitNeeded(EmfStoreDocument document) {
		look(null);
		return seen > unsaved.values().stream().filter(owner -> owner != document).count();
	}

	/** @return the open documents with unsaved changes that aren't among {@code these} */
	List<EmfStoreDocument> othersUnsaved(Collection<EmfStoreDocument> these) {
		return documents().stream().filter(other -> !these.contains(other) && other.isSaveNeeded()).toList();
	}

	/**
	 * @return the other documents that have to be saved with {@code saving}, because its changes link to something
	 *         they added and haven't saved
	 */
	List<EmfStoreDocument> neededToSave(Collection<EmfStoreDocument> saving) {
		if (othersUnsaved(saving).isEmpty()) {
			return List.of();
		}
		try (WithoutOutsideLinks links = new WithoutOutsideLinks()) {
			return findNeededToSave(saving);
		}
	}

	private synchronized List<EmfStoreDocument> findNeededToSave(Collection<EmfStoreDocument> saving) {
		look(null);
		List<EmfStoreDocument> needed = new ArrayList<>(new LinkedHashSet<>(unsaved.values()));
		needed.removeAll(saving);
		if (needed.isEmpty()) {
			return needed;
		}
		Set<String> own = operationIds();
		own.removeAll(unsaved(needed));
		if (local.canCommitOperations(own)) {
			return List.of();
		}
		for (EmfStoreDocument each : List.copyOf(needed)) {
			List<EmfStoreDocument> fewer = new ArrayList<>(needed);
			fewer.remove(each);
			Set<String> without = new LinkedHashSet<>(own);
			without.addAll(unsaved(fewer));
			if (local.canCommitOperations(without)) {
				needed = fewer;
			}
		}
		return needed;
	}

	/** @return the other documents whose unsaved changes can't stay when those of {@code document} are discarded */
	List<EmfStoreDocument> neededToDiscard(EmfStoreDocument document) {
		if (othersUnsaved(List.of(document)).isEmpty()) {
			return List.of();
		}
		try (WithoutOutsideLinks links = new WithoutOutsideLinks()) {
			return findNeededToDiscard(document);
		}
	}

	private synchronized List<EmfStoreDocument> findNeededToDiscard(EmfStoreDocument document) {
		look(null);
		List<EmfStoreDocument> others = new ArrayList<>(new LinkedHashSet<>(unsaved.values()));
		if (!others.remove(document) || others.isEmpty()) {
			return List.of();
		}
		Set<String> kept = operationIds();
		kept.removeAll(unsaved.keySet());
		List<EmfStoreDocument> needed = new ArrayList<>();
		for (EmfStoreDocument each : others) {
			Set<String> more = new LinkedHashSet<>(kept);
			more.addAll(unsaved(List.of(each)));
			if (local.canCommitOperations(more)) {
				kept = more;
			} else {
				needed.add(each);
			}
		}
		return needed;
	}

	/** @return the addresses of the documents whose changes a Commit from {@code document} would send (DIR-04) */
	List<URI> getPendingDocuments(EmfStoreDocument document) {
		Set<EObject> roots = new HashSet<>();
		List<EmfStoreFolders.Item> items = folders().getDocuments();
		Map<EObject, URI> addresses = new HashMap<>();
		items.forEach(item -> addresses.put(item.root(), address.at(item.path()).toURI()));
		synchronized (this) {
			look(null);
			for (ESOperation operation : seen == 0 ? List.<ESOperation>of() : local.getUncommittedOperations(0)) {
				EmfStoreDocument owner = unsaved.get(operation.getId());
				if (owner != null && owner != document) {
					continue;
				}
				for (ESElementChange change : operation.getElementChanges()) {
					EObject element = local.getModelElement(change.getElementId());
					while (element != null && !addresses.containsKey(element)) {
						element = element.eContainer();
					}
					if (element != null) {
						roots.add(element);
					}
				}
			}
		}
		return items.stream().filter(item -> roots.contains(item.root())).map(item -> addresses.get(item.root())).toList();
	}

	// --- Links to other documents ---

	/**
	 * Takes the links to documents outside the project, which the user hasn't been asked about yet (DIR-05), out of the
	 * open documents until it is closed: the project can't store them, and EMFStore compares the whole project.
	 */
	private final class WithoutOutsideLinks implements AutoCloseable {

		private final List<EmfStoreLinkValues> links = new ArrayList<>();

		WithoutOutsideLinks() {
			for (EmfStoreDocument document : documents()) {
				links.addAll(outsideLinks(document));
			}
			links.forEach(link -> link.silently(link::takeOut));
		}

		@Override
		public void close() {
			links.stream().filter(link -> local.contains(link.element())).forEach(link -> link.silently(link::putBack));
		}
	}

	private List<EmfStoreLinkValues> outsideLinks(EmfStoreDocument document) {
		EObject root = document.isSaveNeeded() ? document.getRoot() : null;
		return root == null ? List.of()
				: EmfStoreLinkValues.find(root, target -> local.getModelElementId(target) == null
						&& !document.storedLinks().contains(EcoreUtil.getURI(target)));
	}

	// --- Saving ---

	/** Writes the local copy, with the changes of {@code saved}; those of other documents stay unsaved. */
	void save(Collection<EmfStoreDocument> saved, URI uri) throws EDocumentException {
		Exception failure;
		try (WithoutOutsideLinks links = new WithoutOutsideLinks()) {
			failure = write(saved);
		}
		if (failure != null) {
			String detail = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
			throw engine.diagnostic(EDocumentError.SAVE_FAILED, uri).value("detail", detail).cause(failure)
					.toException();
		}
		saved.forEach(EmfStoreDocument::isSaved);
	}

	private Exception write(Collection<EmfStoreDocument> saved) {
		synchronized (this) {
			look(null);
			Map<String, EmfStoreDocument> before = new LinkedHashMap<>(unsaved);
			unsaved.values().removeIf(saved::contains);
			try {
				if (!unsaved.isEmpty()) {
					Files.createDirectories(unsavedFile().getParent());
					Files.write(unsavedFile(), unsaved.keySet());
				}
				local.save();
				if (unsaved.isEmpty()) {
					Files.deleteIfExists(unsavedFile());
				}
			} catch (IOException | RuntimeException e) {
				unsaved.clear();
				unsaved.putAll(before);
				return e;
			}
		}
		return null;
	}

	/**
	 * Saves documents, and others of the project after asking.
	 *
	 * @param first   the documents to save, prepared already
	 * @param all     whether every other document with unsaved changes has to be saved, rather than those that
	 *                {@code first} needs
	 * @param uri     the document whose action this is
	 * @param options with the handler to ask
	 * @return the documents that were saved
	 * @throws EDocumentException EDOC-407 if the user doesn't agree; otherwise as {@link EmfStoreDocument#save}
	 */
	Set<EmfStoreDocument> saveWith(Collection<EmfStoreDocument> first, boolean all, URI uri, Map<String, ?> options)
			throws EDocumentException {
		Set<EmfStoreDocument> saving = new LinkedHashSet<>(first);
		List<EmfStoreDocument> others = all
				? othersUnsaved(saving)
				: neededToSave(saving);
		while (!others.isEmpty()) {
			confirm(others, "saved", uri, options);
			for (EmfStoreDocument other : others) {
				other.prepare(options);
			}
			saving.addAll(others);
			others = neededToSave(saving);
		}
		save(saving, uri);
		return saving;
	}

	/** @throws EDocumentException EDOC-407 unless the user agrees that the changes of {@code others} go the same way */
	void confirm(List<EmfStoreDocument> others, String action, URI uri, Map<String, ?> options)
			throws EDocumentException {
		List<String> names = others.stream().map(EmfStoreDocument::getDisplayName).toList();
		int last = names.size() - 1;
		EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.OTHER_UNSAVED_CHANGES, uri)
				.value("documents",
						last == 0 ? names.get(0) : String.join(", ", names.subList(0, last)) + " and " + names.get(last))
				.value("count", names.size()).value("action", action).build());
	}

	/** The file that lists the operations written with the project that no document has saved. */
	private Path unsavedFile() {
		return unsavedFile(local);
	}

	static Path unsavedFile(ESLocalProject local) {
		return EmfStoreDocumentEngine.workspaceFolder().resolve("bindery-unsaved")
				.resolve(local.getLocalProjectId().getId() + ".txt");
	}

	/** Undoes the changes that were written but not saved, when the application ended without closing their documents. */
	synchronized void recover() {
		try {
			if (!Files.exists(unsavedFile())) {
				return;
			}
			Set<String> ids = new LinkedHashSet<>(Files.readAllLines(unsavedFile()));
			ids.retainAll(operationIds());
			if (!ids.isEmpty()) {
				local.undoOperations(ids);
				local.save();
				Files.deleteIfExists(unsavedFile());
			}
			seen = local.getUncommittedOperationCount();
		} catch (IOException | ESDependentOperationsException | RuntimeException e) {
			// They stay, as pending changes the user can see.
		}
	}

	/** Undoes the changes of {@code discarded}, which {@link #neededToDiscard} has completed. */
	void discard(Collection<EmfStoreDocument> discarded) {
		List<EmfStoreDocument> others = documents().stream().filter(each -> !discarded.contains(each)).toList();
		boolean replaced;
		discarded.stream().flatMap(each -> outsideLinks(each).stream()).forEach(EmfStoreLinkValues::takeOut);
		try (WithoutOutsideLinks links = new WithoutOutsideLinks()) {
			replaced = undo(discarded, others);
		}
		if (replaced) {
			others.forEach(EmfStoreDocument::forgetHistory); // its commands hold elements that are gone
		}
		discarded.forEach(EmfStoreDocument::isDiscarded);
	}

	/** @return whether some elements of {@code others} were replaced */
	private synchronized boolean undo(Collection<EmfStoreDocument> discarded, List<EmfStoreDocument> others) {
		Set<String> ids = unsaved(discarded);
		if (!ids.isEmpty()) {
			List<EObject> roots = others.stream().map(EmfStoreDocument::getRoot).toList();
			List<String> all = new ArrayList<>(operationIds());
			Map<String, EObject> created = created();
			if (ids.containsAll(all.subList(all.size() - ids.size(), all.size()))) {
				local.undoLastOperations(ids.size()); // the last ones, as when no other document has changes
			} else {
				try {
					local.undoOperations(ids);
				} catch (ESDependentOperationsException e) {
					throw new IllegalStateException(e); // neededToDiscard says otherwise
				}
			}
			unsaved.keySet().removeAll(ids);
			forgetUndone();
			return !roots.equals(others.stream().map(EmfStoreDocument::getRoot).toList())
					|| created.entrySet().stream().anyMatch(each -> isReplaced(each.getKey(), each.getValue()));
		}
		return false;
	}

	/** The elements that changes not committed created, which undoing others' changes may make again. */
	private Map<String, EObject> created() {
		Map<String, EObject> created = new HashMap<>();
		for (ESElementChange change : local.getUncommittedChanges()) {
			EObject element = change.getKind() == Kind.CREATED ? local.getModelElement(change.getElementId()) : null;
			if (element != null) {
				created.put(change.getElementId().getId(), element);
			}
		}
		return created;
	}

	private boolean isReplaced(String id, EObject element) {
		EObject now = local.getModelElement(
				ESModelElementIdFactory.fromString(id));
		return now != null && now != element;
	}

	/** A change to the project's documents as such, such as New. */
	@FunctionalInterface
	interface Change {
		void run() throws EDocumentException;
	}

	/**
	 * Makes a change that belongs to {@code owner}, or is saved with the project if that is null, and takes it back if
	 * it fails.
	 *
	 * @param agree called after the change with the documents that have to be saved with it, if there are any
	 */
	void change(EmfStoreDocument owner, Runnable change, Change agree) throws EDocumentException {
		look(null);
		Set<String> before = operationIds();
		int made = 0;
		try {
			RunESCommand.run(() -> {
				change.run();
				return null;
			});
			synchronized (this) {
				if (owner != null) {
					look(owner);
				}
				seen = local.getUncommittedOperationCount();
				made = seen - before.size();
			}
			agree.run();
		} catch (EDocumentException | RuntimeException e) {
			int undone = local.getUncommittedOperationCount() - before.size();
			if (undone > 0) {
				local.undoLastOperations(undone);
			}
			synchronized (this) {
				forgetUndone();
			}
			if (undone > made) {
				documents.forEach(EmfStoreDocument::forgetHistory); // settling a document's links was undone too
			}
			throw e;
		}
		relocate();
	}

	// --- The server ---

	/** Share (OFF-01), once {@code by} and every other document with changes is saved. */
	void share(EmfStoreDocument by, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		ESUsersession session = connect(by, options);
		try {
			onServer(() -> local.shareProject(session, EmfStoreDocumentEngine.progress(monitor)));
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, by.address(), EDocumentError.SAVE_FAILED, "write");
		}
		address = address.project(local.getGlobalProjectId().getId());
		settled(by.getURI());
		relocate();
		documents.forEach(document -> document.fire(EDocumentListener::committed));
	}

	/** Commit (OFF-01), once {@code by} is saved: sends every saved change. */
	void commit(EmfStoreDocument by, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		connect(by, options);
		by.attachments().upload();
		Set<String> saved;
		boolean all;
		synchronized (this) {
			look(null);
			all = unsaved.isEmpty();
			saved = all ? new LinkedHashSet<>() : operationIds();
			saved.removeAll(unsaved.keySet());
		}
		boolean pending = all ? seen > 0 : !saved.isEmpty();
		String comment = by.comment(options);
		try (WithoutOutsideLinks links = new WithoutOutsideLinks()) {
			if (all) {
				onServer(() -> local.commit(comment, COMMIT, EmfStoreDocumentEngine.progress(monitor)));
			} else {
				onServer(() -> local.commitOperations(saved, comment, COMMIT, EmfStoreDocumentEngine.progress(monitor)));
			}
		} catch (ESException | RuntimeException e) {
			EDocumentException failure = engine.failure(e, by.address(), EDocumentError.SAVE_FAILED, "write");
			if (failure.getError() == EDocumentError.OUT_OF_DATE) {
				becameOutOfDate();
			}
			throw failure;
		}
		upToDate();
		synchronized (this) {
			forgetUndone();
		}
		save(List.of(), by.getURI());
		documents.forEach(document -> document.keys().forget());
		forgetSharing();
		if (pending) {
			documents.forEach(document -> document.fire(EDocumentListener::committed));
		}
	}

	/** Update (OFF-01), once every document other than {@code by} is saved. */
	void update(EmfStoreDocument by, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		connect(by, options);
		boolean undecided = hasKeysToDecide();
		if (receive(by, monitor, null)) {
			if (findKeyConflicts(by)) {
				throw keysNeeded(by, EDocumentError.MERGE_NEEDED);
			}
		} else if (undecided) {
			findKeyConflicts(by); // nothing new, so they still are
		}
	}

	/**
	 * Before Open says that a document isn't there: brings in the newest version, if no document is open here and the
	 * copy has no changes, so that nothing of the user's is touched.
	 *
	 * @return whether the copy was updated
	 */
	boolean updateIfUnused(Monitor monitor) {
		if (!documents.isEmpty() || !local.isShared() || local.hasUncommitedChanges() || local.getUsersession() == null
				|| !local.getUsersession().isLoggedIn()) {
			return false;
		}
		try {
			local.update(EmfStoreDocumentEngine.progress(monitor));
			local.save();
			return true;
		} catch (ESException | RuntimeException e) {
			return false; // then the document isn't in the copy there is
		}
	}

	/** Conflict resolution (SH-09): Update again, keeping theirs for the elements with these IDs. */
	void resolve(EmfStoreDocument by, Set<String> keepTheirs, Monitor monitor) throws EDocumentException {
		connect(by, null);
		receive(by, monitor, keepTheirs);
		documents.forEach(EmfStoreDocument::forgetHistory);
		settled(by.getURI());
		forgetSharing();
		findKeyConflicts(by);
	}

	/**
	 * Brings in the server's newer versions. With {@code keepTheirs}, conflicts are resolved as it says rather than
	 * failing (SH-09).
	 *
	 * @return whether there were any
	 */
	private boolean receive(EmfStoreDocument by, Monitor monitor, Set<String> keepTheirs) throws EDocumentException {
		Incoming incoming = new Incoming(keepTheirs);
		ESWorkspaceProvider.INSTANCE.addObserver(incoming);
		try {
			onServer(() -> local.update(ESVersionSpec.FACTORY.createHEAD(), incoming,
					EmfStoreDocumentEngine.progress(monitor)));
		} catch (ESConflictException e) {
			incoming.end();
			throw mergeNeeded(by, incoming, e);
		} catch (ESException | RuntimeException e) {
			incoming.end();
			throw engine.failure(e, by.address(), EDocumentError.UNREADABLE, "read");
		} finally {
			ESWorkspaceProvider.INSTANCE.removeObserver(incoming);
		}
		if (incoming.found != null) {
			incoming.end();
			throw mergeNeeded(by, incoming, null);
		}
		upToDate();
		received(by, incoming);
		forgetSharing();
		if (incoming.started) {
			for (EmfStoreDocument document : documents) {
				document.upgradeAgain(monitor);
			}
		}
		return incoming.started;
	}

	/** Update, Commit or Sync has brought the copy to the server's newest version, without a conflict. */
	private synchronized void upToDate() {
		outOfDate = false;
		reportedOutOfDate = false;
		conflicts = List.of();
	}

	/** Keeps what an update brought in, if anything, and tells listeners it ended. */
	private void received(EmfStoreDocument by, Incoming incoming) throws EDocumentException {
		if (!incoming.started) {
			return;
		}
		List<EmfStoreDocument> moved = List.of();
		try {
			documents.forEach(EmfStoreDocument::forgetHistory);
			if (documents.stream().anyMatch(document -> !document.isReadOnly())) {
				settled(by.getURI());
			} else {
				synchronized (this) {
					forgetUndone();
				}
			}
			moved = relocate();
		} finally {
			incoming.end();
		}
		moved.forEach(document -> document.fire(EDocumentListener::saved));
		documents().stream().filter(EmfStoreDocument::becameDeleted)
				.forEach(document -> document.fire(EDocumentListener::deleted));
	}

	/** Writes the local copy with everything in it saved, after a merge that left no operation as it was. */
	private void settled(URI uri) throws EDocumentException {
		synchronized (this) {
			unsaved.clear();
			seen = local.getUncommittedOperationCount();
		}
		save(documents(), uri);
	}

	/** Sync (OFF-01), once {@code by} and every other document with changes is saved. */
	void sync(EmfStoreDocument by, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		connect(by, options);
		by.attachments().upload();
		Incoming incoming = new Incoming(null);
		ESSyncResult result;
		ESWorkspaceProvider.INSTANCE.addObserver(incoming);
		try {
			String comment = by.comment(options);
			Duration timeout = by.syncTimeout(options);
			result = onServer(
					() -> syncInTime(by, comment, timeout, incoming, EmfStoreDocumentEngine.progress(monitor)));
		} catch (ESConflictException e) {
			incoming.end();
			throw mergeNeeded(by, incoming, e);
		} catch (ESCommitRefusedException e) {
			// The merge is done, and made a duplicate the user has to decide before the commit.
			upToDate();
			received(by, incoming);
			forgetSharing();
			findKeyConflicts(by);
			throw keysNeeded(by, EDocumentError.MERGE_NEEDED);
		} catch (ESException | RuntimeException e) {
			EDocumentException failure = engine.failure(e, by.address(), EDocumentError.SAVE_FAILED, "write");
			try {
				received(by, incoming);
			} catch (EDocumentException notKept) {
				failure.addSuppressed(notKept);
			}
			if (failure.getError() == EDocumentError.OUT_OF_DATE) {
				becameOutOfDate();
			}
			forgetSharing();
			throw failure;
		} finally {
			ESWorkspaceProvider.INSTANCE.removeObserver(incoming);
		}
		upToDate();
		received(by, incoming);
		settled(by.getURI());
		relocate(); // EMFStore gives another name to one of two documents with the same
		documents.forEach(document -> document.keys().forget());
		forgetSharing();
		if (result.isCommitted()) {
			documents.forEach(document -> document.fire(EDocumentListener::committed));
		}
	}

	/**
	 * Runs EMFStore's sync, which waits in line for the project. It starts again if it lost its hold on the project
	 * before the commit, as when the same account syncs from another client, while there is time.
	 */
	private ESSyncResult syncInTime(EmfStoreDocument by, String comment, Duration timeout, Incoming incoming,
			IProgressMonitor monitor) throws ESException {
		long deadline = System.nanoTime() + timeout.toNanos();
		long pause = SYNC_PAUSE_MILLIS;
		while (true) {
			long left = Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
			try {
				return local.sync(new ESSyncOptions().setLogMessage(comment).setUpdateCallback(incoming)
						.setCommitCheck((synced, duplicates, progress) -> refuseDuplicates(by)).setMaxLeaseWaitMs(left)
						.setMaxAttempts(1), monitor);
			} catch (ESLockExpiredException | ESNotLockOwnerException | ESUpdateRequiredException e) {
				if (System.nanoTime() - deadline >= 0 || monitor.isCanceled()) {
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

	/** Runs between Sync's update and its commit, while the server holds the project (SH-10). */
	private void refuseDuplicates(EmfStoreDocument by) throws ESCommitRefusedException {
		if (!duplicates(by.keys()).isEmpty()) {
			throw new ESCommitRefusedException(EDocumentError.DUPLICATE_KEY.getCode());
		}
	}

	/** Signs in, if needed, and makes the project's calls use the session. */
	ESUsersession connect(EmfStoreDocument by, Map<String, ?> options) throws EDocumentException {
		EmfStoreDocumentEngine.Server server = engine.signIn(by.address(), by.signInOptions(options));
		server.assign(local);
		return server.session;
	}

	@FunctionalInterface
	interface Call<T> {
		T run() throws ESException;
	}

	/** Runs a call that reaches the server; polling waits for it. */
	<T> T onServer(Call<T> call) throws ESException {
		synchronized (this) {
			acting++;
		}
		try {
			return call.run();
		} finally {
			int version;
			synchronized (this) {
				acting--;
				version = acting == 0 ? announced : -1;
				if (acting == 0) {
					announced = -1;
				}
			}
			updateWatch(); // Share may have shared the project
			if (version >= 0 && version > local.getBaseVersion().getIdentifier()) {
				becameOutOfDate();
			}
		}
	}

	// --- Change notification ---

	synchronized boolean isOutOfDate() {
		return outOfDate;
	}

	/**
	 * Has the server tell this project of new versions while a document in it is open, it is shared and the engine
	 * wants to know ({@link EmfStoreDocumentEngine#setPollInterval}). Does nothing if that is so already.
	 */
	void updateWatch() {
		boolean wanted = !documents.isEmpty() && local.isShared() && engine.notifiesOfChanges(this);
		ESProjectWatch ended = null;
		synchronized (watchLock) {
			if (watch != null && !wanted) {
				ended = watch;
				watch = null;
			}
			if (wanted && watch == null) {
				watch = local.watch((of, version, author) -> newVersion(version.getIdentifier()));
			}
		}
		if (ended != null) {
			ended.close();
		}
	}

	/** The server announced a version that another user made. */
	private void newVersion(int version) {
		synchronized (this) {
			if (documents.isEmpty()) {
				return;
			}
			if (acting > 0) {
				// What is under way may bring it in: onServer looks when that has ended.
				announced = version;
				return;
			}
		}
		if (local.getBaseVersion().getIdentifier() != version) {
			becameOutOfDate();
		}
	}

	private boolean isWatchConnected() {
		synchronized (watchLock) {
			return watch != null && watch.isConnected();
		}
	}

	/**
	 * Change notification where the server can't tell: asks it whether a newer version exists, once signed in, and
	 * tells listeners {@code serverChanged} as the documents become out of date. Best effort; skipped while an action
	 * that reaches the server is under way.
	 */
	void poll() {
		if (isWatchConnected()) {
			return;
		}
		synchronized (this) {
			if (documents.isEmpty() || acting > 0 || !local.isShared()) {
				return;
			}
		}
		ESUsersession session = local.getUsersession();
		if (session == null || !session.isLoggedIn()) {
			return;
		}
		boolean current;
		try {
			current = local.isUpdated();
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
			outOfDate = true;
			if (documents.isEmpty() || acting > 0) {
				return;
			}
			tell = !reportedOutOfDate;
			reportedOutOfDate = true;
		}
		if (tell) {
			documents.forEach(document -> document.fire(EDocumentListener::serverChanged));
		}
	}

	// --- Element states and conflicts ---

	/** @return the state of an element of the project against the server (SH-08) */
	synchronized EDocumentObjectState getObjectState(EObject object) {
		ESModelElementId id = local.getModelElementId(object);
		if (id == null) {
			return EDocumentObjectState.CLEAN;
		}
		for (EmfStoreConflicts.Found conflict : conflicts) {
			if (conflict.id().equals(id.getId())) {
				return EDocumentObjectState.CONFLICT;
			}
		}
		for (EmfStoreKeys.Found duplicate : keyConflicts()) {
			if (duplicate.duplicate().elements().contains(object)) {
				return EDocumentObjectState.CONFLICT;
			}
		}
		int count = local.getUncommittedOperationCount();
		if (states == null || statesAt != count) {
			states = new HashMap<>();
			local.getUncommittedChanges().forEach(this::record);
			statesAt = count;
		}
		return states.getOrDefault(id.getId(), EDocumentObjectState.CLEAN);
	}

	/** Marks an element that a pending change creates as new, and one it changes for its own sake as changed unless new. */
	private void record(ESElementChange change) {
		String id = change.getElementId().getId();
		switch (change.getKind()) {
		case CREATED -> states.put(id, EDocumentObjectState.NEW);
		case DELETED -> states.remove(id);
		default -> states.putIfAbsent(id, EDocumentObjectState.CHANGED);
		}
	}

	synchronized List<EmfStoreConflicts.Found> conflicts() {
		return conflicts;
	}

	private synchronized void forgetSharing() {
		states = null;
		statesAt = -1;
		keysToDecide = null;
		keyConflicts = null;
	}

	/** The duplicates to decide (SH-10): none until an action found some, and then as the model is now. */
	synchronized List<EmfStoreKeys.Found> keyConflicts() {
		if (keysToDecide == null) {
			return List.of();
		}
		int count = local.getUncommittedOperationCount();
		if (keyConflicts == null || keyConflictsAt != count) {
			keyConflicts = duplicates(keysToDecide);
			keyConflictsAt = count;
		}
		return keyConflicts;
	}

	/** Has {@link #keyConflicts} look again, after a choice that changed no operation. */
	synchronized void lookForKeyConflictsAgain() {
		keyConflicts = null;
	}

	/** Every document's duplicates, since Commit sends every document's changes. */
	private List<EmfStoreKeys.Found> duplicates(EmfStoreKeys keys) {
		return keys.find(local, folders().getDocuments().stream().map(EmfStoreFolders.Item::root).toList());
	}

	private synchronized boolean hasKeysToDecide() {
		return keysToDecide != null;
	}

	/** Looks for duplicates to decide, which the documents then list; @return whether there are any */
	private synchronized boolean findKeyConflicts(EmfStoreDocument by) {
		keyConflicts = null;
		keysToDecide = by.isReadOnly() ? null : by.keys();
		return !keyConflicts().isEmpty();
	}

	/** @throws EDocumentException EDOC-708 if there are duplicates to decide */
	void checkKeys(EmfStoreDocument by) throws EDocumentException {
		if (findKeyConflicts(by)) {
			throw keysNeeded(by, EDocumentError.DUPLICATE_KEY);
		}
	}

	/** EDOC-702 counts the duplicates; EDOC-708, which says that nothing was sent, counts my elements in them. */
	private EDocumentException keysNeeded(EmfStoreDocument by, EDocumentError error) {
		List<EmfStoreKeys.Found> found = keyConflicts();
		long count = error == EDocumentError.MERGE_NEEDED ? found.size()
				: found.stream().flatMap(f -> f.conflict().mine().stream()).distinct().count();
		return engine.diagnostic(error, by.getURI()).value("count", (int) count).toException();
	}

	/**
	 * EDOC-702, counting the elements in conflict between the pending changes and the server's newer versions, which
	 * the documents then list (SH-09).
	 */
	private EDocumentException mergeNeeded(EmfStoreDocument by, Incoming incoming, Throwable cause) {
		List<EmfStoreConflicts.Found> found = incoming.found == null ? List.of() : incoming.found;
		synchronized (this) {
			conflicts = found;
			states = null;
		}
		var diagnostic = engine.diagnostic(EDocumentError.MERGE_NEEDED, by.getURI()).value("count",
				Math.max(1, found.size()));
		return (cause == null ? diagnostic : diagnostic.cause(cause)).toException();
	}

	/** The longest first and later pauses before Sync starts again. */
	private static final long SYNC_PAUSE_MILLIS = 50;
	private static final long SYNC_LONGEST_PAUSE_MILLIS = 1000;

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
			if (!started && changed.getLocalProjectId().getId().equals(local.getLocalProjectId().getId())) {
				started = true;
				documents.forEach(document -> document.fire(EDocumentListener::updating));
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
			if (keepTheirs != null) {
				EmfStoreConflicts.resolve(changeConflict, keepTheirs);
				return true;
			}
			try {
				found = EmfStoreConflicts.find(local, changeConflict);
			} catch (RuntimeException e) {
				found = List.of();
			}
			return false;
		}

		/** Ends an update listeners were told of, however it ended. */
		void end() {
			if (started && !ended) {
				ended = true;
				documents.forEach(document -> document.fire(EDocumentListener::updated));
			}
		}
	}
}
