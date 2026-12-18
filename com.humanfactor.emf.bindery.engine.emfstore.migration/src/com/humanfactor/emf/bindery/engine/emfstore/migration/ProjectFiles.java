/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore.migration;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.impl.EPackageRegistryImpl;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.XMIResource;
import org.eclipse.emf.ecore.xmi.XMLResource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;
import org.eclipse.emf.emfstore.internal.common.model.ModelElementId;
import org.eclipse.emf.emfstore.internal.common.model.ModelFactory;
import org.eclipse.emf.emfstore.internal.common.model.Project;
import org.eclipse.emf.emfstore.internal.common.model.impl.NotifiableIdEObjectCollectionImpl;
import org.eclipse.emf.emfstore.internal.common.model.util.ModelUtil;
import org.eclipse.emf.emfstore.internal.common.model.util.SerializationException;
import org.eclipse.emf.emfstore.internal.server.model.versioning.ChangePackage;
import org.eclipse.emf.emfstore.internal.server.model.versioning.PrimaryVersionSpec;
import org.eclipse.emf.emfstore.internal.server.model.versioning.Version;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.AbstractOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.CompositeOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.CreateDeleteOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.FeatureOperation;
import org.eclipse.emf.emfstore.internal.server.model.versioning.operations.ReferenceOperation;

import com.humanfactor.emf.bindery.engine.xmi.XmiUpgrading;
import com.humanfactor.emf.upgrade.ModelEvolutionException;
import com.humanfactor.emf.upgrade.ResourceLoadException;

/**
 * The stored files of one EMFStore project, upgraded together (02-engines.md, EMFStore engine, Upgrading): a server's
 * project folder ({@code projectstate-N.ups}, {@code changepackage-N.ucp} and {@code version-N.upv}) or a client's
 * local copy ({@code project.ecp}, {@code operations.eoc} and {@code projectspace.esp}).
 * <p>
 * Project states and the elements operations create go through Cambium, keeping element IDs. Operations that name a
 * feature are mapped by the class of their element, which this looks up by element ID. The state checksums EMFStore
 * checks are worked out again for the upgraded states.
 */
final class ProjectFiles {

	private static final Pattern SERVER_STATE = Pattern.compile("projectstate-(\\d+)\\.ups");
	private static final Pattern SERVER_CHANGES = Pattern.compile("changepackage-(\\d+)\\.ucp");
	private static final String CLIENT_STATE = "project.ecp";
	private static final String CLIENT_CHANGES = "operations.eoc";
	private static final String CLIENT_PROJECT_SPACE = "projectspace.esp";
	private static final Pattern NAMESPACE = Pattern.compile("xmlns:[\\w.\\-]+=\"([^\"]+)\"");
	private static final URI SCRATCH = URI.createURI("bindery-emfstore-migration.xmi");

	private final Path folder;
	private final XmiUpgrading upgrading;
	private final ResourceSet resourceSet = new ResourceSetImpl();
	/** Stored states by version; a client's local copy is version 0. */
	private final Map<Integer, Project> states = new TreeMap<>();
	/** Change packages by the version they lead to; a client's uncommitted changes are version 1. */
	private final Map<Integer, ChangePackage> changes = new TreeMap<>();
	/** Each element's class as stored, by element ID. */
	private final Map<String, EClass> classes = new HashMap<>();
	private final Map<String, XmiUpgrading.Upgrade> upgrades = new HashMap<>();
	private final Map<String, NameMapping> mappings = new HashMap<>();

	ProjectFiles(Path folder, XmiUpgrading upgrading) {
		this.folder = folder;
		this.upgrading = upgrading;
		EPackage.Registry packages = new EPackageRegistryImpl(EPackage.Registry.INSTANCE);
		upgrading.registerVersions(packages);
		resourceSet.setPackageRegistry(packages);
		resourceSet.getResourceFactoryRegistry().getExtensionToFactoryMap().put(Resource.Factory.Registry.DEFAULT_EXTENSION,
				new XMIResourceFactoryImpl());
	}

	/** @return whether {@code name} is a file this migrates: a project state or a change package */
	static boolean isMigrated(String name) {
		return SERVER_STATE.matcher(name).matches() || SERVER_CHANGES.matcher(name).matches()
				|| CLIENT_STATE.equals(name) || CLIENT_CHANGES.equals(name);
	}

	/**
	 * @return whether a project state in the folder is stored under a version older than an upgrader's newest, read
	 *         from the namespaces its root element declares
	 */
	boolean needsUpgrade() throws IOException {
		for (Path state : stateFiles()) {
			if (olderNamespace(state)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Upgrades the project's files in place.
	 *
	 * @return whether anything was older, and so upgraded
	 * @throws IOException             if a file can't be read or written
	 * @throws ModelEvolutionException if Cambium fails, or has no path to the newest version
	 * @throws ResourceLoadException   if Cambium can't read an element it's given
	 */
	boolean migrate(Monitor monitor) throws IOException, ModelEvolutionException, ResourceLoadException {
		load();
		indexClasses();
		boolean older = false;
		for (Project state : states.values()) {
			older |= hasOlder(state.getModelElements());
		}
		for (ChangePackage changePackage : changes.values()) {
			for (CreateDeleteOperation creation : creations(changePackage.getOperations())) {
				older |= creation.getModelElement() != null && isOlder(creation.getModelElement());
			}
		}
		if (!older) {
			return false;
		}
		for (ChangePackage changePackage : changes.values()) {
			mapOperations(changePackage.getOperations());
			for (CreateDeleteOperation creation : creations(changePackage.getOperations())) {
				upgradeCreated(creation, monitor);
			}
		}
		for (Project state : states.values()) {
			upgradeState(state, monitor);
		}
		Map<Resource, Boolean> changed = new LinkedHashMap<>();
		states.values().forEach(state -> changed.put(state.eResource(), true));
		changes.values().forEach(changePackage -> changed.put(changePackage.eResource(), true));
		changed.putAll(checksums());
		for (Resource resource : changed.keySet()) {
			resource.save(ModelUtil.getResourceSaveOptions());
		}
		return true;
	}

	// --- Reading ---

	private List<Path> stateFiles() throws IOException {
		List<Path> found = new ArrayList<>();
		try (var files = Files.list(folder)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				String name = file.getFileName().toString();
				if (SERVER_STATE.matcher(name).matches() || CLIENT_STATE.equals(name)) {
					found.add(file);
				}
			}
		}
		return found;
	}

	private boolean olderNamespace(Path state) throws IOException {
		String head;
		try (InputStream in = Files.newInputStream(state)) {
			head = new String(in.readNBytes(8192), StandardCharsets.UTF_8);
		}
		int end = head.indexOf('>', head.indexOf("<", head.indexOf("?>") + 2) + 1);
		Matcher matcher = NAMESPACE.matcher(end < 0 ? head : head.substring(0, end));
		while (matcher.find()) {
			if (upgrading.find(matcher.group(1)) != null) {
				return true;
			}
		}
		return false;
	}

	private void load() throws IOException {
		try (var files = Files.list(folder)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				String name = file.getFileName().toString();
				Matcher state = SERVER_STATE.matcher(name);
				Matcher changePackage = SERVER_CHANGES.matcher(name);
				if (state.matches()) {
					states.put(Integer.valueOf(state.group(1)), (Project) root(file));
				} else if (CLIENT_STATE.equals(name)) {
					states.put(0, (Project) root(file));
				} else if (changePackage.matches()) {
					changes.put(Integer.valueOf(changePackage.group(1)), (ChangePackage) root(file));
				} else if (CLIENT_CHANGES.equals(name)) {
					changes.put(1, (ChangePackage) root(file));
				}
			}
		}
	}

	private EObject root(Path file) throws IOException {
		Resource resource = resourceSet.createResource(URI.createFileURI(file.toString()));
		resource.load(ModelUtil.getResourceLoadOptions());
		if (resource.getContents().isEmpty()) {
			throw new IOException(file + " is empty");
		}
		return resource.getContents().get(0);
	}

	/** Records each element's stored class by its ID: those in project states and those operations create. */
	private void indexClasses() {
		for (Project state : states.values()) {
			XMIResource resource = (XMIResource) state.eResource();
			for (Iterator<EObject> all = EcoreUtil.getAllContents(state.getModelElements()); all.hasNext();) {
				EObject element = all.next();
				String id = resource.getID(element);
				if (id != null) {
					classes.putIfAbsent(id, element.eClass());
				}
			}
		}
		for (ChangePackage changePackage : changes.values()) {
			for (CreateDeleteOperation creation : creations(changePackage.getOperations())) {
				creation.getEObjectToIdMap()
						.forEach(entry -> classes.putIfAbsent(entry.getValue().getId(), entry.getKey().eClass()));
			}
		}
	}

	// --- Operations ---

	/** @return every operation that creates or deletes an element, nested ones included */
	private static List<CreateDeleteOperation> creations(List<? extends AbstractOperation> operations) {
		List<CreateDeleteOperation> found = new ArrayList<>();
		for (AbstractOperation operation : operations) {
			if (operation instanceof CreateDeleteOperation creation) {
				found.add(creation);
			} else if (operation instanceof CompositeOperation composite) {
				found.addAll(creations(composite.getSubOperations()));
			}
		}
		return found;
	}

	/**
	 * Maps the feature each operation names to the newest version, and removes operations on a feature that a step
	 * drops.
	 */
	private void mapOperations(EList<? extends AbstractOperation> operations) throws ModelEvolutionException {
		for (Iterator<? extends AbstractOperation> it = operations.iterator(); it.hasNext();) {
			AbstractOperation operation = it.next();
			if (operation instanceof CompositeOperation composite) {
				mapOperations(composite.getSubOperations());
				if (composite.getMainOperation() != null
						&& !composite.getSubOperations().contains(composite.getMainOperation())) {
					composite.setMainOperation(null);
				}
			} else if (operation instanceof CreateDeleteOperation creation) {
				mapOperations(creation.getSubOperations());
			}
			if (operation instanceof FeatureOperation featureOperation && !mapFeature(featureOperation)) {
				it.remove();
			}
		}
	}

	/** @return {@code false} if the newest version has no feature the operation's feature becomes */
	private boolean mapFeature(FeatureOperation operation) throws ModelEvolutionException {
		ModelElementId id = operation.getModelElementId();
		EClass stored = id == null ? null : classes.get(id.getId());
		NameMapping mapping = stored == null ? null : mapping(stored.getEPackage().getNsURI());
		EStructuralFeature feature = stored == null ? null : stored.getEStructuralFeature(operation.getFeatureName());
		if (mapping == null || feature == null) {
			return true; // not older, or not this application's to judge
		}
		EStructuralFeature mapped = mapping.map(feature);
		if (mapped == null) {
			return false;
		}
		operation.setFeatureName(mapped.getName());
		if (operation instanceof ReferenceOperation reference && reference.getOppositeFeatureName() != null) {
			EReference opposite = mapped instanceof EReference mappedReference ? mappedReference.getEOpposite() : null;
			reference.setOppositeFeatureName(opposite == null ? null : opposite.getName());
			reference.setBidirectional(opposite != null);
		}
		return true;
	}

	/** @return the mapping from {@code nsURI} to the newest version, or {@code null} if {@code nsURI} isn't older */
	private NameMapping mapping(String nsURI) throws ModelEvolutionException {
		if (mappings.containsKey(nsURI)) {
			return mappings.get(nsURI);
		}
		XmiUpgrading.Upgrade upgrade = upgrade(nsURI);
		NameMapping mapping = null;
		if (upgrade != null) {
			EPackage newest = resourceSet.getPackageRegistry().getEPackage(upgrade.to());
			if (newest == null) {
				throw new ModelEvolutionException("The newest version, " + upgrade.to() + ", is not registered");
			}
			mapping = NameMapping.of(upgrade.upgrader(), nsURI, newest);
		}
		mappings.put(nsURI, mapping);
		return mapping;
	}

	// --- Upgrading elements ---

	private XmiUpgrading.Upgrade upgrade(String nsURI) {
		return upgrades.computeIfAbsent(nsURI, upgrading::find);
	}

	private boolean isOlder(EObject element) {
		return upgrade(element.eClass().getEPackage().getNsURI()) != null;
	}

	private boolean hasOlder(Collection<EObject> elements) {
		return elements.stream().anyMatch(this::isOlder);
	}

	/** Upgrades the element an operation creates or deletes, and records its elements' IDs again. */
	private void upgradeCreated(CreateDeleteOperation creation, Monitor monitor)
			throws IOException, ModelEvolutionException, ResourceLoadException {
		EObject element = creation.getModelElement();
		if (element == null || !isOlder(element)) {
			return;
		}
		Map<EObject, String> ids = new HashMap<>();
		creation.getEObjectToIdMap().forEach(entry -> ids.put(entry.getKey(), entry.getValue().getId()));
		Upgraded upgraded = upgrade(List.of(element), ids::get, monitor);
		creation.getEObjectToIdMap().clear();
		EObject root = upgraded.roots().get(0);
		creation.setModelElement(root);
		upgraded.ids().forEach((object, id) -> {
			ModelElementId elementId = ModelFactory.eINSTANCE.createModelElementId();
			elementId.setId(id);
			creation.getEObjectToIdMap().put(object, elementId);
		});
	}

	/** Upgrades a project state's elements in place, keeping their IDs. */
	private void upgradeState(Project state, Monitor monitor) throws IOException, ModelEvolutionException, ResourceLoadException {
		XMIResource resource = (XMIResource) state.eResource();
		Map<String, List<EObject>> byVersion = new LinkedHashMap<>();
		for (EObject element : state.getModelElements()) {
			if (isOlder(element)) {
				byVersion.computeIfAbsent(element.eClass().getEPackage().getNsURI(), ns -> new ArrayList<>())
						.add(element);
			}
		}
		for (List<EObject> elements : byVersion.values()) {
			Upgraded upgraded = upgrade(elements, resource::getID, monitor);
			EList<EObject> modelElements = state.getModelElements();
			for (int i = 0; i < elements.size(); i++) {
				modelElements.set(modelElements.indexOf(elements.get(i)), upgraded.roots().get(i));
			}
			upgraded.ids().forEach(resource::setID);
		}
	}

	private record Upgraded(List<EObject> roots, Map<EObject, String> ids) {
	}

	/**
	 * Upgrades {@code roots}, all of one version, with Cambium, through a scratch XMI document that carries their
	 * IDs as {@code xmi:id}s.
	 */
	private Upgraded upgrade(List<EObject> roots, Function<EObject, String> idOf, Monitor monitor)
			throws IOException, ModelEvolutionException, ResourceLoadException {
		XmiUpgrading.Upgrade upgrade = upgrade(roots.get(0).eClass().getEPackage().getNsURI());
		EcoreUtil.Copier copier = new EcoreUtil.Copier();
		Collection<EObject> copies = copier.copyAll(roots);
		copier.copyReferences();
		XMIResource scratch = new XMIResourceImpl(SCRATCH);
		scratch.getContents().addAll(copies);
		for (Map.Entry<EObject, EObject> copied : copier.entrySet()) {
			String id = idOf.apply(copied.getKey());
			if (id != null) {
				scratch.setID(copied.getValue(), id);
			}
		}
		ByteArrayOutputStream xmi = new ByteArrayOutputStream();
		scratch.save(xmi, Map.of(XMLResource.OPTION_ENCODING, StandardCharsets.UTF_8.name()));
		XMIResource result = new XMIResourceImpl(SCRATCH);
		ResourceSet loading = new ResourceSetImpl();
		loading.setPackageRegistry(resourceSet.getPackageRegistry());
		loading.getResources().add(result);
		try (InputStream in = upgrade.upgrader().upgradeModel(new ByteArrayInputStream(xmi.toByteArray()), SCRATCH,
				upgrade.from(), upgrade.to(), monitor)) {
			result.load(in, null);
		}
		if (result.getContents().size() != roots.size()) {
			throw new ModelEvolutionException("Cambium returned " + result.getContents().size() + " elements for "
					+ roots.size());
		}
		List<EObject> upgradedRoots = new ArrayList<>(result.getContents());
		Map<EObject, String> ids = new LinkedHashMap<>();
		for (Iterator<EObject> all = EcoreUtil.getAllContents(upgradedRoots); all.hasNext();) {
			EObject object = all.next();
			String id = result.getID(object);
			if (id != null) {
				ids.put(object, id);
			}
		}
		// Detached from the scratch document, they can be contained where the originals were.
		result.getContents().clear();
		return new Upgraded(upgradedRoots, ids);
	}

	// --- Checksums ---

	/**
	 * Works out again the state checksums EMFStore compares after Update and Commit: on a server, each version's; for
	 * a local copy, its base version's, the copy with its uncommitted changes undone.
	 *
	 * @return the resources changed
	 */
	private Map<Resource, Boolean> checksums() throws IOException {
		Map<Resource, Boolean> changed = new LinkedHashMap<>();
		Path projectSpace = folder.resolve(CLIENT_PROJECT_SPACE);
		if (Files.exists(projectSpace) && states.containsKey(0)) {
			Project base = copy(states.get(0));
			ChangePackage uncommitted = changes.get(1);
			if (uncommitted != null) {
				for (AbstractOperation operation : uncommitted.reverse().getOperations()) {
					operation.apply(base);
				}
			}
			Resource resource = resourceSet.getResource(URI.createFileURI(projectSpace.toString()), true);
			EObject space = resource.getContents().get(0);
			EStructuralFeature baseVersion = space.eClass().getEStructuralFeature("baseVersion");
			if (baseVersion != null && space.eGet(baseVersion) instanceof PrimaryVersionSpec spec) {
				spec.setProjectStateChecksum(checksum(base));
				changed.put(resource, true);
			}
			return changed;
		}
		Map<Integer, Path> versions = new TreeMap<>();
		Pattern versionFile = Pattern.compile("version-(\\d+)\\.upv");
		try (var files = Files.list(folder)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				Matcher matcher = versionFile.matcher(file.getFileName().toString());
				if (matcher.matches()) {
					versions.put(Integer.valueOf(matcher.group(1)), file);
				}
			}
		}
		if (states.isEmpty()) {
			return changed;
		}
		int first = states.keySet().iterator().next();
		Project current = null;
		Set<Integer> done = new LinkedHashSet<>();
		for (Map.Entry<Integer, Path> entry : versions.entrySet()) {
			int version = entry.getKey();
			if (version < first) {
				continue;
			}
			if (states.containsKey(version)) {
				current = copy(states.get(version));
			} else if (current != null && changes.containsKey(version)) {
				for (AbstractOperation operation : EcoreUtil.copyAll(changes.get(version).getOperations())) {
					operation.apply(current);
				}
			} else {
				continue; // no state to work from: EMFStore's history has a gap here
			}
			Resource resource = resourceSet.getResource(URI.createFileURI(entry.getValue().toString()), true);
			if (resource.getContents().get(0) instanceof Version stored && stored.getPrimarySpec() != null) {
				stored.getPrimarySpec().setProjectStateChecksum(checksum(current));
				changed.put(resource, true);
				done.add(version);
			}
		}
		return changed;
	}

	private static Project copy(Project state) {
		return (Project) ((NotifiableIdEObjectCollectionImpl) state).copy();
	}

	private static long checksum(Project state) throws IOException {
		try {
			return ModelUtil.computeChecksum(state);
		} catch (SerializationException e) {
			throw new IOException("The upgraded state's checksum can't be worked out: " + e.getMessage(), e);
		}
	}
}
