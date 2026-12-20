/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.types.impl;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;

import com.humanfactor.emf.bindery.core.types.BinderyTypesFactory;
import com.humanfactor.emf.bindery.core.types.BinderyTypesPackage;

import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EPackage;

import org.eclipse.emf.ecore.impl.EPackageImpl;

/**
 * <!-- begin-user-doc -->
 * An implementation of the model <b>Package</b>.
 * <!-- end-user-doc -->
 * @generated
 */
public class BinderyTypesPackageImpl extends EPackageImpl implements BinderyTypesPackage {
	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	private EDataType attachmentEDataType = null;

	/**
	 * Creates an instance of the model <b>Package</b>, registered with
	 * {@link org.eclipse.emf.ecore.EPackage.Registry EPackage.Registry} by the package
	 * package URI value.
	 * <p>Note: the correct way to create the package is via the static
	 * factory method {@link #init init()}, which also performs
	 * initialization of the package, or returns the registered package,
	 * if one already exists.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @see org.eclipse.emf.ecore.EPackage.Registry
	 * @see com.humanfactor.emf.bindery.core.types.BinderyTypesPackage#eNS_URI
	 * @see #init()
	 * @generated
	 */
	private BinderyTypesPackageImpl() {
		super(eNS_URI, BinderyTypesFactory.eINSTANCE);
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	private static boolean isInited = false;

	/**
	 * Creates, registers, and initializes the <b>Package</b> for this model, and for any others upon which it depends.
	 *
	 * <p>This method is used to initialize {@link BinderyTypesPackage#eINSTANCE} when that field is accessed.
	 * Clients should not invoke it directly. Instead, they should simply access that field to obtain the package.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @see #eNS_URI
	 * @see #createPackageContents()
	 * @see #initializePackageContents()
	 * @generated
	 */
	public static BinderyTypesPackage init() {
		if (isInited) return (BinderyTypesPackage)EPackage.Registry.INSTANCE.getEPackage(BinderyTypesPackage.eNS_URI);

		// Obtain or create and register package
		Object registeredBinderyTypesPackage = EPackage.Registry.INSTANCE.get(eNS_URI);
		BinderyTypesPackageImpl theBinderyTypesPackage = registeredBinderyTypesPackage instanceof BinderyTypesPackageImpl ? (BinderyTypesPackageImpl)registeredBinderyTypesPackage : new BinderyTypesPackageImpl();

		isInited = true;

		// Create package meta-data objects
		theBinderyTypesPackage.createPackageContents();

		// Initialize created meta-data
		theBinderyTypesPackage.initializePackageContents();

		// Mark meta-data to indicate it can't be changed
		theBinderyTypesPackage.freeze();

		// Update the registry and return the package
		EPackage.Registry.INSTANCE.put(BinderyTypesPackage.eNS_URI, theBinderyTypesPackage);
		return theBinderyTypesPackage;
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	@Override
	public EDataType getAttachment() {
		return attachmentEDataType;
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	@Override
	public BinderyTypesFactory getBinderyTypesFactory() {
		return (BinderyTypesFactory)getEFactoryInstance();
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	private boolean isCreated = false;

	/**
	 * Creates the meta-model objects for the package.  This method is
	 * guarded to have no affect on any invocation but its first.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	public void createPackageContents() {
		if (isCreated) return;
		isCreated = true;

		// Create data types
		attachmentEDataType = createEDataType(ATTACHMENT);
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	private boolean isInitialized = false;

	/**
	 * Complete the initialization of the package and its meta-model.  This
	 * method is guarded to have no affect on any invocation but its first.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	public void initializePackageContents() {
		if (isInitialized) return;
		isInitialized = true;

		// Initialize package
		setName(eNAME);
		setNsPrefix(eNS_PREFIX);
		setNsURI(eNS_URI);

		// Initialize data types
		initEDataType(attachmentEDataType, EDocumentAttachment.class, "Attachment", IS_SERIALIZABLE, !IS_GENERATED_INSTANCE_CLASS);

		// Create resource
		createResource(eNS_URI);
	}

} //BinderyTypesPackageImpl
