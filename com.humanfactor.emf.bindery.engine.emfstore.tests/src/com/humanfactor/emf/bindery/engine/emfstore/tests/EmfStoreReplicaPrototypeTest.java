/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.emfstore.client.ESReplica;
import org.eclipse.emf.emfstore.client.ESReplicaOptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;

/** What EMFStore's replica does with a reference to another document (08-replicas.md, What the prototypes found). */
class EmfStoreReplicaPrototypeTest {

	private static EClass node;
	private static EAttribute name;
	private static EReference other;

	@TempDir
	Path dir;

	@BeforeAll
	static void createMetamodel() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage links = f.createEPackage();
		links.setName("links");
		links.setNsPrefix("links");
		links.setNsURI("http://bindery.test/links");
		node = f.createEClass();
		node.setName("Node");
		name = f.createEAttribute();
		name.setName("name");
		name.setEType(EcorePackage.Literals.ESTRING);
		other = f.createEReference();
		other.setName("other");
		other.setEType(node);
		node.getEStructuralFeatures().addAll(List.of(name, other));
		links.getEClassifiers().add(node);
		EPackage.Registry.INSTANCE.put(links.getNsURI(), links);
		Resource.Factory.Registry.INSTANCE.getExtensionToFactoryMap().put("links", new XMIResourceFactoryImpl());
	}

	@Test
	void aReferenceToAnotherDocumentIsResolvedWhileLoading() throws Exception {
		EObject seen = referenceSeenByAReader(false);

		assertFalse(seen.eIsProxy());
		assertEquals("there", seen.eGet(name));
	}

	@Test
	void aReferenceThatCannotBeResolvedStaysAProxyForReaders() throws Exception {
		assertTrue(referenceSeenByAReader(true).eIsProxy());
	}

	/**
	 * Shares a document whose root refers to an element in a file, and opens a replica of it.
	 *
	 * @param restored whether the file is missing while the replica opens, and there again when it is read
	 * @return what a reader gets for the reference
	 */
	private EObject referenceSeenByAReader(boolean restored) throws Exception {
		Path path = dir.resolve("target.links");
		URI file = URI.createFileURI(path.toString());
		Resource target = new XMIResourceImpl(file);
		target.getContents().add(node("there"));
		target.save(null);
		EObject root = node("here");
		EObject proxy = EcoreUtil.create(node);
		((InternalEObject) proxy).eSetProxyURI(file.appendFragment("/"));
		root.eSet(other, proxy);

		TestServer server = TestServer.start();
		EmfStoreDocumentEngine engine = new EmfStoreDocumentEngine();
		Map<String, Object> options = Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
		try {
			EDocument document = engine.create(server.uri().appendSegment("new").appendSegment("Links"), root, options,
					null);
			if (restored) {
				Files.delete(path);
			}
			try (ESReplica replica = server.server().openReplica(document.getURI().segment(0), TestServer.SUPER_USER,
					TestServer.SUPER_PASSWORD, new ESReplicaOptions(), null)) {
				target.save(null);
				return replica.read(model -> {
					EObject here = model.getModelElements().get(0);
					Object before = here.eGet(other, false);
					assertSame(before, here.eGet(other), "reading resolves nothing, so it changes nothing");
					return (EObject) before;
				});
			}
		} finally {
			engine.dispose();
		}
	}

	private EObject node(String text) {
		EObject created = EcoreUtil.create(node);
		created.eSet(name, text);
		return created;
	}
}
