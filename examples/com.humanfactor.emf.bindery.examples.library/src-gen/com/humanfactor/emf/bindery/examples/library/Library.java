/**
 * Copyright (c) 2026 Bindery contributors.
 * 
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 * 
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.library;

import org.eclipse.emf.common.util.EList;

import org.eclipse.emf.ecore.EObject;

/**
 * <!-- begin-user-doc -->
 * A representation of the model object '<em><b>Library</b></em>'.
 * <!-- end-user-doc -->
 *
 * <p>
 * The following features are supported:
 * </p>
 * <ul>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Library#getName <em>Name</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Library#getBooks <em>Books</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Library#getAuthors <em>Authors</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Library#getFeatured <em>Featured</em>}</li>
 * </ul>
 *
 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getLibrary()
 * @model
 * @generated
 */
public interface Library extends EObject {
	/**
	 * Returns the value of the '<em><b>Name</b></em>' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Name</em>' attribute.
	 * @see #setName(String)
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getLibrary_Name()
	 * @model
	 * @generated
	 */
	String getName();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.examples.library.Library#getName <em>Name</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Name</em>' attribute.
	 * @see #getName()
	 * @generated
	 */
	void setName(String value);

	/**
	 * Returns the value of the '<em><b>Books</b></em>' containment reference list.
	 * The list contents are of type {@link com.humanfactor.emf.bindery.examples.library.Book}.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Books</em>' containment reference list.
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getLibrary_Books()
	 * @model containment="true" resolveProxies="true"
	 * @generated
	 */
	EList<Book> getBooks();

	/**
	 * Returns the value of the '<em><b>Authors</b></em>' containment reference list.
	 * The list contents are of type {@link com.humanfactor.emf.bindery.examples.library.Author}.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Authors</em>' containment reference list.
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getLibrary_Authors()
	 * @model containment="true" resolveProxies="true"
	 * @generated
	 */
	EList<Author> getAuthors();

	/**
	 * Returns the value of the '<em><b>Featured</b></em>' reference.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Featured</em>' reference.
	 * @see #setFeatured(Book)
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getLibrary_Featured()
	 * @model
	 * @generated
	 */
	Book getFeatured();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.examples.library.Library#getFeatured <em>Featured</em>}' reference.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Featured</em>' reference.
	 * @see #getFeatured()
	 * @generated
	 */
	void setFeatured(Book value);

} // Library
