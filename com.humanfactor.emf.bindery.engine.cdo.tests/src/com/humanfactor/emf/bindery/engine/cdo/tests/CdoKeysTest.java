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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.emf.cdo.server.CDOServerUtil;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.IStoreAccessor.CommitContext;
import org.eclipse.emf.cdo.server.ITransaction;
import org.eclipse.emf.cdo.server.db.CDODBUtil;
import org.eclipse.emf.cdo.server.net4j.CDONet4jServerUtil;
import org.eclipse.emf.cdo.spi.server.RepositoryConfigurator;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAnnotation;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.net4j.Net4jUtil;
import org.eclipse.net4j.db.DBUtil;
import org.eclipse.net4j.db.h2.H2Adapter;
import org.eclipse.net4j.jvm.JVMUtil;
import org.eclipse.net4j.util.container.ContainerUtil;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.monitor.OMMonitor;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentConflict;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict;
import com.humanfactor.emf.bindery.core.EDocumentKeyConflict.Resolution;
import com.humanfactor.emf.bindery.core.EDocumentListener;
import com.humanfactor.emf.bindery.core.EDocumentObjectState;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocument;
import com.humanfactor.emf.bindery.engine.cdo.CdoDocumentEngine;
import com.humanfactor.emf.bindery.engine.cdo.server.CdoKeyCheck;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;

/**
 * Elements that share a business key on CDO (SH-10; 02-engines.md, CDO engine, Business keys): what the engine has the
 * user decide, online and offline, and what the check in the repository refuses.
 *
 * <p>The metamodel is a company of departments. {@code staff} contains people and has the key {@code name};
 * {@code team} refers to people of any department, with the same key. Each test makes its own package, because the
 * repository stores the policy with it.
 */
class CdoKeysTest {

	private static final AtomicInteger COUNT = new AtomicInteger();

	/** One test's metamodel. */
	private static final class Model {
		final EPackage ePackage = EcoreFactory.eINSTANCE.createEPackage();
		final EClass company = type("Company");
		final EClass department = type("Department");
		final EClass person = type("Person");
		final EAttribute name = EcoreFactory.eINSTANCE.createEAttribute();
		final EAttribute phone = EcoreFactory.eINSTANCE.createEAttribute();
		final EReference pets = list(person, "pets", person, true);
		final EReference departments = list(company, "departments", department, true);
		final EReference staff = list(department, "staff", person, true);
		final EReference team = list(department, "team", person, false);
		final EReference head = list(department, "head", person, false);

		Model(int number) {
			ePackage.setName("company");
			ePackage.setNsPrefix("company");
			ePackage.setNsURI("http://bindery.test/cdo/company/" + number);
			name.setName("name");
			name.setEType(EcorePackage.Literals.ESTRING);
			person.getEStructuralFeatures().add(name);
			phone.setName("phone");
			phone.setEType(EcorePackage.Literals.ESTRING);
			person.getEStructuralFeatures().add(phone);
			head.setUpperBound(1);
			staff.getEKeys().add(name);
		}

		private EClass type(String name) {
			EClass type = EcoreFactory.eINSTANCE.createEClass();
			type.setName(name);
			ePackage.getEClassifiers().add(type);
			return type;
		}

		private static EReference list(EClass owner, String name, EClass type, boolean containment) {
			EReference reference = EcoreFactory.eINSTANCE.createEReference();
			reference.setName(name);
			reference.setEType(type);
			reference.setContainment(containment);
			reference.setUpperBound(-1);
			owner.getEStructuralFeatures().add(reference);
			return reference;
		}
	}

	@TempDir
	Path folder;

	private final int number = COUNT.incrementAndGet();
	private final String server = "keyserver" + number;
	private final Model model = new Model(number);
	private final IManagedContainer container = ContainerUtil.createContainer();
	private final List<CdoDocumentEngine> engines = new ArrayList<>();
	private EDocument mine;
	private EDocument theirs;

	@AfterEach
	void tearDown() {
		engines.forEach(CdoDocumentEngine::dispose);
		LifecycleUtil.deactivate(container);
		EPackage.Registry.INSTANCE.remove(model.ePackage.getNsURI());
	}

	// --- What the engine has the user decide ---

	@Test
	void sh10_aDuplicateIsOnlyAWarningUnlessThePolicySaysMore() throws Exception {
		start(false, Map.of());
		open();
		rename(mine, 0, 0, "Bob");

		mine.save(null, null);

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
	}

	@Test
	void sh10_commitAsksAboutADuplicateWithAnotherUsersChange() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		rename(theirs, 0, 1, "Eve");
		theirs.save(null, null);
		await(mine, () -> names(mine, 0).equals(List.of("Ann", "Eve")));
		EObject ann = staff(mine, 0).get(0);
		ann.eSet(model.name, "Eve");

		EDocumentException refused = refused(mine);

		assertEquals(1, refused.getDiagnostic().getValues().get("count"));
		EDocumentKeyConflict conflict = only(mine);
		assertSame(model.staff, conflict.reference());
		assertSame(staff(mine, 0).get(0).eContainer(), conflict.owner());
		assertEquals(List.of("Eve"), conflict.values());
		assertEquals(List.of(ann), conflict.mine());
		assertEquals(List.of(staff(mine, 0).get(1)), conflict.theirs());
		assertFalse(conflict.rejected());
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(ann));
		assertEquals(EDocumentObjectState.CONFLICT, mine.getObjectState(conflict.theirs().get(0)));
		assertTrue(((CdoDocument) mine).hasConflicts());
		assertEquals(List.of("Ann", "Eve"), stored(0), "nothing was sent");
	}

	@Test
	void sh10_changingTheKeySettlesIt() throws Exception {
		start(true, policy(model.staff, "reject"));
		open();
		rename(mine, 0, 0, "Bob");
		refused(mine);

		rename(mine, 0, 0, "Eva");

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertEquals(EDocumentObjectState.CHANGED, mine.getObjectState(staff(mine, 0).get(0)));
		mine.save(null, null);
		assertEquals(List.of("Eva", "Bob"), stored(0));
	}

	@Test
	void sh10_keepingAllCommitsBothEvenWhereTheServerChecks() throws Exception {
		start(true, policy(model.staff, "conflict"));
		open();
		rename(mine, 0, 0, "Bob");
		refused(mine);

		mine.getConflicts().resolveKeys(Map.of(only(mine), Resolution.KEEP_ALL));

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		mine.save(null, null);
		assertEquals(List.of("Bob", "Bob"), stored(0));
	}

	@Test
	void sh10_keepingAllDoesNotGetARejectedKeyCommitted() throws Exception {
		start(false, policy(model.staff, "reject"));
		open();
		rename(mine, 0, 0, "Bob");
		refused(mine);
		assertTrue(only(mine).rejected());

		mine.getConflicts().resolveKeys(Map.of(only(mine), Resolution.KEEP_ALL));

		refused(mine);
	}

	@Test
	void sh10_keepingMineDeletesTheirsAndTakesOverReferencesToIt() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		department(theirs, 1).eSet(model.head, staff(theirs, 0).get(1));
		theirs.save(null, null);
		// Not once the new head shows: an element loaded now has it already, and changing it before CDO reports theirs
		// is a conflict.
		assertTrue(CDOUtil.getCDOObject(mine.getRoot()).cdoView().waitForUpdate(
				CDOServerUtil.getRepository(container, "repo").getLastCommitTimeStamp(), 10_000));
		assertNotNull(department(mine, 1).eGet(model.head));
		EObject ann = staff(mine, 0).get(0);
		ann.eSet(model.name, "Bob");
		refused(mine);

		mine.getConflicts().resolveKeys(Map.of(only(mine), Resolution.KEEP_MINE));

		assertEquals(List.of(ann), staff(mine, 0));
		assertSame(ann, department(mine, 1).eGet(model.head));
		mine.save(null, null);
		assertEquals(List.of("Bob"), stored(0));
	}

	@Test
	void sh10_keepingTheirsDeletesMineAndUndoBringsItBack() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		rename(mine, 0, 0, "Bob");
		refused(mine);

		mine.getConflicts().resolveKeys(Map.of(only(mine), Resolution.KEEP_THEIRS));

		assertEquals(List.of("Bob"), names(mine, 0));
		mine.getEditingDomain().getCommandStack().undo();
		assertEquals(List.of("Bob", "Bob"), names(mine, 0));
		assertEquals(1, mine.getConflicts().getKeyConflicts().size(), "undecided again");
		mine.getEditingDomain().getCommandStack().redo();
		mine.save(null, null);
		assertEquals(List.of("Bob"), stored(0));
	}

	@Test
	void sh10_aDuplicateThatIsAllMineHasNoTheirsToKeep() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		staff(mine, 0).add(person("Eve"));
		staff(mine, 0).add(person("Eve"));

		assertEquals(2, refused(mine).getDiagnostic().getValues().get("count"));

		EDocumentKeyConflict conflict = only(mine);
		assertEquals(List.of(), conflict.theirs());
		assertThrows(IllegalArgumentException.class,
				() -> mine.getConflicts().resolveKeys(Map.of(conflict, Resolution.KEEP_THEIRS)));
	}

	@Test
	void sh10_combiningGivesTheirsWhatOnlyMineHasAndUndoTakesItBack() throws Exception {
		start(true, policy(model.staff, "conflict"));
		EcoreUtil.setAnnotation(model.pets, EDocumentKeyPolicies.ANNOTATION, "key", "name");
		EcoreUtil.setAnnotation(model.pets, EDocumentKeyPolicies.ANNOTATION, "key.onDuplicate", "conflict");
		open();
		list(staff(theirs, 0).get(1), model.pets).add(person("Rex"));
		theirs.save(null, null);
		assertTrue(CDOUtil.getCDOObject(mine.getRoot()).cdoView().waitForUpdate(
				CDOServerUtil.getRepository(container, "repo").getLastCommitTimeStamp(), 10_000));
		EObject ann = staff(mine, 0).get(0);
		EObject bob = staff(mine, 0).get(1);
		ann.eSet(model.name, "Bob");
		ann.eSet(model.phone, "1");
		list(ann, model.pets).addAll(List.of(person("Tom"), person("Rex")));
		department(mine, 1).eSet(model.head, ann);
		refused(mine);
		assertEquals(List.of(), mine.getConflicts().getKeyDifferences(only(mine)));

		mine.getConflicts().resolveKeys(Map.of(only(mine), Resolution.COMBINE));

		assertEquals(List.of(bob), staff(mine, 0));
		assertEquals("1", bob.eGet(model.phone));
		assertSame(bob, department(mine, 1).eGet(model.head));
		assertEquals(List.of("Rex", "Tom", "Rex"), pets(bob));
		assertSame(model.pets, only(mine).reference(), "what they brought together is decided next");
		assertEquals(List.of(list(bob, model.pets).get(2)), only(mine).mine());
		mine.getEditingDomain().getCommandStack().undo();
		assertEquals(List.of(ann, bob), staff(mine, 0));
		assertEquals(List.of("Tom", "Rex"), pets(ann));
		assertNull(bob.eGet(model.phone));
		mine.getEditingDomain().getCommandStack().redo();
		mine.getConflicts().resolveKeys(Map.of(only(mine), Resolution.COMBINE));
		mine.save(null, null);
		EObject stored = staff(engine().open(uri(), null, null), 0).get(0);
		assertEquals("1", stored.eGet(model.phone));
		assertEquals(List.of("Rex", "Tom"), pets(stored));
	}

	@Test
	void sh10_combiningNeedsAChoiceWhereTheyDiffer() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		rename(mine, 0, 0, "Bob");
		staff(mine, 0).get(0).eSet(model.phone, "1");
		staff(mine, 0).get(1).eSet(model.phone, "2");
		refused(mine);
		EDocumentKeyConflict conflict = only(mine);

		assertThrows(IllegalArgumentException.class,
				() -> mine.getConflicts().resolveKeys(Map.of(conflict, Resolution.COMBINE)));

		assertEquals(List.of("Bob", "Bob"), names(mine, 0), "nothing was changed");
		EDocumentKeyConflict.Difference phone = new EDocumentKeyConflict.Difference(model.phone, null,
				List.of(conflict.theirs().get(0), conflict.mine().get(0)), false);
		assertEquals(List.of(phone), mine.getConflicts().getKeyDifferences(conflict));
		mine.getConflicts().resolveKeys(Map.of(conflict, Resolution.COMBINE),
				Map.of(conflict, Map.of(phone, conflict.mine().get(0))));
		mine.save(null, null);
		assertEquals(List.of("Bob"), stored(0));
		assertEquals("1", staff(mine, 0).get(0).eGet(model.phone));
	}

	@Test
	void sh10_aPersonMovedIntoAListWithTheirNameIsMine() throws Exception {
		start(true, policy(model.staff, "conflict"));
		open("Cy", "Cy");
		EObject cy = staff(mine, 1).get(0);

		staff(mine, 0).add(cy);

		refused(mine);
		assertEquals(List.of(cy), only(mine).mine(), "moved in, though its name is unchanged");
	}

	@Test
	void sh10_rollbackLeavesNothingToDecide() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		rename(mine, 0, 0, "Bob");
		refused(mine);

		((CdoDocument) mine).rollback();

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertEquals(List.of("Ann", "Bob"), names(mine, 0));
	}

	@Test
	void sh10_resolvingElementConflictsFindsTheDuplicatesTheyLeave() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		staff(mine, 0).add(person("Eve"));
		staff(theirs, 0).add(person("Eve"));
		theirs.save(null, null);
		await(mine, () -> !mine.getConflicts().getConflicts().isEmpty());
		Map<EObject, EDocumentConflict.Resolution> choices = new HashMap<>();
		mine.getConflicts().getConflicts().forEach(c -> choices.put(c.element(), EDocumentConflict.Resolution.KEEP_MINE));

		mine.getConflicts().resolve(choices, null);

		assertEquals(List.of("Ann", "Bob", "Eve", "Eve"), names(mine, 0));
		assertEquals(1, only(mine).mine().size());
		assertEquals(1, only(mine).theirs().size());
	}

	@Test
	void sh10_unloadedElementsOfTheListAreCompared() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		staff(mine, 0).add(person("Bob")); // the list's own people were never read here

		refused(mine);

		assertEquals(1, only(mine).theirs().size());
	}

	@Test
	void sh10_aMistakeInAPolicyIsAWarningWhenTheDocumentOpens() throws Exception {
		start(false, policy(model.staff, "sometimes"));
		open();

		assertEquals(1, mine.getRoot().eResource().getWarnings().size());
	}

	@Test
	void sh10_aDocumentAnotherUserDeletedHasNothingToDecide() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		rename(mine, 0, 0, "Bob");
		refused(mine);
		CDOTransaction raw = raw();
		raw.getResource("/company").delete(null);
		raw.commit();
		raw.close();
		await(mine, ((CdoDocument) mine)::isDeleted);

		assertEquals(List.of(), mine.getConflicts().getKeyConflicts());
		assertEquals(EDocumentError.NOT_FOUND,
				assertThrows(EDocumentException.class, () -> mine.save(null, null)).getError());
	}

	@Test
	void sh10_aListenerThatHearsOfADeletionFindsNothingToDecide() throws Exception {
		start(false, policy(model.staff, "conflict"));
		open();
		rename(mine, 0, 0, "Bob");
		refused(mine);
		List<Integer> found = new CopyOnWriteArrayList<>();
		mine.addListener(new EDocumentListener() {
			@Override
			public void updating(EDocument document) {
				// The deletion is in the model by now, before the engine looks at what it changes.
				found.add(mine.getConflicts().getKeyConflicts().size());
			}
		});
		CDOTransaction raw = raw();
		raw.getResource("/company").delete(null);
		raw.commit();
		raw.close();
		await(mine, () -> !found.isEmpty());

		assertEquals(List.of(0), found);
	}

	// --- Other lists ---

	@Test
	void sh10_aListThatOnlyRefersToItsElementsIsCheckedByBoth() throws Exception {
		model.team.getEKeys().add(model.name);
		start(true, policy(model.team, "reject"));
		open("Ann", "Cy");
		List<EObject> team = team(mine, 1);
		team.add(staff(mine, 0).get(0));
		team.add(staff(mine, 1).get(0));
		mine.save(null, null);

		rename(mine, 1, 0, "Ann"); // Cy, whose department's list doesn't change

		refused(mine);
		assertSame(model.team, only(mine).reference());
		((CdoDocument) mine).rollback();
		assertServerRefuses(1, () -> rawRename(1, 0, "Ann"));
	}

	@Test
	void sh10_aKeyComparedAcrossTheDocumentIsCheckedByBoth() throws Exception {
		Map<String, String> settings = new HashMap<>(policy(model.staff, "reject"));
		settings.put("key.scope", "document");
		start(true, settings);
		open("Ann", "Cy");

		rename(mine, 1, 0, "Ann");

		refused(mine); // by the server: this document hasn't loaded Ann
		assertSame(null, only(mine).owner());
		assertEquals(List.of(staff(mine, 0).get(0)), only(mine).theirs());
		((CdoDocument) mine).rollback();
		assertServerRefuses(1, () -> rawRename(1, 0, "Ann"));
	}

	@Test
	void sh10_aReferenceToADeletedElementStopsNoCommit() throws Exception {
		model.team.getEKeys().add(model.name);
		start(true, policy(model.team, "reject"));
		open();
		team(theirs, 1).addAll(staff(theirs, 0));
		theirs.save(null, null);
		CDOTransaction raw = raw();
		EObject company = root(raw);
		EObject first = list(list(company, model.departments).get(0), model.staff).get(0);
		list(list(company, model.departments).get(0), model.staff).remove(first); // the team still refers to it
		raw.commit();
		raw.close();
		CDOTransaction next = raw();
		list(list(root(next), model.departments).get(0), model.staff).get(0).eSet(model.name, "Bo");

		next.commit();

		next.close();
		mine = engine().open(uri(), null, null);
		staff(mine, 0).get(0).eSet(model.name, "Beau");
		mine.save(null, null);
		assertEquals(List.of("Beau"), stored(0));
	}

	// --- What the repository refuses ---

	@Test
	void sh10_theServerRefusesAClientThatDoesNotCheck() throws Exception {
		start(true, policy(model.staff, "reject"));
		open();

		assertServerRefuses(1, () -> rawRename(0, 0, "Bob"));
		assertServerRefuses(2, () -> {
			CDOTransaction raw = raw();
			list(list(root(raw), model.departments).get(1), model.staff).addAll(List.of(person("Eve"), person("Eve")));
			return raw;
		});

		assertEquals(List.of("Ann", "Bob"), stored(0));
	}

	@Test
	void sh10_theServerRefusesAMoveIntoAListWithTheSameKey() throws Exception {
		start(true, policy(model.staff, "reject"));
		open("Bob", "Bob");

		assertServerRefuses(1, () -> {
			CDOTransaction raw = raw();
			List<EObject> departments = list(root(raw), model.departments);
			list(departments.get(0), model.staff).add(list(departments.get(1), model.staff).get(0));
			return raw;
		});
	}

	@Test
	void sh10_aDuplicateThatWasThereNeverStopsACommit() throws Exception {
		start(false, policy(model.staff, "reject"));
		mine = engine().create(uri(), company(List.of("Ann", "Ann", "Bob"), List.of()), null, null);
		repository().getProperties().put(IRepository.Props.SERIALIZE_COMMITS, "true");
		CdoKeyCheck.install(repository());

		rename(mine, 0, 2, "Bobby");
		staff(mine, 0).add(person("Cy"));
		mine.save(null, null);

		assertEquals(List.of("Ann", "Ann", "Bobby", "Cy"), stored(0));
		staff(mine, 0).add(person("Ann"));
		assertEquals(1, refused(mine).getDiagnostic().getValues().get("count"), "a third one is new");
	}

	/** Both clients pass their own check, because neither has the other's change yet; the server serializes them. */
	@Test
	void sh10_twoCommitsAtOnceDoNotStoreADuplicate() throws Exception {
		start(true, policy(model.staff, "reject"));
		open();
		rename(mine, 0, 0, "Eve");
		rename(theirs, 0, 1, "Eve");
		CountDownLatch both = new CountDownLatch(2);
		repository().addHandler(new IRepository.WriteAccessHandler() {
			@Override
			public void handleTransactionBeforeCommitting(ITransaction transaction, CommitContext context,
					OMMonitor monitor) {
				both.countDown(); // after the check: the other commit gets its chance to pass it too
				try {
					both.await(1, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}

			@Override
			public void handleTransactionAfterCommitted(ITransaction transaction, CommitContext context,
					OMMonitor monitor) {
				// nothing
			}
		});
		ExecutorService pool = Executors.newFixedThreadPool(2);
		Future<EDocumentException> one = pool.submit(() -> trySave(mine));
		Future<EDocumentException> two = pool.submit(() -> trySave(theirs));
		EDocumentException first = one.get();
		EDocumentException second = two.get();
		pool.shutdown();

		assertTrue(first == null ^ second == null, "one got in: " + first + ", " + second);
		assertEquals(1, stored(0).stream().filter("Eve"::equals).count());
		EDocumentException refused = first == null ? second : first;
		EDocument document = first == null ? theirs : mine;
		assertEquals(EDocumentError.DUPLICATE_KEY, refused.getError());
		assertEquals(1, refused.getDiagnostic().getValues().get("count"));
		EDocumentKeyConflict conflict = only(document);
		assertEquals(1, conflict.mine().size(), "the other user's change is in the document when Commit fails");
		assertEquals(1, conflict.theirs().size());
		conflict.mine().get(0).eSet(model.name, "Eva");
		document.save(null, null);
	}

	/**
	 * A refused Save asks the server for its newest commit. Here the answer comes before that commit's notification,
	 * and the repository keeps no past states to tell its changes from.
	 */
	@Test
	void on03_aCommitArrivesThoughTheClientAskedAboutItBefore() throws Exception {
		start(false, Map.of());
		open();
		CDOView view = CDOUtil.getCDOObject(mine.getRoot()).cdoView();
		List<Long> heard = new CopyOnWriteArrayList<>();
		repository().addHandler(new IRepository.WriteAccessHandler() {
			@Override
			public void handleTransactionBeforeCommitting(ITransaction transaction, CommitContext context,
					OMMonitor monitor) {
				// nothing
			}

			@Override
			public void handleTransactionAfterCommitted(ITransaction transaction, CommitContext context,
					OMMonitor monitor) { // the other clients don't know of the commit yet
				heard.add(view.getSession().getCommitInfoManager().getCommitInfo(view.getBranch(), Long.MAX_VALUE, false)
						.getTimeStamp());
			}
		});

		rename(theirs, 0, 0, "Eve");
		theirs.save(null, null);

		assertEquals(List.of(repository().getLastCommitTimeStamp()), heard, "the client asked about this commit");
		assertTrue(view.waitForUpdate(heard.get(0), 10_000), "the commit arrives");
		assertEquals(List.of("Eve", "Bob"), names(mine, 0));
		rename(theirs, 0, 1, "Flo");
		theirs.save(null, null);
		assertTrue(view.waitForUpdate(repository().getLastCommitTimeStamp(), 10_000), "so does the next one");
		assertEquals(List.of("Eve", "Flo"), names(mine, 0));
	}

	@Test
	void sh10_theCheckNeedsARepositoryThatSerializesItsCommits() throws Exception {
		start(false, Map.of());

		IllegalStateException e = assertThrows(IllegalStateException.class, () -> CdoKeyCheck.install(repository()));

		assertTrue(e.getMessage().contains("serializeCommits"), e.getMessage());
	}

	@Test
	void sh10_theServersConfigurationTurnsTheCheckOn() throws Exception {
		start(false, policy(model.staff, "reject"));
		IManagedContainer plugins = ContainerUtil.createPluginContainer(); // reads plugin.xml, as CDO's server does
		LifecycleUtil.activate(plugins);
		try {
			IRepository checking = configured(plugins, "checking", "true");

			assertEquals(1, checking.getHandlers().stream().filter(CdoKeyCheck.class::isInstance).count());
			assertThrows(IllegalStateException.class, () -> configured(plugins, "careless", "false"));
		} finally {
			LifecycleUtil.deactivate(plugins);
		}
	}

	private static IRepository configured(IManagedContainer plugins, String name, String serialize) throws Exception {
		return new RepositoryConfigurator(plugins).configure(new StringReader("""
				<cdoServer>
				  <repository name="%s">
				    <property name="overrideUUID" value="%s"/>
				    <property name="serializeCommits" value="%s"/>
				    <store type="mem"/>
				    <keyCheck/>
				  </repository>
				</cdoServer>""".formatted(name, name, serialize)))[0];
	}

	// --- Offline ---

	@Test
	void sh10_offlineCommitAsksBeforeAnythingIsSent() throws Exception {
		CdoDocument offline = offline("conflict");
		rename(offline, 0, 0, "Bob");
		offline.save(null, null);
		assertEquals(List.of(), offline.getConflicts().getKeyConflicts(), "saving sends nothing, so it doesn't ask");

		EDocumentException e = assertThrows(EDocumentException.class, () -> offline.commit(null, null));

		assertEquals(EDocumentError.DUPLICATE_KEY, e.getError());
		assertEquals(List.of(staff(offline, 0).get(0)), only(offline).mine());
		assertEquals(List.of("Ann", "Bob"), stored(0));
		assertEquals(List.of(), offline.getConflicts().getKeyDifferences(only(offline)));
		offline.getConflicts().resolveKeys(Map.of(only(offline), Resolution.COMBINE));
		offline.commit(null, null);
		assertEquals(List.of("Bob"), stored(0));
	}

	@Test
	void sh10_offlineUpdateMergesThenAsks() throws Exception {
		CdoDocument offline = offline("conflict");
		rename(offline, 0, 0, "Eve");
		rename(theirs, 0, 1, "Eve");
		theirs.save(null, null);

		EDocumentException e = assertThrows(EDocumentException.class, () -> offline.update(null, null));

		assertEquals(EDocumentError.MERGE_NEEDED, e.getError());
		assertEquals(1, e.getDiagnostic().getValues().get("count"));
		assertEquals(List.of("Eve", "Eve"), names(offline, 0), "their change came in");
		EDocumentKeyConflict conflict = only(offline);
		assertEquals(List.of(staff(offline, 0).get(0)), conflict.mine());
		assertEquals(List.of(staff(offline, 0).get(1)), conflict.theirs());
		offline.getConflicts().resolveKeys(Map.of(conflict, Resolution.KEEP_ALL));
		offline.commit(null, null);
		assertEquals(List.of("Eve", "Eve"), stored(0));
		assertEquals(List.of(), offline.getConflicts().getKeyConflicts());
	}

	/** A theirs-user, and a document of mine in offline mode, on a server that checks. */
	private CdoDocument offline(String onDuplicate) throws Exception {
		start(true, true, policy(model.staff, onDuplicate));
		theirs = engine().create(uri(), company(List.of("Ann", "Bob"), List.of("Cy")), null, null);
		CdoDocumentEngine engine = engine();
		engine.setOfflineFolder(folder.resolve("offline").toFile());
		return (CdoDocument) engine.open(uri(), Map.of(CdoDocumentEngine.OPTION_OFFLINE, true), null);
	}

	// --- Helpers ---

	private EReference annotated;

	private Map<String, String> policy(EReference reference, String onDuplicate) {
		annotated = reference;
		return Map.of("key.onDuplicate", onDuplicate);
	}

	private void start(boolean checking, Map<String, String> settings) {
		start(checking, false, settings);
	}

	/** Starts a server with an H2 database, because CDO's memory store keeps the record of a refused commit. */
	private void start(boolean checking, boolean workspaces, Map<String, String> settings) {
		if (!settings.isEmpty()) {
			EAnnotation annotation = EcoreFactory.eINSTANCE.createEAnnotation();
			annotation.setSource(EDocumentKeyPolicies.ANNOTATION);
			annotation.getDetails().putAll(settings);
			annotated.getEAnnotations().add(annotation);
		}
		CDOUtil.prepareDynamicEPackage(model.ePackage);
		EPackage.Registry.INSTANCE.put(model.ePackage.getNsURI(), model.ePackage);
		Net4jUtil.prepareContainer(container);
		JVMUtil.prepareContainer(container);
		CDONet4jServerUtil.prepareContainer(container);
		LifecycleUtil.activate(container);
		Map<String, String> props = new HashMap<>(Map.of(IRepository.Props.OVERRIDE_UUID, server,
				IRepository.Props.SUPPORTING_AUDITS, String.valueOf(workspaces),
				IRepository.Props.SUPPORTING_BRANCHES, String.valueOf(workspaces),
				IRepository.Props.SERIALIZE_COMMITS, String.valueOf(checking)));
		if (workspaces) {
			props.put(IRepository.Props.ID_GENERATION_LOCATION, "CLIENT");
		}
		JdbcDataSource source = new JdbcDataSource();
		source.setURL("jdbc:h2:" + folder.resolve(server).toAbsolutePath());
		IRepository repository = CDOServerUtil.createRepository("repo",
				CDODBUtil.createStore(CDODBUtil.createHorizontalMappingStrategy(workspaces, workspaces), new H2Adapter(),
						DBUtil.createConnectionProvider(source)),
				props);
		if (checking) {
			CdoKeyCheck.install(repository);
		}
		CDOServerUtil.addRepository(container, repository);
		JVMUtil.getAcceptor(container, server);
	}

	private IRepository repository() {
		return CDOServerUtil.getRepository(container, "repo");
	}

	private CdoDocumentEngine engine() {
		CdoDocumentEngine engine = CdoTestServer.engine(new EDocumentEngines());
		engines.add(engine);
		return engine;
	}

	private URI uri() {
		return URI.createURI("cdo://" + server + "/repo/company");
	}

	/** Two users' documents: Ann and Bob in the first department, Cy in the second. */
	private void open() throws Exception {
		open(null, "Cy");
	}

	private void open(String only, String second) throws Exception {
		theirs = engine().create(uri(),
				company(only == null ? List.of("Ann", "Bob") : List.of(only), List.of(second)), null, null);
		mine = engine().open(uri(), null, null);
	}

	private EObject company(List<String> first, List<String> second) {
		EObject company = EcoreUtil.create(model.company);
		for (List<String> names : List.of(first, second)) {
			EObject department = EcoreUtil.create(model.department);
			names.forEach(name -> list(department, model.staff).add(person(name)));
			list(company, model.departments).add(department);
		}
		return company;
	}

	private EObject person(String name) {
		EObject person = EcoreUtil.create(model.person);
		person.eSet(model.name, name);
		return person;
	}

	@SuppressWarnings("unchecked")
	private static List<EObject> list(EObject owner, EStructuralFeature feature) {
		return (List<EObject>) owner.eGet(feature);
	}

	private EObject department(EDocument document, int index) {
		return list(document.getRoot(), model.departments).get(index);
	}

	private List<EObject> staff(EDocument document, int department) {
		return list(department(document, department), model.staff);
	}

	private List<Object> pets(EObject person) {
		return list(person, model.pets).stream().map(pet -> pet.eGet(model.name)).toList();
	}

	private List<EObject> team(EDocument document, int department) {
		return list(department(document, department), model.team);
	}

	private List<String> names(EDocument document, int department) {
		return staff(document, department).stream().map(p -> (String) p.eGet(model.name)).toList();
	}

	private void rename(EDocument document, int department, int person, String name) {
		staff(document, department).get(person).eSet(model.name, name);
	}

	/** What another user who opens the document now sees. */
	private List<String> stored(int department) throws Exception {
		return names(engine().open(uri(), null, null), department);
	}

	private static EDocumentKeyConflict only(EDocument document) {
		List<EDocumentKeyConflict> conflicts = document.getConflicts().getKeyConflicts();
		assertEquals(1, conflicts.size());
		return conflicts.get(0);
	}

	private static EDocumentException refused(EDocument document) {
		EDocumentException e = assertThrows(EDocumentException.class, () -> document.save(null, null));
		assertEquals(EDocumentError.DUPLICATE_KEY, e.getError(), e.getMessage());
		return e;
	}

	private static EDocumentException trySave(EDocument document) {
		try {
			document.save(null, null);
			return null;
		} catch (EDocumentException e) {
			return e;
		}
	}

	/** A transaction of a client that isn't Bindery's, so nothing but the server checks it. */
	private CDOTransaction raw() {
		return CDOUtil.getCDOObject(theirs.getRoot()).cdoView().getSession().openTransaction(new ResourceSetImpl());
	}

	private static EObject root(CDOTransaction transaction) {
		return transaction.getResource("/company").getContents().get(0);
	}

	private CDOTransaction rawRename(int department, int person, String name) {
		CDOTransaction raw = raw();
		list(list(root(raw), model.departments).get(department), model.staff).get(person).eSet(model.name, name);
		return raw;
	}

	private static void assertServerRefuses(int count, java.util.function.Supplier<CDOTransaction> change) {
		CDOTransaction raw = change.get();
		CommitException e = assertThrows(CommitException.class, raw::commit);
		assertTrue(e.getMessage().startsWith(CdoKeyCheck.REFUSAL + " " + count + ": "), e.getMessage());
		raw.close();
	}

	private static void await(EDocument document, java.util.function.BooleanSupplier done) throws InterruptedException {
		for (int i = 0; i < 200 && !done.getAsBoolean(); i++) {
			Thread.sleep(25);
		}
		assertTrue(done.getAsBoolean(), "the other user's commit didn't arrive in " + document.getURI());
	}
}
