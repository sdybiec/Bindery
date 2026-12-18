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

import org.eclipse.emf.common.notify.AdapterFactory;

/**
 * Supplies the {@link AdapterFactory} a document's editing domain uses (SPI-06). Pass one with the
 * {@link EDocument#OPTION_ADAPTER_FACTORY_PROVIDER} option.
 */
@FunctionalInterface
public interface AdapterFactoryProvider {

	AdapterFactory getAdapterFactory();
}
