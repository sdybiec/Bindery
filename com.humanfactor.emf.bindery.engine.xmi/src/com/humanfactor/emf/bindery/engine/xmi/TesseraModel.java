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

import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;

import com.humanfactor.emf.partitioning.core.DefaultPartitionManager;
import com.humanfactor.emf.partitioning.core.Partition;
import com.humanfactor.emf.partitioning.strategy.PartitioningStrategy;

/**
 * One document's Tessera partition manager (FS-03), over the document's partition folder.
 * <p>
 * The manager's resources keep the URIs of the folder it was created for, its <em>base</em>. Save As...
 * moves the document to another folder by mapping the base to it in the resource set's URI converter,
 * so every partition and index file Tessera reads or writes from then on is in the new folder, and the
 * open model, its proxies and the editing domain's commands stay as they are.
 */
final class TesseraModel {

	private final DefaultPartitionManager manager;
	private final URI base;
	private URI folder;
	private Partition root;

	/**
	 * @param folder     the partition folder, without a trailing slash
	 * @param boundaries the containment references the model is fragmented on
	 */
	TesseraModel(URI folder, List<EReference> boundaries) {
		this.base = folder;
		this.folder = folder;
		this.manager = new DefaultPartitionManager(folder);
		PartitioningStrategy.Builder strategy = PartitioningStrategy.newBuilder();
		boundaries.forEach(strategy::fragmentOn);
		manager.setStrategy(strategy.build());
	}

	DefaultPartitionManager manager() {
		return manager;
	}

	ResourceSet resourceSet() {
		return manager.resourceSet();
	}

	/** @return where the partitions are on disk now */
	URI folder() {
		return folder;
	}

	/** @return the root partition, or {@code null} while the document is still one XMI file */
	Partition root() {
		return root;
	}

	/** @return whether the document is partitioned, rather than a plain file waiting for Save As... */
	boolean isPartitioned() {
		return root != null;
	}

	/** Open: attaches the model whose root partition is {@code rootId}. */
	Partition attach(String rootId) {
		root = manager.attachModel(rootId);
		return root;
	}

	/** New and Save As...: fragments the model in {@code monolith} into partitions and writes them. */
	Partition partition(Resource monolith) {
		root = manager.partition(monolith);
		return root;
	}

	/** Save As...: reads and writes the partitions in {@code newFolder} from now on. */
	void moveTo(URI newFolder) {
		Map<URI, URI> map = manager.resourceSet().getURIConverter().getURIMap();
		URI from = base.appendSegment("");
		if (newFolder.equals(base)) {
			map.remove(from);
		} else {
			map.put(from, newFolder.appendSegment(""));
		}
		folder = newFolder;
	}

	/** @return the partition ID of a partition resource, for messages; its file name otherwise */
	String partitionId(URI partitionUri) {
		for (Partition partition : manager.partitions()) {
			if (partition.resource() != null && partitionUri.equals(partition.resource().getURI())) {
				return partition.id();
			}
		}
		return URI.decode(partitionUri.trimFileExtension().lastSegment());
	}

	/**
	 * Close, and Save As... to one file: drops the model from Tessera's bookkeeping and leaves its files as
	 * they are. The document is no longer partitioned afterwards.
	 */
	void release() {
		if (root != null) {
			manager.releaseModel(root);
			root = null;
		}
	}
}
