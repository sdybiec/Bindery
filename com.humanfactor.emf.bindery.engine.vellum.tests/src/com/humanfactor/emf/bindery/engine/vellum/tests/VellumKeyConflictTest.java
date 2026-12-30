package com.humanfactor.emf.bindery.engine.vellum.tests;

import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.attribute;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.error;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.execute;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.set;
import static com.humanfactor.emf.bindery.engine.vellum.tests.VellumDocumentEngineTest.signedIn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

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
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocument;
import com.humanfactor.emf.bindery.engine.vellum.VellumDocumentEngine;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeySettings;

/**
 * Elements that share a business key (SH-10): two users' changes, or one user's, that leave two elements of one owner's
 * list with the same {@code eKeys}, and what the key policy has the user do about it (02-engines.md, Vellum engine,
 * Business keys).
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
	private static final EReference HEAD;
	private static final EAttribute FIRST = attribute("first");
	private static final EAttribute LAST = attribute("last");
	private static final EAttribute PHONE = attribute("phone");
	private static final EAttribute SKILL = attribute("name");
	private static final EReference SKILLS;

	static {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		PACKAGE = f.createEPackage();
		PACKAGE.setName("company");
		PACKAGE.setNsPrefix("company");
		PACKAGE.setNsURI(NS_URI);
		COMPANY = type("Company");
		DEPARTMENT = type("Department");
		PERSON = type("Person");
		PERSON.getEStructuralFeatures().addAll(List.of(FIRST, LAST, PHONE));
		EClass skill = type("Skill");
		skill.getEStructuralFeatures().add(SKILL);
		SKILLS = contents(PERSON, "skills", skill);
		SKILLS.getEKeys().add(SKILL);
		EcoreUtil.setAnnotation(SKILLS, EDocumentKeyPolicies.ANNOTATION, "key.onDuplicate", "conflict");
		DEPARTMENTS = contents(COMPANY, "departments", DEPARTMENT);
		STAFF = contents(DEPARTMENT, "staff", PERSON);
		HEAD = EcoreFactory.eINSTANCE.createEReference();
		HEAD.setName("head");
		HEAD.setEType(PERSON);
		DEPARTMENT.getEStructuralFeatures().add(HEAD);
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
	private URI uri;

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
		uri = URI.createURI("vellum://" + VellumDocumentEngineTest.host() + "/" + project + "/" + project);
		EObject company = EcoreUtil.create(COMPANY);
		list(company, DEPARTMENTS).addAll(List.of(department(person("Ann"), person("Bob")), department(person("Cy"))));
		theirs = other.create(uri, company, signedIn(), null);
	}

	@AfterEach
	void tearDown() {
		engine.dispose();
		other.dispose();
	}

	@Test
	void sh10_aDuplicateIsOnlyAWarningUnlessThePolicySaysMore() throws Exception {
		openMine((OnDuplicate) null);
		bothAddEve();

		((VellumDocument) mine).update(null, null);

		assertEquals(4, staff(mine, 0).size(), "merged without asking");
		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertBothSee(names(mine, 0));
	}

	@Test
	void sh10_updateMergesThenAsksAboutTheDuplicate() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		EObject eve = bothAddEve();

		EDocumentKeyConflict conflict = updateFindsOne();

		assertSame(STAFF, conflict.reference());
		assertSame(department(mine, 0), conflict.owner());
		assertEquals(List.of(FIRST, LAST), conflict.keys());
		assertEquals(List.of("Eve", "Lee"), conflict.values());
		assertEquals(List.of(eve), conflict.mine());
		assertEquals(1, conflict.theirs().size());
		assertFalse(conflict.rejected());
		assertEquals(List.of(), mine.getConflicts().getConflicts(), "no element is in conflict by itself (SH-09)");
		assertEquals(4, staff(mine, 0).size(), "their Eve is in the document already");
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(eve));
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(conflict.theirs().get(0)));
		assertTrue(((VellumDocument) mine).hasConflicts());
	}

	@Test
	void on06_aBranchMergeAsksAboutTheKeysBothBranchesGave() throws Exception {
		theirs.getBranches().createBranch("draft", null, null);
		theirs.getBranches().switchTo("draft", null);
		EObject drafts = person("Eve");
		drafts.eSet(PHONE, "555");
		add(theirs, 0, drafts);
		commit(theirs);
		openMine(OnDuplicate.CONFLICT);
		EObject eve = person("Eve");
		add(mine, 0, eve);
		commit(mine); // committed on trunk already, and still mine

		assertEquals(EDocumentError.MERGE_NEEDED,
				error(assertThrows(EDocumentException.class, () -> mine.getBranches().merge("draft", null))));
		EDocumentKeyConflict conflict = mine.getConflicts().getKeyConflicts().get(0);
		assertEquals(List.of(eve), conflict.mine());
		assertEquals(1, conflict.theirs().size(), "the draft's, though it isn't committed on trunk");
		assertEquals(EDocumentError.DUPLICATE_KEY,
				error(assertThrows(EDocumentException.class, () -> commit(mine))));

		mine.close(EDocument.UnsavedChanges.SAVE, null, null);
		openMine(OnDuplicate.CONFLICT);
		assertThrows(EDocumentException.class, () -> commit(mine));
		conflict = mine.getConflicts().getKeyConflicts().get(0);
		assertEquals(1, conflict.mine().size());
		assertEquals("555", conflict.theirs().get(0).eGet(PHONE), "after a Close and an Open too");
		decide(conflict, Resolution.KEEP_MINE);
		commit(mine);
		assertEquals(3, staff(mine, 0).size());
		assertNull(staff(mine, 0).get(2).eGet(PHONE), "mine stayed");
		assertTrue(mine.getHistory().getCommits(null).get(0).isMerge());
	}

	@Test
	void sh10_theRenamedPersonIsMineWhicheverComesFirst() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		set(theirs, staff(theirs, 0).get(0), FIRST, "Eve");
		commit(theirs);
		EObject bob = staff(mine, 0).get(1);
		set(mine, bob, FIRST, "Eve");

		EDocumentKeyConflict conflict = updateFindsOne();

		assertEquals(List.of(bob), conflict.mine());
		assertEquals(List.of(staff(mine, 0).get(0)), conflict.theirs());
	}

	@Test
	void sh10_commitIsRefusedUntilTheDuplicateIsDecided() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();
		updateFindsOne();

		EDocumentException e = assertThrows(EDocumentException.class, () -> commit(mine));

		assertEquals(EDocumentError.DUPLICATE_KEY, error(e));
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		((VellumDocument) theirs).update(null, null);
		assertEquals(3, staff(theirs, 0).size(), "nothing was sent");
	}

	@Test
	void sh10_changingTheKeySettlesIt() throws Exception {
		openMine(OnDuplicate.REJECT);
		EObject eve = bothAddEve();
		updateFindsOne();

		set(mine, eve, FIRST, "Eva");

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertEquals(EDocumentObjectState.NEW, mine.getObjectState(eve));
		assertFalse(((VellumDocument) mine).hasConflicts());
		assertBothSee(names(mine, 0));
	}

	@Test
	void sh10_keepingAllCommitsBoth() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();

		decide(updateFindsOne(), Resolution.KEEP_ALL);

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertBothSee(names(mine, 0));
		assertEquals(4, staff(theirs, 0).size());
	}

	@Test
	void sh10_keepingAllDoesNotGetARejectedKeyCommitted() throws Exception {
		openMine(OnDuplicate.REJECT);
		bothAddEve();
		EDocumentKeyConflict conflict = updateFindsOne();
		assertTrue(conflict.rejected());

		decide(conflict, Resolution.KEEP_ALL);

		assertEquals(EDocumentError.DUPLICATE_KEY,
				error(assertThrows(EDocumentException.class, () -> commit(mine))));
	}

	@Test
	void sh10_aThirdPersonWithTheKeyIsANewQuestion() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();
		decide(updateFindsOne(), Resolution.KEEP_ALL);

		add(mine, 0, person("Eve"));

		assertEquals(EDocumentError.DUPLICATE_KEY,
				error(assertThrows(EDocumentException.class, () -> commit(mine))));
	}

	@Test
	void sh10_keepingMineDeletesTheirsAndTakesOverReferencesToIt() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		EObject eve = bothAddEveAndTheirsLeads();

		decide(updateFindsOne(), Resolution.KEEP_MINE);

		assertEquals(List.of("Ann Lee", "Bob Lee", "Eve Lee"), names(mine, 0));
		assertSame(eve, staff(mine, 0).get(2));
		assertSame(eve, department(mine, 1).eGet(HEAD));
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertSame(staff(theirs, 0).get(2), department(theirs, 1).eGet(HEAD));
	}

	@Test
	void sh10_keepingTheirsDeletesMineAndUndoBringsItBack() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		EObject eve = bothAddEve();
		set(mine, department(mine, 0), HEAD, eve);
		EDocumentKeyConflict conflict = updateFindsOne();
		EObject theirEve = conflict.theirs().get(0);

		decide(conflict, Resolution.KEEP_THEIRS);

		assertFalse(staff(mine, 0).contains(eve));
		assertSame(theirEve, department(mine, 0).eGet(HEAD));
		mine.getEditingDomain().getCommandStack().undo();
		assertTrue(staff(mine, 0).contains(eve));
		assertSame(eve, department(mine, 0).eGet(HEAD));
		assertEquals(1, mine.getConflicts().getKeyConflicts().size(), "undecided again");
		mine.getEditingDomain().getCommandStack().redo();
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertSame(staff(theirs, 0).get(2), department(theirs, 0).eGet(HEAD));
	}

	@Test
	void sh10_commitFindsADuplicateThatIsAllMine() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		add(mine, 0, person("Eve"));
		add(mine, 0, person("Eve"));

		assertEquals(EDocumentError.DUPLICATE_KEY,
				error(assertThrows(EDocumentException.class, () -> commit(mine))));

		EDocumentKeyConflict conflict = mine.getConflicts().getKeyConflicts().get(0);
		assertEquals(2, conflict.mine().size());
		assertEquals(List.of(), conflict.theirs());
		assertThrows(IllegalArgumentException.class, () -> decide(conflict, Resolution.KEEP_THEIRS));
		assertEquals(4, staff(mine, 0).size(), "nothing was changed");
	}

	@Test
	void sh10_syncStopsBetweenTheMergeAndTheCommit() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();

		EDocumentException e = assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).sync(null, null));

		assertEquals(EDocumentError.MERGE_NEEDED, error(e));
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		assertEquals(4, staff(mine, 0).size(), "their Eve came in");
		((VellumDocument) theirs).update(null, null);
		assertEquals(3, staff(theirs, 0).size(), "mine wasn't sent");
		decide(mine.getConflicts().getKeyConflicts().get(0), Resolution.KEEP_ALL);
		((VellumDocument) mine).sync(null, null);
		((VellumDocument) theirs).update(null, null);
		assertEquals(4, staff(theirs, 0).size());
	}

	@Test
	void sh10_aDuplicateThatWasCommittedNeverStopsACommit() throws Exception {
		add(theirs, 0, person("Eve"));
		add(theirs, 0, person("Eve"));
		commit(theirs);
		openMine(OnDuplicate.REJECT);
		EObject eve = staff(mine, 0).get(2);
		set(mine, eve, FIRST, "Eva");
		set(mine, eve, FIRST, "Eve");
		set(mine, staff(mine, 0).get(0), FIRST, "Anna");

		commit(mine);

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
	}

	@Test
	void sh10_resolvingElementConflictsFindsTheDuplicatesTheMergeLeaves() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();
		set(theirs, staff(theirs, 0).get(0), FIRST, "Anna");
		commit(theirs);
		set(mine, staff(mine, 0).get(0), FIRST, "Annie");
		assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));
		assertEquals(1, mine.getConflicts().getConflicts().size(), "only the name both changed");
		assertEquals(List.of(), mine.getConflicts().getKeyConflicts(), "nothing is merged yet");

		mine.getConflicts().resolve(Map.of(), null);

		assertEquals(List.of(), mine.getConflicts().getConflicts());
		assertEquals(1, mine.getConflicts().getKeyConflicts().size());
	}

	@Test
	void sh10_oneKeyInTwoDepartmentsIsNoDuplicate() throws Exception {
		openMine(OnDuplicate.REJECT);
		add(theirs, 0, person("Eve"));
		commit(theirs);
		add(mine, 1, person("Eve"));

		((VellumDocument) mine).update(null, null);

		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertEquals(List.of("Cy Lee", "Eve Lee"), names(theirs, 1));
	}

	@Test
	void sh10_aMistakeInThePolicyIsAWarningOfTheResource() throws Exception {
		openMine(new EDocumentKeySettings(List.of("surname"), null, null, null, OnDuplicate.REJECT));

		assertEquals(1, mine.getRootResource().getWarnings().size());
		assertTrue(mine.getRootResource().getWarnings().get(0).getMessage().startsWith("Department.staff: "));
		mine.save(null, null);
		assertEquals(1, mine.getRootResource().getWarnings().size(), "still there after a save, which clears EMF's");
	}

	@Test
	void sh10_combiningGivesTheirsWhatOnlyMineHasAndUndoTakesItBack() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		add(theirs, 0, skilled(person("Eve"), null, "Welding"));
		commit(theirs);
		add(mine, 0, skilled(person("Eve"), "1", "Latin", "Welding"));
		EDocumentKeyConflict conflict = updateFindsOne();
		EObject eve = conflict.mine().get(0);
		EObject theirEve = conflict.theirs().get(0);
		set(mine, department(mine, 0), HEAD, eve);
		assertEquals(List.of(), mine.getConflicts().getKeyDifferences(conflict));

		decide(conflict, Resolution.COMBINE);

		assertEquals(List.of("Ann Lee", "Bob Lee", "Eve Lee"), names(mine, 0));
		assertSame(theirEve, staff(mine, 0).get(2));
		assertSame(theirEve, department(mine, 0).eGet(HEAD));
		assertEquals("1", theirEve.eGet(PHONE));
		assertEquals(List.of("Welding", "Latin", "Welding"), skills(theirEve));
		EDocumentKeyConflict next = mine.getConflicts().getKeyConflicts().get(0);
		assertSame(SKILLS, next.reference(), "what they brought together is decided next");
		assertEquals(1, mine.getConflicts().getKeyConflicts().size());
		assertEquals(List.of(list(theirEve, SKILLS).get(2)), next.mine());
		mine.getEditingDomain().getCommandStack().undo();
		assertTrue(staff(mine, 0).contains(eve));
		assertEquals(List.of("Latin", "Welding"), skills(eve));
		assertEquals(List.of("Welding"), skills(theirEve));
		assertNull(theirEve.eGet(PHONE));
		mine.getEditingDomain().getCommandStack().redo();
		decide(mine.getConflicts().getKeyConflicts().get(0), Resolution.COMBINE);
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertEquals("1", staff(theirs, 0).get(2).eGet(PHONE));
		assertEquals(List.of("Welding", "Latin"), skills(staff(theirs, 0).get(2)));
	}

	@Test
	void sh10_combiningNeedsAChoiceWhereTheyDiffer() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		add(theirs, 0, skilled(person("Eve"), "2"));
		commit(theirs);
		add(mine, 0, skilled(person("Eve"), "1"));
		EDocumentKeyConflict conflict = updateFindsOne();

		assertThrows(IllegalArgumentException.class, () -> decide(conflict, Resolution.COMBINE));

		assertEquals(4, staff(mine, 0).size(), "nothing was changed");
		EDocumentKeyConflict.Difference phone = new EDocumentKeyConflict.Difference(PHONE, null,
				List.of(conflict.theirs().get(0), conflict.mine().get(0)), false);
		assertEquals(List.of(phone), mine.getConflicts().getKeyDifferences(conflict));
		mine.getConflicts().resolveKeys(Map.of(conflict, Resolution.COMBINE),
				Map.of(conflict, Map.of(phone, conflict.mine().get(0))));
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertEquals("1", staff(theirs, 0).get(2).eGet(PHONE));
	}

	@Test
	void sh10_combiningThoseThatAreAllMineKeepsTheFirst() throws Exception {
		openMine(OnDuplicate.REJECT);
		add(mine, 0, person("Eve"));
		add(mine, 0, skilled(person("Eve"), "1"));
		EObject eve = staff(mine, 0).get(2);
		assertThrows(EDocumentException.class, () -> commit(mine));

		decide(mine.getConflicts().getKeyConflicts().get(0), Resolution.COMBINE);

		assertSame(eve, staff(mine, 0).get(2));
		assertEquals("1", eve.eGet(PHONE));
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
	}

	// --- Helpers ---

	private static EObject skilled(EObject person, String phone, String... skills) {
		person.eSet(PHONE, phone);
		for (String name : skills) {
			EObject skill = EcoreUtil.create(SKILLS.getEReferenceType());
			skill.eSet(SKILL, name);
			list(person, SKILLS).add(skill);
		}
		return person;
	}

	private static List<Object> skills(EObject person) {
		return list(person, SKILLS).stream().map(skill -> skill.eGet(SKILL)).toList();
	}

	private void openMine(OnDuplicate onDuplicate) throws Exception {
		openMine(onDuplicate == null ? null : EDocumentKeySettings.onDuplicate(onDuplicate));
	}

	/** Opens my copy, whose code gives the staff these key settings. */
	private void openMine(EDocumentKeySettings settings) throws Exception {
		Map<String, Object> options = new HashMap<>(signedIn());
		Function<EReference, EDocumentKeySettings> code = reference -> reference == STAFF ? settings : null;
		options.put(EDocumentKeyPolicies.OPTION_KEY_SETTINGS, code);
		mine = engine.open(uri, options, null);
	}

	/** An Update merges, and fails with EDOC-702 for one duplicate. */
	private EDocumentKeyConflict updateFindsOne() {
		EDocumentException e = assertThrows(EDocumentException.class, () -> ((VellumDocument) mine).update(null, null));
		assertEquals(EDocumentError.MERGE_NEEDED, error(e));
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		List<EDocumentKeyConflict> conflicts = mine.getConflicts().getKeyConflicts();
		assertEquals(1, conflicts.size(), conflicts::toString);
		return conflicts.get(0);
	}

	private void decide(EDocumentKeyConflict conflict, Resolution resolution) {
		mine.getConflicts().resolveKeys(Map.of(conflict, resolution));
	}

	/** They add an Eve Lee and commit; I add another, and get her back. */
	private EObject bothAddEve() throws Exception {
		add(theirs, 0, person("Eve"));
		commit(theirs);
		EObject eve = person("Eve");
		add(mine, 0, eve);
		return eve;
	}

	/** As {@link #bothAddEve}, with their Eve the head of the second department. */
	private EObject bothAddEveAndTheirsLeads() throws Exception {
		EObject eve = bothAddEve();
		set(theirs, department(theirs, 1), HEAD, staff(theirs, 0).get(2));
		commit(theirs);
		return eve;
	}

	private static EObject department(EDocument document, int index) {
		return list(document.getRoot(), DEPARTMENTS).get(index);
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
