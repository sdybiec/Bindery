/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.codegen;

import org.eclipse.emf.codegen.ecore.generator.GeneratorAdapterFactory;
import org.eclipse.emf.codegen.ecore.genmodel.generator.GenModelGeneratorAdapterFactory;
import org.eclipse.emf.common.notify.Adapter;

/**
 * Adds Bindery's editor generation to EMF's (01-base-spi.md, Edit and editor code generation). EMF's generator
 * asks every registered factory for adapters; this one adapts only GenPackages, with a
 * {@link BinderyGenPackageGeneratorAdapter}, so EMF's own adapters still write everything else.
 */
public class BinderyGeneratorAdapterFactory extends GenModelGeneratorAdapterFactory {

	/** Creates this factory, for registering it with a generator outside the plug-in registry. */
	public static final GeneratorAdapterFactory.Descriptor DESCRIPTOR = BinderyGeneratorAdapterFactory::new;

	private BinderyGenPackageGeneratorAdapter genPackageAdapter;

	@Override
	public Adapter createGenModelAdapter() {
		return null;
	}

	@Override
	public Adapter createGenPackageAdapter() {
		if (genPackageAdapter == null) {
			genPackageAdapter = new BinderyGenPackageGeneratorAdapter(this);
		}
		return genPackageAdapter;
	}

	@Override
	public Adapter createGenClassAdapter() {
		return null;
	}

	@Override
	public Adapter createGenEnumAdapter() {
		return null;
	}
}
