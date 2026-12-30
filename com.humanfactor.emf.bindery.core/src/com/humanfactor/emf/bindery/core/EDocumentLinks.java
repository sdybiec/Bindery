/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core;

import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.eclipse.emf.common.command.AbstractCommand;
import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.URIConverter;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.ExtendedMetaData;
import org.eclipse.emf.ecore.util.InternalEList;

import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.Decision;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.LinkedDocument;

/**
 * For engines: finds the documents outside a project that a document links to, asks what to do about them (EDOC-804),
 * and copies them (DIR-05). An engine describes its {@link Project} and stores the documents; everything else is the
 * same on every engine.
 * <p>
 * An instance serves one action. Call {@link #copy} when the document is stored from a model that stays as it is (New,
 * Save As..., Save On...), or {@link #redirect} when the document is open and its own links change (Save).
 */
public final class EDocumentLinks {

	/**
	 * Option key for New: the {@link EDocument} that the new document's root is a copy of. Save On... (SPI-09) sets it,
	 * since copying a model drops its two-way links to other documents.
	 */
	public static final String OPTION_ORIGINAL = "com.humanfactor.emf.bindery.core.original";

	/** A project that holds one document, to which none can be added: everything else is outside. */
	public static final Project SINGLE_DOCUMENT = new SingleDocument(Set.of());

	private record SingleDocument(Set<URI> stored) implements Project {

		@Override
		public String getName() {
			return "its project";
		}

		@Override
		public EObject find(EObject element) {
			return null;
		}

		@Override
		public boolean isStored(EObject element, EReference reference, EObject target) {
			return stored.contains(EcoreUtil.getURI(target));
		}
	}

	/**
	 * Before an open document is stored whose project holds nothing else: asks about the links it has got to other
	 * documents, and takes them out in a step that Undo takes back.
	 *
	 * @param stored   the addresses outside that the project stores already ({@link #addresses}), which aren't asked about
	 * @param question EDOC-804 for the document
	 * @throws EDocumentException EDOC-804 if the answer isn't to leave the links out
	 */
	public static void leaveOut(EDocumentEngines engines, EDocument document, Set<URI> stored, Map<String, ?> options,
			EDocumentDiagnostic.Builder question) throws EDocumentException {
		if (document.getRoot() == null) {
			return;
		}
		Map<String, Object> own = new HashMap<>(options == null ? Map.of() : options);
		own.remove(OPTION_ORIGINAL); // set when Save On... shares what it has just stored
		List<EObject> elements = new ArrayList<>();
		contents(document.getRoot()).forEachRemaining(elements::add);
		Redirection links = new EDocumentLinks(engines, new SingleDocument(stored), document.getRoot(), own)
				.redirect(elements, question);
		if (links != null) {
			document.getEditingDomain().getCommandStack().execute(links.toCommand());
		}
	}

	/** @return the addresses of the elements outside {@code root}'s tree that it links to, without loading them; none if there is no root */
	public static Set<URI> addresses(EObject root) {
		Set<URI> addresses = new HashSet<>();
		for (Iterator<EObject> elements = root == null ? Collections.emptyIterator() : contents(root); elements.hasNext();) {
			EObject element = elements.next();
			for (EReference reference : links(element)) {
				for (EObject target : valuesOf(element, reference, false)) {
					if (target.eIsProxy() || !EcoreUtil.isAncestor(root, target)) {
						addresses.add(EcoreUtil.getURI(target));
					}
				}
			}
		}
		return addresses;
	}

	/** The project a document is stored in, as its engine sees it. */
	public interface Project {

		/** @return the project's name, which fills {@code {target}} in EDOC-804 */
		String getName();

		/**
		 * @return what a link to {@code element} leads to in the project: usually {@code element} itself; or
		 *         {@code null} if {@code element} is outside the project
		 */
		EObject find(EObject element);

		/** @return the element of the project that {@code link} names, or {@code null} if it names none */
		default EObject find(URI link) {
			return null;
		}

		/**
		 * @return whether the project already stores this link of an open document as an address outside, so that an
		 *         ordinary Save doesn't ask about it again
		 */
		default boolean isStored(EObject element, EReference reference, EObject target) {
			return false;
		}

		/** @return the document's folders and name in the project, or {@code null} if documents can't be added to it */
		default List<String> getPath() {
			return null;
		}

		/** @return the address of a document in the project, or {@code null} if there can't be one at {@code path} */
		default URI getAddress(List<String> path) {
			return null;
		}

		/** @return whether the project has something at {@code address} */
		default boolean exists(URI address) {
			return false;
		}
	}

	/**
	 * A document to store with the first one.
	 *
	 * @param target its address
	 * @param root   its root element, a copy
	 */
	public record Addition(URI target, EObject root) {
	}

	/**
	 * What to store.
	 *
	 * @param root    the document's root element: a copy if links had to change, else the one given
	 * @param added   the documents to store with it, all or none
	 * @param content the attachment content of all of them, or {@code null} if there is none to be had
	 */
	public record Copy(EObject root, List<Addition> added, EDocumentAttachments content) {
	}

	private final EDocumentEngines engines;
	private final Project project;
	private final Map<String, ?> options;
	/** Where the document came from, by which other documents link back to it; empty for a new model. */
	private final Set<URI> origins = new HashSet<>();
	/** The root element as the user has it. */
	private final EObject root;
	/** The root element the engine was given, which it stores if no link has to change: this one, or a copy. */
	private final EObject given;
	/** Whether the document has changes that its stored form, which other documents' links go by, doesn't. */
	private final boolean unsaved;
	private final EDocumentAttachments source;

	private final Map<URI, Linked> documents = new LinkedHashMap<>();
	/** Which of them each link target in {@link #outside} belongs to. */
	private final Map<EObject, Linked> owners = new IdentityHashMap<>();
	private final Deque<Linked> toScan = new ArrayDeque<>();
	/** For each link target seen: the element it stands for, or {@code null} if there is none to link to. */
	private final Map<EObject, EObject> targets = new IdentityHashMap<>();
	/** The targets in {@link #targets} that are outside the project. */
	private final Set<EObject> outside = Collections.newSetFromMap(new IdentityHashMap<>());
	/** Loads links of a model that is in no resource set. */
	private final ResourceSet loader = new ResourceSetImpl();
	/** Links back into the document that can't be told apart from its unsaved changes. */
	private String originProblem;
	/** Whether some link must lead to another object than it does now, though none leads outside. */
	private boolean moved;

	/** A document outside the project. */
	private static final class Linked {
		final URI uri;
		final EDocument open;
		final EObject root;
		/** The documents it links to in turn. */
		final Set<Linked> linked = new HashSet<>();
		String problem;
		URI target;

		Linked(URI uri, EDocument open, EObject root, String problem) {
			this.uri = uri;
			this.open = open;
			this.root = root;
			this.problem = problem;
		}
	}

	/**
	 * @param engines the registry, whose open documents are copied as they are on screen
	 * @param project where the document is stored
	 * @param root    the document's root element
	 * @param options the action's options
	 */
	public EDocumentLinks(EDocumentEngines engines, Project project, EObject root, Map<String, ?> options) {
		this.engines = engines;
		this.project = project;
		this.options = options == null ? Map.of() : options;
		EDocument original = this.options.get(OPTION_ORIGINAL) instanceof EDocument document ? document : null;
		this.root = original == null ? root : original.getRoot();
		this.given = root;
		this.unsaved = original != null && original.isSaveNeeded();
		this.source = this.options.get(EDocumentAttachments.OPTION_CONTENT_SOURCE) instanceof EDocumentAttachments s ? s
				: null;
		if (original != null) {
			origins.add(original.getURI());
		}
		EDocumentEngine.Location location = locate(this.root);
		if (location != null) {
			origins.add(location.document());
		} else if (this.root.eResource() != null && this.root.eResource().getURI() != null) {
			origins.add(documentOf(this.root.eResource().getURI()));
		}
	}

	/**
	 * Finds the links that lead outside the project and asks about them.
	 *
	 * @param question EDOC-804 for the document
	 * @return what to store
	 * @throws EDocumentException EDOC-804 if the answer is Cancel, or there is nobody to ask
	 */
	public Copy copy(EDocumentDiagnostic.Builder question) throws EDocumentException {
		Set<Linked> linked = new HashSet<>();
		scan(contents(root), false, linked);
		scanLinked(linked);
		boolean add = ask(question);
		if (documents.isEmpty() && originProblem == null && !moved) {
			return new Copy(given, List.of(), source);
		}
		LinkCopier copier = new LinkCopier();
		EObject copy = copier.copy(root);
		List<Addition> added = copyDocuments(copier, add);
		copier.finish();
		return new Copy(copy, added, content(add));
	}

	/**
	 * Finds the links of an open document that lead outside the project and asks about them. {@link Redirection#apply}
	 * then changes those links in place.
	 *
	 * @param changed  the elements of the document to look at
	 * @param question EDOC-804 for the document
	 * @return the change to make, or {@code null} if there is nothing to do
	 * @throws EDocumentException EDOC-804 if the answer is Cancel, or there is nobody to ask
	 */
	public Redirection redirect(Collection<? extends EObject> changed, EDocumentDiagnostic.Builder question)
			throws EDocumentException {
		Set<Linked> linked = new HashSet<>();
		scan(changed.iterator(), true, linked);
		if (documents.isEmpty()) {
			return null;
		}
		scanLinked(linked);
		boolean add = ask(question);
		return new Redirection(this, changed, add);
	}

	/** Links of an open document to change because they lead outside its project. */
	public static final class Redirection {

		private final List<Change> changes = new ArrayList<>();
		private final EDocumentAttachments content;
		private final List<Addition> added;
		private final Runnable work;
		private boolean applied;

		private Redirection(EDocumentLinks links, Collection<? extends EObject> changed, boolean add) {
			this.content = add ? links.content(true) : null;
			LinkCopier copier = links.new LinkCopier();
			copier.live = this;
			this.added = links.copyDocuments(copier, add);
			this.work = () -> links.change(changed, copier, this);
		}

		/** Makes the change, once. */
		public void apply() {
			if (!applied) {
				applied = true;
				work.run();
				changes.forEach(change -> change.after = change.value());
			}
		}

		/** One feature's value before and after. */
		private static final class Change {
			final EObject element;
			final EReference reference;
			final Object before;
			Object after;

			Change(EObject element, EReference reference) {
				this.element = element;
				this.reference = reference;
				this.before = value();
			}

			Object value() {
				Object value = element.eGet(reference, false);
				return reference.isMany() ? List.copyOf(((InternalEList<?>) value).basicList()) : value;
			}

			void set(Object value) {
				if (value == null || value instanceof List<?> list && list.isEmpty()) {
					element.eUnset(reference);
				} else {
					element.eSet(reference, value);
				}
			}
		}

		private void remember(EObject element, EReference reference) {
			if (changes.stream().noneMatch(each -> each.element == element && each.reference == reference)) {
				changes.add(new Change(element, reference));
			}
		}

		/** @return the documents to store with the change, all or none */
		public List<Addition> getAdded() {
			return added;
		}

		/** @return the attachment content of {@link #getAdded()}, or {@code null} if there is none to be had */
		public EDocumentAttachments getContent() {
			return content;
		}

		/** Takes the change back. */
		public void undo() {
			changes.forEach(change -> change.set(change.before));
		}

		/** @return a command for the undo history, which makes the change unless {@link #apply} did */
		public Command toCommand() {
			return new AbstractCommand("Change links") {
				@Override
				protected boolean prepare() {
					return true;
				}

				@Override
				public void execute() {
					apply();
				}

				@Override
				public void undo() {
					Redirection.this.undo();
				}

				@Override
				public void redo() {
					changes.forEach(change -> change.set(change.after));
				}

				@Override
				public Collection<?> getAffectedObjects() {
					return changes.stream().map(change -> change.element).toList();
				}
			};
		}
	}

	// --- Finding links ---

	private static Iterator<EObject> contents(EObject root) {
		return EcoreUtil.getAllContents(Collections.singleton(root), true);
	}

	/** @return the references of {@code element} that are stored and can lead to another document */
	private static List<EReference> links(EObject element) {
		return element.eClass().getEAllReferences().stream()
				.filter(reference -> !reference.isContainment() && !reference.isContainer() && reference.isChangeable()
						&& (!reference.isTransient() && !reference.isDerived()
								|| ExtendedMetaData.INSTANCE.getGroup(reference) != null))
				.toList();
	}

	@SuppressWarnings("unchecked")
	private static List<EObject> valuesOf(EObject element, EReference reference, boolean resolve) {
		if (!element.eIsSet(reference)) {
			return List.of();
		}
		Object value = element.eGet(reference, resolve);
		if (reference.isMany()) {
			return resolve ? new ArrayList<>((List<EObject>) value)
					: new ArrayList<>(((InternalEList<EObject>) value).basicList());
		}
		return value == null ? List.of() : List.of((EObject) value);
	}

	/** @param linked where to note the documents that are linked to */
	private void scan(Iterator<? extends EObject> elements, boolean onlyNew, Set<Linked> linked) {
		while (elements.hasNext()) {
			EObject element = elements.next();
			for (EReference reference : links(element)) {
				for (EObject target : valuesOf(element, reference, true)) {
					if (!targets.containsKey(target) && !(onlyNew && project.isStored(element, reference, target))) {
						EObject found = resolve(target);
						targets.put(target, found);
						moved |= found != target && !outside.contains(target);
					}
					if (owners.get(target) != null) {
						linked.add(owners.get(target));
					}
				}
			}
		}
	}

	/** @param first the documents that the document being stored links to itself */
	private void scanLinked(Set<Linked> first) {
		while (!toScan.isEmpty()) {
			Linked document = toScan.remove();
			scan(contents(document.root), false, document.linked);
		}
		// A document that only one that can't be added links to isn't needed.
		Set<Linked> needed = new HashSet<>();
		Deque<Linked> next = new ArrayDeque<>(first);
		while (!next.isEmpty()) {
			Linked document = next.remove();
			if (needed.add(document) && document.problem == null) {
				next.addAll(document.linked);
			}
		}
		documents.values().retainAll(needed);
	}

	/** @return the element a link to {@code target} stands for, or {@code null} if it can't be told */
	private EObject resolve(EObject target) {
		if (EcoreUtil.isAncestor(root, target)) {
			return target;
		}
		EObject element = target;
		if (target.eIsProxy()) {
			URI link = ((InternalEObject) target).eProxyURI();
			EObject inside = project.find(link);
			if (inside != null) {
				return inside;
			}
			if (isInstalled(link.trimFragment(), null)) {
				return target;
			}
			element = EcoreUtil.resolve(target, loader);
			if (element.eIsProxy()) {
				outside.add(target);
				owners.put(target, documents.computeIfAbsent(link.trimFragment(),
						uri -> new Linked(uri, null, null, whyUnreadable(uri))));
				return null;
			}
		}
		EObject inside = project.find(element);
		if (inside != null) {
			return inside;
		}
		EDocumentEngine.Location location = locate(element);
		EObject top = location != null ? location.root() : EcoreUtil.getRootContainer(element);
		Resource resource = top.eResource();
		if (resource == null || resource.getURI() == null || isInstalled(resource.getURI(), top)) {
			return target; // not a document: whatever the engine makes of it
		}
		outside.add(target);
		URI uri = location != null ? location.document() : documentOf(resource.getURI());
		if (origins.contains(uri)) {
			// A linked document's link back, to its own copy of the document.
			EObject own = counterpart(element, root, unsaved);
			if (own == null) {
				originProblem = "Some links back to it can't be kept, because it has unsaved changes. Save it first.";
			}
			return own;
		}
		Linked document = documents.get(uri);
		if (document == null) {
			document = location != null ? new Linked(uri, engines.getOpen(uri).orElse(null), top, null)
					: linked(resource, top);
			documents.put(document.uri, document);
			if (document.problem == null) {
				toScan.add(document);
			}
		}
		owners.put(target, document);
		if (document.problem != null) {
			return null;
		}
		EObject own = counterpart(element, document.root, document.open != null && document.open.isSaveNeeded());
		if (own == null) {
			document.problem = "The element that is linked to can't be found in it, because it has unsaved changes. "
					+ "Save it first.";
		}
		return own;
	}

	/** @return where {@code element} is stored, if its resource doesn't tell; otherwise null */
	private EDocumentEngine.Location locate(EObject element) {
		Resource resource = element.eResource();
		return resource == null || resource.getURI() == null || resource.getURI().scheme() == null ? null
				: engines.findEngine(resource.getURI().scheme()).map(engine -> engine.locate(element)).orElse(null);
	}

	/** @return the address of the document that the resource at {@code uri} is, or is a part of */
	private URI documentOf(URI uri) {
		return uri.scheme() == null ? uri
				: engines.findEngine(uri.scheme()).map(engine -> engine.getDocumentUri(uri)).orElse(uri);
	}

	private Linked linked(Resource resource, EObject top) {
		URI uri = documentOf(resource.getURI());
		Optional<EDocument> open = engines.getOpen(uri);
		if (open.isEmpty() && resource.getResourceSet() != null) {
			open = engines.getOpen(resource.getResourceSet().getURIConverter().normalize(uri));
		}
		if (open.isPresent()) {
			return new Linked(uri, open.get(), open.get().getRoot(), null);
		}
		if (!uri.equals(resource.getURI())) {
			return new Linked(uri, null, top, "It is stored in several files. Open it first.");
		}
		return new Linked(uri, null, top,
				resource.getContents().size() == 1 ? null : "It has more than one root element.");
	}

	/**
	 * @param element an element of a stored document
	 * @param within  the root of the same document in another place, such as an editor
	 * @param changed whether that has unsaved changes, so that a position may name another element there
	 * @return the same element there, or {@code null} if it can't be told for certain
	 */
	private EObject counterpart(EObject element, EObject within, boolean changed) {
		if (EcoreUtil.isAncestor(within, element)) {
			return element;
		}
		Resource from = element.eResource();
		Resource to = within.eResource();
		if (from == null || to == null) {
			return null;
		}
		String fragment = from.getURIFragment(element);
		EObject found;
		try {
			if (from.getURI() != null && !from.getURI().equals(to.getURI()) && to.getResourceSet() != null
					&& !documentOf(from.getURI()).equals(from.getURI())) {
				// A part of it, whose elements know their container only once that has loaded them.
				for (Iterator<EObject> all = contents(within); all.hasNext();) {
					all.next();
				}
				to = to.getResourceSet().getResource(from.getURI(), true);
			}
			found = to.getEObject(fragment);
		} catch (RuntimeException e) {
			return null;
		}
		if (found == null || found.eClass() != element.eClass() || !EcoreUtil.isAncestor(within, found)) {
			return null;
		}
		return changed && fragment.startsWith("/") && !sameAttributes(element, found) ? null : found;
	}

	private static boolean sameAttributes(EObject one, EObject other) {
		for (EAttribute attribute : one.eClass().getEAllAttributes()) {
			if (!attribute.isDerived() && !attribute.isTransient()
					&& !Objects.equals(one.eGet(attribute), other.eGet(attribute))) {
				return false;
			}
		}
		return true;
	}

	/** @return whether this is a metamodel or other content of the installed application, which every user has */
	private boolean isInstalled(URI uri, EObject top) {
		ResourceSet resourceSet = root.eResource() == null ? null : root.eResource().getResourceSet();
		URIConverter converter = resourceSet == null ? URIConverter.INSTANCE : resourceSet.getURIConverter();
		return uri.isPlatformPlugin() || converter.normalize(uri).isPlatformPlugin()
				|| EPackage.Registry.INSTANCE.containsKey(uri.toString())
				|| top instanceof EPackage metamodel && EPackage.Registry.INSTANCE.containsKey(metamodel.getNsURI());
	}

	private static String whyUnreadable(URI uri) {
		try {
			new ResourceSetImpl().getResource(uri, true);
			return "The element that is linked to is no longer in it.";
		} catch (RuntimeException e) {
			for (Throwable cause = e; cause != null; cause = cause.getCause()) {
				if (cause.getClass().getSimpleName().equals("PackageNotFoundException")) { // EMF's, in a bundle not needed here
					return "Its content type isn't installed.";
				}
				if (cause instanceof java.io.FileNotFoundException
						|| cause instanceof java.nio.file.NoSuchFileException) {
					return "It was not found.";
				}
			}
			return "It can't be read.";
		}
	}

	// --- Asking ---

	/** @return whether to add the documents, rather than leave the links to them out */
	private boolean ask(EDocumentDiagnostic.Builder question) throws EDocumentException {
		if (documents.isEmpty()) {
			return false;
		}
		placeCopies();
		List<LinkedDocument> list = new ArrayList<>();
		documents.values().forEach(each -> list.add(new LinkedDocument(each.uri, each.target, each.problem)));
		if (originProblem != null) {
			list.add(new LinkedDocument(origins.iterator().next(), null, originProblem));
		}
		EDocumentDiagnostic warning = question.value("count", documents.size()).value("target", project.getName())
				.build();
		if (!(options.get(EDocumentLinkHandler.OPTION_LINK_HANDLER) instanceof EDocumentLinkHandler handler)) {
			EDocumentWarningHandler.confirm(options, warning);
			return false;
		}
		Decision decision = handler.handle(warning, List.copyOf(list));
		if (decision == Decision.LEAVE_OUT) {
			return false;
		}
		if (decision != Decision.ADD || list.stream().noneMatch(LinkedDocument::canBeAdded)) {
			throw new EDocumentException(warning);
		}
		return true;
	}

	// --- Where copies go ---

	/** Gives each document an address, in the same place relative to the first one as it has now. */
	private void placeCopies() {
		List<String> path = project.getPath();
		if (path == null) {
			return;
		}
		List<String> folder = path.subList(0, path.size() - 1);
		Set<URI> taken = new HashSet<>();
		taken.add(project.getAddress(path));
		for (Linked document : documents.values()) {
			if (document.problem != null) {
				continue;
			}
			String name = URI.decode(document.uri.lastSegment());
			String extension = "";
			if (document.uri.isFile() || document.uri.isPlatform()) {
				String found = document.uri.fileExtension();
				extension = found == null || found.isEmpty() ? "" : "." + URI.decode(found);
				name = name.substring(0, name.length() - extension.length());
				if (!path.get(path.size() - 1).endsWith(extension)) {
					extension = ""; // the first document's name has none either
				}
			}
			document.target = free(relativeFolder(document.uri, folder), name, extension, taken);
			if (document.target == null) {
				document.target = free(folder, name, extension, taken);
			}
			if (document.target == null) {
				document.problem = "Its name can't be used in " + project.getName() + ".";
			} else {
				taken.add(document.target);
			}
		}
	}

	private URI free(List<String> folder, String name, String extension, Set<URI> taken) {
		for (int number = 1;; number++) {
			List<String> path = new ArrayList<>(folder);
			path.add(number == 1 ? name + extension : name + " (" + number + ")" + extension);
			URI address = project.getAddress(path);
			if (address == null || !taken.contains(address) && !project.exists(address)) {
				return address;
			}
		}
	}

	/** @return where a document goes to stay in the same place relative to the first; its folder if there is none */
	private List<String> relativeFolder(URI uri, List<String> folder) {
		for (URI origin : origins) {
			if (!origin.isHierarchical() || !uri.isHierarchical() || !Objects.equals(origin.scheme(), uri.scheme())
					|| !Objects.equals(origin.authority(), uri.authority())
					|| !Objects.equals(origin.device(), uri.device())) {
				continue;
			}
			List<String> here = origin.segmentsList().subList(0, origin.segmentCount() - 1);
			List<String> there = uri.segmentsList().subList(0, uri.segmentCount() - 1);
			int common = 0;
			while (common < here.size() && common < there.size() && here.get(common).equals(there.get(common))) {
				common++;
			}
			int up = here.size() - common;
			if (up <= folder.size()) {
				List<String> path = new ArrayList<>(folder.subList(0, folder.size() - up));
				there.subList(common, there.size()).forEach(segment -> path.add(URI.decode(segment)));
				return path;
			}
		}
		return folder;
	}

	// --- Copying ---

	private List<Addition> copyDocuments(LinkCopier copier, boolean add) {
		List<Addition> added = new ArrayList<>();
		if (add) {
			for (Linked document : documents.values()) {
				if (document.target != null) {
					added.add(new Addition(document.target, copier.copy(document.root)));
				}
			}
		}
		return added;
	}

	/** Copies documents together, so that links between them lead to the copies. */
	private final class LinkCopier extends EcoreUtil.Copier {

		private static final long serialVersionUID = 1L;

		/** When the first document isn't copied: where to note the links that change. */
		private transient Redirection live;

		@Override
		public EObject get(Object key) {
			EObject copy = super.get(key);
			if (copy != null || !(key instanceof EObject target)) {
				return copy;
			}
			EObject element = targets.get(target);
			if (element == null) {
				return live != null && !outside.contains(target) && EcoreUtil.isAncestor(root, target) ? own(target)
						: null;
			}
			copy = super.get(element);
			if (copy != null) {
				return copy;
			}
			if (live != null && EcoreUtil.isAncestor(root, element)) {
				return own(element);
			}
			return element != target && !outside.contains(target) ? element : null;
		}

		/** The open document's own element, whose two-way references a copy's links are about to change. */
		private EObject own(EObject element) {
			links(element).stream().filter(reference -> reference.getEOpposite() != null)
					.forEach(reference -> live.remember(element, reference));
			return element;
		}

		/** Links the copies, and takes out the links that still lead outside. */
		void finish() {
			copyReferences();
			for (EObject copy : List.copyOf(values())) {
				for (EReference reference : links(copy)) {
					List<EObject> values = valuesOf(copy, reference, false);
					for (int i = values.size() - 1; i >= 0; i--) {
						if (outside.contains(values.get(i))) {
							replaceValue(copy, reference, i, null);
						}
					}
				}
			}
		}
	}

	/** Points the links of {@code changed} that lead outside at the copies, or takes them out. */
	private void change(Collection<? extends EObject> changed, LinkCopier copier, Redirection redirection) {
		for (EObject element : changed) {
			for (EReference reference : links(element)) {
				if (valuesOf(element, reference, false).stream().anyMatch(outside::contains)) {
					redirection.remember(element, reference);
				}
			}
		}
		copier.finish();
		for (Redirection.Change change : List.copyOf(redirection.changes)) {
			redirect(change.element, change.reference, copier);
		}
	}

	private void redirect(EObject element, EReference reference, LinkCopier copier) {
		List<EObject> values = valuesOf(element, reference, false);
		for (int i = values.size() - 1; i >= 0; i--) {
			EObject value = values.get(i);
			if (outside.contains(value)) {
				replaceValue(element, reference, i, copier.get(value));
			}
		}
	}

	/** Replaces the {@code index}th value of a reference; {@code null} takes it out. */
	private static void replaceValue(EObject element, EReference reference, int index, EObject target) {
		if (!reference.isMany()) {
			element.eSet(reference, target);
			return;
		}
		@SuppressWarnings("unchecked")
		InternalEList<EObject> values = (InternalEList<EObject>) element.eGet(reference, false);
		int there = target == null ? -1 : values.basicIndexOf(target);
		if (target == null) {
			values.remove(index);
		} else if (there >= 0) {
			// The other end of a two-way reference was linked first, which added it here.
			values.remove(index);
			values.move(Math.min(index, values.size() - 1), there > index ? there - 1 : there);
		} else {
			values.set(index, target);
		}
	}

	// --- Attachments ---

	private EDocumentAttachments content(boolean added) {
		List<EDocumentAttachments> sources = new ArrayList<>();
		if (source != null) {
			sources.add(source);
		}
		if (added) {
			for (Linked document : documents.values()) {
				if (document.target == null) {
					continue;
				}
				EDocumentAttachments content = document.open != null ? document.open.getAttachments()
						: engines.findEngine(document.uri.scheme())
								.map(engine -> engine.getStoredAttachments(document.uri)).orElse(null);
				if (content != null) {
					sources.add(content);
				}
			}
		}
		return sources.isEmpty() ? null : sources.size() == 1 ? sources.get(0) : new Combined(sources);
	}

	/** The content of several documents. */
	private static final class Combined extends EDocumentAttachments {

		private final List<EDocumentAttachments> sources;

		Combined(List<EDocumentAttachments> sources) {
			this.sources = sources;
		}

		@Override
		public EDocumentAttachment create(InputStream content, String mediaType, String name) {
			throw new UnsupportedOperationException("This only reads content");
		}

		@Override
		public InputStream read(EDocumentAttachment value) throws EDocumentException {
			for (EDocumentAttachments source : sources) {
				if (source.contains(value)) {
					return source.read(value);
				}
			}
			return sources.get(0).read(value); // reports what is missing
		}

		@Override
		public boolean contains(EDocumentAttachment value) {
			return sources.stream().anyMatch(source -> source.contains(value));
		}
	}
}
