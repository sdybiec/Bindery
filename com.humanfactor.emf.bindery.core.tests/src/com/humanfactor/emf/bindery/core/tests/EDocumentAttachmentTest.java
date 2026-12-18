/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.impl.EPackageImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;

/** Attachment values and their text form (FS-04). */
class EDocumentAttachmentTest {

	/** SHA-256 of "hello". */
	static final String HELLO = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";

	@Test
	void fs04_referenceFormRoundTrips() {
		EDocumentAttachment value = new EDocumentAttachment(HELLO, 5, "text/plain", "Read me.txt");
		assertEquals("sha256:" + HELLO + ";size=5;type=text/plain;name=Read%20me.txt", value.toString());
		assertEquals(value, EDocumentAttachment.parse(value.toString()));
	}

	@Test
	void fs04_aValueIsSerializedAsItsReferenceText() throws Exception {
		EDocumentAttachment value = new EDocumentAttachment(HELLO, 5, "text/plain", "Read me.txt");
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
			out.writeObject(value);
		}
		Object read;
		try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
			read = in.readObject();
		}
		assertEquals(value, read);
		assertEquals(value.toString(), read.toString());
	}

	@Test
	void fs04_nameIsPercentEncodedAsUtf8AndLeftOutWhenThereIsNone() {
		EDocumentAttachment named = new EDocumentAttachment(HELLO, 5, "text/plain", "Café;1=2.txt");
		assertTrue(named.toString().endsWith(";name=Caf%C3%A9%3B1%3D2.txt"), named.toString());
		assertEquals("Café;1=2.txt", EDocumentAttachment.parse(named.toString()).getName());

		EDocumentAttachment unnamed = new EDocumentAttachment(HELLO, 5, "text/plain", null);
		assertEquals("sha256:" + HELLO + ";size=5;type=text/plain", unnamed.toString());
		assertNull(EDocumentAttachment.parse(unnamed.toString()).getName());
	}

	@Test
	void fs04_dataFormCarriesTheContent() {
		String data = "data:text/plain;name=hello.txt;base64,"
				+ Base64.getEncoder().encodeToString("hello".getBytes(StandardCharsets.UTF_8));
		EDocumentAttachment value = EDocumentAttachment.parse(data);
		assertEquals(HELLO, value.getDigest());
		assertEquals(5, value.getSize());
		assertEquals("text/plain", value.getMediaType());
		assertEquals("hello.txt", value.getName());
		assertEquals(data, value.toDataUri("hello".getBytes(StandardCharsets.UTF_8)));
		// Equal to the reference to the same content: the data: form is only how it was written.
		assertEquals(new EDocumentAttachment(HELLO, 5, "text/plain", "hello.txt"), value);
	}

	@Test
	void fs04_valuesAreEqualWhenAllFourPartsAre() {
		EDocumentAttachment value = new EDocumentAttachment(HELLO.toUpperCase(), 5, "Text/Plain", "a.txt");
		assertEquals(new EDocumentAttachment(HELLO, 5, "text/plain", "a.txt"), value);
		assertNotEquals(new EDocumentAttachment(HELLO, 5, "text/plain", "b.txt"), value);
	}

	@Test
	void fs04_rejectsWhatIsNotAnAttachment() {
		assertThrows(IllegalArgumentException.class, () -> EDocumentAttachment.parse("hello"));
		assertThrows(IllegalArgumentException.class, () -> EDocumentAttachment.parse("sha256:abc;size=5;type=text/plain"));
		assertThrows(IllegalArgumentException.class, () -> EDocumentAttachment.parse("sha256:" + HELLO + ";type=text/plain"));
		assertThrows(IllegalArgumentException.class, () -> EDocumentAttachment.parse("data:text/plain,hello"));
		assertThrows(IllegalArgumentException.class,
				() -> new EDocumentAttachment(HELLO, 5, "text/plain; charset=utf-8", null));
		assertThrows(IllegalArgumentException.class, () -> new EDocumentAttachment(HELLO, -1, "text/plain", null));
	}

	@Test
	void fs04_typesPackageConvertsWithTheDataType() {
		assertSame(BinderyTypes.eINSTANCE, EPackage.Registry.INSTANCE.getEPackage(BinderyTypes.NS_URI));
		assertEquals(EDocumentAttachment.class, BinderyTypes.ATTACHMENT.getInstanceClass());
		EDocumentAttachment value = new EDocumentAttachment(HELLO, 5, "text/plain", "a.txt");
		String text = EcoreUtil.convertToString(BinderyTypes.ATTACHMENT, value);
		assertEquals(value.toString(), text);
		assertEquals(value, EcoreUtil.createFromString(BinderyTypes.ATTACHMENT, text));
	}

	/**
	 * SH-05: the types package looks like installed code, not a dynamic model, to frameworks that store models.
	 * CDO replaces the factory of every package whose class is exactly {@link EPackageImpl}, which would lose
	 * the text form, and needs a package to be in a resource to send it to the server.
	 */
	@Test
	void sh05_typesPackageIsNotADynamicPackage() {
		assertNotSame(EPackageImpl.class, BinderyTypes.eINSTANCE.getClass());
		assertEquals(URI.createURI(BinderyTypes.NS_URI), BinderyTypes.eINSTANCE.eResource().getURI());
	}

	@Test
	void fs04_writeInlineWritesTheDataForm() {
		EDocumentAttachment value = new EDocumentAttachment(HELLO, 5, "text/plain", null);
		String[] text = new String[1];
		BinderyTypes.writeInline(v -> "hello".getBytes(StandardCharsets.UTF_8),
				() -> text[0] = EcoreUtil.convertToString(BinderyTypes.ATTACHMENT, value));
		assertEquals("data:text/plain;base64,aGVsbG8=", text[0]);
		assertEquals(value.toString(), EcoreUtil.convertToString(BinderyTypes.ATTACHMENT, value));
	}
}
