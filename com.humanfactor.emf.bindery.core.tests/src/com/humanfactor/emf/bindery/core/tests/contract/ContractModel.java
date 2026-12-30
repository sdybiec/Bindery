/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core.tests.contract;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.SetCommand;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;

/** The model the contract tests share: a tracker of issues, which can block each other through a two-way reference. */
public final class ContractModel {

	public static final String NS_URI = "http://bindery.test/contract/tracker/1.0.0";

	public static final EPackage PACKAGE;
	static final EClass TRACKER;
	static final EClass ISSUE;
	static final EReference ISSUES;
	public static final EAttribute TITLE;
	static final EAttribute SCREENSHOT;
	public static final EReference BLOCKS;
	static final EReference BLOCKED_BY;
	/** One-way. */
	public static final EReference RELATED;

	static {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		PACKAGE = f.createEPackage();
		PACKAGE.setName("tracker");
		PACKAGE.setNsPrefix("tracker");
		PACKAGE.setNsURI(NS_URI);
		TRACKER = f.createEClass();
		TRACKER.setName("Tracker");
		ISSUE = f.createEClass();
		ISSUE.setName("Issue");
		PACKAGE.getEClassifiers().addAll(List.of(TRACKER, ISSUE));
		ISSUES = issues("issues");
		ISSUES.setContainment(true);
		TRACKER.getEStructuralFeatures().addAll(List.of(attribute("name", EcorePackage.Literals.ESTRING), ISSUES));
		TITLE = attribute("title", EcorePackage.Literals.ESTRING);
		SCREENSHOT = attribute("screenshot", BinderyTypes.ATTACHMENT);
		BLOCKS = issues("blocks");
		BLOCKED_BY = issues("blockedBy");
		RELATED = issues("related");
		BLOCKS.setEOpposite(BLOCKED_BY);
		BLOCKED_BY.setEOpposite(BLOCKS);
		ISSUE.getEStructuralFeatures().addAll(List.of(TITLE, SCREENSHOT, BLOCKS, BLOCKED_BY, RELATED));
		EPackage.Registry.INSTANCE.put(NS_URI, PACKAGE);
	}

	private ContractModel() {
	}

	private static EAttribute attribute(String name, EDataType type) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(type);
		return attribute;
	}

	private static EReference issues(String name) {
		EReference reference = EcoreFactory.eINSTANCE.createEReference();
		reference.setName(name);
		reference.setEType(ISSUE);
		reference.setUpperBound(-1);
		return reference;
	}

	public static EObject tracker(String... titles) {
		EObject tracker = PACKAGE.getEFactoryInstance().create(TRACKER);
		for (String title : titles) {
			list(tracker, ISSUES).add(issue(title));
		}
		return tracker;
	}

	static EObject issue(String title) {
		EObject issue = PACKAGE.getEFactoryInstance().create(ISSUE);
		issue.eSet(TITLE, title);
		return issue;
	}

	@SuppressWarnings("unchecked")
	public static List<EObject> list(EObject object, EReference reference) {
		return (List<EObject>) object.eGet(reference);
	}

	public static EObject issue(EDocument document, int index) {
		return list(document.getRoot(), ISSUES).get(index);
	}

	public static List<String> titles(EDocument document) {
		return titles(list(document.getRoot(), ISSUES));
	}

	public static List<String> titles(EObject tracker) {
		return titles(list(tracker, ISSUES));
	}

	public static List<String> titles(List<EObject> issues) {
		return issues.stream().map(issue -> (String) issue.eGet(TITLE)).toList();
	}

	public static void set(EDocument document, EObject object, EStructuralFeature feature, Object value) {
		document.getEditingDomain().getCommandStack()
				.execute(SetCommand.create(document.getEditingDomain(), object, feature, value));
	}

	public static void rename(EDocument document, int index, String title) {
		set(document, issue(document, index), TITLE, title);
	}

	public static void addIssue(EDocument document, String title) {
		add(document, document.getRoot(), ISSUES, issue(title));
	}

	static void block(EDocument document, int blocking, int blocked) {
		add(document, issue(document, blocking), BLOCKS, issue(document, blocked));
	}

	public static void add(EDocument document, EObject owner, EStructuralFeature feature, Object value) {
		document.getEditingDomain().getCommandStack()
				.execute(AddCommand.create(document.getEditingDomain(), owner, feature, value));
	}

	/**
	 * @param ordered whether to keep the order of the lists at both ends of the two-way reference
	 * @return the issues in order, each with its attachment and the issues it blocks and is blocked by
	 */
	static List<String> content(EDocument document, boolean ordered) {
		return content(document.getRoot(), ordered);
	}

	static List<String> content(EObject tracker, boolean ordered) {
		List<String> content = new ArrayList<>();
		for (EObject issue : list(tracker, ISSUES)) {
			List<String> blocks = titles(list(issue, BLOCKS));
			List<String> blockedBy = titles(list(issue, BLOCKED_BY));
			content.add(issue.eGet(TITLE) + " " + issue.eGet(SCREENSHOT) + " blocks "
					+ (ordered ? blocks : blocks.stream().sorted().toList()) + " blocked by "
					+ (ordered ? blockedBy : blockedBy.stream().sorted().toList()));
		}
		return content;
	}
}
