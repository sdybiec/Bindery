/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.types;

import org.eclipse.emf.ecore.EFactory;

/**
 * <!-- begin-user-doc -->
 * The <b>Factory</b> for the model. It converts attachment values to and from their text form (FS-04, Text form).
 * <!-- end-user-doc -->
 * @see com.humanfactor.emf.bindery.core.types.BinderyTypesPackage
 * @generated
 */
public interface BinderyTypesFactory extends EFactory {
	/**
	 * The singleton instance of the factory.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	BinderyTypesFactory eINSTANCE = com.humanfactor.emf.bindery.core.types.impl.BinderyTypesFactoryImpl.init();

	/**
	 * Returns the package supported by this factory.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the package supported by this factory.
	 * @generated
	 */
	BinderyTypesPackage getBinderyTypesPackage();

} //BinderyTypesFactory
