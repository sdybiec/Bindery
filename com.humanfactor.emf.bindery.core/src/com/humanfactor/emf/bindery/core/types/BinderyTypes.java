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

import com.humanfactor.emf.bindery.core.EDocumentAttachment;

/**
 * The Bindery types package, {@value #NS_URI}: the data types a metamodel uses for Bindery features. Its
 * {@link #ATTACHMENT Attachment} data type holds {@link EDocumentAttachment} values (FS-04), such as
 * {@code Issue.screenshot : Attachment}.
 * <p>
 * The package is generated from {@code model/types.genmodel} as {@link BinderyTypesPackage}, so a generated model
 * can use it (FS-04, Modeling); this class keeps the short names engines use. The package registers itself in the
 * global package registry when it loads; under Eclipse, the {@code org.eclipse.emf.ecore.generated_package}
 * extension registers it too.
 */
public final class BinderyTypes {

	/** The package's namespace URI. */
	public static final String NS_URI = BinderyTypesPackage.eNS_URI;

	/** The package, {@link BinderyTypesPackage#eINSTANCE}. */
	public static final EPackage eINSTANCE = BinderyTypesPackage.eINSTANCE;

	/** The {@code Attachment} data type (FS-04), whose instance class is {@link EDocumentAttachment}. */
	public static final EDataType ATTACHMENT = BinderyTypesPackage.Literals.ATTACHMENT;

	/** While an engine writes attachments in the {@code data:} form: each value's content; else {@code null}. */
	private static final ThreadLocal<Function<EDocumentAttachment, byte[]>> INLINE = new ThreadLocal<>();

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
	 * For the package's factory: while {@link #writeInline} runs on this thread, the content of each value;
	 * else {@code null}.
	 */
	public static Function<EDocumentAttachment, byte[]> inlineContent() {
		return INLINE.get();
	}
}
