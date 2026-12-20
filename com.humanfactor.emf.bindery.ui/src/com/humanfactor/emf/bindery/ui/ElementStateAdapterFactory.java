/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import org.eclipse.emf.common.notify.Adapter;
import org.eclipse.emf.common.notify.AdapterFactory;
import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.Notifier;
import org.eclipse.emf.common.notify.impl.NotificationImpl;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.edit.provider.ComposedAdapterFactory;
import org.eclipse.emf.edit.provider.DecoratorAdapterFactory;
import org.eclipse.emf.edit.provider.IChangeNotifier;
import org.eclipse.emf.edit.provider.IEditingDomainItemProvider;
import org.eclipse.emf.edit.provider.IItemColorProvider;
import org.eclipse.emf.edit.provider.IItemFontProvider;
import org.eclipse.emf.edit.provider.IItemLabelProvider;
import org.eclipse.emf.edit.provider.IItemPropertySource;
import org.eclipse.emf.edit.provider.IItemProviderDecorator;
import org.eclipse.emf.edit.provider.IStructuredItemContentProvider;
import org.eclipse.emf.edit.provider.ITableItemColorProvider;
import org.eclipse.emf.edit.provider.ITableItemFontProvider;
import org.eclipse.emf.edit.provider.ITableItemLabelProvider;
import org.eclipse.emf.edit.provider.ITreeItemContentProvider;
import org.eclipse.emf.edit.provider.ItemProviderDecorator;
import org.eclipse.emf.edit.provider.ViewerNotification;
import org.eclipse.emf.edit.ui.provider.ExtendedImageRegistry;
import org.eclipse.jface.resource.ImageDescriptor;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;

/**
 * An editor's adapter factory with the element overlays (SH-08, 04-icons.md, Element overlays): it wraps the
 * editor's own factory, and every item's image gains the overlay of its element's state in the document the
 * editor shows. Engines that report no state, such as XMI, keep the images as they are.
 * <p>
 * A state changes without a notification from the element, such as when Save or Commit makes every element
 * clean, so {@link #refreshLabels()} asks the viewers to redraw the items it has marked or may now mark.
 * Disposing it disposes the editor's factory too.
 */
final class ElementStateAdapterFactory extends ComposedAdapterFactory {

	private final AdapterFactory decorated;
	private final Decorators decorators;
	private final Supplier<EDocument> document;
	private final EDocumentImages images;
	/** The elements whose images were asked for while their engine reported states. */
	private final Map<EObject, Boolean> shown = Collections.synchronizedMap(new WeakHashMap<>());

	ElementStateAdapterFactory(AdapterFactory decorated, Supplier<EDocument> document, EDocumentImages images) {
		this.decorated = decorated;
		this.document = document;
		this.images = images;
		this.decorators = new Decorators(decorated);
		addAdapterFactory(decorators);
	}

	/** Redraws the labels of the elements shown with their state, on the display thread. */
	void refreshLabels() {
		List<EObject> elements;
		synchronized (shown) {
			elements = new ArrayList<>(shown.keySet());
		}
		for (EObject element : elements) {
			Notification changed = new NotificationImpl(Notification.SET, null, null) {
				@Override
				public Object getNotifier() {
					return element;
				}
			};
			fireNotifyChanged(new ViewerNotification(changed, element, false, true));
		}
	}

	@Override
	public void dispose() {
		super.dispose();
		if (decorated instanceof org.eclipse.emf.edit.provider.IDisposable disposable) {
			disposable.dispose();
		}
		shown.clear();
	}

	private Object decorate(Object element, Object image) {
		EDocument current = document.get();
		if (image == null || !(element instanceof EObject object) || current == null || !current.isOpen()) {
			return image;
		}
		EDocumentObjectState state = current.getObjectState(object);
		if (state == null) {
			return image;
		}
		shown.put(object, Boolean.TRUE);
		if (images.getOverlay(state) == null) {
			return image;
		}
		ImageDescriptor base = ExtendedImageRegistry.getInstance().getImageDescriptor(image);
		return base == null ? image : images.decorate(base, state);
	}

	private final class Decorators extends DecoratorAdapterFactory {

		Decorators(AdapterFactory decorated) {
			super(decorated);
		}

		@Override
		public Object adapt(Object target, Object type) {
			Object adapter = decoratedAdapterFactory.adapt(target, type);
			if (!(adapter instanceof IChangeNotifier) || type instanceof Class<?> c && !c.isInstance(adapter)) {
				// Only what the editor's own factory gives is decorated, so no caller meets an interface
				// the decorated item provider lacks.
				return adapter;
			}
			return super.adapt(target, type);
		}

		@Override
		protected IItemProviderDecorator createItemProviderDecorator(Object target, Object type) {
			return new Decorator(this);
		}
	}

	/**
	 * An {@link Adapter} only because {@link ComposedAdapterFactory} hands EObjects' adapters out as such; it
	 * is never added to an element's adapters.
	 */
	private final class Decorator extends ItemProviderDecorator
			implements Adapter, IEditingDomainItemProvider, IStructuredItemContentProvider, ITreeItemContentProvider,
			IItemLabelProvider, IItemPropertySource, IItemFontProvider, IItemColorProvider, ITableItemLabelProvider,
			ITableItemFontProvider, ITableItemColorProvider {

		Decorator(AdapterFactory adapterFactory) {
			super(adapterFactory);
		}

		@Override
		public Notifier getTarget() {
			return null;
		}

		@Override
		public void setTarget(Notifier newTarget) {
			// Never an element's adapter.
		}

		@Override
		public Object getImage(Object object) {
			return decorate(object, super.getImage(object));
		}

		/**
		 * The document's root resource is labeled with the document's URI: a partitioned document stores it in
		 * its root partition, whose file name means nothing to the user (02-engines.md, Partitioning, Editors).
		 */
		@Override
		public String getText(Object object) {
			EDocument document = ElementStateAdapterFactory.this.document.get();
			if (object instanceof Resource resource && document != null && document.isOpen()
					&& resource == document.getRootResource() && !document.getURI().equals(resource.getURI())) {
				return document.getURI().toString();
			}
			return super.getText(object);
		}

		@Override
		public Object getColumnImage(Object object, int columnIndex) {
			Object image = super.getColumnImage(object, columnIndex);
			return columnIndex == 0 ? decorate(object, image) : image;
		}
	}
}
