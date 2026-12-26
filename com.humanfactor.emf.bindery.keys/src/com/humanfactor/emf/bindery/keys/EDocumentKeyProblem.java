/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.keys;

import org.eclipse.emf.ecore.EReference;

/**
 * A mistake in what one source says about a reference's keys. All that source says about that reference is ignored.
 *
 * @param reference the reference
 * @param source    where the mistake is
 * @param message   what is wrong, naming the reference
 */
public record EDocumentKeyProblem(EReference reference, Source source, String message) {

	/** The sources of a key policy, each overriding the ones before it. */
	public enum Source {
		/** The reference's {@code eKeys}. */
		METAMODEL,
		/** The annotation {@link EDocumentKeyPolicies#ANNOTATION} on the reference. */
		ANNOTATION,
		/** Settings stored with the shared project. */
		PROJECT,
		/** The application's own policy provider. */
		CODE
	}
}
