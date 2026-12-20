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

import com.humanfactor.emf.bindery.core.EDocumentAttachment;

import org.eclipse.emf.common.util.EList;

import org.eclipse.emf.ecore.EObject;

/**
 * <!-- begin-user-doc -->
 * A representation of the model object '<em><b>Book</b></em>'.
 * <!-- end-user-doc -->
 *
 * <p>
 * The following features are supported:
 * </p>
 * <ul>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Book#getTitle <em>Title</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Book#getIsbn <em>Isbn</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Book#getYear <em>Year</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Book#getSummary <em>Summary</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Book#getCover <em>Cover</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Book#getFiles <em>Files</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.examples.library.Book#getAuthors <em>Authors</em>}</li>
 * </ul>
 *
 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getBook()
 * @model
 * @generated
 */
public interface Book extends EObject {
	/**
	 * Returns the value of the '<em><b>Title</b></em>' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Title</em>' attribute.
	 * @see #setTitle(String)
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getBook_Title()
	 * @model
	 * @generated
	 */
	String getTitle();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.examples.library.Book#getTitle <em>Title</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Title</em>' attribute.
	 * @see #getTitle()
	 * @generated
	 */
	void setTitle(String value);

	/**
	 * Returns the value of the '<em><b>Isbn</b></em>' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Isbn</em>' attribute.
	 * @see #setIsbn(String)
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getBook_Isbn()
	 * @model
	 * @generated
	 */
	String getIsbn();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.examples.library.Book#getIsbn <em>Isbn</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Isbn</em>' attribute.
	 * @see #getIsbn()
	 * @generated
	 */
	void setIsbn(String value);

	/**
	 * Returns the value of the '<em><b>Year</b></em>' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Year</em>' attribute.
	 * @see #setYear(int)
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getBook_Year()
	 * @model
	 * @generated
	 */
	int getYear();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.examples.library.Book#getYear <em>Year</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Year</em>' attribute.
	 * @see #getYear()
	 * @generated
	 */
	void setYear(int value);

	/**
	 * Returns the value of the '<em><b>Summary</b></em>' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Summary</em>' attribute.
	 * @see #setSummary(String)
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getBook_Summary()
	 * @model
	 * @generated
	 */
	String getSummary();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.examples.library.Book#getSummary <em>Summary</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Summary</em>' attribute.
	 * @see #getSummary()
	 * @generated
	 */
	void setSummary(String value);

	/**
	 * Returns the value of the '<em><b>Cover</b></em>' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Cover</em>' attribute.
	 * @see #setCover(EDocumentAttachment)
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getBook_Cover()
	 * @model dataType="com.humanfactor.emf.bindery.core.types.Attachment"
	 * @generated
	 */
	EDocumentAttachment getCover();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.examples.library.Book#getCover <em>Cover</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Cover</em>' attribute.
	 * @see #getCover()
	 * @generated
	 */
	void setCover(EDocumentAttachment value);

	/**
	 * Returns the value of the '<em><b>Files</b></em>' attribute list.
	 * The list contents are of type {@link com.humanfactor.emf.bindery.core.EDocumentAttachment}.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Files</em>' attribute list.
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getBook_Files()
	 * @model unique="false" dataType="com.humanfactor.emf.bindery.core.types.Attachment"
	 * @generated
	 */
	EList<EDocumentAttachment> getFiles();

	/**
	 * Returns the value of the '<em><b>Authors</b></em>' reference list.
	 * The list contents are of type {@link com.humanfactor.emf.bindery.examples.library.Author}.
	 * It is bidirectional and its opposite is '{@link com.humanfactor.emf.bindery.examples.library.Author#getBooks <em>Books</em>}'.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Authors</em>' reference list.
	 * @see com.humanfactor.emf.bindery.examples.library.LibraryPackage#getBook_Authors()
	 * @see com.humanfactor.emf.bindery.examples.library.Author#getBooks
	 * @model opposite="books"
	 * @generated
	 */
	EList<Author> getAuthors();

} // Book
