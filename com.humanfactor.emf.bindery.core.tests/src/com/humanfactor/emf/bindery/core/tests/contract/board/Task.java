/**
 * Copyright (c) 2026 Bindery contributors.
 * 
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 * 
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests.contract.board;

import org.eclipse.emf.common.util.EList;

import org.eclipse.emf.ecore.EObject;

/**
 * <!-- begin-user-doc -->
 * A representation of the model object '<em><b>Task</b></em>'.
 * <!-- end-user-doc -->
 *
 * <p>
 * The following features are supported:
 * </p>
 * <ul>
 *   <li>{@link com.humanfactor.emf.bindery.core.tests.contract.board.Task#getTitle <em>Title</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.core.tests.contract.board.Task#getPriority <em>Priority</em>}</li>
 *   <li>{@link com.humanfactor.emf.bindery.core.tests.contract.board.Task#getHistory <em>History</em>}</li>
 * </ul>
 *
 * @see com.humanfactor.emf.bindery.core.tests.contract.board.BoardPackage#getTask()
 * @model
 * @generated
 */
public interface Task extends EObject {
	/**
	 * Returns the value of the '<em><b>Title</b></em>' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Title</em>' attribute.
	 * @see #setTitle(String)
	 * @see com.humanfactor.emf.bindery.core.tests.contract.board.BoardPackage#getTask_Title()
	 * @model
	 * @generated
	 */
	String getTitle();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.core.tests.contract.board.Task#getTitle <em>Title</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Title</em>' attribute.
	 * @see #getTitle()
	 * @generated
	 */
	void setTitle(String value);

	/**
	 * Returns the value of the '<em><b>Priority</b></em>' attribute.
	 * The default value is <code>"normal"</code>.
	 * The literals are from the enumeration {@link com.humanfactor.emf.bindery.core.tests.contract.board.Priority}.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>Priority</em>' attribute.
	 * @see com.humanfactor.emf.bindery.core.tests.contract.board.Priority
	 * @see #setPriority(Priority)
	 * @see com.humanfactor.emf.bindery.core.tests.contract.board.BoardPackage#getTask_Priority()
	 * @model default="normal"
	 * @generated
	 */
	Priority getPriority();

	/**
	 * Sets the value of the '{@link com.humanfactor.emf.bindery.core.tests.contract.board.Task#getPriority <em>Priority</em>}' attribute.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @param value the new value of the '<em>Priority</em>' attribute.
	 * @see com.humanfactor.emf.bindery.core.tests.contract.board.Priority
	 * @see #getPriority()
	 * @generated
	 */
	void setPriority(Priority value);

	/**
	 * Returns the value of the '<em><b>History</b></em>' attribute list.
	 * The list contents are of type {@link com.humanfactor.emf.bindery.core.tests.contract.board.Priority}.
	 * The literals are from the enumeration {@link com.humanfactor.emf.bindery.core.tests.contract.board.Priority}.
	 * <!-- begin-user-doc -->
	 * <!-- end-user-doc -->
	 * @return the value of the '<em>History</em>' attribute list.
	 * @see com.humanfactor.emf.bindery.core.tests.contract.board.Priority
	 * @see com.humanfactor.emf.bindery.core.tests.contract.board.BoardPackage#getTask_History()
	 * @model unique="false"
	 * @generated
	 */
	EList<Priority> getHistory();

} // Task
