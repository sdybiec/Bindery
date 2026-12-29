/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.keys.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.EMap;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAnnotation;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.ExtendedMetaData;
import org.eclipse.emf.ecore.util.FeatureMap;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.keys.EDocumentDuplicateKey;
import com.humanfactor.emf.bindery.keys.EDocumentKeyCheck;
import com.humanfactor.emf.bindery.keys.EDocumentKeyDifference;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Comparison;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.EmptyKeys;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Scope;
import com.humanfactor.emf.bindery.keys.EDocumentKeyProblem;
import com.humanfactor.emf.bindery.keys.EDocumentKeyProblem.Source;
import com.humanfactor.emf.bindery.keys.EDocumentKeySettings;

/** The key policy and the check for duplicates (06-keys.md), on departments of employees. */
class EDocumentKeysTest {

	private final EPackage company = EcoreFactory.eINSTANCE.createEPackage();
	private final EClass department = type("Department");
	private final EClass employee = type("Employee");
	private final EAttribute first = attribute(employee, "first", EcorePackage.Literals.ESTRING);
	private final EAttribute last = attribute(employee, "last", EcorePackage.Literals.ESTRING);
	private final EAttribute number = attribute(employee, "number", EcorePackage.Literals.EINT);
	private final EAttribute nicknames = attribute(employee, "nicknames", EcorePackage.Literals.ESTRING);
	private final EReference employees = reference(department, "employees", employee, true);
	private final EReference visitors = reference(department, "visitors", employee, false);
	private final EReference departments = reference(department, "departments", department, true);

	EDocumentKeysTest() {
		company.setName("company");
		company.setNsPrefix("company");
		company.setNsURI("http://bindery.test/company");
		nicknames.setUpperBound(-1);
		employees.getEKeys().add(first);
		employees.getEKeys().add(last);
	}

	// ---- the policy -----------------------------------------------------------------------------------------------

	@Test
	void eKeysAloneWarnWithinOneOwner() {
		assertEquals(new EDocumentKeyPolicy(employees, List.of(first, last), Scope.OWNER, Comparison.EXACT,
				EmptyKeys.IGNORE, OnDuplicate.WARN), policy(new EDocumentKeyPolicies()));
		assertTrue(new EDocumentKeyPolicies().getPolicy(visitors).isEmpty(), "a reference without keys has no policy");
	}

	@Test
	void eachSourceOverridesTheOnesBeforeItSettingBySetting() {
		annotate(employees, Map.of("key.compare", "normalized", "key.onDuplicate", "conflict"));
		EDocumentKeyPolicies policies = project(Map.of("key.onDuplicate", "reject", "key.scope", "document"));
		assertEquals(new EDocumentKeyPolicy(employees, List.of(first, last), Scope.DOCUMENT, Comparison.NORMALIZED,
				EmptyKeys.IGNORE, OnDuplicate.REJECT), policy(policies));
	}

	@Test
	void aProjectCanLoosenARuleAndTurnItOff() {
		annotate(employees, Map.of("key.onDuplicate", "reject"));
		assertEquals(OnDuplicate.ALLOW, policy(project(Map.of("key.onDuplicate", "allow"))).onDuplicate());
	}

	@Test
	void theAnnotationGivesKeysWithoutEKeys() {
		annotate(visitors, Map.of("key", " last  first ", "order", "ignore"));
		assertEquals(List.of(last, first), new EDocumentKeyPolicies().getPolicy(visitors).orElseThrow().keys());
	}

	@Test
	void codeOnlyMakesAPolicyStricter() {
		annotate(employees, Map.of("key.onDuplicate", "conflict", "key.compare", "ignoreCase"));
		EDocumentKeyPolicies looser = code(new EDocumentKeySettings(null, Scope.OWNER, Comparison.EXACT,
				EmptyKeys.IGNORE, OnDuplicate.ALLOW));
		assertEquals(policy(new EDocumentKeyPolicies()), policy(looser));
		EDocumentKeyPolicy stricter = policy(code(new EDocumentKeySettings(null, Scope.DOCUMENT,
				Comparison.NORMALIZED, EmptyKeys.COMPARE, OnDuplicate.REJECT)));
		assertEquals(new EDocumentKeyPolicy(employees, List.of(first, last), Scope.DOCUMENT, Comparison.NORMALIZED,
				EmptyKeys.COMPARE, OnDuplicate.REJECT), stricter);
	}

	@Test
	void codeGivesKeysOnlyWhereThereAreNone() {
		EDocumentKeyPolicies policies = new EDocumentKeyPolicies(null,
				r -> new EDocumentKeySettings(List.of("number"), null, null, null, OnDuplicate.REJECT));
		assertEquals(List.of(number), policies.getPolicy(visitors).orElseThrow().keys());
		assertEquals(OnDuplicate.WARN, policy(policies).onDuplicate(), "the whole source is ignored");
		assertTrue(problems(policies).contains(new EDocumentKeyProblem(employees, Source.CODE,
				"Department.employees: code can't replace the keys that the model or the project gives")));
	}

	@Test
	void aMistakeIsReportedAndItsSourceIgnored() {
		annotate(employees, Map.of("key", "surname", "key.onDuplicate", "reject"));
		EDocumentKeyPolicies policies = project(Map.of("key.onDuplicate", "refuse", "key.scope", "document"));
		assertEquals(new EDocumentKeyPolicy(employees, List.of(first, last), Scope.OWNER, Comparison.EXACT,
				EmptyKeys.IGNORE, OnDuplicate.WARN), policy(policies));
		assertEquals(List.of(
				new EDocumentKeyProblem(employees, Source.ANNOTATION,
						"Department.employees: Employee has no attribute \"surname\""),
				new EDocumentKeyProblem(employees, Source.PROJECT, "Department.employees: \"refuse\" isn't a value of "
						+ "key.onDuplicate, which can be allow, warn, conflict, reject")),
				problems(policies));
	}

	@Test
	void whatCantBeAKeyIsReported() {
		EReference head = reference(department, "head", employee, true);
		head.setUpperBound(1);
		annotate(head, Map.of("key", "first"));
		annotate(visitors, Map.of("key", "nicknames"));
		annotate(departments, Map.of("key.scop", "document"));
		employees.getEKeys().add(nicknames);
		EDocumentKeyPolicies policies = new EDocumentKeyPolicies();
		assertEquals(List.of("Department.employees: \"nicknames\" can't be a key, because it has many values",
				"Department.visitors: \"nicknames\" can't be a key, because it has many values",
				"Department.departments: \"key.scop\" isn't a key setting",
				"Department.head: only a reference with many values has keys"),
				problems(policies).stream().map(EDocumentKeyProblem::message).toList());
		assertTrue(policies.getPolicy(employees).isEmpty());
	}

	@Test
	void settingsWithoutKeysMakeNoPolicy() {
		annotate(visitors, Map.of("key.onDuplicate", "reject", "key", " "));
		EDocumentKeyPolicies policies = new EDocumentKeyPolicies();
		assertTrue(policies.getPolicy(visitors).isEmpty());
		assertEquals(List.of(), problems(policies));
	}

	@Test
	void aPolicyNeedsAKey() {
		assertThrows(IllegalArgumentException.class, () -> new EDocumentKeyPolicy(employees, List.of(), Scope.OWNER,
				Comparison.EXACT, EmptyKeys.IGNORE, OnDuplicate.WARN));
	}

	// ---- the check ------------------------------------------------------------------------------------------------

	@Test
	void everyKeyIsCompared() {
		EObject sales = department(employee("Ann", "Lee"), employee("Ann", "Poe"), employee("Ann", "Lee"));
		EDocumentDuplicateKey duplicate = only(check(sales));
		assertEquals(sales, duplicate.owner());
		assertEquals(List.of("Ann", "Lee"), duplicate.values());
		assertEquals(List.of(employees(sales).get(0), employees(sales).get(2)), duplicate.elements());
		assertEquals(List.of(duplicate), new EDocumentKeyCheck(new EDocumentKeyPolicies()).checkLists(sales));
	}

	@Test
	void theScopeSaysWhetherDepartmentsAreCompared() {
		EObject company = department();
		add(company, departments, department(employee("Ann", "Lee")), department(employee("Ann", "Lee")));
		assertEquals(List.of(), check(company));
		annotate(employees, Map.of("key.scope", "document"));
		EDocumentDuplicateKey duplicate = only(check(company));
		assertNull(duplicate.owner());
		assertEquals(2, duplicate.elements().size());
		assertEquals(List.of(), new EDocumentKeyCheck(new EDocumentKeyPolicies()).checkLists(company));
	}

	@Test
	void oneElementInTwoListsIsNoDuplicate() {
		annotate(visitors, Map.of("key", "last", "key.scope", "document"));
		EObject ann = employee("Ann", "Lee");
		EObject sales = department(ann);
		EObject company = department();
		add(company, departments, sales);
		add(company, visitors, ann);
		add(sales, visitors, ann);
		assertEquals(List.of(), check(company));
		add(sales, visitors, employee("Bob", "Lee"));
		assertEquals(visitors, only(check(company)).policy().reference());
	}

	@Test
	void comparisonDecidesWhenTextIsEqual() {
		EObject cased = department(employee("Ann", "Weiß"), employee("ANN", "WEISS"));
		EObject spaced = department(employee("Ann", "de Vries"), employee(" ann", "De \u00a0 Vries\t"));
		assertEquals(List.of(), check(cased));
		annotate(employees, Map.of("key.compare", "ignoreCase"));
		assertEquals(List.of("Ann", "Weiß"), only(check(cased)).values());
		assertEquals(List.of(), check(spaced));
		annotate(employees, Map.of("key.compare", "normalized"));
		only(check(cased));
		only(check(spaced));
	}

	@Test
	void emptyKeysAreNoDuplicateUnlessAsked() {
		EObject sales = department(employee(null, null), employee(null, null), employee(" ", ""));
		assertEquals(List.of(), check(sales));
		annotate(employees, Map.of("key.empty", "compare"));
		assertEquals(Arrays.asList(null, null), only(check(sales)).values());
	}

	@Test
	void aKeyPartlySetIsCompared() {
		only(check(department(employee(null, "Lee"), employee(null, "Lee"))));
	}

	@Test
	void anUnsetNumberIsEmpty() {
		employees.getEKeys().clear();
		employees.getEKeys().add(number);
		EObject sales = department(employee("Ann", "Lee"), employee("Bob", "Poe"));
		assertEquals(List.of(), check(sales));
		employees(sales).forEach(e -> e.eSet(number, 7));
		assertEquals(List.of(7), only(check(sales)).values());
	}

	@Test
	void allowReportsNothing() {
		annotate(employees, Map.of("key.onDuplicate", "allow"));
		assertEquals(List.of(), check(department(employee("Ann", "Lee"), employee("Ann", "Lee"))));
	}

	@Test
	void anElementInAResourceOfItsOwnIsComparedOnceAndOnlyIfLoaded() {
		employees.setResolveProxies(true);
		ResourceSet set = new ResourceSetImpl();
		set.getResourceFactoryRegistry().getExtensionToFactoryMap().put("*", new XMIResourceFactoryImpl());
		Resource main = set.createResource(URI.createURI("mem:/main.xmi"));
		Resource part = set.createResource(URI.createURI("mem:/part.xmi"));
		EObject sales = department(employee("Ann", "Lee"));
		main.getContents().add(sales);
		EObject bob = employee("Bob", "Poe");
		employees(sales).add(bob);
		part.getContents().add(bob);
		EDocumentKeyCheck check = new EDocumentKeyCheck(new EDocumentKeyPolicies());
		List<EObject> roots = List.of(sales, bob);
		assertEquals(List.of(), check.check(roots));

		EObject proxy = employee(null, null);
		((InternalEObject) proxy).eSetProxyURI(URI.createURI("mem:/other.xmi#/"));
		employees(sales).add(proxy);
		assertEquals(List.of(), check.check(roots));
		assertEquals(2, set.getResources().size(), "nothing was loaded");

		Resource other = set.createResource(URI.createURI("mem:/other.xmi"));
		EObject ann = employee("Ann", "Lee");
		other.getContents().add(ann);
		assertTrue(other.isLoaded());
		assertEquals(List.of(employees(sales).get(0), ann), only(check.check(roots)).elements());
		assertFalse(ann.eIsProxy());
	}

	// ---- keeping one ----------------------------------------------------------------------------------------------

	@Test
	void keepingOneDeletesTheOthersAndTakesOverTheirReferences() {
		EObject kept = employee("Ann", "Lee");
		EObject dropped = employee("Ann", "Lee");
		EObject other = department();
		EObject root = department(kept, dropped);
		add(root, departments, other);
		add(root, visitors, kept, dropped);
		add(other, visitors, dropped);

		only(check(root)).keep(kept, List.of(dropped), List.of(root));

		assertEquals(List.of(kept), employees(root));
		assertEquals(List.of(kept), list(root, visitors), "not listed twice");
		assertEquals(List.of(kept), list(other, visitors));
	}

	@Test
	void keepingOneLeavesItsOwnReferences() {
		EReference mentor = single(employee, "mentor", employee);
		EReference desk = single(employee, "desk", department);
		EReference sitter = single(department, "sitter", employee);
		desk.setEOpposite(sitter);
		sitter.setEOpposite(desk);
		EObject kept = employee("Ann", "Lee");
		EObject dropped = employee("Ann", "Lee");
		EObject itsDesk = department();
		EObject othersDesk = department();
		EObject root = department(kept, dropped);
		add(root, departments, itsDesk, othersDesk);
		kept.eSet(mentor, dropped);
		kept.eSet(desk, itsDesk);
		dropped.eSet(desk, othersDesk);

		only(check(root)).keep(kept, List.of(dropped), List.of(root));

		assertNull(kept.eGet(mentor), "nobody is their own mentor");
		assertSame(itsDesk, kept.eGet(desk));
		assertNull(othersDesk.eGet(sitter));
	}

	@Test
	void aListThatOnlyRefersToItsElementsLosesThemAndTheDocumentDoesNot() {
		annotate(visitors, Map.of("key", "first", "key.scope", "document"));
		employees.getEKeys().clear();
		EObject kept = employee("Ann", "Lee");
		EObject dropped = employee("Ann", "Ray");
		EObject other = department();
		EObject root = department(kept, dropped);
		add(root, departments, other);
		add(root, visitors, kept);
		add(other, visitors, dropped);

		only(check(root)).keep(kept, List.of(dropped), List.of(root));

		assertEquals(List.of(), list(other, visitors));
		assertEquals(List.of(kept, dropped), employees(root));
	}

	@Test
	void anElementInsideADroppedOneCannotBeKept() {
		EAttribute name = attribute(department, "name", EcorePackage.Literals.ESTRING);
		departments.getEKeys().add(name);
		annotate(departments, Map.of("key.scope", "document"));
		EObject outer = department();
		EObject inner = department();
		outer.eSet(name, "Sales");
		inner.eSet(name, "Sales");
		add(outer, departments, inner);
		EObject root = department();
		add(root, departments, outer);

		EDocumentDuplicateKey duplicate = only(check(root));

		assertThrows(IllegalArgumentException.class, () -> duplicate.keep(inner, List.of(outer), List.of(root)));
		assertEquals(List.of(outer), list(root, departments));
	}

	// ---- helpers --------------------------------------------------------------------------------------------------

	@Test
	void combiningJoinsMapsByTheirKeys() {
		EReference contacts = reference(employee, "contacts", EcorePackage.Literals.ESTRING_TO_STRING_MAP_ENTRY, true);
		EObject mine = employee("Ann", "Lee");
		EObject theirs = employee("Ann", "Lee");
		contact(mine, contacts, "home", "1");
		contact(mine, contacts, "work", "2");
		contact(mine, contacts, "fax", "3");
		contact(theirs, contacts, "work", "4");
		contact(theirs, contacts, "fax", "3");
		EObject root = department(mine, theirs);
		EDocumentDuplicateKey duplicate = only(check(root));

		assertEquals(List.of(new EDocumentKeyDifference(contacts, "work", List.of(theirs, mine), false)),
				duplicate.getDifferences(theirs, List.of(mine)));
		duplicate.combine(theirs, List.of(mine), difference -> mine, List.of(root));

		assertEquals(Map.of("home", "1", "work", "2", "fax", "3"), ((EMap<?, ?>) theirs.eGet(contacts)).map());
		assertEquals(List.of(theirs), employees(root));
	}

	@Test
	void combiningJoinsFeatureMaps() {
		EAttribute notes = attribute(employee, "notes", EcorePackage.Literals.EFEATURE_MAP_ENTRY);
		notes.setUpperBound(-1);
		ExtendedMetaData.INSTANCE.setFeatureKind(notes, ExtendedMetaData.GROUP_FEATURE);
		EAttribute text = attribute(employee, "text", EcorePackage.Literals.ESTRING);
		EReference reports = reference(employee, "reports", employee, true);
		for (EStructuralFeature each : List.of(text, reports)) {
			each.setUpperBound(-1);
			each.setDerived(true);
			each.setTransient(true);
			each.setVolatile(true);
			ExtendedMetaData.INSTANCE.setGroup(each, notes);
		}
		EObject mine = employee("Ann", "Lee");
		EObject theirs = employee("Ann", "Lee");
		EObject cy = employee("Cy", "Poe");
		((FeatureMap) mine.eGet(notes)).add(text, "same");
		((FeatureMap) mine.eGet(notes)).add(reports, cy);
		((FeatureMap) mine.eGet(notes)).add(text, "mine");
		((FeatureMap) theirs.eGet(notes)).add(text, "same");
		EObject root = department(mine, theirs);
		EDocumentDuplicateKey duplicate = only(check(root));

		assertEquals(List.of(), duplicate.getDifferences(theirs, List.of(mine)));
		duplicate.combine(theirs, List.of(mine), difference -> null, List.of(root));

		FeatureMap joined = (FeatureMap) theirs.eGet(notes);
		assertEquals(List.of("same", cy, "mine"), joined.stream().map(FeatureMap.Entry::getValue).toList());
		assertSame(theirs, cy.eContainer());
	}

	@Test
	void combiningElementsOfDifferentClassesSaysWhatIsLost() {
		EClass manager = type("Manager");
		manager.getESuperTypes().add(employee);
		EAttribute car = attribute(manager, "car", EcorePackage.Literals.ESTRING);
		EObject mine = EcoreUtil.create(manager);
		mine.eSet(first, "Ann");
		mine.eSet(car, "blue");
		EObject theirs = employee("Ann", null);
		EObject root = department(mine, theirs);
		EDocumentDuplicateKey duplicate = only(check(root));

		assertEquals(List.of(new EDocumentKeyDifference(car, null, List.of(mine), true)),
				duplicate.getDifferences(theirs, List.of(mine)));
		duplicate.combine(theirs, List.of(mine), difference -> null, List.of(root));

		assertEquals(List.of(theirs), employees(root));
	}

	private static void contact(EObject owner, EReference contacts, String key, String value) {
		EObject entry = EcoreUtil.create(EcorePackage.Literals.ESTRING_TO_STRING_MAP_ENTRY);
		entry.eSet(EcorePackage.Literals.ESTRING_TO_STRING_MAP_ENTRY__KEY, key);
		entry.eSet(EcorePackage.Literals.ESTRING_TO_STRING_MAP_ENTRY__VALUE, value);
		list(owner, contacts).add(entry);
	}

	@Test
	void theNewOnesAreThoseThatDidNotHaveTheKeyBefore() {
		employees.getEKeys().addAll(List.of(first, last));
		EObject old = employee("Ann", "Lee");
		EObject renamed = employee("Ann", "Lee");
		EObject added = employee("Ann", "Lee");
		EDocumentDuplicateKey duplicate = only(check(department(old, renamed, added)));
		Map<EObject, List<String>> before = Map.of(old, List.of("Ann", "Lee"), renamed, List.of("Bob", "Lee"));

		assertEquals(List.of(renamed, added), duplicate.getNew(before::get));
		assertEquals(List.of(), duplicate.getNew(element -> List.of("Ann", "Lee")), "it was there before");
		assertEquals(List.of(), duplicate.getNew(element -> List.of("Eve", "Lee")), "they shared another key before");
	}

	@Test
	void anEngineCanGiveTheElementsItself() {
		employees.getEKeys().addAll(List.of(first, last));
		EDocumentKeyPolicy policy = policy(new EDocumentKeyPolicies());
		EObject ann = employee("Ann", "Lee");
		EObject other = employee("Ann", "Lee");

		EDocumentDuplicateKey duplicate = only(
				EDocumentKeyCheck.checkElements(policy, null, List.of(ann, employee("Bob", "Lee"), other, ann)));

		assertEquals(List.of(ann, other), duplicate.elements());
		assertNull(duplicate.owner());
	}

	private static EReference single(EClass owner, String name, EClass type) {
		EReference reference = reference(owner, name, type, false);
		reference.setUpperBound(1);
		return reference;
	}

	private EDocumentKeyPolicy policy(EDocumentKeyPolicies policies) {
		return policies.getPolicy(employees).orElseThrow();
	}

	private List<EDocumentKeyProblem> problems(EDocumentKeyPolicies policies) {
		return policies.getProblems(List.of(company));
	}

	private EDocumentKeyPolicies project(Map<String, String> settings) {
		return new EDocumentKeyPolicies(forEmployees(settings), null);
	}

	private Function<EReference, EDocumentKeySettings> forEmployees(Map<String, String> settings) {
		return reference -> reference == employees ? EDocumentKeySettings.parse(settings) : null;
	}

	private EDocumentKeyPolicies code(EDocumentKeySettings settings) {
		return new EDocumentKeyPolicies(null, reference -> reference == employees ? settings : null);
	}

	private List<EDocumentDuplicateKey> check(EObject root) {
		return new EDocumentKeyCheck(new EDocumentKeyPolicies()).check(List.of(root));
	}

	private static EDocumentDuplicateKey only(List<EDocumentDuplicateKey> duplicates) {
		assertEquals(1, duplicates.size(), () -> duplicates.toString());
		return duplicates.get(0);
	}

	private EObject department(EObject... staff) {
		EObject created = company.getEFactoryInstance().create(department);
		add(created, employees, staff);
		return created;
	}

	private EObject employee(String firstName, String lastName) {
		EObject created = company.getEFactoryInstance().create(employee);
		created.eSet(first, firstName);
		created.eSet(last, lastName);
		return created;
	}

	private EList<EObject> employees(EObject owner) {
		return list(owner, employees);
	}

	private static void add(EObject owner, EReference reference, EObject... elements) {
		list(owner, reference).addAll(List.of(elements));
	}

	@SuppressWarnings("unchecked")
	private static EList<EObject> list(EObject owner, EReference reference) {
		return (EList<EObject>) owner.eGet(reference);
	}

	private EClass type(String name) {
		EClass type = EcoreFactory.eINSTANCE.createEClass();
		type.setName(name);
		company.getEClassifiers().add(type);
		return type;
	}

	private static EAttribute attribute(EClass owner, String name, EDataType type) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(type);
		owner.getEStructuralFeatures().add(attribute);
		return attribute;
	}

	private static EReference reference(EClass owner, String name, EClass type, boolean containment) {
		EReference reference = EcoreFactory.eINSTANCE.createEReference();
		reference.setName(name);
		reference.setEType(type);
		reference.setUpperBound(-1);
		reference.setContainment(containment);
		owner.getEStructuralFeatures().add(reference);
		return reference;
	}

	private static void annotate(EReference reference, Map<String, String> details) {
		EAnnotation annotation = reference.getEAnnotation(EDocumentKeyPolicies.ANNOTATION);
		if (annotation == null) {
			annotation = EcoreFactory.eINSTANCE.createEAnnotation();
			annotation.setSource(EDocumentKeyPolicies.ANNOTATION);
			reference.getEAnnotations().add(annotation);
		}
		annotation.getDetails().clear();
		annotation.getDetails().putAll(details);
	}
}
