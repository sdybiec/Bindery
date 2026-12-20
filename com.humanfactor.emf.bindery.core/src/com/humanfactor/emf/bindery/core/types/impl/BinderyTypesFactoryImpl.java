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

import com.humanfactor.emf.bindery.core.types.BinderyTypes;
import com.humanfactor.emf.bindery.core.types.BinderyTypesFactory;
import com.humanfactor.emf.bindery.core.types.BinderyTypesPackage;

import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;

import org.eclipse.emf.ecore.impl.EFactoryImpl;

import org.eclipse.emf.ecore.plugin.EcorePlugin;

/**
 * <!-- begin-user-doc -->
 * An implementation of the model <b>Factory</b>.
 * <!-- end-user-doc -->
 * @generated
 */
public class BinderyTypesFactoryImpl extends EFactoryImpl implements BinderyTypesFactory {
	/**
	 * Creates the default factory implementation.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	public static BinderyTypesFactory init() {
		try {
			BinderyTypesFactory theBinderyTypesFactory = (BinderyTypesFactory)EPackage.Registry.INSTANCE.getEFactory(BinderyTypesPackage.eNS_URI);
			if (theBinderyTypesFactory != null) {
				return theBinderyTypesFactory;
			}
		}
		catch (Exception exception) {
			EcorePlugin.INSTANCE.log(exception);
		}
		return new BinderyTypesFactoryImpl();
	}

	/**
	 * Creates an instance of the factory.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	public BinderyTypesFactoryImpl() {
		super();
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	@Override
	public EObject create(EClass eClass) {
		switch (eClass.getClassifierID()) {
			default:
				throw new IllegalArgumentException("The class '" + eClass.getName() + "' is not a valid classifier");
		}
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	@Override
	public Object createFromString(EDataType eDataType, String initialValue) {
		switch (eDataType.getClassifierID()) {
			case BinderyTypesPackage.ATTACHMENT:
				return createAttachmentFromString(eDataType, initialValue);
			default:
				throw new IllegalArgumentException("The datatype '" + eDataType.getName() + "' is not a valid classifier");
		}
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	@Override
	public String convertToString(EDataType eDataType, Object instanceValue) {
		switch (eDataType.getClassifierID()) {
			case BinderyTypesPackage.ATTACHMENT:
				return convertAttachmentToString(eDataType, instanceValue);
			default:
				throw new IllegalArgumentException("The datatype '" + eDataType.getName() + "' is not a valid classifier");
		}
	}

	/**
	 * <!-- begin-user-doc -->
	 * Reads an attachment value from its text form (FS-04, Text form): a reference or a {@code data:} URI.
	 * <!-- end-user-doc -->
	 * @generated NOT
	 */
	public EDocumentAttachment createAttachmentFromString(EDataType eDataType, String initialValue) {
		return initialValue == null ? null : EDocumentAttachment.parse(initialValue);
	}

	/**
	 * <!-- begin-user-doc -->
	 * Writes an attachment value as a reference, or, while an engine writes inline
	 * ({@link BinderyTypes#writeInline}), as a {@code data:} URI with its content (FS-04, Text form and Export).
	 * <!-- end-user-doc -->
	 * @generated NOT
	 */
	public String convertAttachmentToString(EDataType eDataType, Object instanceValue) {
		if (instanceValue == null) {
			return null;
		}
		EDocumentAttachment attachment = (EDocumentAttachment)instanceValue;
		java.util.function.Function<EDocumentAttachment, byte[]> inline = BinderyTypes.inlineContent();
		return inline == null ? attachment.toString() : attachment.toDataUri(inline.apply(attachment));
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @generated
	 */
	@Override
	public BinderyTypesPackage getBinderyTypesPackage() {
		return (BinderyTypesPackage)getEPackage();
	}

	/**
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @deprecated
	 * @generated
	 */
	@Deprecated
	public static BinderyTypesPackage getPackage() {
		return BinderyTypesPackage.eINSTANCE;
	}

} //BinderyTypesFactoryImpl
