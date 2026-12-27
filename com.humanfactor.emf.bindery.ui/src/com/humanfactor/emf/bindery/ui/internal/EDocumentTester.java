/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.internal;

import org.eclipse.core.expressions.PropertyTester;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentSynchronization;
import com.humanfactor.emf.bindery.ui.EDocumentEditor;

/**
 * Tests an {@link EDocumentEditor}'s open document in {@code plugin.xml}, for the engines' own commands:
 * {@code com.humanfactor.emf.bindery.ui.engine}, whether its engine's short ID is the value, and
 * {@code com.humanfactor.emf.bindery.ui.shared}, whether {@link EDocumentSynchronization#isShared()} is the value.
 */
public class EDocumentTester extends PropertyTester {

	@Override
	public boolean test(Object receiver, String property, Object[] args, Object expectedValue) {
		EDocument document = ((EDocumentEditor) receiver).getDocument();
		if (document == null || !document.isOpen()) {
			return false;
		}
		if ("engine".equals(property)) {
			return document.getEngine().getId().equals(expectedValue);
		}
		EDocumentSynchronization synchronization = document.getSynchronization();
		return synchronization != null && Boolean.valueOf(synchronization.isShared()).equals(expectedValue);
	}
}
