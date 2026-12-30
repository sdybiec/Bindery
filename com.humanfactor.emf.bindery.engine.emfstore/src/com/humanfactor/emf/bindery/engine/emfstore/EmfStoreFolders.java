/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESReplicaModel;
import org.eclipse.emf.emfstore.client.directory.Directory;
import org.eclipse.emf.emfstore.client.directory.DirectoryFactory;
import org.eclipse.emf.emfstore.client.directory.Element;
import org.eclipse.emf.emfstore.client.directory.Node;
import org.eclipse.emf.emfstore.client.directory.ProjectDirectory;
import org.eclipse.emf.emfstore.common.model.ESModelElementId;
import org.eclipse.emf.emfstore.common.model.ESObjectContainer;

/**
 * The folders and documents of a project (DIR-01), read from EMFStore's folder tree as it is when asked.
 * <p>
 * A project made before folders, or with one document, holds the document's root element and no tree. It counts as a
 * document named after the project, at the top. Two users can give the same name before either gets the other's
 * change, and EMFStore only renames one when a user syncs. Until then this gives them the names Sync will.
 */
final class EmfStoreFolders {

	/**
	 * A folder or a document.
	 *
	 * @param node its node in the tree, or null for a document in a project without one
	 * @param root the document's root element, or null for a folder
	 */
	record Item(List<String> path, Node node, EObject root) {

		boolean isFolder() {
			return root == null;
		}
	}

	private final List<? extends EObject> elements;
	private final Function<EObject, String> ids;
	private final String projectName;

	private EmfStoreFolders(List<? extends EObject> elements, ESObjectContainer<ESModelElementId> project, String name) {
		this.elements = elements;
		this.ids = element -> {
			ESModelElementId id = project.getModelElementId(element);
			return id == null ? "" : id.getId();
		};
		this.projectName = name;
	}

	static EmfStoreFolders of(ESLocalProject project) {
		return new EmfStoreFolders(project.getModelElements(), project, project.getProjectName());
	}

	static EmfStoreFolders of(ESReplicaModel model, String projectName) {
		return new EmfStoreFolders(model.getModelElements(), model, projectName);
	}

	/** @return the name of the document in a project that has no tree */
	static String documentName(String projectName) {
		String name = projectName == null ? "" : projectName.replace('/', '-');
		return EmfStoreAddress.isName(name) ? name : "Document";
	}

	/** @return the path of every folder and document, and whether it is a folder */
	Map<List<String>, Boolean> getPaths() {
		Map<List<String>, Boolean> paths = new LinkedHashMap<>();
		collect(top(), item -> paths.put(item.path, item.isFolder()));
		return paths;
	}

	/** @return the folder or document at {@code path}, or null; {@code path} isn't empty */
	Item find(List<String> path) {
		List<Item> items = top();
		Item found = null;
		for (int i = 0; i < path.size(); i++) {
			if (items == null) {
				return null; // below a document
			}
			String name = path.get(i);
			found = items.stream().filter(item -> item.path.get(item.path.size() - 1).equals(name)).findFirst().orElse(null);
			if (found == null) {
				return null;
			}
			items = found.isFolder() ? children(((Directory) found.node).getChildren(), found.path, null) : null;
		}
		return found;
	}

	/** @return every document of the project */
	List<Item> getDocuments() {
		List<Item> documents = new ArrayList<>();
		collect(top(), item -> {
			if (!item.isFolder()) {
				documents.add(item);
			}
		});
		return documents;
	}

	private void collect(List<Item> items, Consumer<Item> each) {
		for (Item item : items) {
			each.accept(item);
			if (item.isFolder()) {
				collect(children(((Directory) item.node).getChildren(), item.path, null), each);
			}
		}
	}

	/** @return the document that {@code element} is in, or null */
	Item documentOf(EObject element) {
		return element == null ? null
				: getDocuments().stream().filter(item -> EcoreUtil.isAncestor(item.root, element)).findFirst().orElse(null);
	}

	/** The top of the project: what is in its tree's root, and anything a merge left beside that. */
	private List<Item> top() {
		List<Node> nodes = new ArrayList<>();
		EObject unfiled = null;
		for (EObject element : elements) {
			if (element instanceof ProjectDirectory root) {
				nodes.addAll(root.getChildren());
			} else if (element instanceof Node node) {
				nodes.add(node);
			} else if (unfiled == null) {
				unfiled = element;
			}
		}
		return children(nodes, List.of(), unfiled);
	}

	private List<Item> children(List<Node> nodes, List<String> folder, EObject unfiled) {
		// A document whose root element another user moved or deleted is no document.
		List<Node> present = nodes.stream()
				.filter(node -> node.getName() != null && !(node instanceof Element e && e.getContent() == null)).toList();
		Set<String> taken = new HashSet<>();
		present.forEach(node -> taken.add(node.getName()));
		Map<Node, String> names = new LinkedHashMap<>();
		Set<String> used = new HashSet<>();
		present.stream().sorted(Comparator.comparing(ids::apply)).forEach(node -> names.put(node,
				used.add(node.getName()) ? node.getName() : free(node.getName(), taken)));
		List<Item> items = new ArrayList<>();
		if (unfiled != null) {
			String name = documentName(projectName);
			items.add(new Item(List.of(taken.contains(name) ? free(name, taken) : name), null, unfiled));
		}
		for (Node node : present) {
			List<String> path = new ArrayList<>(folder);
			path.add(names.get(node));
			items.add(new Item(List.copyOf(path), node, node instanceof Element element ? element.getContent() : null));
		}
		return items;
	}

	private static String free(String name, Set<String> taken) {
		for (int number = 2;; number++) {
			String candidate = name + " (" + number + ")";
			if (taken.add(candidate)) {
				return candidate;
			}
		}
	}

	/**
	 * Stores documents that may link to each other. EMFStore doesn't record a link to an element that isn't in the
	 * project yet, so those links are made once every document is. Call it in an EMFStore command.
	 *
	 * @param documents by their paths, each of which {@link #canStore} accepts
	 */
	static void store(ESLocalProject project, Map<List<String>, EObject> documents) {
		List<EmfStoreLinkValues> links = new ArrayList<>();
		if (documents.size() > 1) {
			for (EObject root : documents.values()) {
				List<EObject> others = documents.values().stream().filter(each -> each != root).toList();
				links.addAll(EmfStoreLinkValues.find(root, target -> leadsTo(others, target)));
			}
		}
		links.forEach(EmfStoreLinkValues::takeOut);
		documents.forEach((path, root) -> store(project, path, root));
		links.forEach(EmfStoreLinkValues::restore); // both ends of two-way links, so each list gets its order
	}

	private static boolean leadsTo(List<EObject> documents, EObject element) {
		return documents.stream().anyMatch(root -> EcoreUtil.isAncestor(root, element));
	}

	/**
	 * Stores a document, replacing the one at its path if there is one, and creates missing folders. Making the tree
	 * files the document that was there without one. Call it in an EMFStore command.
	 *
	 * @param path a path that {@link #canStore} accepts
	 */
	static void store(ESLocalProject project, List<String> path, EObject root) {
		EmfStoreFolders folders = of(project);
		Item existing = folders.find(path);
		if (existing != null) {
			if (existing.node instanceof Element element) {
				element.setContent(root);
			} else {
				int index = project.getModelElements().indexOf(existing.root);
				project.getModelElements().remove(index);
				project.getModelElements().add(index, root);
			}
			return;
		}
		ProjectDirectory top = null;
		for (EObject element : project.getModelElements()) {
			if (element instanceof ProjectDirectory found && (top == null
					|| folders.ids.apply(found).compareTo(folders.ids.apply(top)) < 0)) {
				top = found;
			}
		}
		if (top == null) {
			Item only = folders.top().stream().filter(item -> item.node == null).findFirst().orElse(null);
			top = DirectoryFactory.eINSTANCE.createProjectDirectory();
			project.getModelElements().add(top);
			if (only != null) {
				file(top, only.path.get(0), only.root);
			}
		}
		Directory folder = top;
		for (int i = 1; i < path.size(); i++) {
			Item found = of(project).find(path.subList(0, i));
			if (found != null) {
				folder = (Directory) found.node;
			} else {
				Directory created = DirectoryFactory.eINSTANCE.createDirectory();
				created.setName(path.get(i - 1));
				folder.getChildren().add(created);
				folder = created;
			}
		}
		file(folder, path.get(path.size() - 1), root);
	}

	private static void file(Directory folder, String name, EObject root) {
		Element element = DirectoryFactory.eINSTANCE.createElement();
		element.setName(name);
		folder.getChildren().add(element);
		element.setContent(root);
	}

	/** @return whether a document can be at {@code path}: no folder is there, and no document is above it */
	boolean canStore(List<String> path) {
		Item there = path.isEmpty() ? null : find(path);
		if (path.isEmpty() || there != null && there.isFolder()) {
			return false;
		}
		for (int i = 1; i < path.size(); i++) {
			Item above = find(path.subList(0, i));
			if (above != null && !above.isFolder()) {
				return false;
			}
		}
		return true;
	}
}
