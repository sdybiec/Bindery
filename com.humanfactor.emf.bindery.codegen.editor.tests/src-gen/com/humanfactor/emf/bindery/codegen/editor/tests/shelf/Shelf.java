/**
 * Copyright (c) 2026 Bindery contributors.
 * 
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 * 
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.codegen.editor.tests.shelf;

import org.eclipse.emf.common.util.EList;

import org.eclipse.emf.ecore.EObject;

/**
 * <!-- begin-user-doc -->
 * A representation of the model object '<em><b>Shelf</b></em>'.
 * <!-- end-user-doc -->
 *
 * <p>
 * The following features are supported:
 * </p>
 * <ul>
 *   <li>{@link com.humanfactor.emf.bindery.codegen.editor.tests.shelf.Shelf#getName <em>Name</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.codegen.editor.tests.shelf.Shelf#getSections <em>Sections</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.codegen.editor.tests.shelf.Shelf#getFavorite <em>Favorite</em>}</li>
 * </ul>
 *
 * @see com.humanfactor.emf.bindery.codegen.editor.tests.shelf.ShelfPackage#getShelf()
 * @model
 * @generated
 */
public interface Shelf extends EObject {
	/**
	 * Returns the value of the '<em><b>Name</b></em>' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Name</em>' attribute.
	 * @see #setName(String)
	 * @see com.humanfactor.emf.bindery.codegen.editor.tests.shelf.ShelfPackage#getShelf_Name()
	 * @model
	 * @generated
	 */
	String getName();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.codegen.editor.tests.shelf.Shelf#getName <em>Name</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Name</em>' attribute.
	 * @see #getName()
	 * @generated
	 */
	void setName(String value);

	/**
	 * Returns the value of the '<em><b>Sections</b></em>' containment reference list.
	 * The list contents are of type {@link com.humanfactor.emf.bindery.codegen.editor.tests.shelf.Section}.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Sections</em>' containment reference list.
	 * @see com.humanfactor.emf.bindery.codegen.editor.tests.shelf.ShelfPackage#getShelf_Sections()
	 * @model containment="true" resolveProxies="true"
	 * @generated
	 */
	EList<Section> getSections();

	/**
	 * Returns the value of the '<em><b>Favorite</b></em>' reference.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Favorite</em>' reference.
	 * @see #setFavorite(Section)
	 * @see com.humanfactor.emf.bindery.codegen.editor.tests.shelf.ShelfPackage#getShelf_Favorite()
	 * @model
	 * @generated
	 */
	Section getFavorite();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.codegen.editor.tests.shelf.Shelf#getFavorite <em>Favorite</em>}' reference.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Favorite</em>' reference.
	 * @see #getFavorite()
	 * @generated
	 */
	void setFavorite(Section value);

} // Shelf
