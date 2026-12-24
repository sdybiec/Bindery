package com.humanfactor.emf.bindery.engine.vellum.tests;

import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.attribute;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.error;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.execute;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.set;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.signedIn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.AddCommand;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;

/**
 * Conflicts over a shared key (SH-09): two users' changes that together leave two elements of one owner's list with the
 * same {@code eKeys}, which Vellum reports from 1.4.0 on. The two changes are on different elements, so the conflict is
 * on mine, with no feature in common (02-engines.md, Conflicts).
 *
 * <p>The metamodel is a company of departments, whose {@code staff} have the composite key {@code first}, {@code last}.
 * It has its own class because no other metamodel in the tests declares keys.
 */
class VellumKeyConflictTest {

	private static final String NS_URI = "http://bindery.test/vellum/company/1.0.0";
	private static final EPackage PACKAGE;
	private static final EClass COMPANY;
	private static final EClass DEPARTMENT;
	private static final EClass PERSON;
	private static final EReference DEPARTMENTS;
	private static final EReference STAFF;
	private static final EAttribute FIRST = attribute("first");
	private static final EAttribute LAST = attribute("last");

	static {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		PACKAGE = f.createEPackage();
		PACKAGE.setName("company");
		PACKAGE.setNsPrefix("company");
		PACKAGE.setNsURI(NS_URI);
		COMPANY = type("Company");
		DEPARTMENT = type("Department");
		PERSON = type("Person");
		PERSON.getEStructuralFeatures().addAll(List.of(FIRST, LAST));
		DEPARTMENTS = contents(COMPANY, "departments", DEPARTMENT);
		STAFF = contents(DEPARTMENT, "staff", PERSON);
		STAFF.getEKeys().addAll(List.of(FIRST, LAST));
	}

	@TempDir
	Path dir;

	private EDocumentEngines engines;
	private VellumDocumentEngine engine;
	/** Another user: its own engine and local workspace. */
	private VellumDocumentEngine other;
	private EDocument mine;
	private EDocument theirs;

	@BeforeAll
	static void startServer() throws Exception {
		EPackage.Registry.INSTANCE.put(NS_URI, PACKAGE);
		VellumDocumentEngineTest.startServer();
	}

	@AfterAll
	static void stopServer() throws Exception {
		VellumDocumentEngineTest.stopServer();
		EPackage.Registry.INSTANCE.remove(NS_URI);
	}

	/** Two users' copies of a company of two departments: Ann Lee and Bob Lee in the first, Cy Lee in the second. */
	@BeforeEach
	void setUp(TestInfo test) throws Exception {
		engines = new EDocumentEngines();
		engine = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("mine"));
		other = new VellumDocumentEngine(() -> engines, VellumDocumentEngine.HTTP, () -> dir.resolve("theirs"));
		engines.register(engine, "vellum");
		String project = test.getTestMethod().orElseThrow().getName().replaceAll("[^A-Za-z0-9]", "-").toLowerCase();
		URI uri = URI.createURI("vellum://" + VellumDocumentEngineTest.host() + "/" + project + "/" + project);
		EObject company = EcoreUtil.create(COMPANY);
		list(company, DEPARTMENTS).addAll(List.of(department(person("Ann"), person("Bob")), department(person("Cy"))));
		mine = engine.create(uri, company, signedIn(), null);
		theirs = other.open(uri, signedIn(), null);
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
	}

	@Test
	void sh09_twoPeopleRenamedToOneKeyConflictOnMine() throws Exception {
		set(theirs, staff(theirs, 0).get(0), FIRST, "Eve");
		commit(theirs);
		EObject bob = staff(mine, 0).get(1);
		set(mine, bob, FIRST, "Eve");

		assertConflictOn(bob);
		assertEquals(List.of("Ann Lee", "Eve Lee"), names(mine, 0), "their rename waits for the decision");
	}

	@Test
	void sh09_keepingTheirsDropsMyRename() throws Exception {
		set(theirs, staff(theirs, 0).get(0), FIRST, "Eve");
		commit(theirs);
		EObject bob = staff(mine, 0).get(1);
		set(mine, bob, FIRST, "Eve");
		set(mine, staff(mine, 1).get(0), FIRST, "Cyd");
		assertConflictOn(bob);

		mine.getConflicts().resolve(Map.of(bob, EDocumentConflict.Resolution.KEEP_THEIRS), null);

		assertEquals(List.of("Eve Lee", "Bob Lee"), names(mine, 0));
		assertEquals(List.of("Cyd Lee"), names(mine, 1), "my change in no conflict is kept");
		assertFalse(((VellumDocument) mine).hasConflicts());
		assertBothSee(List.of("Eve Lee", "Bob Lee"));
	}

	/** An addition is a change to the department's staff too, so the two are listed, and decided together. */
	@Test
	void sh09_addingAPersonWhoseKeyTheyAddedConflictsOnBothThePersonAndTheDepartment() throws Exception {
		EObject eve = bothAddEve();

		EDocumentException e = assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));

		assertEquals(EDocumentError.MERGE_NEEDED, error(e));
		EObject department = list(mine.getRoot(), DEPARTMENTS).get(0);
		EDocumentConflict onDepartment = conflictOn(department);
		assertEquals(List.of(STAFF), onDepartment.features().stream().map(EDocumentConflict.FeatureConflict::feature).toList());
		assertEquals(Set.of(eve), onDepartment.linked());
		EDocumentConflict onEve = conflictOn(eve);
		assertFalse(onEve.deleted(), "I added her; nobody deleted her");
		assertEquals(List.of(), onEve.features());
		assertEquals(Set.of(department), onEve.linked());
	}

	@Test
	void sh09_keepingTheirsDropsThePersonIAdded() throws Exception {
		EObject eve = bothAddEve();
		assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));

		mine.getConflicts().resolve(Map.of(eve, EDocumentConflict.Resolution.KEEP_THEIRS), null);

		assertEquals(List.of("Ann Lee", "Bob Lee", "Eve Lee"), names(mine, 0), "theirs, and not mine beside it");
		assertFalse(staff(mine, 0).contains(eve));
		assertEquals(EDocumentObjectState.CLEAN, mine.getObjectState(staff(mine, 0).get(2)));
	}

	@Test
	void sh09_keepingMineByDefaultKeepsThePersonIAdded() throws Exception {
		EObject eve = bothAddEve();
		assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));

		mine.getConflicts().resolve(Map.of(), null);

		assertTrue(staff(mine, 0).contains(eve));
		assertBothSee(names(mine, 0));
		assertEquals(4, staff(mine, 0).size(), "both Eves");
	}

	@Test
	void sh09_keepingMineLeavesBothWithTheKey() throws Exception {
		set(theirs, staff(theirs, 0).get(0), FIRST, "Eve");
		commit(theirs);
		EObject bob = staff(mine, 0).get(1);
		set(mine, bob, FIRST, "Eve");
		assertConflictOn(bob);

		mine.getConflicts().resolve(Map.of(), null);

		assertEquals(List.of("Eve Lee", "Eve Lee"), names(mine, 0), "the choice is about my change, not theirs");
		assertBothSee(List.of("Eve Lee", "Eve Lee"));
	}

	@Test
	void sh09_oneKeyInTwoDepartmentsIsNoConflict() throws Exception {
		add(theirs, 0, person("Eve"));
		commit(theirs);
		add(mine, 1, person("Eve"));

		((VellumDocument) mine).update(null, null);

		assertEquals(List.of("Ann Lee", "Bob Lee", "Eve Lee"), names(mine, 0));
		assertEquals(List.of("Cy Lee", "Eve Lee"), names(mine, 1));
	}

	// --- Helpers ---

	/** An Update fails with EDOC-702 for one element, mine, with no feature both users changed. */
	private void assertConflictOn(EObject element) {
		EDocumentException e = assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));
		assertEquals(EDocumentError.MERGE_NEEDED, error(e));
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		List<EDocumentConflict> conflicts = mine.getConflicts().getConflicts();
		assertEquals(1, conflicts.size(), conflicts::toString);
		assertSame(element, conflicts.get(0).element());
		assertFalse(conflicts.get(0).deleted());
		assertEquals(List.of(), conflicts.get(0).features(), "each user changed a different person");
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(element));
	}

	/** They add an Eve Lee and commit; I add another, and get her back. */
	private EObject bothAddEve() throws Exception {
		add(theirs, 0, person("Eve"));
		commit(theirs);
		EObject eve = person("Eve");
		add(mine, 0, eve);
		return eve;
	}

	private EDocumentConflict conflictOn(EObject element) throws Exception {
		return mine.getConflicts().getConflicts().stream().filter(c -> c.element() == element).findFirst().orElseThrow();
	}

	/** Commits mine, updates theirs, and checks the first department in both. */
	private void assertBothSee(List<String> expected) throws Exception {
		commit(mine);
		((VellumDocument) theirs).update(null, null);
		assertEquals(expected, names(mine, 0));
		assertEquals(expected, names(theirs, 0));
	}

	private static void commit(EDocument document) throws Exception {
		((VellumDocument) document).commit(null, null);
	}

	private static void add(EDocument document, int department, EObject person) {
		execute(document, AddCommand.create(document.getEditingDomain(),
				list(document.getRoot(), DEPARTMENTS).get(department), STAFF, person));
	}

	private static List<EObject> staff(EDocument document, int department) {
		return list(list(document.getRoot(), DEPARTMENTS).get(department), STAFF);
	}

	private static List<String> names(EDocument document, int department) {
		return staff(document, department).stream().map(p -> p.eGet(FIRST) + " " + p.eGet(LAST)).toList();
	}

	@SuppressWarnings("unchecked")
	private static List<EObject> list(EObject owner, EReference reference) {
		return (List<EObject>) owner.eGet(reference);
	}

	private static EObject department(EObject... staff) {
		EObject department = EcoreUtil.create(DEPARTMENT);
		list(department, STAFF).addAll(List.of(staff));
		return department;
	}

	/** Everyone is called Lee, so a first name in use is a key in use. */
	private static EObject person(String first) {
		EObject person = EcoreUtil.create(PERSON);
		person.eSet(FIRST, first);
		person.eSet(LAST, "Lee");
		return person;
	}

	private static EClass type(String name) {
		EClass type = EcoreFactory.eINSTANCE.createEClass();
		type.setName(name);
		PACKAGE.getEClassifiers().add(type);
		return type;
	}

	private static EReference contents(EClass owner, String name, EClassifier type) {
		EReference reference = EcoreFactory.eINSTANCE.createEReference();
		reference.setName(name);
		reference.setEType(type);
		reference.setContainment(true);
		reference.setUpperBound(-1);
		owner.getEStructuralFeatures().add(reference);
		return reference;
	}
}
