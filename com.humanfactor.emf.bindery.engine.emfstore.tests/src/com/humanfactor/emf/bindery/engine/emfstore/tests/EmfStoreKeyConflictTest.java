package com.humanfactor.emf.bindery.engine.emfstore.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.edit.command.AddCommand;
import org.eclipse.emf.edit.command.SetCommand;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.callbacks.ESCommitCallback;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentCredentialProvider;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocument;
import com.humanfactor.emf.bindery.engine.emfstore.EmfStoreDocumentEngine;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeySettings;

/**
 * Elements that share a business key (SH-10): two users' changes, or one user's, that leave two elements of one owner's
 * list with the same {@code eKeys}, and what the key policy has the user do about it (02-engines.md, EMFStore engine,
 * Business keys).
 *
 * <p>The metamodel is a company of departments, whose {@code staff} have the composite key {@code first}, {@code last}.
 * It has its own class because no other metamodel in the tests declares keys.
 */
class EmfStoreKeyConflictTest {

	private static final String NS_URI = "http://bindery.test/emfstore/company/1.0.0";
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

	private static final NullProgressMonitor MONITOR = new NullProgressMonitor();

	private static TestServer server;

	private EmfStoreDocumentEngine engine;
	private EmfStoreDocument mine;
	/** Another user's local copy: EMFStore's client has one workspace, which holds both. */
	private ESLocalProject theirs;
	private URI uri;

	@BeforeAll
	static void startServer() throws Exception {
		EPackage.Registry.INSTANCE.put(NS_URI, PACKAGE);
		server = TestServer.start();
	}

	@AfterAll
	static void removePackage() {
		EPackage.Registry.INSTANCE.remove(NS_URI);
	}

	/** Two users' copies of a company of two departments: Ann Lee and Bob Lee in the first, Cy Lee in the second. */
	@BeforeEach
	void setUp(TestInfo test) throws Exception {
		engine = new EmfStoreDocumentEngine();
		engine.setPollInterval(Duration.ZERO);
		EObject company = EcoreUtil.create(COMPANY);
		list(company, DEPARTMENTS).addAll(List.of(department(person("Ann"), person("Bob")), department(person("Cy"))));
		EDocument created = engine.create(
				server.uri().appendSegment("new").appendSegment(test.getTestMethod().orElseThrow().getName()), company,
				signedIn(), null);
		uri = created.getURI();
		created.close(UnsavedChanges.SAVE, null, null);
		for (ESRemoteProject remote : server.server().getRemoteProjects(server.superUser())) {
			if (uri.segment(0).equals(remote.getGlobalProjectId().getId())) {
				theirs = remote.checkout("another user's copy", server.superUser(), MONITOR);
			}
		}
		assertNotNull(theirs);
	}

	@AfterEach
	void tearDown() throws Exception {
		engine.dispose();
		theirs.delete(MONITOR);
	}

	@Test
	void sh10_aDuplicateIsOnlyAWarningUnlessThePolicySaysMore() throws Exception {
		openMine((OnDuplicate) null);
		bothAddEve();

		mine.update(null, null);

		assertEquals(4, staff(mine.getRoot(), 0).size(), "merged without asking");
		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertBothSee(names(mine.getRoot(), 0));
	}

	@Test
	void sh10_updateMergesThenAsksAboutTheDuplicate() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();

		EDocumentKeyConflict conflict = updateFindsOne();

		String theirEve = theirs.getModelElementId(staff(theirRoot(), 0).get(2)).getId();
		assertSame(STAFF, conflict.reference());
		assertSame(department(mine.getRoot(), 0), conflict.owner());
		assertEquals(List.of(FIRST, LAST), conflict.keys());
		assertEquals(List.of("Eve", "Lee"), conflict.values());
		assertEquals(List.of(theirEve), conflict.theirs().stream().map(mine.getRootResource()::getURIFragment).toList());
		assertEquals(1, conflict.mine().size());
		assertFalse(conflict.theirs().contains(conflict.mine().get(0)));
		assertFalse(conflict.rejected());
		assertEquals(List.of(), mine.getConflicts().getConflicts(), "no element is in conflict by itself (SH-09)");
		assertEquals(4, staff(mine.getRoot(), 0).size(), "their Eve is in the document already");
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(conflict.mine().get(0)));
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(conflict.theirs().get(0)));
		assertTrue(mine.hasConflicts());
	}

	@Test
	void sh10_theRenamedPersonIsMineWhicheverComesFirst() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		setTheirs(staff(theirRoot(), 0).get(0), FIRST, "Eve");
		commitTheirs();
		EObject bob = staff(mine.getRoot(), 0).get(1);
		set(mine, bob, FIRST, "Eve");

		EDocumentKeyConflict conflict = updateFindsOne();

		assertEquals(List.of(bob), conflict.mine());
		assertEquals(List.of(staff(mine.getRoot(), 0).get(0)), conflict.theirs());
	}

	@Test
	void sh10_commitIsRefusedUntilTheDuplicateIsDecided() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();
		updateFindsOne();

		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.commit(null, null));

		assertEquals(EDocumentError.DUPLICATE_KEY, error(e));
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		updateTheirs();
		assertEquals(3, staff(theirRoot(), 0).size(), "nothing was sent");
	}

	@Test
	void sh10_changingTheKeySettlesIt() throws Exception {
		openMine(OnDuplicate.REJECT);
		bothAddEve();
		EObject eve = updateFindsOne().mine().get(0);

		set(mine, eve, FIRST, "Eva");

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertEquals(EDocumentObjectState.NEW, mine.getObjectState(eve));
		assertFalse(mine.hasConflicts());
		assertBothSee(names(mine.getRoot(), 0));
	}

	@Test
	void sh10_keepingAllCommitsBoth() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();

		decide(updateFindsOne(), Resolution.KEEP_ALL);

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertBothSee(names(mine.getRoot(), 0));
		assertEquals(4, staff(theirRoot(), 0).size());
	}

	@Test
	void sh10_keepingAllDoesNotGetARejectedKeyCommitted() throws Exception {
		openMine(OnDuplicate.REJECT);
		bothAddEve();
		EDocumentKeyConflict conflict = updateFindsOne();
		assertTrue(conflict.rejected());

		decide(conflict, Resolution.KEEP_ALL);

		assertEquals(EDocumentError.DUPLICATE_KEY,
				error(assertThrows(EDocumentException.class, () -> mine.commit(null, null))));
	}

	@Test
	void sh10_aThirdPersonWithTheKeyIsANewQuestion() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();
		decide(updateFindsOne(), Resolution.KEEP_ALL);

		add(mine, 0, person("Eve"));

		assertEquals(EDocumentError.DUPLICATE_KEY,
				error(assertThrows(EDocumentException.class, () -> mine.commit(null, null))));
	}

	@Test
	void sh10_keepingMineDeletesTheirsAndTakesOverReferencesToIt() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEveAndTheirsLeads();
		EDocumentKeyConflict conflict = updateFindsOne();
		EObject eve = conflict.mine().get(0);

		decide(conflict, Resolution.KEEP_MINE);

		assertEquals(List.of("Ann Lee", "Bob Lee", "Eve Lee"), names(mine.getRoot(), 0));
		assertSame(eve, staff(mine.getRoot(), 0).get(2));
		assertSame(eve, department(mine.getRoot(), 1).eGet(HEAD));
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertSame(staff(theirRoot(), 0).get(2), department(theirRoot(), 1).eGet(HEAD));
	}

	@Test
	void sh10_keepingTheirsDeletesMineAndUndoBringsItBack() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		set(mine, department(mine.getRoot(), 0), HEAD, bothAddEve());
		EDocumentKeyConflict conflict = updateFindsOne();
		EObject eve = conflict.mine().get(0);
		EObject theirEve = conflict.theirs().get(0);

		decide(conflict, Resolution.KEEP_THEIRS);

		assertFalse(staff(mine.getRoot(), 0).contains(eve));
		assertSame(theirEve, department(mine.getRoot(), 0).eGet(HEAD));
		mine.getEditingDomain().getCommandStack().undo();
		assertTrue(staff(mine.getRoot(), 0).contains(eve));
		assertSame(eve, department(mine.getRoot(), 0).eGet(HEAD));
		assertEquals(1, mine.getConflicts().getKeyConflicts().size(), "undecided again");
		mine.getEditingDomain().getCommandStack().redo();
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertSame(staff(theirRoot(), 0).get(2), department(theirRoot(), 0).eGet(HEAD));
	}

	@Test
	void sh10_commitFindsADuplicateThatIsAllMine() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		add(mine, 0, person("Eve"));
		add(mine, 0, person("Eve"));

		assertEquals(EDocumentError.DUPLICATE_KEY,
				error(assertThrows(EDocumentException.class, () -> mine.commit(null, null))));

		EDocumentKeyConflict conflict = mine.getConflicts().getKeyConflicts().get(0);
		assertEquals(2, conflict.mine().size());
		assertEquals(List.of(), conflict.theirs());
		assertThrows(IllegalArgumentException.class, () -> decide(conflict, Resolution.KEEP_THEIRS));
		assertEquals(4, staff(mine.getRoot(), 0).size(), "nothing was changed");
	}

	@Test
	void sh10_syncStopsBetweenTheMergeAndTheCommit() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();

		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.sync(null, null));

		assertEquals(EDocumentError.MERGE_NEEDED, error(e));
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		assertEquals(4, staff(mine.getRoot(), 0).size(), "their Eve came in");
		updateTheirs();
		assertEquals(3, staff(theirRoot(), 0).size(), "mine wasn't sent");
		decide(mine.getConflicts().getKeyConflicts().get(0), Resolution.KEEP_ALL);
		mine.sync(null, null);
		updateTheirs();
		assertEquals(4, staff(theirRoot(), 0).size());
	}

	@Test
	void sh10_aDuplicateThatWasCommittedNeverStopsACommit() throws Exception {
		addTheirs(0, person("Eve"));
		addTheirs(0, person("Eve"));
		commitTheirs();
		openMine(OnDuplicate.REJECT);
		mine.update(null, null);
		EObject eve = staff(mine.getRoot(), 0).get(2);
		set(mine, eve, FIRST, "Eva");
		set(mine, eve, FIRST, "Eve");
		set(mine, staff(mine.getRoot(), 0).get(0), FIRST, "Anna");

		mine.commit(null, null);

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
	}

	@Test
	void sh10_resolvingElementConflictsFindsTheDuplicatesTheMergeLeaves() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();
		setTheirs(staff(theirRoot(), 0).get(0), FIRST, "Anna");
		commitTheirs();
		set(mine, staff(mine.getRoot(), 0).get(0), FIRST, "Annie");
		assertThrows(EDocumentException.class, () -> mine.update(null, null));
		assertEquals(1, mine.getConflicts().getConflicts().size(), "only the name both changed");
		assertEquals(List.of(), mine.getConflicts().getKeyConflicts(), "nothing is merged yet");

		mine.getConflicts().resolve(Map.of(), null);

		assertEquals(List.of(), mine.getConflicts().getConflicts());
		assertEquals(1, mine.getConflicts().getKeyConflicts().size());
	}

	@Test
	void sh10_oneKeyInTwoDepartmentsIsNoDuplicate() throws Exception {
		openMine(OnDuplicate.REJECT);
		addTheirs(0, person("Eve"));
		commitTheirs();
		add(mine, 1, person("Eve"));

		mine.update(null, null);

		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertEquals(List.of("Cy Lee", "Eve Lee"), names(theirRoot(), 1));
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
	void sh10_anUpdateWithNothingNewLeavesTheQuestionOpen() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		bothAddEve();
		updateFindsOne();

		mine.update(null, null);

		assertEquals(1, mine.getConflicts().getKeyConflicts().size());
		assertTrue(mine.hasConflicts());
	}

	@Test
	void sh10_syncSendsNothingWhenTheDuplicateIsAllMine() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		add(mine, 0, person("Eve"));
		add(mine, 0, person("Eve"));

		assertEquals(EDocumentError.DUPLICATE_KEY,
				error(assertThrows(EDocumentException.class, () -> mine.sync(null, null))));

		updateTheirs();
		assertEquals(2, staff(theirRoot(), 0).size());
	}

	@Test
	void sh10_combiningGivesTheirsWhatOnlyMineHasAndUndoTakesItBack() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		addTheirs(0, skilled(person("Eve"), null, "Welding"));
		commitTheirs();
		add(mine, 0, skilled(person("Eve"), "1", "Latin", "Welding"));
		EDocumentKeyConflict conflict = updateFindsOne();
		EObject eve = conflict.mine().get(0);
		EObject theirEve = conflict.theirs().get(0);
		set(mine, department(mine.getRoot(), 0), HEAD, eve);
		assertEquals(List.of(), mine.getConflicts().getKeyDifferences(conflict));

		decide(conflict, Resolution.COMBINE);

		assertEquals(List.of("Ann Lee", "Bob Lee", "Eve Lee"), names(mine.getRoot(), 0));
		assertSame(theirEve, staff(mine.getRoot(), 0).get(2));
		assertSame(theirEve, department(mine.getRoot(), 0).eGet(HEAD));
		assertEquals("1", theirEve.eGet(PHONE));
		assertEquals(List.of("Welding", "Latin", "Welding"), skills(theirEve));
		EDocumentKeyConflict next = mine.getConflicts().getKeyConflicts().get(0);
		assertSame(SKILLS, next.reference(), "what they brought together is decided next");
		assertEquals(1, mine.getConflicts().getKeyConflicts().size());
		assertEquals(List.of(list(theirEve, SKILLS).get(2)), next.mine());
		mine.getEditingDomain().getCommandStack().undo();
		assertTrue(staff(mine.getRoot(), 0).contains(eve));
		assertEquals(List.of("Latin", "Welding"), skills(eve));
		assertEquals(List.of("Welding"), skills(theirEve));
		assertNull(theirEve.eGet(PHONE));
		mine.getEditingDomain().getCommandStack().redo();
		decide(mine.getConflicts().getKeyConflicts().get(0), Resolution.COMBINE);
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertEquals("1", staff(theirRoot(), 0).get(2).eGet(PHONE));
		assertEquals(List.of("Welding", "Latin"), skills(staff(theirRoot(), 0).get(2)));
	}

	@Test
	void sh10_combiningNeedsAChoiceWhereTheyDiffer() throws Exception {
		openMine(OnDuplicate.CONFLICT);
		addTheirs(0, skilled(person("Eve"), "2"));
		commitTheirs();
		add(mine, 0, skilled(person("Eve"), "1"));
		EDocumentKeyConflict conflict = updateFindsOne();

		assertThrows(IllegalArgumentException.class, () -> decide(conflict, Resolution.COMBINE));

		assertEquals(4, staff(mine.getRoot(), 0).size(), "nothing was changed");
		EDocumentKeyConflict.Difference phone = new EDocumentKeyConflict.Difference(PHONE, null,
				List.of(conflict.theirs().get(0), conflict.mine().get(0)), false);
		assertEquals(List.of(phone), mine.getConflicts().getKeyDifferences(conflict));
		mine.getConflicts().resolveKeys(Map.of(conflict, Resolution.COMBINE),
				Map.of(conflict, Map.of(phone, conflict.mine().get(0))));
		assertBothSee(List.of("Ann Lee", "Bob Lee", "Eve Lee"));
		assertEquals("1", staff(theirRoot(), 0).get(2).eGet(PHONE));
	}

	@Test
	void sh10_combiningThoseThatAreAllMineKeepsTheFirst() throws Exception {
		openMine(OnDuplicate.REJECT);
		add(mine, 0, person("Eve"));
		add(mine, 0, skilled(person("Eve"), "1"));
		EObject eve = staff(mine.getRoot(), 0).get(2);
		assertThrows(EDocumentException.class, () -> mine.commit(null, null));

		decide(mine.getConflicts().getKeyConflicts().get(0), Resolution.COMBINE);

		assertSame(eve, staff(mine.getRoot(), 0).get(2));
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
		mine = (EmfStoreDocument) engine.open(uri, options, null);
	}

	/** An Update merges, and fails with EDOC-702 for one duplicate. */
	private EDocumentKeyConflict updateFindsOne() {
		EDocumentException e = assertThrows(EDocumentException.class, () -> mine.update(null, null));
		assertEquals(EDocumentError.MERGE_NEEDED, error(e));
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		List<EDocumentKeyConflict> conflicts = mine.getConflicts().getKeyConflicts();
		assertEquals(1, conflicts.size(), conflicts::toString);
		return conflicts.get(0);
	}

	private void decide(EDocumentKeyConflict conflict, Resolution resolution) {
		mine.getConflicts().resolveKeys(Map.of(conflict, resolution));
	}

	/**
	 * They add an Eve Lee and commit; I add another, and get her back. The next Update makes a new object of mine, since
	 * EMFStore reverts pending changes and applies them again.
	 */
	private EObject bothAddEve() throws Exception {
		addTheirs(0, person("Eve"));
		commitTheirs();
		EObject eve = person("Eve");
		add(mine, 0, eve);
		return eve;
	}

	/** As {@link #bothAddEve}, with their Eve the head of the second department. */
	private void bothAddEveAndTheirsLeads() throws Exception {
		bothAddEve();
		setTheirs(department(theirRoot(), 1), HEAD, staff(theirRoot(), 0).get(2));
		commitTheirs();
	}

	private EObject theirRoot() {
		return theirs.getModelElements().get(0);
	}

	private static EObject department(EObject company, int index) {
		return list(company, DEPARTMENTS).get(index);
	}

	/** Commits mine, updates theirs, and checks the first department in both. */
	private void assertBothSee(List<String> expected) throws Exception {
		mine.commit(null, null);
		updateTheirs();
		assertEquals(expected, names(mine.getRoot(), 0));
		assertEquals(expected, names(theirRoot(), 0));
	}

	private void commitTheirs() throws Exception {
		theirs.commit("Changed by another user", ESCommitCallback.NOCALLBACK, MONITOR);
	}

	private void updateTheirs() throws Exception {
		theirs.update(MONITOR);
	}

	private static void set(EDocument document, EObject owner, EStructuralFeature feature, Object value) {
		execute(document, SetCommand.create(document.getEditingDomain(), owner, feature, value));
	}

	private static void add(EDocument document, int department, EObject person) {
		execute(document, AddCommand.create(document.getEditingDomain(), department(document.getRoot(), department),
				STAFF, person));
	}

	private static void execute(EDocument document, Command command) {
		assertTrue(command.canExecute());
		document.getEditingDomain().getCommandStack().execute(command);
	}

	private static void setTheirs(EObject owner, EStructuralFeature feature, Object value) {
		RunESCommand.run(() -> {
			owner.eSet(feature, value);
			return null;
		});
	}

	private void addTheirs(int department, EObject person) {
		RunESCommand.run(() -> {
			staff(theirRoot(), department).add(person);
			return null;
		});
	}

	private static EDocumentError error(EDocumentException e) {
		return e.getError();
	}

	private static Map<String, Object> signedIn() {
		return Map.of(EDocument.OPTION_CREDENTIAL_PROVIDER,
				(EDocumentCredentialProvider) request -> new EDocumentCredentialProvider.Credentials(
						TestServer.SUPER_USER, TestServer.SUPER_PASSWORD.toCharArray()));
	}

	private static EAttribute attribute(String name) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(EcorePackage.Literals.ESTRING);
		return attribute;
	}

	private static List<EObject> staff(EObject company, int department) {
		return list(department(company, department), STAFF);
	}

	private static List<String> names(EObject company, int department) {
		return staff(company, department).stream().map(p -> p.eGet(FIRST) + " " + p.eGet(LAST)).toList();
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
