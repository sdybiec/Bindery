/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi.tests;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EFactory;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.EcoreResourceFactoryImpl;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocument.UnsavedChanges;
import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;
import com.humanfactor.emf.bindery.engine.xmi.XmiDocumentEngine;
import com.humanfactor.emf.bindery.engine.xmi.XmiPartitioning;

/**
 * Writes the documents the XMI engine stores, and the metamodels they need, as fixtures for the Sapwood interop
 * check (00-overview.md, Sapwood): a plain document with attachments in the reference form, the same document
 * with its attachments inline, and a partitioned document (FS-01, FS-03, FS-04). {@code tools/sapwood/interop.mjs}
 * then reads each file with Sapwood, checks what it finds, and writes it back for a byte-for-byte comparison.
 * <p>
 * The fixtures go to the folder the system property {@code bindery.interop.dir} names, which the build sets to
 * {@code target/sapwood-interop} at the repository root. {@code manifest.json} there lists the files and the facts
 * each should show.
 */
class SapwoodInteropFixturesTest {

	static final String NS_URI = "http://bindery.test/interop/library/1.0.0";
	static EPackage library;
	static EClass libraryClass;
	static EClass book;
	static EAttribute name;
	static EReference books;
	static EReference favorite;
	static EAttribute title;
	static EAttribute cover;
	static EAttribute files;

	@BeforeAll
	static void registerTestModel() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		library = f.createEPackage();
		library.setName("library");
		library.setNsPrefix("library");
		library.setNsURI(NS_URI);
		libraryClass = f.createEClass();
		libraryClass.setName("Library");
		book = f.createEClass();
		book.setName("Book");
		name = attribute(libraryClass, "name", EcorePackage.Literals.ESTRING);
		books = f.createEReference();
		books.setName("books");
		books.setEType(book);
		books.setContainment(true);
		books.setResolveProxies(true); // a partition boundary, as containmentProxies="true" generates (FS-03)
		books.setUpperBound(-1);
		libraryClass.getEStructuralFeatures().add(books);
		favorite = f.createEReference();
		favorite.setName("favorite");
		favorite.setEType(book);
		libraryClass.getEStructuralFeatures().add(favorite);
		title = attribute(book, "title", EcorePackage.Literals.ESTRING);
		cover = attribute(book, "cover", BinderyTypes.ATTACHMENT);
		files = attribute(book, "files", BinderyTypes.ATTACHMENT);
		files.setUpperBound(-1);
		files.setUnique(false);
		library.getEClassifiers().add(libraryClass);
		library.getEClassifiers().add(book);
		EPackage.Registry.INSTANCE.put(NS_URI, library);
	}

	static EAttribute attribute(EClass owner, String name, org.eclipse.emf.ecore.EClassifier type) {
		EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
		attribute.setName(name);
		attribute.setEType(type);
		owner.getEStructuralFeatures().add(attribute);
		return attribute;
	}

	@Test
	void writesTheFixtures() throws Exception {
		Path out = Path.of(System.getProperty("bindery.interop.dir", "target/sapwood-interop")).toAbsolutePath();
		clear(out);
		Files.createDirectories(out);
		List<String> documents = new ArrayList<>();

		EDocumentEngines engines = new EDocumentEngines();
		XmiDocumentEngine plain = new XmiDocumentEngine(() -> engines, XmiPartitioning::new);
		engines.register(plain, "file");
		documents.add(document(out, "plain", write(plain, out.resolve("plain/Library.library"), null)));
		// Attachments are written inline by Save As... and Save On... (FS-04, Text form).
		Path scratch = Files.createTempDirectory("bindery-interop");
		documents.add(document(out, "inline", write(plain, scratch.resolve("Library.library"),
				out.resolve("inline/Library.library"))));
		clear(scratch);

		XmiPartitioning partitioning = new XmiPartitioning();
		partitioning.register(NS_URI, books);
		EDocumentEngines partitionedEngines = new EDocumentEngines();
		XmiDocumentEngine partitioned = new XmiDocumentEngine(() -> partitionedEngines, () -> partitioning);
		partitionedEngines.register(partitioned, "file");
		documents.add(document(out, "partitioned",
				write(partitioned, out.resolve("partitioned/Library.library"), null)));

		writeMetamodels(out.resolve("metamodels"));
		Files.writeString(out.resolve("manifest.json"), "{\n  \"nsURI\": \"" + NS_URI + "\",\n  \"documents\": [\n"
				+ String.join(",\n", documents) + "\n  ]\n}\n", StandardCharsets.UTF_8);
		assertTrue(Files.isRegularFile(out.resolve("metamodels/library.ecore")));
	}

	/**
	 * New, then two attachments and a Save, then Save As... {@code inlineAt} with the attachments inline if it is
	 * given.
	 *
	 * @return the document's attachment values, as the text forms the file holds
	 */
	private static List<String> write(XmiDocumentEngine engine, Path file, Path inlineAt) throws Exception {
		Files.createDirectories(file.getParent());
		EObject root = EcoreUtil.create(libraryClass);
		root.eSet(name, "Interop");
		for (String each : List.of("Covered", "Plain")) {
			EObject b = EcoreUtil.create(book);
			b.eSet(title, each);
			books(root).add(b);
		}
		root.eSet(favorite, books(root).get(1));
		EDocument document = engine.create(URI.createFileURI(file.toString()), root, Map.of(), null);
		try {
			EDocumentAttachment png = document.getAttachments().create(
					new ByteArrayInputStream("not really a PNG".getBytes(StandardCharsets.UTF_8)), "image/png",
					"cover art.png");
			EDocumentAttachment log = document.getAttachments().create(
					new ByteArrayInputStream("a log".getBytes(StandardCharsets.UTF_8)), null, "build.log");
			EObject first = books(document.getRoot()).get(0);
			execute(document, SetCommand.create(document.getEditingDomain(), first, cover, png));
			execute(document, SetCommand.create(document.getEditingDomain(), first, files, List.of(log, log)));
			document.save(Map.of(), null);
			EFactory factory = BinderyTypes.ATTACHMENT.getEPackage().getEFactoryInstance();
			if (inlineAt == null) {
				return List.of(factory.convertToString(BinderyTypes.ATTACHMENT, png),
						factory.convertToString(BinderyTypes.ATTACHMENT, log));
			}
			if (inlineAt != null) {
				Files.createDirectories(inlineAt.getParent());
				document.saveAs(URI.createFileURI(inlineAt.toString()),
						Map.of(XmiDocumentEngine.OPTION_INLINE_ATTACHMENTS, true), null);
			}
			// The data form (02-engines.md, Attachments, Text form).
			return List.of("data:image/png;name=cover%20art.png;base64," + base64("not really a PNG"),
					"data:application/octet-stream;name=build.log;base64," + base64("a log"));
		} finally {
			document.close(UnsavedChanges.DISCARD, Map.of(), null);
		}
	}

	private static String base64(String text) {
		return java.util.Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

	private static void execute(EDocument document, org.eclipse.emf.common.command.Command command) {
		assertTrue(command.canExecute());
		document.getEditingDomain().getCommandStack().execute(command);
	}

	/** The manifest entry for the document in {@code folder}: its model files and its attachment texts. */
	private static String document(Path out, String folder, List<String> attachments) throws IOException {
		Path base = out.resolve(folder);
		List<String> modelFiles;
		try (Stream<Path> walk = Files.walk(base)) {
			modelFiles = walk.filter(Files::isRegularFile)
					.filter(p -> p.toString().endsWith(".library") || p.toString().endsWith(".xmi"))
					.map(p -> out.relativize(p).toString().replace('\\', '/')).sorted().toList();
		}
		assertFalse(modelFiles.isEmpty(), folder);
		return "    {\"name\": \"" + folder + "\", \"files\": [" + quoted(modelFiles) + "], \"attachments\": ["
				+ quoted(attachments) + "], \"titles\": [\"Covered\", \"Plain\"]}";
	}

	private static String quoted(Collection<String> values) {
		return String.join(", ", values.stream().map(v -> "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
				.toList());
	}

	/**
	 * Copies of the packages the documents use, as {@code .ecore} files that refer to each other by relative
	 * reference: the library, the Bindery types (FS-04), and the partition descriptor (FS-03).
	 */
	private static void writeMetamodels(Path folder) throws Exception {
		Files.createDirectories(folder);
		EPackage descriptor = descriptorPackage();
		EcoreUtil.Copier copier = new EcoreUtil.Copier();
		Collection<EObject> copies = copier.copyAll(List.of(library, BinderyTypes.ATTACHMENT.getEPackage(), descriptor));
		copier.copyReferences();
		ResourceSet set = new ResourceSetImpl();
		set.getResourceFactoryRegistry().getExtensionToFactoryMap().put("ecore", new EcoreResourceFactoryImpl());
		List<String> names = List.of("library.ecore", "types.ecore", "partitioned.ecore");
		List<Resource> resources = new ArrayList<>();
		int i = 0;
		for (EObject copy : copies) {
			Resource resource = set.createResource(URI.createFileURI(folder.resolve(names.get(i++)).toString()));
			resource.getContents().add(copy);
			resources.add(resource);
		}
		for (Resource resource : resources) {
			resource.save(Map.of(Resource.OPTION_LINE_DELIMITER, "\n"));
		}
	}

	/** The partition descriptor's package, which the XMI engine keeps to itself. */
	private static EPackage descriptorPackage() throws Exception {
		Class<?> type = Class.forName("com.humanfactor.emf.bindery.engine.xmi.PartitionDescriptor", true,
				XmiDocumentEngine.class.getClassLoader());
		java.lang.reflect.Field field = type.getDeclaredField("PACKAGE");
		field.setAccessible(true);
		return (EPackage) field.get(null);
	}

	@SuppressWarnings("unchecked")
	private static EList<EObject> books(EObject root) {
		return (EList<EObject>) root.eGet(books);
	}

	private static void clear(Path folder) throws IOException {
		if (!Files.exists(folder)) {
			return;
		}
		try (Stream<Path> walk = Files.walk(folder)) {
			for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(p);
			}
		}
	}
}
