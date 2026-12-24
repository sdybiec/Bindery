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

import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.common.security.NoPermissionException;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.cdo.util.DanglingReferenceException;
import org.eclipse.emf.cdo.util.LockTimeoutException;
import org.eclipse.emf.cdo.util.OptimisticLockingException;
import org.eclipse.emf.cdo.util.ReferentialIntegrityException;
import org.eclipse.emf.cdo.util.StaleRevisionLockException;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;

import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentDetails;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;

/**
 * Details and deletion of CDO resources, on the {@code MAIN} branch (ADM-01, ADM-02; 02-engines.md, CDO engine,
 * Administration). It always works on the server, whatever {@link CdoDocumentEngine#OPTION_OFFLINE} says.
 */
final class CdoAdministration implements EDocumentAdministration {

	private final CdoDocumentEngine engine;

	CdoAdministration(CdoDocumentEngine engine) {
		this.engine = engine;
	}

	@Override
	public EDocumentDetails getDetails(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		CdoAddress address = checkAddress(uri);
		CDONet4jSession session = engine.session(address, options);
		try {
			return read(session, address);
		} finally {
			engine.release(address);
		}
	}

	/** Reads the root element alone. Finding the last commit could mean searching all of the repository's commits. */
	private EDocumentDetails read(CDONet4jSession session, CdoAddress address) throws EDocumentException {
		CDOView view = null;
		try {
			view = session.openView();
			CDOResource resource = resource(view, address);
			String metamodel = resource.getContents().isEmpty() ? null
					: resource.getContents().get(0).eClass().getEPackage().getNsURI();
			return new EDocumentDetails(address.toURI(), null, null, metamodel);
		} catch (RuntimeException e) {
			throw engine.failure(e, address.toURI(), address.server());
		} finally {
			if (view != null) {
				view.close();
			}
		}
	}

	@Override
	public void delete(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		CdoAddress address = checkAddress(uri);
		synchronized (engine) {
			checkClosed(address);
			CDONet4jSession session = engine.session(address, options);
			try {
				read(session, address); // EDOC-101 before asking
				EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.DELETE_DOCUMENT, address.toURI())
						.value("server", address.server()).build());
				checkClosed(address); // the handler may have let the user open it
				delete(session, address);
			} finally {
				engine.release(address);
			}
		}
	}

	private void delete(CDONet4jSession session, CdoAddress address) throws EDocumentException {
		CDOTransaction transaction = null;
		try {
			transaction = session.openTransaction();
			CDOResource resource = resource(transaction, address);
			checkNotLocked(session, transaction, resource, address);
			resource.delete(null);
			transaction.commit();
		} catch (CommitException | IOException | RuntimeException e) {
			throw notDeleted(e, address);
		} finally {
			if (transaction != null) {
				transaction.close(); // drops the deletion if it wasn't committed
			}
		}
	}

	/**
	 * EDOC-704 if another user holds a lock in the document, rather than waiting for CDO's lock timeout, as Save does.
	 * This loads the whole document, which deleting it does too, and asks the server once for its locks.
	 */
	private void checkNotLocked(CDONet4jSession session, CDOTransaction transaction, CDOResource resource,
			CdoAddress address) throws EDocumentException {
		Map<CDOID, CDOObject> objects = new HashMap<>();
		objects.put(resource.cdoID(), resource);
		for (Iterator<EObject> all = resource.getAllContents(); all.hasNext();) {
			CDOObject object = CDOUtil.getCDOObject(all.next());
			objects.put(object.cdoID(), object);
		}
		for (CDOLockState state : transaction.getLockStates(objects.keySet())) {
			if (state != null && !CdoDocument.owners(state).isEmpty()) {
				CDOObject locked = objects.get(state.getID());
				throw engine.diagnostic(EDocumentError.LOCKED, address.toURI())
						.value("element", locked == null || locked == resource ? engine.getDisplayName(address.toURI())
								: CdoDocument.reflectiveLabel(CDOUtil.getEObject(locked)))
						.value("user", CdoDocument.lockOwner(session, state)).toException();
			}
		}
	}

	private EDocumentException notDeleted(Exception e, CdoAddress address) {
		URI uri = address.toURI();
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof NoPermissionException) {
				return engine.diagnostic(EDocumentError.ACCESS_DENIED, uri).value("permission", "write").cause(e)
						.toException();
			}
			if (t instanceof LockTimeoutException || t instanceof StaleRevisionLockException
					|| t instanceof OptimisticLockingException) {
				return engine.diagnostic(EDocumentError.LOCKED, uri).value("element", "An element")
						.value("user", "another user").cause(e).toException();
			}
		}
		for (Throwable t = e; t != null; t = t.getCause()) {
			// Refused by a repository that ensures referential integrity, or by CDO's client for a two-way reference.
			if (t instanceof ReferentialIntegrityException || t instanceof DanglingReferenceException) {
				return engine.diagnostic(EDocumentError.NOT_DELETED, uri)
						.value("detail", "other documents refer to its elements").cause(e).toException();
			}
		}
		EDocumentException failure = engine.failure(e, uri, address.server());
		if (failure.getError() != EDocumentError.UNREADABLE) {
			return failure;
		}
		String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		return engine.diagnostic(EDocumentError.NOT_DELETED, uri).value("detail", detail).cause(e).toException();
	}

	/** @throws EDocumentException EDOC-101 if the repository has nothing at {@code address}; EDOC-102 for a folder */
	private CDOResource resource(CDOView view, CdoAddress address) throws EDocumentException {
		CDOResourceNode node = CdoDocument.node(view, address.path());
		if (node instanceof CDOResource resource) {
			return resource;
		}
		if (node != null) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, address.toURI()).value("engine", engine.getName())
					.toException();
		}
		throw engine.diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
	}

	/** EDOC-102 for a repository, and for the reserved folder that holds attachment content. */
	private CdoAddress checkAddress(URI uri) throws EDocumentException {
		CdoAddress address = engine.checkAddress(uri);
		if (CdoNamespace.RESERVED.equals(address.segments().get(0))) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, uri).value("engine", engine.getName()).toException();
		}
		return address;
	}

	private void checkClosed(CdoAddress address) throws EDocumentException {
		if (engine.isOpen(address.toURI())) {
			throw engine.diagnostic(EDocumentError.ALREADY_OPEN, address.toURI()).toException();
		}
	}
}
