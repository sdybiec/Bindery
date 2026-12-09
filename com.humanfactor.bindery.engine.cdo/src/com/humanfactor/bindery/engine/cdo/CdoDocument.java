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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.session.CDOSessionInvalidationEvent;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.transaction.CDOTransactionConflictEvent;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitConflictException;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.cdo.util.LockTimeoutException;
import org.eclipse.emf.cdo.util.StaleRevisionLockException;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.cdo.view.CDOViewInvalidationEvent;
import org.eclipse.emf.common.command.CommandStack;
import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.net4j.util.event.IEvent;
import org.eclipse.net4j.util.event.IListener;

import com.humanfactor.bindery.core.AdapterFactoryProvider;
import com.humanfactor.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.bindery.core.EDocument;
import com.humanfactor.bindery.core.EDocumentAttachments;
import com.humanfactor.bindery.core.EDocumentCommandStack;
import com.humanfactor.bindery.core.EDocumentEditingDomainFactory;
import com.humanfactor.bindery.core.EDocumentEngine;
import com.humanfactor.bindery.core.EDocumentError;
import com.humanfactor.bindery.core.EDocumentException;
import com.humanfactor.bindery.core.EDocumentListener;
import com.humanfactor.bindery.core.EDocumentListeners;
import com.humanfactor.bindery.core.EDocumentObjectState;
import com.humanfactor.bindery.core.EDocumentWarningHandler;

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
	private boolean open;
	/** The user who made the last commit this session heard of from elsewhere, for EDOC-701. */
	private volatile String lastCommitter;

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
		EDocumentCommandStack commandStack = new BasicEDocumentCommandStack();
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
		open = true;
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
		return rootResource;
	}

	@Override
	public EObject getRoot() {
		return rootResource == null || rootResource.getContents().isEmpty() ? null : rootResource.getContents().get(0);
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
			transaction().rollback();
			stack().flush();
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
			readOnly = false;
		} else {
			transaction().rollback();
		}
		rootResource = (CDOResource) view.getResource(target.path());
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
			transaction().rollback();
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
			throw commitFailure(e);
		}
		if (transaction == view) {
			stack().saveIsDone();
		}
		attachments.saved();
	}

	private EDocumentException commitFailure(Exception e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof CommitConflictException) {
				String user = lastCommitter;
				return engine.diagnostic(EDocumentError.COMMIT_REFUSED, uri)
						.value("user", user == null || user.isEmpty() ? "another user" : user).cause(e).toException();
			}
			if (t instanceof LockTimeoutException || t instanceof StaleRevisionLockException) {
				return engine.diagnostic(EDocumentError.LOCKED, uri).value("element", "An element")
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

	/** Changes another user committed reached this view (ON-03, SH-06): listeners hear {@code updated} (SPI-11). */
	private void viewEvent(IEvent event) {
		if (open && (event instanceof CDOViewInvalidationEvent || event instanceof CDOTransactionConflictEvent)) {
			listeners.fire(l -> l.updated(this));
		}
	}

	private void sessionEvent(IEvent event) {
		if (event instanceof CDOSessionInvalidationEvent invalidation && invalidation.getLocalTransaction() == null) {
			lastCommitter = invalidation.getUserID();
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
