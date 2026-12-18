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

import java.util.List;

import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;

import com.humanfactor.emf.bindery.core.types.BinderyTypes;

/**
 * The tests' metamodel, installed as an application's would be: a tracker of issues, each with a title, an
 * optional screenshot and files (SH-05).
 */
final class Tracker {

	static final String NS_URI = "http://bindery.test/cdo/tracker/1.0.0";

	static final EPackage PACKAGE;
	static final EClass TRACKER;
	static final EClass ISSUE;
	static final EAttribute NAME;
	static final EReference ISSUES;
	static final EAttribute TITLE;
	static final EAttribute SCREENSHOT;
	/** A single reference to another issue: a class of a dynamic model, with no Java class. */
	static final EReference DUPLICATE_OF;

	static {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName("tracker");
		pkg.setNsPrefix("tracker");
		pkg.setNsURI(NS_URI);
		TRACKER = f.createEClass();
		TRACKER.setName("Tracker");
		ISSUE = f.createEClass();
		ISSUE.setName("Issue");
		pkg.getEClassifiers().addAll(List.of(TRACKER, ISSUE));
		NAME = attribute("name", EcorePackage.Literals.ESTRING);
		TRACKER.getEStructuralFeatures().add(NAME);
		ISSUES = f.createEReference();
		ISSUES.setName("issues");
		ISSUES.setEType(ISSUE);
		ISSUES.setContainment(true);
		ISSUES.setUpperBound(-1);
		TRACKER.getEStructuralFeatures().add(ISSUES);
		TITLE = attribute("title", EcorePackage.Literals.ESTRING);
		SCREENSHOT = attribute("screenshot", BinderyTypes.ATTACHMENT);
		ISSUE.getEStructuralFeatures().addAll(List.of(TITLE, SCREENSHOT));
		DUPLICATE_OF = f.createEReference();
		DUPLICATE_OF.setName("duplicateOf");
		DUPLICATE_OF.setEType(ISSUE);
		ISSUE.getEStructuralFeatures().add(DUPLICATE_OF);
		CDOUtil.prepareDynamicEPackage(pkg);
		EPackage.Registry.INSTANCE.put(NS_URI, pkg);
		PACKAGE = pkg;
	}

	private static EAttribute attribute(String name, org.eclipse.emf.ecore.EDataType type) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(type);
		return attribute;
	}

	/** @return a new tracker named {@code name} with an issue for each title */
	static EObject newTracker(String name, String... titles) {
		EObject tracker = PACKAGE.getEFactoryInstance().create(TRACKER);
		tracker.eSet(NAME, name);
		for (String title : titles) {
			issues(tracker).add(newIssue(title));
		}
		return tracker;
	}

	static EObject newIssue(String title) {
		EObject issue = PACKAGE.getEFactoryInstance().create(ISSUE);
		issue.eSet(TITLE, title);
		return issue;
	}

	@SuppressWarnings("unchecked")
	static List<EObject> issues(EObject tracker) {
		return (List<EObject>) tracker.eGet(ISSUES);
	}

	static List<String> titles(EObject tracker) {
		return issues(tracker).stream().map(issue -> (String) issue.eGet(TITLE)).toList();
	}

	private Tracker() {
	}
}
