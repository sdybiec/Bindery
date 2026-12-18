/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi;

import java.io.IOException;
import java.io.InputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.resource.URIConverter;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Reads the namespace of an XMI file's root element from its first lines, without loading it: a model's
 * content type, with its version (SPI-08), so Open can ask before upgrading it (SPI-05, EDOC-202). For a
 * file with several roots in an {@code xmi:XMI} element, it is the first root's namespace.
 */
final class RootNamespace {

	private static final String XMI_NAMESPACE_PREFIX = "http://www.omg.org/XMI";
	private static final String XMI_NAMESPACE_SPEC = "http://www.omg.org/spec/XMI/";

	private RootNamespace() {
	}

	/** Stops the parse at the element that names the namespace. */
	private static final class Found extends SAXException {
		private static final long serialVersionUID = 1L;
		final String namespace;

		Found(String namespace) {
			this.namespace = namespace;
		}
	}

	/** @return the root element's namespace, or {@code null} if the file is not XML or has none */
	static String of(URIConverter converter, URI uri) {
		try {
			return of(converter.createInputStream(uri));
		} catch (IOException | RuntimeException e) {
			return null; // Loading reports why.
		}
	}

	/**
	 * @param stream the file's content, which this closes
	 * @return the root element's namespace, or {@code null} if the content is not XML or has none
	 */
	static String of(InputStream stream) {
		try (InputStream in = stream) {
			factory().newSAXParser().parse(in, new DefaultHandler() {
				private boolean inXmiWrapper;

				@Override
				public void startElement(String namespace, String localName, String qName, Attributes attributes)
						throws SAXException {
					if (!inXmiWrapper && "XMI".equals(localName) && isXmi(namespace)) {
						inXmiWrapper = true; // several roots: the first child is the first root
						return;
					}
					throw new Found(namespace == null || namespace.isEmpty() ? null : namespace);
				}
			});
		} catch (Found found) {
			return found.namespace;
		} catch (IOException | SAXException | ParserConfigurationException | RuntimeException e) {
			// Not readable as XML here; loading reports why.
		}
		return null;
	}

	private static boolean isXmi(String namespace) {
		return namespace != null && (namespace.startsWith(XMI_NAMESPACE_PREFIX) || namespace.startsWith(XMI_NAMESPACE_SPEC));
	}

	private static SAXParserFactory factory() throws ParserConfigurationException, SAXException {
		SAXParserFactory factory = SAXParserFactory.newInstance();
		factory.setNamespaceAware(true);
		factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
		factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
		return factory;
	}
}
