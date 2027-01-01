/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.ExtendedMetaData;
import org.eclipse.emf.ecore.util.FeatureMap;
import org.eclipse.emf.edit.command.AddCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;

/** A model with a feature map, which CDO can't store (EDOC-408). */
class CdoFeatureMapTest {

	/** A shelf of lists; a mixed list has a feature map, and a scratch list one that isn't stored. */
	private static final EPackage PACKAGE = EcoreFactory.eINSTANCE.createEPackage();
	private static final EClass SHELF = type("Shelf");
	private static final EClass LIST = type("List");
	private static final EClass MIXED = type("MixedList");
	private static final EClass SCRATCH = type("ScratchList");
	private static final EReference LISTS = EcoreFactory.eINSTANCE.createEReference();
	private static final EAttribute ITEMS = attribute(MIXED, "items", EcorePackage.Literals.EFEATURE_MAP_ENTRY);
	private static final EAttribute TITLES = attribute(MIXED, "titles", EcorePackage.Literals.ESTRING);

	static {
		PACKAGE.setName("shelf");
		PACKAGE.setNsPrefix("shelf");
		PACKAGE.setNsURI("http://bindery.test/cdo/shelf/1.0.0");
		LISTS.setName("lists");
		LISTS.setEType(LIST);
		LISTS.setContainment(true);
		LISTS.setUpperBound(-1);
		SHELF.getEStructuralFeatures().add(LISTS);
		MIXED.getESuperTypes().add(LIST);
		SCRATCH.getESuperTypes().add(LIST);
		ExtendedMetaData.INSTANCE.setFeatureKind(ITEMS, ExtendedMetaData.GROUP_FEATURE);
		ExtendedMetaData.INSTANCE.setGroup(TITLES, ITEMS);
		TITLES.setTransient(true);
		TITLES.setVolatile(true);
		TITLES.setDerived(true);
		attribute(SCRATCH, "notes", EcorePackage.Literals.EFEATURE_MAP_ENTRY).setTransient(true);
		CDOUtil.prepareDynamicEPackage(PACKAGE);
		EPackage.Registry.INSTANCE.put(PACKAGE.getNsURI(), PACKAGE);
	}

	@TempDir
	Path folder;

	private CdoTestServer server;
	private List<String> commits;
	private EDocumentEngines engines;
	private CdoDocumentEngine engine;
	private URI uri;

	private static EClass type(String name) {
		EClass type = EcoreFactory.eINSTANCE.createEClass();
		type.setName(name);
		PACKAGE.getEClassifiers().add(type);
		return type;
	}

	private static EAttribute attribute(EClass type, String name, org.eclipse.emf.ecore.EDataType dataType) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(dataType);
		attribute.setUpperBound(-1);
		type.getEStructuralFeatures().add(attribute);
		return attribute;
	}

	private static EObject shelf(EClass... lists) {
		EObject shelf = EcoreUtil.create(SHELF);
		for (EClass list : lists) {
			lists(shelf).add(EcoreUtil.create(list));
		}
		return shelf;
	}

	@SuppressWarnings("unchecked")
	private static List<EObject> lists(EObject shelf) {
		return (List<EObject>) shelf.eGet(LISTS);
	}

	@BeforeEach
	void setUp() {
		server = new CdoTestServer(Map.of(), true, true, true, "repo");
		commits = server.commits("repo");
		engines = new EDocumentEngines();
		engines.register(new XmiDocumentEngine(), "file");
		engine = CdoTestServer.engine(engines);
		engine.setOfflineFolder(folder.resolve("offline").toFile());
		uri = server.uri("repo/Mine.shelf");
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		server.close();
	}

	private void refused(org.junit.jupiter.api.function.Executable action, String name) {
		EDocumentException e = assertThrows(EDocumentException.class, action);
		assertEquals(EDocumentError.MODEL_NOT_SUPPORTED, e.getError(), e.getMessage());
		assertEquals(name + " can't be stored on CDO, which doesn't support the feature map MixedList.items.",
				e.getMessage());
	}

	@Test
	void edoc408_newRefusesBeforeItConnects() {
		EObject filled = shelf(LIST, MIXED);
		((FeatureMap) lists(filled).get(1).eGet(ITEMS)).add((EStructuralFeature) TITLES, "Emma");

		refused(() -> engine.create(uri, filled, null, null), "Mine");
		refused(() -> engine.create(uri, shelf(MIXED), null, null), "Mine"); // CDO refuses an empty one too
		refused(() -> engine.create(uri, shelf(MIXED), Map.of(CdoDocumentEngine.OPTION_OFFLINE, true), null), "Mine");
		refused(() -> engine.create(URI.createURI("cdo://nowhere/repo/Mine.shelf"), shelf(MIXED), null, null), "Mine");

		assertEquals(List.of(), commits);
		assertEquals(0, server.sessions("repo"));
	}

	@Test
	void edoc408_saveOnRefusesAndKeepsTheOriginalOpen() throws Exception {
		EDocument file = engines.create(URI.createFileURI(folder.resolve("Mine.shelf").toString()), shelf(MIXED), null,
				null);
		refused(() -> file.saveOn(uri, null, null), "Mine");
		assertTrue(file.isOpen());
		assertEquals(List.of(), commits);
	}

	@Test
	void edoc408_saveAndSaveAsRefuseAnAddedElement() throws Exception {
		EDocument document = engine.create(uri, shelf(LIST), null, null);
		commits.clear();
		EObject added = EcoreUtil.create(MIXED);
		document.getEditingDomain().getCommandStack()
				.execute(AddCommand.create(document.getEditingDomain(), document.getRoot(), LISTS, added));

		refused(() -> document.save(null, null), "Mine");
		refused(() -> document.saveAs(server.uri("repo/Other.shelf"), null, null), "Mine");
		assertEquals(List.of(), commits, "nothing was sent");
		assertTrue(document.isSaveNeeded(), "the document keeps its changes");
		assertEquals(uri, document.getURI());

		document.getEditingDomain().getCommandStack().undo();
		document.save(null, null);
		assertFalse(document.isSaveNeeded());
	}

	@Test
	void edoc408_theRestOfTheMetamodelIsStored() throws Exception {
		EDocument document = engine.create(uri, shelf(LIST, SCRATCH), null, null);
		assertEquals(1, commits.size());
		assertEquals(2, lists(document.getRoot()).size(), "with a feature map that isn't stored");
	}
}
