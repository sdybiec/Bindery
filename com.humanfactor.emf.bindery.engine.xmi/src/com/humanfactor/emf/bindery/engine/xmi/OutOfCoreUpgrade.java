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
import java.nio.file.Path;

import org.eclipse.emf.common.util.Monitor;

import com.humanfactor.emf.emodel.EModel;
import com.humanfactor.emf.emodel.EModelEvolution;
import com.humanfactor.emf.emodel.partitioning.PartitionedMigrationDriver;
import com.humanfactor.emf.emodel.upgrade.EModelEvolutionModelUpgrader;
import com.humanfactor.emf.emodel.upgrade.copier.MigrationLocality.Locality;
import com.humanfactor.emf.upgrade.ModelEvolutionException;

/**
 * Upgrading a partitioned document one partition at a time (FS-03, SPI-05), with Cambium's out-of-core driver,
 * so the memory it needs follows the largest partition, not the whole model.
 * <p>
 * {@link #plan} decides before anything is written: the upgrade runs out-of-core only if its upgrader is a
 * Cambium evolution and the driver accepts every step of the chain, which it does for steps that declare
 * locality L0 or L1, for steps that declare L2 and say what they move (Cambium's {@code MovePlanner}), and for
 * steps that declare none if the application opted in ({@link XmiUpgrading#setUndeclaredSteps}). Otherwise the
 * engine upgrades the whole model in memory.
 */
final class OutOfCoreUpgrade {

	private final PartitionedMigrationDriver driver;
	private final EModel target;
	private final Locality undeclaredSteps;

	private OutOfCoreUpgrade(PartitionedMigrationDriver driver, EModel target, Locality undeclaredSteps) {
		this.driver = driver;
		this.target = target;
		this.undeclaredSteps = undeclaredSteps;
	}

	/**
	 * @param undeclaredSteps the locality to run steps that declare none at, or {@code null} to refuse them
	 * @return how to run {@code upgrade} out-of-core, or {@code null} if it can't be: the engine then upgrades
	 *         the whole model
	 */
	static OutOfCoreUpgrade plan(XmiUpgrading.Upgrade upgrade, Locality undeclaredSteps) {
		if (!(upgrade.upgrader() instanceof EModelEvolutionModelUpgrader cambium)) {
			return null;
		}
		EModelEvolution evolution = cambium.getEvolution();
		try {
			EModel source = evolution.findEModel(upgrade.from());
			EModel target = evolution.findEModel(upgrade.to());
			if (source == null || target == null) {
				return null;
			}
			PartitionedMigrationDriver driver = new PartitionedMigrationDriver(evolution);
			// Throws for a step the out-of-core path refuses: L3, L2 without a MovePlanner, or undeclared
			// without an opt-in.
			PartitionedMigrationDriver.planPasses(driver.chain(source, target), undeclaredSteps);
			return new OutOfCoreUpgrade(driver, target, undeclaredSteps);
		} catch (ModelEvolutionException | RuntimeException e) {
			return null;
		}
	}

	/**
	 * Upgrades the Tessera model at {@code base} in place: the driver stages every partition in {@code work},
	 * verifies the staged model, and only then swaps it into {@code base}. On failure {@code base} is as it was.
	 *
	 * @param monitor Open's monitor; cancelling it stops the driver between partitions
	 */
	void run(Path base, Path work, Monitor monitor) throws IOException, ModelEvolutionException {
		PartitionedMigrationDriver.Options options = new PartitionedMigrationDriver.Options();
		options.monitor = monitor;
		options.undeclaredSteps = undeclaredSteps;
		driver.migrate(base, target, work, PartitionedMigrationDriver.directorySwap(base), options);
	}
}
