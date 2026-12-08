package com.humanfactor.bindery.codegen;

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
