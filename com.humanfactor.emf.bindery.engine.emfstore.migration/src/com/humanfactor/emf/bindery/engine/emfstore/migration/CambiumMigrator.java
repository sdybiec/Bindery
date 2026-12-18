/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.migration;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.emfstore.internal.migration.EMFStoreMigrationException;
import org.eclipse.emf.emfstore.internal.migration.EMFStoreMigrator;

import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.ModelEvolutionException;
import com.humanfactor.emf.upgrade.ResourceLoadException;

/**
 * The migrator EMFStore runs over stored projects (02-engines.md, EMFStore engine, Upgrading; SPI-05): a server's at
 * startup and, through Bindery's EMFStore engine, a client's local copies before its workspace opens. It upgrades
 * project states, and the operations in their history, with the Cambium upgraders registered with
 * {@link XmiUpgrading#getDefault()}.
 * <p>
 * EMFStore hands it every project state and change package file; this works on them one project folder at a time, so
 * a project's states, history and checksums stay in step.
 */
public class CambiumMigrator implements EMFStoreMigrator {

	private final XmiUpgrading upgrading;

	/** The migrator EMFStore makes from its extension: it uses {@link XmiUpgrading#getDefault()}. */
	public CambiumMigrator() {
		this(XmiUpgrading.getDefault());
	}

	/** @param upgrading the upgraders to use */
	public CambiumMigrator(XmiUpgrading upgrading) {
		this.upgrading = upgrading;
	}

	/**
	 * @return the files this can't handle, as EMFStore's contract asks: none, unless EMFStore hands it operations from
	 *         a server that keeps change packages in files, one operation at a time. Then it refuses them all, since
	 *         upgrading states without their history would leave the two out of step.
	 */
	@Override
	public Set<URI> canHandle(Set<URI> uris) {
		Set<URI> refused = new LinkedHashSet<>();
		for (URI uri : uris) {
			if (!uri.isFile() || !ProjectFiles.isMigrated(uri.lastSegment())) {
				refused.add(uri);
			}
		}
		return refused.isEmpty() ? refused : new LinkedHashSet<>(uris);
	}

	@Override
	public Set<URI> needsMigration(Set<URI> uris) {
		Set<URI> needed = new LinkedHashSet<>();
		if (upgrading.isEmpty()) {
			return needed;
		}
		for (Map.Entry<Path, Set<URI>> project : byFolder(uris).entrySet()) {
			try {
				if (new ProjectFiles(project.getKey(), upgrading).needsUpgrade()) {
					needed.addAll(project.getValue());
				}
			} catch (IOException e) {
				needed.addAll(project.getValue()); // let migrate report what can't be read
			}
		}
		return needed;
	}

	@Override
	public void migrate(Set<URI> resources, IProgressMonitor monitor) throws EMFStoreMigrationException {
		for (Path folder : byFolder(resources).keySet()) {
			migrate(folder);
		}
	}

	/**
	 * Upgrades one project's stored files in place: a server's project folder or a client's local copy.
	 *
	 * @return whether anything was upgraded
	 * @throws EMFStoreMigrationException if the files can't be read or written, or Cambium fails; files are saved
	 *                                    only once all are upgraded, so a failure before saving leaves them as
	 *                                    they were
	 */
	public boolean migrate(Path folder) throws EMFStoreMigrationException {
		try {
			return new ProjectFiles(folder, upgrading).migrate(new BasicMonitor());
		} catch (IOException | ModelEvolutionException | ResourceLoadException | RuntimeException e) {
			throw new EMFStoreMigrationException(
					"Upgrading the project in " + folder + " failed: " + XmiUpgrading.failureDetail(e), e);
		}
	}

	private static Map<Path, Set<URI>> byFolder(Set<URI> uris) {
		Map<Path, Set<URI>> folders = new LinkedHashMap<>();
		for (URI uri : uris) {
			if (uri.isFile()) {
				Path folder = Paths.get(uri.toFileString()).toAbsolutePath().getParent();
				folders.computeIfAbsent(folder, f -> new LinkedHashSet<>()).add(uri);
			}
		}
		return folders;
	}
}
