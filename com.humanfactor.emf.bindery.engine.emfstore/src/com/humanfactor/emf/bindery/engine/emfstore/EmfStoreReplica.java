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

import java.time.Instant;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.emfstore.client.ESReplica;
import org.eclipse.emf.emfstore.client.ESReplicaChange;
import org.eclipse.emf.emfstore.client.ESReplicaListener;
import org.eclipse.emf.emfstore.client.ESReplicaModel;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.common.model.ESModelElementIdFactory;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.model.versionspec.ESPrimaryVersionSpec;

import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentReplicaChange;
import com.humanfactor.emf.bindery.core.EDocumentReplicaListener;
import com.humanfactor.emf.bindery.core.EDocumentReplicaModel;

/** A replica of a project, on EMFStore's own (02-engines.md, Replicas). */
final class EmfStoreReplica implements EDocumentReplica, ESReplicaListener {

	private final EmfStoreDocumentEngine engine;
	private final EmfStoreAddress address;
	private final String name;
	private final EDocumentReplicaListener listener;
	/** Set before any caller or listener sees this replica. */
	private volatile ESReplica replica;
	/** The last problem of EMFStore's replica and what it is here, so that asking again gives the same exception. */
	private volatile Problem problem;

	private record Problem(ESException theirs, EDocumentException ours) {
	}

	EmfStoreReplica(EmfStoreDocumentEngine engine, EmfStoreAddress address, String name,
			EDocumentReplicaListener listener) {
		this.engine = engine;
		this.address = address;
		this.name = name;
		this.listener = listener;
	}

	/** EMFStore can call the listener before it has returned the replica, so both give it. */
	void bind(ESReplica opened) {
		replica = opened;
	}

	EmfStoreAddress address() {
		return address;
	}

	EDocumentDiagnostic.Builder diagnostic(EDocumentError error) {
		return EmfStoreDocumentEngine.diagnostic(error, address.toURI(), name);
	}

	EDocumentException failure(Throwable e) {
		return EmfStoreReplicas.failure(e, address, name, engine.upgraders());
	}

	@Override
	public URI getURI() {
		return address.toURI();
	}

	@Override
	public <T, E extends Exception> T read(Reader<T, E> reader) throws E {
		boolean[] entered = new boolean[1];
		try {
			return replica.read(model -> {
				entered[0] = true;
				return reader.read(new Model(model));
			});
		} catch (IllegalStateException e) {
			if (entered[0]) {
				throw e;
			}
			throw new IllegalStateException(e.getMessage(), getProblem());
		}
	}

	@Override
	public String getVersion() {
		return text(replica.getVersion());
	}

	private static String text(ESPrimaryVersionSpec version) {
		return String.valueOf(version.getIdentifier());
	}

	@Override
	public Instant getLastCurrent() {
		return replica.getLastCurrent();
	}

	@Override
	public EDocumentException getProblem() {
		ESException theirs = replica.getProblem();
		if (theirs == null) {
			return null;
		}
		Problem known = problem;
		if (known == null || known.theirs != theirs) {
			known = new Problem(theirs, failure(theirs));
			problem = known;
		}
		return known.ours;
	}

	@Override
	public void refresh(Monitor monitor) throws EDocumentException {
		try {
			replica.refresh();
		} catch (ESException e) {
			throw failure(e);
		}
	}

	@Override
	public void close() {
		replica.close();
		engine.closed(this);
	}

	// --- What EMFStore tells ---

	@Override
	public void changed(ESReplica changed, ESReplicaChange change) {
		bind(changed);
		if (listener != null) {
			Set<String> elements = change.getChangedElements().stream().map(ESModelElementId::getId)
					.collect(Collectors.toSet());
			listener.changed(this, new EDocumentReplicaChange(text(change.getPreviousVersion()),
					text(change.getVersion()), change.isReloaded(), elements, change.getChangedTypes()));
		}
	}

	@Override
	public void projectDeleted(ESReplica deleted) {
		bind(deleted);
		if (listener != null) {
			listener.deleted(this);
		}
	}

	/** What one read sees. */
	private record Model(ESReplicaModel model) implements EDocumentReplicaModel {

		@Override
		public EObject getRoot() {
			return model.getModelElements().isEmpty() ? null : model.getModelElements().get(0);
		}

		@Override
		public String getVersion() {
			return text(model.getVersion());
		}

		@Override
		public String getID(EObject element) {
			ESModelElementId id = model.getModelElementId(element);
			return id == null ? null : id.getId();
		}

		@Override
		public EObject getElement(String id) {
			return model.getModelElement(ESModelElementIdFactory.fromString(id));
		}
	}
}
