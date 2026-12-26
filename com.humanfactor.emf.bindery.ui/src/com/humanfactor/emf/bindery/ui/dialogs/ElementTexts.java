/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.dialogs;

import java.util.Collection;
import java.util.StringJoiner;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.edit.provider.AdapterFactoryItemDelegator;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.provider.IItemPropertyDescriptor;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryLabelProvider;
import org.eclipse.jface.viewers.ILabelProvider;
import org.eclipse.swt.graphics.Image;

/** How the conflict dialogs name elements, features and values: as the installed EMF item providers label them. */
final class ElementTexts {

	private final ComposedAdapterFactory adapterFactory = new ComposedAdapterFactory(
			ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
	private final ILabelProvider labels = new AdapterFactoryLabelProvider(adapterFactory);
	private final AdapterFactoryItemDelegator items = new AdapterFactoryItemDelegator(adapterFactory);

	/** A value as text: elements by their labels, lists joined, and an unset value as "none". */
	String text(Object value) {
		if (value == null) {
			return "none";
		}
		if (value instanceof EObject element) {
			return labels.getText(element);
		}
		if (value instanceof Collection<?> values) {
			StringJoiner joined = new StringJoiner(", ");
			for (Object each : values) {
				joined.add(text(each));
			}
			return values.isEmpty() ? "none" : joined.toString();
		}
		return String.valueOf(value);
	}

	Image image(EObject element) {
		return labels.getImage(element);
	}

	/** The feature's name as the editor's Properties view shows it, or its EMF name without a descriptor. */
	String name(EObject element, EStructuralFeature feature) {
		IItemPropertyDescriptor descriptor = items.getPropertyDescriptor(element, feature);
		return descriptor != null ? descriptor.getDisplayName(element) : feature.getName();
	}

	void dispose() {
		labels.dispose();
		adapterFactory.dispose();
	}
}
