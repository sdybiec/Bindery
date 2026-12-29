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
import org.eclipse.emf.edit.provider.IItemLabelProvider;
import org.eclipse.emf.edit.provider.IItemPropertyDescriptor;
import org.eclipse.emf.edit.provider.ReflectiveItemProviderAdapterFactory;
import org.eclipse.emf.edit.ui.provider.AdapterFactoryLabelProvider;
import org.eclipse.jface.viewers.ILabelProvider;
import org.eclipse.swt.graphics.Image;

/**
 * How the conflict dialogs name elements, features and values: as the installed EMF item providers label them. For a
 * model without any, as EMF's reflective ones do: the class and the name, such as "Department Sales".
 */
final class ElementTexts {

	private final ComposedAdapterFactory adapterFactory = new ComposedAdapterFactory(
			ComposedAdapterFactory.Descriptor.Registry.INSTANCE);
	private final ILabelProvider labels = new AdapterFactoryLabelProvider(adapterFactory);
	private final AdapterFactoryItemDelegator items = new AdapterFactoryItemDelegator(adapterFactory);
	/** Kept apart, because in adapterFactory it would take precedence over the installed ones. */
	private final ReflectiveItemProviderAdapterFactory reflective = new ReflectiveItemProviderAdapterFactory();
	private final ILabelProvider reflectiveLabels = new AdapterFactoryLabelProvider(reflective);
	private final AdapterFactoryItemDelegator reflectiveItems = new AdapterFactoryItemDelegator(reflective);

	/** A value as text: elements by their labels, lists joined, and an unset value as "none". */
	String text(Object value) {
		if (value == null) {
			return "none";
		}
		if (value instanceof EObject element) {
			return (isLabeled(element) ? labels : reflectiveLabels).getText(element);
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
		return (isLabeled(element) ? labels : reflectiveLabels).getImage(element);
	}

	/** Whether an item provider is installed for the element's model. Without one, its label would be a Java object's. */
	private boolean isLabeled(EObject element) {
		return adapterFactory.adapt(element, IItemLabelProvider.class) instanceof IItemLabelProvider;
	}

	/**
	 * The feature's name as the editor's Properties view shows it. Without a descriptor, which contained lists rarely
	 * have, its EMF name as words: "First Name" for firstName.
	 */
	String name(EObject element, EStructuralFeature feature) {
		IItemPropertyDescriptor descriptor = (isLabeled(element) ? items : reflectiveItems)
				.getPropertyDescriptor(element, feature);
		return descriptor != null ? descriptor.getDisplayName(element) : words(feature.getName());
	}

	private static String words(String name) {
		if (name == null || name.isEmpty()) {
			return "";
		}
		String spaced = name.replaceAll("(?<=[\\p{Ll}\\d])(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})", " ");
		return Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
	}

	void dispose() {
		labels.dispose();
		reflectiveLabels.dispose();
		reflective.dispose();
		adapterFactory.dispose();
	}
}
