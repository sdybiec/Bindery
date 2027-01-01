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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.CDOState;
import org.eclipse.emf.cdo.common.branch.CDOBranchManager;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfoManager;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDProvider;
import org.eclipse.emf.cdo.common.id.CDOIDTemp;
import org.eclipse.emf.cdo.common.lob.CDOLobStore;
import org.eclipse.emf.cdo.common.model.CDOModelUtil;
import org.eclipse.emf.cdo.common.model.CDOPackageRegistry;
import org.eclipse.emf.cdo.common.protocol.CDODataInput;
import org.eclipse.emf.cdo.common.protocol.CDODataOutput;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDOListFactory;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionFactory;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.eresource.CDOResourceFolder;
import org.eclipse.emf.cdo.spi.common.protocol.CDODataInputImpl;
import org.eclipse.emf.cdo.spi.common.protocol.CDODataOutputImpl;
import org.eclipse.emf.cdo.spi.common.revision.CDORevisionUnchunker;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.internal.cdo.view.AbstractCDOView;
import org.eclipse.emf.internal.cdo.view.CDOStateMachine;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOSession;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.net4j.util.io.ExtendedDataInput;
import org.eclipse.net4j.util.io.ExtendedDataOutput;

/**
 * The uncommitted edits of a transaction, as a recovery file holds them (EDOC-408; 02-engines.md, CDO engine, Recovery
 * files): each element added, each changed one with the revision it was changed from, and that revision of each removed
 * one. With those, {@link #restore} puts a new transaction into the state the old one was in.
 * <p>
 * Each revision is whole rather than a list of changes, so that what comes back doesn't depend on what the server has
 * by then.
 */
@SuppressWarnings("restriction")
final class CdoEdits {

	/** A changed element: what it was changed from, and what it is now. */
	private record Change(InternalCDORevision base, InternalCDORevision mine) {
	}

	private final List<InternalCDORevision> added = new ArrayList<>();
	private final List<Change> changed = new ArrayList<>();
	private final List<InternalCDORevision> removed = new ArrayList<>();

	private CdoEdits() {
	}

	/**
	 * The edits {@code transaction} has now, for {@link #write} under the same lock: the revisions are its own.
	 * <p>
	 * The folders and files of the repository aren't edits of the user: a Save adds attachment content and linked
	 * documents, and takes them out again if it fails.
	 */
	static CdoEdits of(InternalCDOTransaction transaction) {
		CdoEdits edits = new CdoEdits();
		Map<InternalCDOObject, InternalCDORevision> clean = transaction.getCleanRevisions();
		for (CDOObject object : transaction.getNewObjects().values()) {
			if (!CDOModelUtil.isResourceNode(object.eClass())) {
				edits.added.add((InternalCDORevision) object.cdoRevision());
			}
		}
		CDOID root = transaction.getSession().getRepositoryInfo().getRootResourceID();
		for (CDOObject object : transaction.getDirtyObjects().values()) {
			if (!(object instanceof CDOResourceFolder) && !object.cdoID().equals(root)) {
				InternalCDORevision base = base(clean, object);
				InternalCDORevision mine = ((InternalCDORevision) object.cdoRevision()).copy();
				mine.convertEObjects(transaction);
				if (!mine.compare(base).isEmpty()) { // or the user took the change back
					edits.changed.add(new Change(base, mine));
				}
			}
		}
		for (CDOObject object : transaction.getDetachedObjects().values()) {
			InternalCDORevision base = base(clean, object);
			if (!CDOModelUtil.isResourceNode(base.getEClass())) {
				edits.removed.add(base);
			}
		}
		return edits;
	}

	private static InternalCDORevision base(Map<InternalCDOObject, InternalCDORevision> clean, CDOObject object) {
		InternalCDORevision base = clean.get(object);
		if (base == null) {
			throw new IllegalStateException("CDO doesn't know what " + object + " was changed from");
		}
		return base;
	}

	boolean isEmpty() {
		return added.isEmpty() && changed.isEmpty() && removed.isEmpty();
	}

	/** @return these edits as a commit sent to the server, to find out whether the server took it */
	CdoSentCommit toSentCommit(InternalCDOTransaction transaction) {
		Map<CDOID, InternalCDORevision> newOnes = new LinkedHashMap<>();
		added.forEach(each -> newOnes.put(each.getID(), each));
		Map<CDOID, InternalCDORevision> changes = new LinkedHashMap<>();
		changed.forEach(each -> changes.put(each.mine.getID(), each.mine));
		Set<CDOID> detached = new HashSet<>();
		removed.forEach(each -> detached.add(each.getID()));
		return new CdoSentCommit(transaction, newOnes, changes, detached);
	}

	// --- Restoring ---

	/**
	 * Makes these the edits of {@code transaction}, which has none. An element that the server has in a newer version
	 * than the one it was changed from becomes a conflict, as it does when that version arrives while the document is
	 * open (SH-09).
	 *
	 * @param settled the elements whose newer version is the user's own commit, which are no conflicts
	 */
	void restore(InternalCDOTransaction transaction, Set<CDOID> settled) {
		Map<CDOID, InternalCDORevision> bases = new LinkedHashMap<>();
		changed.forEach(each -> bases.put(each.base.getID(), each.base));
		removed.forEach(each -> bases.put(each.getID(), each));
		Map<CDOID, CDORevision> heads = heads(transaction, new ArrayList<>(bases.keySet()));

		Set<CDOID> gone = new HashSet<>();
		removed.forEach(each -> gone.add(each.getID()));
		Map<CDOID, InternalCDOObject> objects = new HashMap<>();
		List<InternalCDOObject> behind = new ArrayList<>();
		for (InternalCDORevision base : bases.values()) {
			CDOID id = base.getID();
			CDORevision head = heads.get(id);
			InternalCDOObject object = head == null ? newObject(transaction, base, CDOState.CLEAN)
					: (InternalCDOObject) transaction.getObject(id);
			objects.put(id, object);
			if (head == null || !isSame(head, base)) {
				object.cdoInternalSetRevision(base);
				object.cdoInternalSetState(CDOState.CLEAN);
				behind.add(object);
			}
		}
		behind.forEach(InternalCDOObject::cdoInternalPostLoad);

		add(transaction);

		List<CDOIDAndVersion> detached = new ArrayList<>();
		for (InternalCDORevision base : removed) {
			InternalCDOObject object = objects.get(base.getID());
			transaction.getCleanRevisions().put(object, base);
			// CDO detaches what an element contains along with it, but the user may have moved that elsewhere before.
			object.cdoInternalSetRevision(withoutOthers(base, gone));
			object.cdoInternalSetState(CDOState.CLEAN);
			detached.add(base);
		}
		List<CDORevisionKey> changes = new ArrayList<>();
		for (Change each : changed) {
			InternalCDORevisionDelta delta = each.mine.compare(each.base);
			if (!delta.isEmpty()) {
				changes.add(delta);
			}
		}
		transaction.applyChangeSet(CDORevisionUtil.createChangeSetData(List.of(), changes, detached), bases::get,
				transaction, null, false);

		for (CDORevisionKey change : changes) {
			CDOID id = change.getID();
			InternalCDOObject object = objects.get(id);
			// CDO needs it to tell whether a later edit undoes the change, and for the conflicts' values.
			transaction.getCleanRevisions().put(object, bases.get(id));
			CDORevision head = heads.get(id);
			if (settled.contains(id) || head != null && isSame(head, bases.get(id))) {
				continue;
			}
			if (head == null) {
				((AbstractCDOView) transaction).removeObject(id);
				CDOStateMachine.INSTANCE.detachRemote(object);
			} else {
				CDOStateMachine.INSTANCE.invalidate(object, null);
			}
		}
	}

	private static Map<CDOID, CDORevision> heads(InternalCDOTransaction transaction, List<CDOID> ids) {
		Map<CDOID, CDORevision> heads = new HashMap<>();
		if (!ids.isEmpty()) {
			for (CDORevision head : transaction.getSession().getRevisionManager().getRevisions(ids,
					transaction.getBranch().getHead(), CDORevision.UNCHUNKED, CDORevision.DEPTH_NONE, true)) {
				if (head != null) {
					heads.put(head.getID(), head);
				}
			}
		}
		return heads;
	}

	private static boolean isSame(CDORevision one, CDORevision other) {
		return one.getVersion() == other.getVersion() && one.getBranch() == other.getBranch();
	}

	private static InternalCDOObject newObject(InternalCDOTransaction transaction, InternalCDORevision revision,
			CDOState state) {
		InternalCDOObject object = ((AbstractCDOView) transaction).newInstance(revision.getEClass());
		object.cdoInternalSetView(transaction);
		object.cdoInternalSetID(revision.getID());
		object.cdoInternalSetRevision(revision);
		object.cdoInternalSetState(state);
		transaction.registerObject(object);
		return object;
	}

	/** Adds the new elements, under the IDs they had, and has CDO make other IDs for those to come. */
	private void add(InternalCDOTransaction transaction) {
		List<InternalCDOObject> attached = new ArrayList<>();
		for (InternalCDORevision each : added) {
			if (!each.getID().isTemporary()) {
				// The client made the ID; if the server took the commit, the element may be loaded already.
				((AbstractCDOView) transaction).removeObject(each.getID());
			}
			InternalCDORevision revision = each.copy();
			revision.setBranchPoint(transaction.getBranch().getHead());
			revision.setVersion(0);
			attached.add(newObject(transaction, revision, CDOState.NEW));
		}
		for (InternalCDOObject object : attached) {
			object.cdoInternalPostLoad();
			transaction.registerAttached(object, true);
		}
		skipIds(transaction);
	}

	/**
	 * Has CDO make other IDs for the elements to come than those of the new elements that {@code transaction} has now.
	 * It counts from the start again after a rollback, and a second element with an ID replaces the first.
	 */
	static void skipIds(InternalCDOTransaction transaction) {
		int last = 0;
		for (CDOID id : transaction.getNewObjects().keySet()) {
			if (id instanceof CDOIDTemp temporary) {
				last = Math.max(last, Integer.parseInt(temporary.toURIFragment()));
			}
		}
		for (int i = 0; i < last; i++) {
			transaction.createIDForNewObject(null);
		}
	}

	/** @return a copy of {@code revision} that contains only the elements in {@code ids} */
	private static InternalCDORevision withoutOthers(InternalCDORevision revision, Set<CDOID> ids) {
		InternalCDORevision copy = revision.copy();
		for (EStructuralFeature feature : copy.getClassInfo().getAllPersistentFeatures()) {
			if (!(feature instanceof EReference reference) || !reference.isContainment()) {
				continue;
			}
			if (feature.isMany()) {
				List<?> list = copy.getListOrNull(feature);
				if (list != null) {
					for (int i = list.size() - 1; i >= 0; i--) {
						if (!ids.contains(list.get(i))) {
							list.remove(i);
						}
					}
				}
			} else if (copy.getValue(feature) instanceof CDOID id && !ids.contains(id)) {
				copy.setValue(feature, null);
			}
		}
		return copy;
	}

	// --- Reading and writing ---

	/**
	 * Writes the edits without asking the server for anything. The caller has had the transaction's lock since
	 * {@link #of}.
	 */
	void write(CDODataOutput out) throws IOException {
		Set<String> packages = new TreeSet<>();
		added.forEach(each -> packages.add(each.getEClass().getEPackage().getNsURI()));
		changed.forEach(each -> packages.add(each.mine.getEClass().getEPackage().getNsURI()));
		out.writeInt(packages.size());
		for (String each : packages) {
			out.writeString(each);
		}
		out.writeInt(added.size());
		for (InternalCDORevision each : added) {
			out.writeCDORevision(each, CDORevision.UNCHUNKED);
		}
		out.writeInt(changed.size());
		for (Change each : changed) {
			out.writeCDORevision(each.base, CDORevision.UNCHUNKED);
			out.writeCDORevision(each.mine, CDORevision.UNCHUNKED);
		}
		out.writeInt(removed.size());
		for (InternalCDORevision each : removed) {
			out.writeCDORevision(each, CDORevision.UNCHUNKED);
		}
	}

	static CdoEdits read(CDODataInput in) throws IOException {
		CDOPackageRegistry registry = in.getPackageRegistry();
		for (int i = in.readInt(); i > 0; i--) {
			String uri = in.readString();
			if (registry.getEPackage(uri) == null) {
				// The repository gets it with the commit, such as that of an upgrade (SPI-05).
				EPackage known = EPackage.Registry.INSTANCE.getEPackage(uri);
				if (known == null) {
					throw new IOException("the package " + uri + " isn't installed");
				}
				registry.putEPackage(known);
			}
		}
		CdoEdits edits = new CdoEdits();
		for (int i = in.readInt(); i > 0; i--) {
			edits.added.add((InternalCDORevision) in.readCDORevision(false));
		}
		for (int i = in.readInt(); i > 0; i--) {
			InternalCDORevision base = (InternalCDORevision) in.readCDORevision();
			edits.changed.add(new Change(base, (InternalCDORevision) in.readCDORevision(false)));
		}
		for (int i = in.readInt(); i > 0; i--) {
			edits.removed.add((InternalCDORevision) in.readCDORevision());
		}
		return edits;
	}

	static CDODataOutput output(InternalCDOTransaction transaction, ExtendedDataOutput out) {
		return new CDODataOutputImpl(out) {
			@Override
			public InternalCDOSession getSession() {
				return transaction.getSession();
			}

			@Override
			public CDOIDProvider getIDProvider() {
				return transaction;
			}

			@Override
			public CDOPackageRegistry getPackageRegistry() {
				return getSession().getPackageRegistry();
			}

			@Override
			public CDORevisionUnchunker getRevisionUnchunker() {
				return getSession();
			}

			@Override
			protected boolean isXCompression() {
				return true;
			}
		};
	}

	static CDODataInput input(InternalCDOTransaction transaction, ExtendedDataInput in) {
		InternalCDOSession session = transaction.getSession();
		return new CDODataInputImpl(in) {
			@Override
			public InternalCDOSession getSession() {
				return session;
			}

			@Override
			public CDOPackageRegistry getPackageRegistry() {
				return session.getPackageRegistry();
			}

			@Override
			protected CDOBranchManager getBranchManager() {
				return session.getBranchManager();
			}

			@Override
			protected CDOCommitInfoManager getCommitInfoManager() {
				return session.getCommitInfoManager();
			}

			@Override
			protected CDORevisionFactory getRevisionFactory() {
				return session.getRevisionManager().getFactory();
			}

			@Override
			protected CDOLobStore getLobStore() {
				return session.getLobStore();
			}

			@Override
			protected CDOListFactory getListFactory() {
				return CDOListFactory.DEFAULT;
			}

			@Override
			protected boolean isXCompression() {
				return true;
			}
		};
	}
}
