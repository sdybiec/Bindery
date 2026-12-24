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

import java.time.Instant;

import org.eclipse.emf.common.util.URI;

/**
 * What the server knows of a stored document (ADM-01). Any value but the URI is null if the engine can't tell.
 *
 * @param uri           the document's URI
 * @param lastChanged   when the document's newest version was committed
 * @param lastChangedBy the user who committed it
 * @param metamodel     the namespace URI of the metamodel the document is stored under
 */
public record EDocumentDetails(URI uri, Instant lastChanged, String lastChangedBy, String metamodel) {
}
