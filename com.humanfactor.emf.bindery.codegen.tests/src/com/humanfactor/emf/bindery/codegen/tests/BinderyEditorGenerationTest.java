/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.codegen.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspaceRoot;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.FileLocator;
import org.eclipse.emf.codegen.ecore.generator.Generator;
import org.eclipse.emf.codegen.ecore.generator.GeneratorAdapterFactory;
import org.eclipse.emf.codegen.ecore.genmodel.GenJDKLevel;
import org.eclipse.emf.codegen.ecore.genmodel.GenModel;
import org.eclipse.emf.codegen.ecore.genmodel.GenModelFactory;
import org.eclipse.emf.codegen.ecore.genmodel.GenModelPackage;
import org.eclipse.emf.codegen.ecore.genmodel.GenPackage;
import org.eclipse.emf.codegen.ecore.genmodel.generator.GenBaseGeneratorAdapter;
import org.eclipse.emf.codegen.ecore.genmodel.generator.GenModelGeneratorAdapterFactory;
import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Diagnostic;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.humanfactor.emf.bindery.codegen.BinderyGenPackageGeneratorAdapter;
import com.humanfactor.emf.bindery.codegen.BinderyGeneratorAdapterFactory;
import com.humanfactor.emf.bindery.core.types.BinderyTypes;

/**
 * Generated editors (01-base-spi.md, Edit and editor code generation; Editors): EMF's generator, with Bindery's
 * adapter beside its own, writes a {@code <Prefix>DocumentEditor} that compiles against the EMF editor, and
 * registers it in the editor plug-in.
 */
class BinderyEditorGenerationTest {

	static final String NS_URI = "http://bindery.test/library/1.0.0";
	static final String EDITOR_CLASS = "demo.library.presentation.LibraryDocumentEditor";
	static final String EDITOR_ID = EDITOR_CLASS + "ID";

	IWorkspaceRoot root;
	GenModel genModel;

	@BeforeEach
	void setUp() throws Exception {
		root = ResourcesPlugin.getWorkspace().getRoot();
		genModel = libraryGenModel();
	}

	@AfterEach
	void tearDown() throws CoreException {
		for (IProject project : root.getProjects()) {
			project.delete(true, true, null);
		}
	}

	static GenModel libraryGenModel() {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage library = f.createEPackage();
		library.setName("library");
		library.setNsPrefix("library");
		library.setNsURI(NS_URI);
		EClass book = f.createEClass();
		book.setName("Book");
		EAttribute title = f.createEAttribute();
		title.setName("title");
		title.setEType(EcorePackage.Literals.ESTRING);
		book.getEStructuralFeatures().add(title);
		EClass shelf = f.createEClass();
		shelf.setName("Shelf");
		EReference books = f.createEReference();
		books.setName("books");
		books.setEType(book);
		books.setContainment(true);
		books.setUpperBound(-1);
		shelf.getEStructuralFeatures().add(books);
		library.getEClassifiers().add(book);
		library.getEClassifiers().add(shelf);

		ResourceSet resourceSet = new ResourceSetImpl();
		resourceSet.getResourceFactoryRegistry().getExtensionToFactoryMap().put("*",
				new org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl());
		Resource ecore = resourceSet.createResource(URI.createPlatformResourceURI("/demo/model/library.ecore", true));
		ecore.getContents().add(library);

		GenModel genModel = GenModelFactory.eINSTANCE.createGenModel();
		Resource genModelResource = resourceSet
				.createResource(URI.createPlatformResourceURI("/demo/model/library.genmodel", true));
		genModelResource.getContents().add(genModel);
		genModel.initialize(List.of(library));
		genModel.setModelName("Library");
		genModel.setModelPluginID("demo");
		genModel.setModelDirectory("/demo/src");
		genModel.setEditPluginID("demo.edit");
		genModel.setEditDirectory("/demo.edit/src");
		genModel.setEditorPluginID("demo.editor");
		genModel.setEditorDirectory("/demo.editor/src");
		genModel.setComplianceLevel(GenJDKLevel.JDK210_LITERAL);
		genModel.setRevertAction(true);
		genModel.setCanGenerate(true);
		GenPackage genPackage = genModel.getGenPackages().get(0);
		genPackage.setBasePackage("demo");
		genPackage.setFileExtensions("library");
		return genModel;
	}

	static Generator generator(GeneratorAdapterFactory.Descriptor... descriptors) {
		GeneratorAdapterFactory.Descriptor.Registry registry = new GeneratorAdapterFactory.Descriptor.Registry() {
			@Override
			public java.util.Collection<GeneratorAdapterFactory.Descriptor> getDescriptors(String packageID) {
				return GenModelPackage.eNS_URI.equals(packageID) ? List.of(descriptors) : List.of();
			}

			@Override
			public boolean addDescriptor(String packageID, GeneratorAdapterFactory.Descriptor descriptor) {
				throw new UnsupportedOperationException();
			}

			@Override
			public boolean removeDescriptor(String packageID, GeneratorAdapterFactory.Descriptor descriptor) {
				throw new UnsupportedOperationException();
			}

			@Override
			public boolean removeDescriptors(String packageID) {
				throw new UnsupportedOperationException();
			}

			@Override
			public void clear() {
				throw new UnsupportedOperationException();
			}
		};
		return new Generator(registry);
	}

	Diagnostic generate(Generator generator, Object projectType) {
		generator.setInput(genModel);
		return generator.generate(genModel, projectType, new BasicMonitor());
	}

	/** Generates only with Bindery's adapter, which adapts packages, not the model. */
	Diagnostic generateBinderyOnly() {
		Generator generator = generator(BinderyGeneratorAdapterFactory.DESCRIPTOR);
		generator.setInput(genModel);
		return generator.generate(genModel.getGenPackages().get(0), GenBaseGeneratorAdapter.EDITOR_PROJECT_TYPE,
				new BasicMonitor());
	}

	Diagnostic generateEverything() {
		Generator generator = generator(GenModelGeneratorAdapterFactory.DESCRIPTOR,
				BinderyGeneratorAdapterFactory.DESCRIPTOR);
		generate(generator, GenBaseGeneratorAdapter.MODEL_PROJECT_TYPE);
		generate(generator, GenBaseGeneratorAdapter.EDIT_PROJECT_TYPE);
		return generate(generator, GenBaseGeneratorAdapter.EDITOR_PROJECT_TYPE);
	}

	String read(String path) throws IOException {
		return Files.readString(location(path), StandardCharsets.UTF_8);
	}

	Path location(String path) {
		IFile file = root.getFile(new org.eclipse.core.runtime.Path(path));
		return file.getLocation().toFile().toPath();
	}

	static int count(String text, String regex) {
		Matcher matcher = Pattern.compile(regex).matcher(text);
		int count = 0;
		while (matcher.find()) {
			count++;
		}
		return count;
	}

	@Test
	void theGeneratedEditorCompilesAgainstEmfsEditor() throws Exception {
		Diagnostic diagnostic = generateEverything();
		assertTrue(diagnostic.getSeverity() < Diagnostic.ERROR, diagnostic.toString());

		String source = read("/demo.editor/src/demo/library/presentation/LibraryDocumentEditor.java");
		assertTrue(source.contains("public class LibraryDocumentEditor extends LibraryEditor implements EDocumentEditor, ISaveablePart2"),
				source);
		assertTrue(source.contains("public void doRevert()"), "the GenModel has the Revert action");
		assertTrue(source.contains("parentViewer"), "the editor has several pages");

		List<String> errors = compile("demo", "demo.edit", "demo.editor");
		assertTrue(errors.isEmpty(), String.join("\n", errors));
	}

	/**
	 * FS-04, Modeling: a model whose attribute has the Bindery types package's {@code Attachment} type lists the
	 * package's GenModel, {@code platform:/plugin/com.humanfactor.emf.bindery.core/model/types.genmodel}, among its
	 * used gen packages, and its generated code uses {@code BinderyTypesPackage}.
	 */
	@Test
	void fs04_aModelWithAnAttachmentUsesTheTypesGenModelAndCompiles() throws Exception {
		ResourceSet resourceSet = genModel.eResource().getResourceSet();
		GenModel types = (GenModel) resourceSet.getResource(
				URI.createPlatformPluginURI("/com.humanfactor.emf.bindery.core/model/types.genmodel", true), true)
				.getContents().get(0);
		GenPackage typesPackage = types.getGenPackages().get(0);
		assertEquals("com.humanfactor.emf.bindery.core.types.BinderyTypesPackage",
				typesPackage.getQualifiedPackageInterfaceName());
		assertEquals(BinderyTypes.NS_URI, typesPackage.getNSURI());

		EPackage library = genModel.getGenPackages().get(0).getEcorePackage();
		EClass book = (EClass) library.getEClassifier("Book");
		EAttribute cover = EcoreFactory.eINSTANCE.createEAttribute();
		cover.setName("cover");
		cover.setEType(typesPackage.getEcorePackage().getEClassifier("Attachment"));
		book.getEStructuralFeatures().add(cover);
		genModel.getUsedGenPackages().add(typesPackage);
		genModel.reconcile();
		assertTrue(genModel.validate().getSeverity() < Diagnostic.ERROR, genModel.validate().toString());

		Diagnostic diagnostic = generateEverything();
		assertTrue(diagnostic.getSeverity() < Diagnostic.ERROR, diagnostic.toString());
		String packageImpl = read("/demo/src/demo/library/impl/LibraryPackageImpl.java");
		assertTrue(packageImpl.contains("BinderyTypesPackage.eINSTANCE"), packageImpl);
		assertTrue(read("/demo/src/demo/library/Book.java").contains("EDocumentAttachment getCover()"));

		List<String> errors = compile("demo", "demo.edit", "demo.editor");
		assertTrue(errors.isEmpty(), String.join("\n", errors));
	}

	@Test
	void aSinglePageEditorWithoutRevertCompilesToo() throws Exception {
		genModel.setRevertAction(false);
		genModel.getGenPackages().get(0).setMultipleEditorPages(false);
		generateEverything();

		String source = read("/demo.editor/src/demo/library/presentation/LibraryDocumentEditor.java");
		assertFalse(source.contains("doRevert"), source);
		assertFalse(source.contains("parentViewer"), source);
		List<String> errors = compile("demo", "demo.edit", "demo.editor");
		assertTrue(errors.isEmpty(), String.join("\n", errors));
	}

	@Test
	void spi10_thePluginRegistersTheEditorForTheContentTypeAndFiles() throws Exception {
		generateEverything();

		String pluginXml = read("/demo.editor/plugin.xml");
		assertTrue(pluginXml.contains("class=\"demo.library.presentation.LibraryEditor\""), "EMF's editor stays");
		assertTrue(pluginXml.contains("class=\"" + EDITOR_CLASS + "\""), pluginXml);
		assertTrue(pluginXml.contains("extensions=\"library\""), pluginXml);
		assertTrue(pluginXml.contains("default=\"true\""), "Bindery opens the model's files");
		assertTrue(pluginXml.contains("<extension point=\"com.humanfactor.emf.bindery.ui.editors\">"), pluginXml);
		assertTrue(pluginXml.contains("<editor id=\"" + EDITOR_ID + "\">"), pluginXml);
		assertTrue(pluginXml.contains("<contentType nsURI=\"" + NS_URI + "\"/>"), "SPI-08: the nsURI with its version");

		String manifest = read("/demo.editor/META-INF/MANIFEST.MF");
		assertTrue(manifest.contains(BinderyGenPackageGeneratorAdapter.UI_BUNDLE), manifest);
		assertTrue(read("/demo.editor/plugin.properties").contains("_UI_LibraryDocumentEditor_label = Library Document Editor"));
	}

	@Test
	void generatingAgainChangesNothing() throws Exception {
		generateEverything();
		String pluginXml = read("/demo.editor/plugin.xml");
		String manifest = read("/demo.editor/META-INF/MANIFEST.MF");
		String properties = read("/demo.editor/plugin.properties");
		String source = read("/demo.editor/src/demo/library/presentation/LibraryDocumentEditor.java");

		generateEverything();
		assertEquals(pluginXml, read("/demo.editor/plugin.xml"));
		assertEquals(manifest, read("/demo.editor/META-INF/MANIFEST.MF"));
		assertEquals(properties, read("/demo.editor/plugin.properties"));
		assertEquals(source, read("/demo.editor/src/demo/library/presentation/LibraryDocumentEditor.java"));
		assertEquals(1, count(pluginXml, "class=\"" + Pattern.quote(EDITOR_CLASS) + "\""), pluginXml);
	}

	@Test
	void withoutEmfsPluginXmlItWarnsAndWritesOnlyTheClass() throws Exception {
		IProject project = root.getProject("demo.editor");
		project.create(null);
		project.open(null);
		Diagnostic diagnostic = generateBinderyOnly();
		assertEquals(Diagnostic.WARNING, diagnostic.getSeverity(), diagnostic.toString());
		project.refreshLocal(IResource.DEPTH_INFINITE, null);
		assertFalse(project.getFile("plugin.xml").exists());
		assertTrue(project.getFile("src/demo/library/presentation/LibraryDocumentEditor.java").exists());
	}

	@Test
	void itKeepsWhatIsAlreadyInThePluginFiles() throws Exception {
		IProject project = root.getProject("demo.editor");
		project.create(null);
		project.open(null);
		project.getFolder("META-INF").create(true, true, null);
		write(project.getFile("plugin.xml"), """
				<?xml version="1.0" encoding="UTF-8"?>
				<?eclipse version="3.0"?>

				<plugin>

				   <extension point="org.eclipse.ui.views">
				      <view id="demo.mine" class="demo.Mine" name="Mine"/>
				   </extension>

				</plugin>
				""");
		write(project.getFile("META-INF/MANIFEST.MF"), """
				Manifest-Version: 1.0
				Bundle-ManifestVersion: 2
				Bundle-SymbolicName: demo.editor;singleton:=true
				Require-Bundle: org.eclipse.core.runtime
				""");
		write(project.getFile("plugin.properties"), "pluginName = Demo\n_UI_LibraryDocumentEditor_label = Mine\n");

		generateBinderyOnly();

		String pluginXml = read("/demo.editor/plugin.xml");
		assertTrue(pluginXml.contains("<view id=\"demo.mine\""), pluginXml);
		assertTrue(pluginXml.contains("class=\"" + EDITOR_CLASS + "\""), pluginXml);
		String manifest = read("/demo.editor/META-INF/MANIFEST.MF");
		assertTrue(manifest.contains("org.eclipse.core.runtime"), manifest);
		assertTrue(manifest.contains(BinderyGenPackageGeneratorAdapter.UI_BUNDLE), manifest);
		String properties = read("/demo.editor/plugin.properties");
		assertTrue(properties.contains("_UI_LibraryDocumentEditor_label = Mine"), "a label the user changed stays");
		assertEquals(1, count(properties, "_UI_LibraryDocumentEditor_label"));
	}

	static void write(IFile file, String contents) throws CoreException {
		file.create(new ByteArrayInputStream(contents.getBytes(StandardCharsets.UTF_8)), true, null);
	}

	/** Compiles the projects' sources against every bundle in the test runtime; @return the errors */
	List<String> compile(String... projects) throws IOException {
		List<String> sources = new ArrayList<>();
		for (String project : projects) {
			Path src = root.getProject(project).getLocation().toFile().toPath().resolve("src");
			try (Stream<Path> files = Files.walk(src)) {
				files.filter(p -> p.toString().endsWith(".java")).forEach(p -> sources.add(p.toString()));
			}
		}
		Set<String> classpath = new LinkedHashSet<>();
		Bundle self = FrameworkUtil.getBundle(BinderyEditorGenerationTest.class);
		for (Bundle bundle : self.getBundleContext().getBundles()) {
			FileLocator.getBundleFileLocation(bundle).ifPresent(file -> addClasspath(classpath, file));
		}
		Path out = Files.createTempDirectory("bindery-codegen");
		List<String> options = List.of("-proc:none", "-nowarn", "-d", out.toString(), "-cp",
				String.join(File.pathSeparator, classpath));
		JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
		StringWriter output = new StringWriter();
		List<String> errors = new ArrayList<>();
		try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
			boolean compiled = compiler
					.getTask(output, files, null, options, null, files.getJavaFileObjectsFromStrings(sources)).call();
			if (!compiled) {
				errors.add(output.toString());
			}
		}
		return errors;
	}

	private static void addClasspath(Set<String> classpath, File file) {
		if (file.isDirectory()) {
			for (String output : new String[] { "target/classes", "bin" }) {
				File classes = new File(file, output);
				if (classes.isDirectory()) {
					classpath.add(classes.getPath());
				}
			}
		}
		classpath.add(file.getPath());
	}
}
