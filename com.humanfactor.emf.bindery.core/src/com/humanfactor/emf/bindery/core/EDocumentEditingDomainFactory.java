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

import java.util.function.Predicate;

import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;

/**
 * Creates a document's editing domain from the parts the engine made for it (SPI-06), so that an
 * application can use its own {@link AdapterFactoryEditingDomain} subclass. Pass one with the
 * {@link EDocument#OPTION_EDITING_DOMAIN_FACTORY} option.
 * <p>
 * The factory may also supply the document's command stack, with {@link #createCommandStack}, such as one
 * that is also transactional; otherwise the engine makes its own. The domain must use that command stack and,
 * when the engine gives one, its resource set; the engine checks both and fails New or Open with an
 * {@link IllegalStateException} otherwise. It must also
 * report as read-only every resource {@link Parts#readOnly()} accepts, so that read-only documents and
 * files upgraded in memory (SPI-03, SPI-05) are never edited.
 */
@FunctionalInterface
public interface EDocumentEditingDomainFactory {

	/**
	 * The parts of a document's editing domain that the engine owns.
	 *
	 * @param adapterFactory the adapter factory: the {@link AdapterFactoryProvider}'s, or the engine's own
	 * @param commandStack   the document's command stack, which the domain must use: the one
	 *                       {@link #createCommandStack} supplied, or the engine's own
	 * @param resourceSet    the resource set the domain must use, or {@code null} for the domain to create
	 *                       its own, as {@link AdapterFactoryEditingDomain}'s constructors do
	 * @param readOnly       the resources the domain must report as read-only, in addition to its own rules
	 */
	record Parts(AdapterFactory adapterFactory, EDocumentCommandStack commandStack, ResourceSet resourceSet,
			Predicate<Resource> readOnly) {
	}

	/**
	 * Supplies the document's command stack, for one document, or returns {@code null} for the engine to make
	 * its own, a {@link BasicEDocumentCommandStack}. A stack supplied must run each Execute, Undo and Redo
	 * inside {@code operation}, as {@link EDocumentStackSupport} does, so that a partitioned document's
	 * partitions are maintained (FS-03); it must be new, used by no other document.
	 *
	 * @param operation what the stack must run each Execute, Undo and Redo inside
	 */
	default EDocumentCommandStack createCommandStack(EDocumentStackOperation operation) {
		return null;
	}

	/** @return a new editing domain built from {@code parts}, for one document */
	AdapterFactoryEditingDomain createEditingDomain(Parts parts);
}
