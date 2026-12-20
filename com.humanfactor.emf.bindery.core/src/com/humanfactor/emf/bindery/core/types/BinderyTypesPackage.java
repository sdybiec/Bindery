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

import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EPackage;

/**
 * <!-- begin-user-doc -->
 * The Bindery types package: the data types a metamodel uses for Bindery features. Its {@code Attachment} data
 * type holds {@link com.humanfactor.emf.bindery.core.EDocumentAttachment} values (FS-04). A generated model refers
 * to it by listing {@code platform:/plugin/com.humanfactor.emf.bindery.core/model/types.genmodel} among its used
 * gen packages.
 * <!-- end-user-doc -->
 * @see com.humanfactor.emf.bindery.core.types.BinderyTypesFactory
 * @model kind="package"
 * @generated
 */
public interface BinderyTypesPackage extends EPackage {
	/**
	 * The package name.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	String eNAME = "types";

	/**
	 * The package namespace URI.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	String eNS_URI = "http://www.humanfactor.com/bindery/types/1.0.0";

	/**
	 * The package namespace name.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	String eNS_PREFIX = "bindery";

	/**
	 * The singleton instance of the package.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	BinderyTypesPackage eINSTANCE = com.humanfactor.emf.bindery.core.types.impl.BinderyTypesPackageImpl.init();

	/**
	 * The meta object id for the '<em>Attachment</em>' data type.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @see com.humanfactor.emf.bindery.core.EDocumentAttachment
	 * @see com.humanfactor.emf.bindery.core.types.impl.BinderyTypesPackageImpl#getAttachment()
	 * @generated
	 */
	int ATTACHMENT = 0;

	/**
	 * Returns the meta object for data type '{@link com.humanfactor.emf.bindery.core.EDocumentAttachment <em>Attachment</em>}'.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the meta object for data type '<em>Attachment</em>'.
	 * @see com.humanfactor.emf.bindery.core.EDocumentAttachment
	 * @model instanceClass="com.humanfactor.emf.bindery.core.EDocumentAttachment"
	 * @generated
	 */
	EDataType getAttachment();

	/**
	 * Returns the factory that creates the instances of the model.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the factory that creates the instances of the model.
	 * @generated
	 */
	BinderyTypesFactory getBinderyTypesFactory();

	/**
	 * <!-- begin-user-doc -->
	 * Defines literals for the meta objects that represent
	 * <ul>
	 *   <li>each class,</li>
	 *   <li>each feature of each class,</li>
	 *   <li>each enum,</li>
	 *   <li>and each data type</li>
	 * </ul>
	 * <!-- end-user-doc -->
	 * @generated
	 */
	interface Literals {
		/**
		 * The meta object literal for the '<em>Attachment</em>' data type.
		 * <!-- begin-user-doc -->
		 * <!-- end-user-doc -->
		 * @see com.humanfactor.emf.bindery.core.EDocumentAttachment
		 * @see com.humanfactor.emf.bindery.core.types.impl.BinderyTypesPackageImpl#getAttachment()
		 * @generated
		 */
		EDataType ATTACHMENT = eINSTANCE.getAttachment();

	}

} //BinderyTypesPackage
