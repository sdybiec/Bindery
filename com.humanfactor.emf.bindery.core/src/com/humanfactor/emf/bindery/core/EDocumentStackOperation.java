/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core;

/**
 * What a document's command stack must run each Execute, Undo and Redo inside (SPI-06): for a partitioned
 * document, a Tessera operation, so Tessera maintains the partitions when it ends (FS-03); for others,
 * nothing. An engine gives it to {@link EDocumentEditingDomainFactory#createCommandStack}, so that a stack an
 * application supplies does the same as the engine's own.
 */
@FunctionalInterface
public interface EDocumentStackOperation {

	/** Runs nothing around the action. */
	EDocumentStackOperation NONE = Runnable::run;

	/**
	 * Runs {@code action}, an Execute, Undo or Redo, inside the operation. A failure the operation reports
	 * when it ends, such as a partition that could not be read, propagates from here.
	 */
	void run(Runnable action);
}
