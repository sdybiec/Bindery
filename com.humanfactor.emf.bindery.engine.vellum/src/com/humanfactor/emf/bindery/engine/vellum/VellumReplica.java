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

import java.time.Instant;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;

import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentReplicaChange;
import com.humanfactor.emf.bindery.core.EDocumentReplicaListener;
import com.humanfactor.emf.bindery.core.EDocumentReplicaModel;
import com.humanfactor.emf.repository.clientkit.emf.follow.EmfFollower;

/** A replica of a project, on the client kit's follower (02-engines.md, Replicas). */
final class VellumReplica implements EDocumentReplica, EmfFollower.Listener {

	private final VellumReplicas replicas;
	private final VellumAddress address;
	private final EDocumentReplicaListener listener;
	/** Set before any caller or listener sees this replica. */
	private volatile EmfFollower follower;
	/** The follower's last problem and what it is here, so that asking again gives the same exception. */
	private volatile Problem problem;

	private record Problem(RuntimeException theirs, EDocumentException ours) {
	}

	VellumReplica(VellumReplicas replicas, VellumAddress address, EDocumentReplicaListener listener) {
		this.replicas = replicas;
		this.address = address;
		this.listener = listener;
	}

	/** The follower can call its listener before it has been returned, so both give it. */
	void bind(EmfFollower opened) {
		follower = opened;
	}

	@Override
	public URI getURI() {
		return address.toURI();
	}

	@Override
	public <T, E extends Exception> T read(Reader<T, E> reader) throws E {
		boolean[] entered = new boolean[1];
		try {
			return follower.read(model -> {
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
		return follower.version().value();
	}

	@Override
	public Instant getLastCurrent() {
		return follower.lastCurrent();
	}

	@Override
	public EDocumentException getProblem() {
		RuntimeException theirs = follower.problem();
		if (theirs == null) {
			return null;
		}
		Problem known = problem;
		if (known == null || known.theirs != theirs) {
			known = new Problem(theirs, replicas.failure(theirs, address));
			problem = known;
		}
		return known.ours;
	}

	@Override
	public void refresh(Monitor monitor) throws EDocumentException {
		try {
			follower.refresh();
		} catch (RuntimeException e) {
			if (e instanceof IllegalStateException && follower.problem() != e) {
				throw e; // called from a reader, or closed: the follower didn't try
			}
			throw replicas.failure(e, address);
		}
	}

	@Override
	public void close() {
		follower.close();
		replicas.closed(this);
	}

	// --- What the follower tells ---

	@Override
	public void changed(EmfFollower changed, EmfFollower.Change change) {
		bind(changed);
		if (listener != null) {
			listener.changed(this, new EDocumentReplicaChange(change.previous().value(), change.version().value(),
					change.reloaded(), change.elementIds(), change.types()));
		}
	}

	@Override
	public void deleted(EmfFollower deleted) {
		bind(deleted);
		if (listener != null) {
			listener.deleted(this);
		}
	}

	/** What one read sees. */
	private record Model(EmfFollower.Model model) implements EDocumentReplicaModel {

		@Override
		public EObject getRoot() {
			return model.resource().getContents().isEmpty() ? null : model.resource().getContents().get(0);
		}

		@Override
		public String getVersion() {
			return model.version().value();
		}

		@Override
		public String getID(EObject element) {
			return model.id(element);
		}

		@Override
		public EObject getElement(String id) {
			return model.element(id);
		}
	}
}
