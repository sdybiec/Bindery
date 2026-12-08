/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.bindery.engine.xmi;

import org.eclipse.emf.common.command.Command;

import com.humanfactor.bindery.core.BasicEDocumentCommandStack;
import com.humanfactor.emf.partitioning.core.DefaultPartitionManager;
import com.humanfactor.emf.partitioning.eviction.DefaultEvictionManager;

/**
 * The command stack of a partitioned document (FS-03, SPI-06): runs each command, undo and redo inside
 * one Tessera operation, so Tessera maintains the partitions when it ends.
 * <p>
 * A partition that cannot be read while a command runs leaves an unresolved proxy, which Tessera reports
 * as a {@code PartitionReadException} when the operation ends; it propagates from
 * {@link #execute}, {@link #undo} or {@link #redo}.
 */
final class PartitionedCommandStack extends BasicEDocumentCommandStack {

	private final DefaultPartitionManager manager;

	PartitionedCommandStack(DefaultPartitionManager manager) {
		this.manager = manager;
	}

	@Override
	public void execute(Command command) {
		try (DefaultEvictionManager.Operation operation = manager.operation()) {
			super.execute(command);
		}
	}

	@Override
	public void undo() {
		try (DefaultEvictionManager.Operation operation = manager.operation()) {
			super.undo();
		}
	}

	@Override
	public void redo() {
		try (DefaultEvictionManager.Operation operation = manager.operation()) {
			super.redo();
		}
	}
}
