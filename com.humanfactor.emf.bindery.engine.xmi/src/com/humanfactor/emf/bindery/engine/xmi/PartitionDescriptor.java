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
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.ContentHandler;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.URIConverter;
import org.eclipse.emf.ecore.resource.impl.ExtensibleURIConverterImpl;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.xmi.impl.RootXMLContentHandlerImpl;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.ecore.xmi.impl.XMLResourceImpl;

/**
 * The descriptor file of a partitioned document (FS-03): a small XMI file whose root element records the
 * document's content type, its partition folder relative to the descriptor, and the ID of its root
 * partition. Open recognizes it by the root element's namespace, read from the first lines of the file
 * with EMF's {@link RootXMLContentHandlerImpl}, whatever the file is called.
 */
final class PartitionDescriptor {

	/** The descriptor's namespace, with its format version. */
	static final String NS_URI = "http://www.humanfactor.com/bindery/partitioned/1.0.0";

	/** A content type ID for the descriptor, as EMF's content handlers report it. */
	static final String CONTENT_TYPE = "com.humanfactor.emf.bindery.partitioned";

	/** The suffix of a partition folder's name, after the descriptor's file name. */
	static final String FOLDER_SUFFIX = ".partitions";
	/** Ends the name of the folder an upgrade partitions a document into (SPI-05). */
	static final String UPGRADING_SUFFIX = ".upgrading";

	private static final EPackage PACKAGE;
	private static final EClass DOCUMENT;
	private static final EAttribute CONTENT_TYPE_ATTRIBUTE;
	private static final EAttribute PARTITIONS;
	private static final EAttribute ROOT_PARTITION;

	static {
		EcoreFactory ecore = EcoreFactory.eINSTANCE;
		PACKAGE = ecore.createEPackage();
		PACKAGE.setName("partitioned");
		PACKAGE.setNsPrefix("bindery");
		PACKAGE.setNsURI(NS_URI);
		DOCUMENT = ecore.createEClass();
		DOCUMENT.setName("PartitionedDocument");
		PACKAGE.getEClassifiers().add(DOCUMENT);
		CONTENT_TYPE_ATTRIBUTE = attribute("contentType");
		PARTITIONS = attribute("partitions");
		ROOT_PARTITION = attribute("rootPartition");
	}

	private static EAttribute attribute(String name) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(EcorePackage.Literals.ESTRING);
		attribute.setLowerBound(1);
		DOCUMENT.getEStructuralFeatures().add(attribute);
		return attribute;
	}

	/**
	 * What a descriptor records.
	 *
	 * @param contentType   the document's content type (SPI-08)
	 * @param partitions    the partition folder, relative to the descriptor
	 * @param rootPartition the ID of the partition that holds the document's root element
	 */
	record Contents(String contentType, String partitions, String rootPartition) {
	}

	private PartitionDescriptor() {
	}

	/** @return the partition folder a new descriptor at {@code document} uses: {@code Orders.library.partitions} */
	static String folderName(URI document) {
		return URI.decode(document.lastSegment()) + FOLDER_SUFFIX;
	}

	/** @return the partition folder a new descriptor at {@code document} uses, as a URI without a trailing slash */
	static URI folderFor(URI document) {
		return document.trimSegments(1).appendSegment(folderName(document));
	}

	/**
	 * @return the folder an upgrade (SPI-05) partitions a document into before it takes the usual name:
	 *         {@code Orders.library.partitions.upgrading}
	 */
	static URI upgradingFolderFor(URI document) {
		return document.trimSegments(1).appendSegment(folderName(document) + UPGRADING_SUFFIX);
	}

	/**
	 * @return the first free name for the backup of an upgraded document's old partitions:
	 *         {@code Orders.library.partitions.1.0.0}, or {@code Orders.library.partitions.1.0.0-2} and so
	 *         on if that is taken
	 */
	static URI backupFolderFor(URI document, String version, java.util.function.Predicate<URI> exists) {
		String name = folderName(document) + "." + (version.matches("[0-9A-Za-z._-]+") ? version : "old");
		URI folder = document.trimSegments(1).appendSegment(name);
		for (int i = 2; exists.test(folder); i++) {
			folder = document.trimSegments(1).appendSegment(name + "-" + i);
		}
		return folder;
	}

	/**
	 * @return whether a folder named {@code name} holds partitions: a document's partition folder, an
	 *         upgrade's folder before it is renamed, or the backup of an upgraded document's old partitions
	 */
	static boolean isPartitionFolderName(String name) {
		int at = name.lastIndexOf(FOLDER_SUFFIX);
		if (at <= 0) {
			return false;
		}
		String rest = name.substring(at + FOLDER_SUFFIX.length());
		return rest.isEmpty() || rest.matches("\\.[0-9A-Za-z._-]+");
	}

	/** @return the folder {@code contents} names, resolved against the descriptor at {@code document} */
	static URI folderOf(URI document, Contents contents) {
		URI folder = URI.createURI(contents.partitions()).resolve(document);
		return folder.hasTrailingPathSeparator() ? folder.trimSegments(1) : folder;
	}

	/**
	 * @return whether the file at {@code uri} has a root element in {@code namespace}, or, for a file with
	 *         several roots in an {@code xmi:XMI} element, a first root in it
	 */
	static boolean hasRootNamespace(URIConverter converter, URI uri, String namespace) {
		ContentHandler handler = new RootXMLContentHandlerImpl(namespace, null, "xmi", namespace, null);
		// The converter opens a stream that the handler can mark and reset, as EMF does for its own lookups.
		URIConverter detector = new ExtensibleURIConverterImpl(converter.getURIHandlers(), List.of(handler));
		detector.getURIMap().putAll(converter.getURIMap());
		try {
			Map<String, ?> description = detector.contentDescription(uri, null);
			return description.get(ContentHandler.VALIDITY_PROPERTY) == ContentHandler.Validity.VALID
					&& namespace.equals(description.get(ContentHandler.CONTENT_TYPE_PROPERTY));
		} catch (IOException | RuntimeException e) {
			return false; // unreadable here; loading reports why
		}
	}

	/** @return whether the file at {@code uri} is a descriptor */
	static boolean isDescriptor(URIConverter converter, URI uri) {
		return hasRootNamespace(converter, uri, NS_URI);
	}

	/**
	 * @throws IOException if the file cannot be read, or is not a complete descriptor
	 */
	static Contents read(URI uri) throws IOException {
		Resource resource = resourceSet().createResource(uri);
		resource.load(null);
		EObject root = resource.getContents().isEmpty() ? null : resource.getContents().get(0);
		if (root == null || root.eClass() != DOCUMENT) {
			throw new IOException(uri + " is not a partitioned document descriptor");
		}
		Contents contents = new Contents((String) root.eGet(CONTENT_TYPE_ATTRIBUTE), (String) root.eGet(PARTITIONS),
				(String) root.eGet(ROOT_PARTITION));
		if (contents.contentType() == null || contents.partitions() == null || contents.rootPartition() == null) {
			throw new IOException(uri + " is missing its content type, partition folder or root partition");
		}
		return contents;
	}

	static void write(URI uri, Contents contents) throws IOException {
		EObject root = PACKAGE.getEFactoryInstance().create(DOCUMENT);
		root.eSet(CONTENT_TYPE_ATTRIBUTE, contents.contentType());
		root.eSet(PARTITIONS, contents.partitions());
		root.eSet(ROOT_PARTITION, contents.rootPartition());
		Resource resource = resourceSet().createResource(uri);
		resource.getContents().add(root);
		resource.save(Map.of(XMLResourceImpl.OPTION_LINE_DELIMITER, Resource.OPTION_LINE_DELIMITER_UNSPECIFIED));
	}

	private static ResourceSet resourceSet() {
		ResourceSet resourceSet = new ResourceSetImpl();
		resourceSet.getPackageRegistry().put(NS_URI, PACKAGE);
		resourceSet.getResourceFactoryRegistry().getExtensionToFactoryMap()
				.put(Resource.Factory.Registry.DEFAULT_EXTENSION, (Resource.Factory) XMIResourceImpl::new);
		return resourceSet;
	}
}
