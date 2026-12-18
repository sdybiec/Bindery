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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.emf.common.EMFPlugin;
import org.eclipse.emf.ecore.EPackage;

import com.humanfactor.emf.emodel.EModel;
import com.humanfactor.emf.emodel.EModelEvolution;
import com.humanfactor.emf.emodel.VersionedEPackageDescriptor;
import com.humanfactor.emf.emodel.registry.EModelExtensionReader;
import com.humanfactor.emf.emodel.upgrade.EModelEvolutionModelUpgrader;
import com.humanfactor.emf.emodel.upgrade.copier.MigrationLocality.Locality;
import com.humanfactor.emf.upgrade.ContentTypeStatus;
import com.humanfactor.emf.upgrade.IModelUpgrader;
import com.humanfactor.emf.upgrade.ModelEvolutionException;
import com.humanfactor.emf.upgrade.ModelValidationException;
import com.humanfactor.emf.upgrade.NewerVersionException;

/**
 * The Cambium upgraders the XMI engine asks whether a document needs an upgrade (SPI-05, EDOC-202).
 * <p>
 * {@link #getDefault()} holds an {@link EModelEvolutionModelUpgrader} for each evolution in Cambium's
 * global registry ({@link EModelEvolution.Registry#INSTANCE}), which in Eclipse Cambium fills from its
 * {@code emodel_evolution} and {@code emodel_migrator} extension points. Standalone, register evolutions
 * there, or register upgraders here with {@link #register}.
 * <p>
 * Engines that don't load documents from XMI files ask the same upgraders through {@link #find} and
 * {@link #newerVersion}, and upgrade an XMI copy of the document with {@link Upgrade#upgrader()} (02-engines.md, CDO
 * engine, Upgrading).
 */
public final class XmiUpgrading {

	private static XmiUpgrading instance;

	private final List<IModelUpgrader> upgraders = new CopyOnWriteArrayList<>();
	private final boolean readsCambiumRegistry;
	/** By an evolution's newest content type: the locality its undeclared steps run at out-of-core. */
	private final Map<String, Locality> undeclaredSteps = new ConcurrentHashMap<>();
	private boolean cambiumRegistryRead;

	/** An empty set of upgraders, for standalone use and tests. */
	public XmiUpgrading() {
		this(false);
	}

	private XmiUpgrading(boolean readsCambiumRegistry) {
		this.readsCambiumRegistry = readsCambiumRegistry;
	}

	/** @return the shared upgraders: one for each evolution in Cambium's global registry, plus any registered */
	public static synchronized XmiUpgrading getDefault() {
		if (instance == null) {
			instance = new XmiUpgrading(true);
		}
		return instance;
	}

	/**
	 * Lets a partitioned document of the evolution whose newest content type is {@code newestContentType} upgrade
	 * one partition at a time (FS-03, SPI-05) even though some of its steps declare no
	 * {@code @MigrationLocality}, by running those steps at {@code locality}. Cambium's checks still catch a step
	 * that moves objects between partitions, but not one that reads or computes over the whole model, so opt in
	 * only for steps known to read and write their own partition (L0), or to read others too (L1). Without this,
	 * such an evolution upgrades a partitioned document whole, in memory.
	 *
	 * @param locality {@link Locality#L0}, {@link Locality#L1}, or {@code null} to refuse undeclared steps again
	 * @throws IllegalArgumentException for L2 or L3, which Cambium never runs out-of-core
	 */
	public void setUndeclaredSteps(String newestContentType, Locality locality) {
		if (locality == Locality.L2 || locality == Locality.L3) {
			throw new IllegalArgumentException("Undeclared steps can run out-of-core as L0 or L1, not " + locality);
		}
		if (locality == null) {
			undeclaredSteps.remove(newestContentType);
		} else {
			undeclaredSteps.put(newestContentType, locality);
		}
	}

	/** @return the locality {@code upgrade}'s undeclared steps run at out-of-core, or {@code null} to refuse them */
	Locality undeclaredSteps(Upgrade upgrade) {
		return upgrade.to() == null ? null : undeclaredSteps.get(upgrade.to());
	}

	/** Adds an upgrader, asked after those already registered. */
	public void register(IModelUpgrader upgrader) {
		upgraders.add(upgrader);
	}

	/**
	 * What upgrading a document of one content type involves.
	 *
	 * @param upgrader the Cambium upgrader whose evolution has the content type
	 * @param from     the document's content type, the nsURI of its metamodel version (SPI-08)
	 * @param to       the content type of the newest version
	 */
	public record Upgrade(IModelUpgrader upgrader, String from, String to) {

		/** @return the version part of {@link #from()} for messages, such as {@code 1.0.0} */
		public String fromVersion() {
			return version(from);
		}

		/** @return the version part of {@link #to()} for messages */
		public String toVersion() {
			return version(to);
		}

		/**
		 * Registers the packages of the {@link #from()} version in {@code registry}, so a model spread over
		 * several files (FS-03) loads at that version before Cambium upgrades it: the version's root package,
		 * the packages it depends on and their subpackages ({@link IModelUpgrader#getEPackages}). An upgrader
		 * that does not give them leaves loading to the packages already registered.
		 *
		 * @throws NewerVersionException if Cambium finds the version newer than any it knows
		 */
		public void registerSourcePackages(EPackage.Registry registry) throws NewerVersionException {
			List<EPackage> packages;
			try {
				packages = upgrader.getEPackages(from);
			} catch (NewerVersionException e) {
				throw e;
			} catch (ModelEvolutionException | RuntimeException e) {
				return; // Loading reports a package it cannot find (EDOC-201).
			}
			for (EPackage ePackage : packages) {
				if (ePackage != null && ePackage.getNsURI() != null) {
					registry.put(ePackage.getNsURI(), ePackage);
				}
			}
		}
	}

	/** @return the version segment of a versioned nsURI, such as {@code 1.0.0}, or the whole nsURI if it has none */
	public static String version(String nsUri) {
		int slash = nsUri.lastIndexOf('/');
		String last = slash < 0 ? nsUri : nsUri.substring(slash + 1);
		return last.matches("\\d+(\\.\\d+)*") ? last : nsUri;
	}

	/** @return whether no upgrader is known, so documents need not be checked */
	public boolean isEmpty() {
		return upgraders().isEmpty();
	}

	/** @return the upgraders, those from Cambium's global registry first */
	public List<IModelUpgrader> getUpgraders() {
		return List.copyOf(upgraders());
	}

	/**
	 * Registers in {@code registry} the packages of every version that an upgrader's evolution describes, older
	 * versions included, keeping any package already registered for an nsURI. A store that loads models under the
	 * version they were saved in, such as EMFStore (02-engines.md, EMFStore engine, Upgrading), needs them before it
	 * reads an older model. Upgraders that aren't over a Cambium evolution register nothing.
	 */
	public void registerVersions(EPackage.Registry registry) {
		for (IModelUpgrader upgrader : upgraders()) {
			if (upgrader instanceof EModelEvolutionModelUpgrader evolutionUpgrader) {
				for (EModel model : evolutionUpgrader.getEvolution().getModels()) {
					for (VersionedEPackageDescriptor descriptor : model.getDependentEPackages()) {
						EPackage ePackage = descriptor.getEPackage();
						if (ePackage != null && ePackage.getNsURI() != null
								&& !registry.containsKey(ePackage.getNsURI())) {
							registry.put(ePackage.getNsURI(), ePackage);
						}
					}
				}
			}
		}
	}

	/**
	 * @return the upgrade a document of {@code contentType} needs, or {@code null} if it is current or no
	 *         upgrader's evolution has it ({@link ContentTypeStatus#OLDER})
	 */
	public Upgrade find(String contentType) {
		IModelUpgrader upgrader = classified(contentType, ContentTypeStatus.OLDER);
		return upgrader == null ? null : new Upgrade(upgrader, contentType, upgrader.getMostRecentContentType());
	}

	/**
	 * EDOC-204: whether a document of {@code contentType} is newer than every version an upgrader knows
	 * ({@link ContentTypeStatus#NEWER}).
	 *
	 * @return the newer version, such as {@code 3.0.0}, or {@code null}
	 */
	public String newerVersion(String contentType) {
		return classified(contentType, ContentTypeStatus.NEWER) == null ? null : version(contentType);
	}

	/**
	 * EDOC-203's {@code detail}: Cambium's reason, which ends with the step that failed, or the number of
	 * validation problems in the upgraded model.
	 */
	public static String failureDetail(Throwable cause) {
		if (cause instanceof ModelValidationException invalid && invalid.getDiagnostic() != null) {
			int count = Math.max(1, invalid.getDiagnostic().getChildren().size());
			return "the upgraded model has " + count + (count == 1 ? " validation problem" : " validation problems");
		}
		String message = cause == null ? null : cause.getMessage();
		return message == null || message.isBlank() ? "Cambium gave no reason" : message;
	}

	/** @return the first upgrader that classifies {@code contentType} as {@code status}, or {@code null} */
	private IModelUpgrader classified(String contentType, ContentTypeStatus status) {
		if (contentType == null) {
			return null;
		}
		for (IModelUpgrader upgrader : upgraders()) {
			try {
				if (upgrader.classify(contentType) == status) {
					return upgrader;
				}
			} catch (RuntimeException e) {
				// An upgrader that fails to classify is no answer; ask the next.
			}
		}
		return null;
	}

	private List<IModelUpgrader> upgraders() {
		synchronized (this) {
			if (readsCambiumRegistry && !cambiumRegistryRead) {
				cambiumRegistryRead = true;
				if (EMFPlugin.IS_ECLIPSE_RUNNING) {
					EModelExtensionReader.readAll();
				}
				List<IModelUpgrader> fromRegistry = new ArrayList<>();
				for (String nsUri : List.copyOf(EModelEvolution.Registry.INSTANCE.keySet())) {
					EModelEvolution evolution = EModelEvolution.Registry.INSTANCE.getEModelEvolution(nsUri);
					if (evolution != null) {
						fromRegistry.add(new EModelEvolutionModelUpgrader(evolution));
					}
				}
				upgraders.addAll(0, fromRegistry);
			}
		}
		return upgraders;
	}
}
