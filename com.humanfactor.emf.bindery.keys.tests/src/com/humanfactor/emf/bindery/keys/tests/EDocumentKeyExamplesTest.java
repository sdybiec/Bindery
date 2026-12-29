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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.ecore.EAnnotation;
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
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.humanfactor.emf.bindery.keys.EDocumentDuplicateKey;
import com.humanfactor.emf.bindery.keys.EDocumentKeyCheck;
import com.humanfactor.emf.bindery.keys.EDocumentKeyDifference;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicies;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy;
import com.humanfactor.emf.bindery.keys.EDocumentKeyPolicy.Comparison;
import com.humanfactor.emf.bindery.keys.EDocumentKeyProblem;
import com.humanfactor.emf.bindery.keys.EDocumentKeySettings;

/** Runs the examples in docs/spec/keys.json, which the browser's web/test/keys.test.ts runs too. */
class EDocumentKeyExamplesTest {

	@TestFactory
	Stream<DynamicTest> examples() throws IOException {
		Path json = Path.of(System.getProperty("bindery.spec.dir", "../docs/spec"), "keys.json");
		JsonObject spec = JsonParser.parseString(Files.readString(json)).getAsJsonObject();
		return spec.getAsJsonArray("cases").asList().stream().map(JsonElement::getAsJsonObject)
				.map(each -> dynamicTest(each.get("name").getAsString(),
						() -> new Company(spec.getAsJsonObject("model"), each).run(each)));
	}

	/** The model of the examples, made anew for each, with what the example says about its keys. */
	private static final class Company {

		private final EPackage pack = EcoreFactory.eINSTANCE.createEPackage();
		/** Made so once the document is read, which sets them. */
		private final List<EStructuralFeature> unchangeable = new ArrayList<>();
		private final Map<EObject, String> ids = new HashMap<>();
		private final Map<String, EObject> objects = new HashMap<>();

		Company(JsonObject model, JsonObject example) {
			pack.setName("company");
			pack.setNsPrefix("company");
			pack.setNsURI("http://bindery.test/company");
			model.keySet().forEach(name -> {
				EClass type = EcoreFactory.eINSTANCE.createEClass();
				type.setName(name);
				pack.getEClassifiers().add(type);
			});
			model.asMap().forEach((name, features) -> features.getAsJsonArray()
					.forEach(each -> type(name).getEStructuralFeatures().add(feature(each.getAsJsonObject()))));
			model.asMap().forEach((name, features) -> features.getAsJsonArray().forEach(each -> {
				JsonObject given = each.getAsJsonObject();
				if (given.has("opposite")) {
					reference(name + "." + text(given, "name"))
							.setEOpposite(reference(text(given, "type") + "." + text(given, "opposite")));
				}
			}));
			section(example, "eKeys").forEach((path, keys) -> {
				EReference reference = reference(path);
				keys.getAsJsonArray().forEach(key -> reference.getEKeys()
						.add((EAttribute) reference.getEReferenceType().getEStructuralFeature(key.getAsString())));
			});
			section(example, "annotations").forEach((path, details) -> {
				EAnnotation annotation = EcoreFactory.eINSTANCE.createEAnnotation();
				annotation.setSource(EDocumentKeyPolicies.ANNOTATION);
				annotation.getDetails().putAll(texts(details));
				reference(path).getEAnnotations().add(annotation);
			});
		}

		void run(JsonObject example) {
			EDocumentKeyPolicies policies = new EDocumentKeyPolicies(settings(example, "project"),
					settings(example, "code"));
			section(example, "policies").forEach((path, expected) -> assertEquals(expected,
					policies.getPolicy(reference(path)).<JsonElement>map(Company::write).orElse(JsonNull.INSTANCE)));
			if (example.has("problems")) {
				JsonArray problems = new JsonArray();
				policies.getProblems(List.of(pack)).forEach(problem -> problems.add(write(problem)));
				assertEquals(example.get("problems"), problems);
			}
			if (!example.has("roots")) {
				return;
			}
			List<EObject> roots = read(example.getAsJsonArray("roots"));
			List<EDocumentDuplicateKey> duplicates = new EDocumentKeyCheck(policies).check(roots);
			if (example.has("duplicates")) {
				JsonArray written = new JsonArray();
				duplicates.forEach(duplicate -> written.add(write(duplicate)));
				assertEquals(example.get("duplicates"), written);
			}
			if (example.has("keep")) {
				assertEquals(1, duplicates.size());
				JsonObject keep = example.getAsJsonObject("keep");
				EObject kept = objects.get(text(keep, "kept"));
				List<EObject> dropped = keep.getAsJsonArray("dropped").asList().stream()
						.map(id -> objects.get(id.getAsString())).toList();
				if (keep.has("refused")) {
					assertThrows(IllegalArgumentException.class, () -> duplicates.get(0).keep(kept, dropped, roots));
				} else {
					duplicates.get(0).keep(kept, dropped, roots);
				}
				assertEquals(keep.has("refused") ? example.get("roots") : keep.get("roots"), write(roots));
			}
			if (example.has("combine")) {
				assertEquals(1, duplicates.size());
				combine(duplicates.get(0), example.getAsJsonObject("combine"), roots, example.get("roots"));
				if (!example.getAsJsonObject("combine").has("refused")) {
					JsonArray left = new JsonArray();
					new EDocumentKeyCheck(policies).check(roots).forEach(duplicate -> left.add(write(duplicate)));
					assertEquals(example.getAsJsonObject("combine").get("duplicates"), left);
				}
			}
		}

		private void combine(EDocumentDuplicateKey duplicate, JsonObject combine, List<EObject> roots, JsonElement before) {
			EObject kept = objects.get(text(combine, "kept"));
			List<EObject> dropped = combine.getAsJsonArray("dropped").asList().stream()
					.map(id -> objects.get(id.getAsString())).toList();
			Map<String, JsonElement> take = section(combine, "take");
			if (combine.has("refused")) {
				assertThrows(IllegalArgumentException.class, () -> duplicate.combine(kept, dropped, each -> null, roots));
				assertEquals(before, write(roots));
				return;
			}
			JsonArray differences = new JsonArray();
			for (EDocumentKeyDifference difference : duplicate.getDifferences(kept, dropped)) {
				JsonObject written = new JsonObject();
				written.addProperty("feature", difference.feature().getName());
				written.add("elements", names(difference.elements()));
				if (difference.readOnly()) {
					written.addProperty("readOnly", true);
				}
				differences.add(written);
			}
			assertEquals(combine.get("differences"), differences);
			assertEquals(before, write(roots), "looking for differences changes nothing");
			duplicate.combine(kept, dropped,
					difference -> objects.get(take.get(difference.feature().getName()).getAsString()), roots);
			assertEquals(combine.get("roots"), write(roots));
		}

		// ---- the model --------------------------------------------------------------------------------------------

		private EStructuralFeature feature(JsonObject given) {
			EClassifier type = pack.getEClassifier(text(given, "type"));
			EStructuralFeature feature;
			if (type == null) {
				type = EcorePackage.eINSTANCE.getEClassifier(text(given, "type"));
				feature = EcoreFactory.eINSTANCE.createEAttribute();
			} else {
				EReference reference = EcoreFactory.eINSTANCE.createEReference();
				reference.setContainment(given.has("containment"));
				feature = reference;
			}
			feature.setName(text(given, "name"));
			feature.setEType(type);
			feature.setUpperBound(given.has("many") ? -1 : 1);
			feature.setUnsettable(given.has("unsettable"));
			feature.setDerived(given.has("derived"));
			if (given.has("default")) {
				feature.setDefaultValueLiteral(text(given, "default"));
			}
			if (given.has("unchangeable")) {
				unchangeable.add(feature);
			}
			return feature;
		}

		private EClass type(String name) {
			return (EClass) pack.getEClassifier(name);
		}

		private EReference reference(String path) {
			int dot = path.indexOf('.');
			return (EReference) type(path.substring(0, dot)).getEStructuralFeature(path.substring(dot + 1));
		}

		private static String path(EReference reference) {
			return reference.getEContainingClass().getName() + "." + reference.getName();
		}

		private static Function<EReference, EDocumentKeySettings> settings(JsonObject example, String source) {
			Map<String, JsonElement> given = section(example, source);
			return reference -> given.containsKey(path(reference))
					? EDocumentKeySettings.parse(texts(given.get(path(reference))))
					: null;
		}

		// ---- objects ----------------------------------------------------------------------------------------------

		private List<EObject> read(JsonArray trees) {
			List<Runnable> refers = new ArrayList<>();
			List<EObject> roots = trees.asList().stream().map(tree -> read(tree.getAsJsonObject(), refers)).toList();
			refers.forEach(Runnable::run);
			unchangeable.forEach(feature -> feature.setChangeable(false));
			return roots;
		}

		private EObject read(JsonObject tree, List<Runnable> refers) {
			EObject object = EcoreUtil.create(type(text(tree, "class")));
			ids.put(object, text(tree, "id"));
			objects.put(text(tree, "id"), object);
			for (EStructuralFeature feature : object.eClass().getEAllStructuralFeatures()) {
				JsonElement given = tree.get(feature.getName());
				if (given == null) {
					continue;
				}
				if (feature instanceof EAttribute attribute && feature.isMany()) {
					List<Object> values = given.getAsJsonArray().asList().stream()
							.map(value -> EcoreUtil.createFromString(attribute.getEAttributeType(), value.getAsString()))
							.toList();
					object.eSet(feature, values);
				} else if (feature instanceof EAttribute attribute) {
					object.eSet(feature, EcoreUtil.createFromString(attribute.getEAttributeType(), given.getAsString()));
				} else if (((EReference) feature).isContainment() && !feature.isMany()) {
					object.eSet(feature, read(given.getAsJsonObject(), refers));
				} else if (((EReference) feature).isContainment()) {
					given.getAsJsonArray()
							.forEach(child -> list(object, feature).add(read(child.getAsJsonObject(), refers)));
				} else if (feature.isMany()) {
					refers.add(() -> given.getAsJsonArray()
							.forEach(id -> list(object, feature).add(objects.get(id.getAsString()))));
				} else {
					refers.add(() -> object.eSet(feature, objects.get(given.getAsString())));
				}
			}
			return object;
		}

		private JsonArray write(Collection<EObject> roots) {
			JsonArray trees = new JsonArray();
			for (EObject object : roots) {
				JsonObject tree = new JsonObject();
				tree.addProperty("id", ids.get(object));
				tree.addProperty("class", object.eClass().getName());
				for (EStructuralFeature feature : object.eClass().getEAllStructuralFeatures()) {
					if (object.eIsSet(feature)) {
						tree.add(feature.getName(), write(object, feature));
					}
				}
				trees.add(tree);
			}
			return trees;
		}

		private JsonElement write(EObject object, EStructuralFeature feature) {
			if (feature instanceof EAttribute attribute && feature.isMany()) {
				JsonArray values = new JsonArray();
				((List<?>) object.eGet(feature)).forEach(value -> values.add(write(attribute, value)));
				return values;
			}
			if (feature instanceof EAttribute attribute) {
				return write(attribute, object.eGet(feature));
			}
			if (!feature.isMany() && ((EReference) feature).isContainment()) {
				return write(List.of((EObject) object.eGet(feature))).get(0);
			}
			if (!feature.isMany()) {
				return new JsonPrimitive(ids.get(object.eGet(feature)));
			}
			return ((EReference) feature).isContainment() ? write(list(object, feature)) : names(list(object, feature));
		}

		private JsonArray names(List<EObject> elements) {
			JsonArray names = new JsonArray();
			elements.forEach(element -> names.add(ids.get(element)));
			return names;
		}

		@SuppressWarnings("unchecked")
		private static EList<EObject> list(EObject object, EStructuralFeature feature) {
			return (EList<EObject>) object.eGet(feature);
		}

		// ---- results ----------------------------------------------------------------------------------------------

		private static JsonObject write(EDocumentKeyPolicy policy) {
			JsonObject written = new JsonObject();
			written.addProperty("key", policy.keys().stream().map(EAttribute::getName).collect(Collectors.joining(" ")));
			written.addProperty("key.scope", lower(policy.scope()));
			written.addProperty("key.compare",
					policy.comparison() == Comparison.IGNORE_CASE ? "ignoreCase" : lower(policy.comparison()));
			written.addProperty("key.empty", lower(policy.emptyKeys()));
			written.addProperty("key.onDuplicate", lower(policy.onDuplicate()));
			return written;
		}

		private static JsonObject write(EDocumentKeyProblem problem) {
			JsonObject written = new JsonObject();
			written.addProperty("reference", path(problem.reference()));
			written.addProperty("source", lower(problem.source()));
			written.addProperty("message", problem.message());
			return written;
		}

		private JsonObject write(EDocumentDuplicateKey duplicate) {
			JsonObject written = new JsonObject();
			written.addProperty("reference", path(duplicate.policy().reference()));
			written.addProperty("owner", ids.get(duplicate.owner()));
			JsonArray values = new JsonArray();
			for (int i = 0; i < duplicate.values().size(); i++) {
				values.add(write(duplicate.policy().keys().get(i), duplicate.values().get(i)));
			}
			written.add("values", values);
			written.add("elements", names(duplicate.elements()));
			return written;
		}

		private static JsonElement write(EAttribute attribute, Object value) {
			return value == null ? JsonNull.INSTANCE
					: new JsonPrimitive(EcoreUtil.convertToString(attribute.getEAttributeType(), value));
		}

		private static String lower(Enum<?> value) {
			return value.name().toLowerCase(Locale.ROOT);
		}

		private static Map<String, JsonElement> section(JsonObject example, String name) {
			return example.has(name) ? example.getAsJsonObject(name).asMap() : Map.of();
		}

		private static Map<String, String> texts(JsonElement details) {
			Map<String, String> texts = new HashMap<>();
			details.getAsJsonObject().asMap().forEach((key, value) -> texts.put(key, value.getAsString()));
			return texts;
		}

		private static String text(JsonObject given, String name) {
			return given.get(name).getAsString();
		}
	}
}
