/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.types;

import java.util.function.Function;

import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.impl.EFactoryImpl;
import org.eclipse.emf.ecore.impl.EPackageImpl;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;

/**
 * The Bindery types package, {@value #NS_URI}: the data types a metamodel uses for Bindery features. Its
 * {@link #ATTACHMENT Attachment} data type holds {@link EDocumentAttachment} values (FS-04), such as
 * {@code Issue.screenshot : Attachment}.
 * <p>
 * The package registers itself in the global package registry when this class loads; under Eclipse, the
 * {@code org.eclipse.emf.ecore.generated_package} extension registers it too.
 */
public final class BinderyTypes {

	/** The package's namespace URI. */
	public static final String NS_URI = "http://www.humanfactor.com/bindery/types/1.0.0";

	/** The package, as EMF's {@code generated_package} extension expects to find it. */
	public static final EPackage eINSTANCE;

	/** The {@code Attachment} data type (FS-04), whose instance class is {@link EDocumentAttachment}. */
	public static final EDataType ATTACHMENT;

	/** While an engine writes attachments in the {@code data:} form: each value's content; else {@code null}. */
	private static final ThreadLocal<Function<EDocumentAttachment, byte[]>> INLINE = new ThreadLocal<>();

	static {
		EcoreFactory ecore = EcoreFactory.eINSTANCE;
		Package pkg = new Package();
		pkg.setName("types");
		pkg.setNsPrefix("bindery");
		pkg.setNsURI(NS_URI);
		pkg.setEFactoryInstance(new Factory());
		EDataType attachment = ecore.createEDataType();
		attachment.setName("Attachment");
		attachment.setInstanceClass(EDocumentAttachment.class);
		attachment.setSerializable(true);
		pkg.getEClassifiers().add(attachment);
		pkg.createResource(NS_URI);
		ATTACHMENT = attachment;
		eINSTANCE = pkg;
		EPackage.Registry.INSTANCE.putIfAbsent(NS_URI, pkg);
	}

	private BinderyTypes() {
	}

	/** An exception {@link #writeInline}'s action may throw. */
	@FunctionalInterface
	public interface Action<X extends Exception> {
		void run() throws X;
	}

	/**
	 * For engines: runs {@code action}, during which this thread converts attachment values to the
	 * {@code data:} form with the content {@code content} gives, instead of to references (FS-04, Export).
	 */
	public static <X extends Exception> void writeInline(Function<EDocumentAttachment, byte[]> content,
			Action<X> action) throws X {
		Function<EDocumentAttachment, byte[]> outer = INLINE.get();
		INLINE.set(content);
		try {
			action.run();
		} finally {
			if (outer == null) {
				INLINE.remove();
			} else {
				INLINE.set(outer);
			}
		}
	}

	/**
	 * The package's own class, as a generated package has, and in a resource under its namespace URI. Other
	 * frameworks treat it as installed code rather than a dynamic model: CDO replaces the factory of a package
	 * whose class is exactly {@link EPackageImpl}, which would drop the text form below, and saves a package's
	 * resource with every model that uses it.
	 */
	private static final class Package extends EPackageImpl {

		@Override
		protected org.eclipse.emf.ecore.resource.Resource createResource(String uri) {
			return super.createResource(uri);
		}
	}

	/** Converts attachment values to and from their text form (FS-04, Text form). */
	private static final class Factory extends EFactoryImpl {

		@Override
		public Object createFromString(EDataType dataType, String text) {
			if (dataType.getInstanceClass() == EDocumentAttachment.class) {
				return text == null ? null : EDocumentAttachment.parse(text);
			}
			return super.createFromString(dataType, text);
		}

		@Override
		public String convertToString(EDataType dataType, Object value) {
			if (value instanceof EDocumentAttachment attachment) {
				Function<EDocumentAttachment, byte[]> inline = INLINE.get();
				return inline == null ? attachment.toString() : attachment.toDataUri(inline.apply(attachment));
			}
			return super.convertToString(dataType, value);
		}
	}
}
