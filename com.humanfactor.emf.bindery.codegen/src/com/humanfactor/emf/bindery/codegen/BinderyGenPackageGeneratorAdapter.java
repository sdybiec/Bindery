/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.codegen;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.codegen.ecore.CodeGenEcorePlugin;
import org.eclipse.emf.codegen.ecore.generator.GeneratorAdapterFactory;
import org.eclipse.emf.codegen.ecore.genmodel.GenModel;
import org.eclipse.emf.codegen.ecore.genmodel.GenPackage;
import org.eclipse.emf.codegen.ecore.genmodel.GenRuntimePlatform;
import org.eclipse.emf.codegen.ecore.genmodel.generator.GenBaseGeneratorAdapter;
import org.eclipse.emf.codegen.jet.JETEmitter;
import org.eclipse.emf.common.util.BasicDiagnostic;
import org.eclipse.emf.common.util.Diagnostic;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;

/**
 * Generates a GenPackage's Bindery editor into the editor plug-in (01-base-spi.md, Edit and editor code
 * generation and Editors):
 * <ul>
 * <li>the {@code <Prefix>DocumentEditor} class, from {@link DocumentEditorTemplate};</li>
 * <li>in {@code plugin.xml}, the editor, as the default for the model's files, and its registration for the
 * package's content type (SPI-08) with {@code com.humanfactor.emf.bindery.ui.editors}, which Open From... (SPI-10)
 * reads;</li>
 * <li>the editor's name in {@code plugin.properties}, and {@code com.humanfactor.emf.bindery.ui} in the
 * plug-in's required bundles.</li>
 * </ul>
 * The {@code plugin.xml} extensions carry the generation key {@value #GENERATION_KEY}, so EMF's own merge
 * leaves them alone and this adapter replaces or removes them on the next generation. It merges into the files
 * EMF wrote; if EMF has not written {@code plugin.xml} yet, as when generating from a package before the
 * model, it warns and leaves the plug-in files alone, and the next generation completes them.
 */
public class BinderyGenPackageGeneratorAdapter extends GenBaseGeneratorAdapter {

	/** The generation key of the {@code plugin.xml} extensions this adapter writes. */
	public static final String GENERATION_KEY = "bindery";

	/** The bundle every Bindery editor plug-in requires. */
	public static final String UI_BUNDLE = "com.humanfactor.emf.bindery.ui";

	private static final String TEMPLATE_PATH = "bindery/DocumentEditor.javajet";
	private static final String ENCODING = "UTF-8";

	public BinderyGenPackageGeneratorAdapter(GeneratorAdapterFactory generatorAdapterFactory) {
		super(generatorAdapterFactory);
	}

	@Override
	public boolean canGenerateEditor(Object object) {
		return object instanceof GenPackage genPackage && hasEditor(genPackage) && super.canGenerateEditor(object);
	}

	@Override
	protected Diagnostic generateEditor(Object object, Monitor monitor) {
		GenPackage genPackage = (GenPackage) object;
		if (!hasEditor(genPackage)) {
			return Diagnostic.OK_INSTANCE;
		}
		GenModel genModel = genPackage.getGenModel();
		monitor.beginTask("", 3);
		monitor.subTask(CodeGenEcorePlugin.INSTANCE.getString("_UI_GeneratingJavaClass_message",
				new Object[] { DocumentEditorTemplate.getQualifiedClassName(genPackage) }));
		ensureProjectExists(genModel.getEditorDirectory(), genPackage, EDITOR_PROJECT_TYPE,
				genModel.isUpdateClasspath(), createMonitor(monitor, 1));
		generateJava(genModel.getEditorDirectory(), genPackage.getPresentationPackageName(),
				DocumentEditorTemplate.getClassName(genPackage), createDocumentEditorEmitter(), null,
				createMonitor(monitor, 1));
		try {
			return generatePluginFiles(genModel);
		} catch (Exception e) {
			return toDiagnostic(e, "Registering the Bindery editor in " + genModel.getEditorPluginID());
		} finally {
			monitor.done();
		}
	}

	/** @return whether EMF generates an editor for {@code genPackage}, which the Bindery editor extends */
	static boolean hasEditor(GenPackage genPackage) {
		return genPackage.hasConcreteClasses() && genPackage.getGenModel().getRuntimePlatform() != GenRuntimePlatform.GWT;
	}

	/**
	 * A JET emitter that always runs {@link DocumentEditorTemplate}: there is no template file to compile, even
	 * when the GenModel uses dynamic templates.
	 */
	private JETEmitter createDocumentEditorEmitter() {
		JETEmitter emitter = new JETEmitter(TEMPLATE_PATH, getClass().getClassLoader());
		try {
			emitter.setMethod(DocumentEditorTemplate.class.getMethod("generate", Object.class));
		} catch (NoSuchMethodException e) {
			throw new IllegalStateException(e);
		}
		return emitter;
	}

	private Diagnostic generatePluginFiles(GenModel genModel) throws Exception {
		URI project = toURI(genModel.getEditorProjectDirectory());
		URI pluginXml = project.appendSegment("plugin.xml");
		if (!exists(pluginXml)) {
			return new BasicDiagnostic(Diagnostic.WARNING, getClass().getPackageName(), 0,
					"The Bindery editor is not registered in " + genModel.getEditorPluginID()
							+ " yet, because its plugin.xml doesn't exist. Generate the editor code again to register it.",
					null);
		}
		String lineDelimiter = getLineDelimiter(pluginXml, ENCODING);
		String oldXml = getContents(pluginXml, ENCODING);
		write(pluginXml, mergePluginXML(GENERATION_KEY, oldXml, pluginXml(genModel, lineDelimiter)), oldXml);

		if (genModel.isBundleManifest()) {
			URI manifest = project.appendSegments(new String[] { "META-INF", "MANIFEST.MF" });
			if (exists(manifest)) {
				String nl = getLineDelimiter(manifest, ENCODING);
				String oldManifest = getContents(manifest, ENCODING);
				String required = "Manifest-Version: 1.0" + nl + "Require-Bundle: " + UI_BUNDLE + nl;
				write(manifest, mergeManifest(oldManifest, required), oldManifest);
			}
		}

		URI properties = project.appendSegment("plugin.properties");
		if (exists(properties)) {
			String nl = getLineDelimiter(properties, ENCODING);
			String oldProperties = getContents(properties, "ISO-8859-1");
			StringBuilder added = new StringBuilder();
			for (GenPackage genPackage : editorPackages(genModel)) {
				String key = labelKey(genPackage);
				if (!hasKey(oldProperties, key)) {
					added.append(key).append(" = ").append(genPackage.getPrefix()).append(" Document Editor").append(nl);
				}
			}
			if (added.length() > 0) {
				String separator = oldProperties.isEmpty() || oldProperties.endsWith("\n") || oldProperties.endsWith("\r")
						? ""
						: nl;
				writeBytes(properties, (oldProperties + separator + added).getBytes(StandardCharsets.ISO_8859_1));
			}
		}
		return Diagnostic.OK_INSTANCE;
	}

	/** @return the {@code plugin.xml} extensions of every Bindery editor in {@code genModel}'s editor plug-in */
	static String pluginXml(GenModel genModel, String nl) {
		StringBuilder xml = new StringBuilder();
		xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>").append(nl);
		xml.append("<?eclipse version=\"3.0\"?>").append(nl).append(nl);
		xml.append("<plugin>").append(nl);
		for (GenPackage genPackage : editorPackages(genModel)) {
			String id = DocumentEditorTemplate.getEditorId(genPackage);
			xml.append(nl);
			xml.append("   <extension point=\"org.eclipse.ui.editors\">").append(nl);
			xml.append("      <!-- @generated ").append(GENERATION_KEY).append(" -->").append(nl);
			xml.append("      <editor").append(nl);
			xml.append("            id=\"").append(id).append('"').append(nl);
			xml.append("            name=\"%").append(labelKey(genPackage)).append('"').append(nl);
			xml.append("            icon=\"icons/full/obj16/").append(genPackage.getPrefix()).append("ModelFile.gif\"")
					.append(nl);
			if (!genPackage.isContentType()) {
				xml.append("            extensions=\"").append(genPackage.getFileExtensions()).append('"').append(nl);
			}
			xml.append("            class=\"").append(DocumentEditorTemplate.getQualifiedClassName(genPackage)).append('"')
					.append(nl);
			xml.append("            contributorClass=\"").append(genPackage.getQualifiedActionBarContributorClassName())
					.append('"').append(nl);
			xml.append("            default=\"true\">").append(nl);
			if (genPackage.isContentType()) {
				xml.append("         <contentTypeBinding contentTypeId=\"")
						.append(genPackage.getQualifiedContentTypeIdentifier()).append("\"/>").append(nl);
			}
			xml.append("      </editor>").append(nl);
			xml.append("   </extension>").append(nl);
			xml.append(nl);
			xml.append("   <extension point=\"com.humanfactor.emf.bindery.ui.editors\">").append(nl);
			xml.append("      <!-- @generated ").append(GENERATION_KEY).append(" -->").append(nl);
			xml.append("      <editor id=\"").append(id).append("\">").append(nl);
			xml.append("         <contentType nsURI=\"").append(genPackage.getNSURI()).append("\"/>").append(nl);
			xml.append("      </editor>").append(nl);
			xml.append("   </extension>").append(nl);
		}
		xml.append(nl).append("</plugin>").append(nl);
		return xml.toString();
	}

	private static List<GenPackage> editorPackages(GenModel genModel) {
		List<GenPackage> result = new ArrayList<>();
		for (GenPackage genPackage : genModel.getAllGenPackagesWithClassifiers()) {
			if (hasEditor(genPackage)) {
				result.add(genPackage);
			}
		}
		return result;
	}

	private static boolean hasKey(String properties, String key) {
		return properties.lines().map(String::strip)
				.anyMatch(line -> line.startsWith(key) && line.substring(key.length()).strip().matches("[=:].*"));
	}

	private static String labelKey(GenPackage genPackage) {
		return "_UI_" + DocumentEditorTemplate.getClassName(genPackage) + "_label";
	}

	private void write(URI file, String contents, String oldContents) throws Exception {
		if (!contents.equals(oldContents)) {
			writeBytes(file, contents.getBytes(ENCODING));
		}
	}

	private void writeBytes(URI file, byte[] bytes) throws Exception {
		if (isReadOnly(file)) {
			setWriteable(file);
		}
		try (OutputStream out = createOutputStream(file)) {
			out.write(bytes);
		}
	}
}
