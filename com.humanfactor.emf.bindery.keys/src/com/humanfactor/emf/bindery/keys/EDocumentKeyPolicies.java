/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.keys;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.eclipse.emf.ecore.EAnnotation;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;

import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Comparison;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.EmptyKeys;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.OnDuplicate;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Scope;
import com.humanfactor.emf.bindery.keys.EDocumentKeyProblem.Source;

/**
 * The key policy of each reference (06-keys.md, The key policy). Four sources are read, and each overrides the ones
 * before it, setting by setting: the reference's {@code eKeys}, the annotation on it, the project's settings, and the
 * application's code. Code can only make a policy stricter, because nobody else sees it.
 * <p>
 * A source with a mistake in what it says about a reference is ignored for that reference, and
 * {@link #getProblems} says why.
 * <p>
 * Policies are remembered, so when a metamodel or a project's settings change, make a new one. Not for use by several
 * threads at once.
 */
public final class EDocumentKeyPolicies {

	/** The source of the annotation on a reference, whose details {@link EDocumentKeySettings#parse} reads. */
	public static final String ANNOTATION = "http://humanfactor.com/emf/conflict";

	/**
	 * Open and New option: what the application's code says about a reference's key, a {@link Function} from
	 * {@link EReference} to {@link EDocumentKeySettings}, or null for one it says nothing about. It can only make a
	 * policy stricter. Engines that don't check keys ignore it.
	 */
	public static final String OPTION_KEY_SETTINGS = "com.humanfactor.emf.bindery.keys.keySettings";

	/** The settings {@link #OPTION_KEY_SETTINGS} gives in these options, or null. */
	@SuppressWarnings("unchecked")
	public static Function<? super EReference, EDocumentKeySettings> codeFrom(Map<String, ?> options) {
		return options != null && options.get(OPTION_KEY_SETTINGS) instanceof Function<?, ?> code
				? (Function<? super EReference, EDocumentKeySettings>) code
				: null;
	}

	private record Resolved(EDocumentKeyPolicy policy, List<EDocumentKeyProblem> problems) {
	}

	private final Function<? super EReference, EDocumentKeySettings> project;
	private final Function<? super EReference, EDocumentKeySettings> code;
	private final Map<EReference, Resolved> resolved = new IdentityHashMap<>();

	/** The policies the metamodel and its annotations give. */
	public EDocumentKeyPolicies() {
		this(null, null);
	}

	/**
	 * @param project what the project's settings say about a reference, or null. The function may answer null for a
	 *                reference they don't mention, and may throw what {@link EDocumentKeySettings#parse} throws.
	 * @param code    what the application's code says about a reference, the same way, or null
	 */
	public EDocumentKeyPolicies(Function<? super EReference, EDocumentKeySettings> project,
			Function<? super EReference, EDocumentKeySettings> code) {
		this.project = project;
		this.code = code;
	}

	/** The reference's key policy, or empty if it has no keys. */
	public Optional<EDocumentKeyPolicy> getPolicy(EReference reference) {
		return Optional.ofNullable(resolve(reference).policy());
	}

	/** The mistakes in what is said about the references of these packages and their subpackages. */
	public List<EDocumentKeyProblem> getProblems(Collection<? extends EPackage> packages) {
		List<EDocumentKeyProblem> problems = new ArrayList<>();
		for (EPackage each : packages) {
			for (EClassifier classifier : each.getEClassifiers()) {
				if (classifier instanceof EClass type) {
					type.getEReferences().forEach(reference -> problems.addAll(resolve(reference).problems()));
				}
			}
			problems.addAll(getProblems(each.getESubpackages()));
		}
		return problems;
	}

	private Resolved resolve(EReference reference) {
		Resolved known = resolved.get(reference);
		if (known == null) {
			known = new Resolution(reference).run();
			resolved.put(reference, known);
		}
		return known;
	}

	/** Works out one reference's policy. */
	private final class Resolution {

		private final EReference reference;
		private final List<EDocumentKeyProblem> problems = new ArrayList<>();
		private List<EAttribute> keys = List.of();
		private Scope scope = Scope.OWNER;
		private Comparison comparison = Comparison.EXACT;
		private EmptyKeys emptyKeys = EmptyKeys.IGNORE;
		private OnDuplicate onDuplicate = OnDuplicate.WARN;

		Resolution(EReference reference) {
			this.reference = reference;
		}

		Resolved run() {
			read(Source.METAMODEL, () -> keys = attributes(reference.getEKeys()));
			read(Source.ANNOTATION, () -> override(annotation()));
			read(Source.PROJECT, () -> override(project == null ? null : project.apply(reference)));
			read(Source.CODE, () -> tighten(code == null ? null : code.apply(reference)));
			return new Resolved(keys.isEmpty() ? null
					: new EDocumentKeyPolicy(reference, keys, scope, comparison, emptyKeys, onDuplicate),
					List.copyOf(problems));
		}

		private void read(Source source, Runnable reading) {
			try {
				reading.run();
			} catch (IllegalArgumentException e) {
				problems.add(new EDocumentKeyProblem(reference, source, name() + ": " + e.getMessage()));
			}
		}

		private EDocumentKeySettings annotation() {
			EAnnotation annotation = reference.getEAnnotation(ANNOTATION);
			return annotation == null ? null : EDocumentKeySettings.parse(annotation.getDetails().map());
		}

		private void override(EDocumentKeySettings settings) {
			if (settings == null || settings.isEmpty()) {
				return;
			}
			List<EAttribute> named = named(settings); // before anything is taken: a mistake here takes nothing
			keys = named == null ? keys : named;
			scope = settings.scope() == null ? scope : settings.scope();
			comparison = settings.comparison() == null ? comparison : settings.comparison();
			emptyKeys = settings.emptyKeys() == null ? emptyKeys : settings.emptyKeys();
			onDuplicate = settings.onDuplicate() == null ? onDuplicate : settings.onDuplicate();
		}

		private void tighten(EDocumentKeySettings settings) {
			if (settings == null || settings.isEmpty()) {
				return;
			}
			List<EAttribute> named = named(settings);
			if (named != null && !keys.isEmpty() && !named.equals(keys)) {
				throw new IllegalArgumentException("code can't replace the keys that the model or the project gives");
			}
			keys = named == null ? keys : named;
			scope = stricter(scope, settings.scope());
			comparison = stricter(comparison, settings.comparison());
			emptyKeys = stricter(emptyKeys, settings.emptyKeys());
			onDuplicate = stricter(onDuplicate, settings.onDuplicate());
		}

		private <E extends Enum<E>> E stricter(E now, E asked) {
			return asked == null || asked.compareTo(now) < 0 ? now : asked;
		}

		private List<EAttribute> named(EDocumentKeySettings settings) {
			checkMany();
			if (settings.keys() == null) {
				return null;
			}
			EClass target = reference.getEReferenceType();
			List<EAttribute> attributes = new ArrayList<>();
			for (String key : settings.keys()) {
				if (!(target.getEStructuralFeature(key) instanceof EAttribute attribute)) {
					throw new IllegalArgumentException(target.getName() + " has no attribute \"" + key + "\"");
				}
				attributes.add(attribute);
			}
			return attributes(attributes);
		}

		private List<EAttribute> attributes(List<EAttribute> attributes) {
			if (attributes.isEmpty()) {
				return List.of();
			}
			checkMany();
			EClass target = reference.getEReferenceType();
			for (EAttribute attribute : attributes) {
				if (!target.getEAllAttributes().contains(attribute)) {
					throw new IllegalArgumentException(target.getName() + " has no attribute \""
							+ attribute.getName() + "\"");
				}
				if (attribute.isMany()) {
					throw new IllegalArgumentException("\"" + attribute.getName()
							+ "\" can't be a key, because it has many values");
				}
			}
			return List.copyOf(attributes);
		}

		private void checkMany() {
			if (!reference.isMany()) {
				throw new IllegalArgumentException("only a reference with many values has keys");
			}
		}

		private String name() {
			EClass owner = reference.getEContainingClass();
			return (owner == null ? "" : owner.getName() + ".") + reference.getName();
		}
	}
}
