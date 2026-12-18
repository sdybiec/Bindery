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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceImpl;

import com.humanfactor.emf.emodel.EModel;
import com.humanfactor.emf.emodel.EModelEvolution;
import com.humanfactor.emf.emodel.EPackageDescriptorType;
import com.humanfactor.emf.emodel.VersionedEPackageDescriptor;
import com.humanfactor.emf.emodel.epackage.util.VersionedEPackageException;
import com.humanfactor.emf.emodel.evolutionbuilder.BaseEvolutionBuilder;
import com.humanfactor.emf.emodel.evolutionbuilder.EModelEvolutionBuilderFactory;
import com.humanfactor.emf.emodel.packageevolution.factory.EPackageEvolutionFactoryException;
import com.humanfactor.emf.emodel.packageevolution.factory.directory.DynamicEPackageEvolutionBuilder;
import com.humanfactor.emf.emodel.packageevolution.factory.directory.EPackageEvolutionBuilderFactory;
import com.humanfactor.emf.emodel.packageevolution.factory.metadataextractor.BaseMetadataExtractor;
import com.humanfactor.emf.emodel.packageevolution.factory.metadataextractor.MetadataExtractor;
import com.humanfactor.emf.emodel.packageevolution.factory.metadataextractor.URISegmentMetadataExtractor;
import com.humanfactor.emf.emodel.registry.IMigrator;
import com.humanfactor.emf.emodel.upgrade.EModelEvolutionModelUpgrader;
import com.humanfactor.emf.emodel.upgrade.copier.CopierMigrator;
import com.humanfactor.emf.emodel.upgrade.copier.MigrationLocality;
import com.humanfactor.emf.emodel.upgrade.copier.MigrationLocality.Locality;
import com.humanfactor.emf.emodel.upgrade.copier.MovePlan;
import com.humanfactor.emf.emodel.upgrade.copier.MovePlanner;
import com.humanfactor.emf.emodel.upgrade.copier.NameMatchingVersionCopier;
import com.humanfactor.emf.emodel.upgrade.copier.VersionCopier;
import com.humanfactor.emf.upgrade.ModelEvolutionException;
import com.humanfactor.emf.upgrade.VersionException;
import com.humanfactor.emf.upgrade.VersionIdentifier;

/**
 * Real Cambium evolutions for the out-of-core tests (FS-03, SPI-05), each built once per JVM because Cambium's
 * migrator registry is global. There are two dynamic metamodels, each its own evolution in 1.0.0 and 2.0.0,
 * where 2.0.0 renamed an item's {@code title} to {@code name}:
 * <ul>
 * <li>{@link #shelf()}: a shelf whose books are partition boundaries, with a step declared L0, which
 * Cambium's out-of-core driver accepts;</li>
 * <li>{@link #album()}: an album whose tracks are partition boundaries, with a step that declares no
 * locality, which the driver refuses unless the application opts in;</li>
 * <li>{@link #desk()}: a desk whose drawers are partition boundaries and hold papers, each of which says which
 * drawer it belongs to, with a step declared L2 that moves each paper to that drawer and says so
 * ({@link MovePlanner}), which the driver accepts;</li>
 * <li>{@link #tray()}: the same metamodel as a tray, with a step declared L2 that doesn't say which objects it
 * moves, which the driver refuses.</li>
 * </ul>
 */
final class ShelfEvolution {

	static final String HOST = "http://bindery.test/";
	static final String SHELF_OLD = HOST + "Shelf/1.0.0";
	static final String SHELF_NEW = HOST + "Shelf/2.0.0";
	static final String ALBUM_OLD = HOST + "Album/1.0.0";
	static final String ALBUM_NEW = HOST + "Album/2.0.0";
	static final String DESK_OLD = HOST + "Desk/1.0.0";
	static final String DESK_NEW = HOST + "Desk/2.0.0";
	static final String TRAY_OLD = HOST + "Tray/1.0.0";
	static final String TRAY_NEW = HOST + "Tray/2.0.0";
	/** The title of an item the migrators fail on. */
	static final String UNREADABLE = "Unreadable";

	private static ShelfEvolution shelf;
	private static ShelfEvolution album;
	private static ShelfEvolution desk;
	private static ShelfEvolution tray;

	final EModelEvolution evolution;

	/** One version of one metamodel: a container whose items are partition boundaries. */
	record Version(String nsUri, EClass container, EReference items, EClass item, EAttribute title) {

		@SuppressWarnings("unchecked")
		List<EObject> itemsOf(EObject container) {
			return (List<EObject>) container.eGet(items);
		}

		EObject newContainer(String... titles) {
			EObject root = EcoreUtil.create(container);
			for (String text : titles) {
				EObject child = EcoreUtil.create(item);
				child.eSet(title, text);
				itemsOf(root).add(child);
			}
			return root;
		}

		List<Object> titlesOf(EObject container) {
			return itemsOf(container).stream().map(child -> child.eGet(title)).toList();
		}
	}

	private ShelfEvolution(String id, String itemsName, String itemName, IMigrator migrator) throws Exception {
		this(id, itemsName, itemName, false, migrator);
	}

	/** @param papers whether an item holds papers, each of which belongs to an item ({@link #desk()}) */
	private ShelfEvolution(String id, String itemsName, String itemName, boolean papers, IMigrator migrator)
			throws Exception {
		Path model = Files.createTempDirectory("bindery-evolution").resolve("model");
		writeEcore(model, id, "1.0.0", itemsName, itemName, "title", papers);
		writeEcore(model, id, "2.0.0", itemsName, itemName, "name", papers);
		evolution = new EModelEvolutionBuilderFactory(new Builder(URI.createFileURI(model.toString()), id, migrator))
				.createEModelEvolution();
		for (EModel eModel : evolution.getModels()) {
			for (VersionedEPackageDescriptor descriptor : eModel.getDependentEPackages()) {
				EPackage ePackage = descriptor.getEPackage();
				EPackage.Registry.INSTANCE.put(ePackage.getNsURI(), ePackage);
				// Cambium creates each version's resource by content type.
				Resource.Factory.Registry.INSTANCE.getContentTypeToFactoryMap().put(ePackage.getNsURI(),
						new XMIResourceFactoryImpl());
			}
		}
	}

	static synchronized ShelfEvolution shelf() throws Exception {
		if (shelf == null) {
			shelf = new ShelfEvolution("Shelf", "books", "Book", new ShelfMigrator());
		}
		return shelf;
	}

	static synchronized ShelfEvolution album() throws Exception {
		if (album == null) {
			album = new ShelfEvolution("Album", "tracks", "Track", new AlbumMigrator());
		}
		return album;
	}

	static synchronized ShelfEvolution desk() throws Exception {
		if (desk == null) {
			desk = new ShelfEvolution("Desk", "drawers", "Drawer", true, new DeskMigrator());
		}
		return desk;
	}

	static synchronized ShelfEvolution tray() throws Exception {
		if (tray == null) {
			tray = new ShelfEvolution("Tray", "drawers", "Drawer", true, new TrayMigrator());
		}
		return tray;
	}

	/** A new upgrader over the evolution, as an application registers one. */
	EModelEvolutionModelUpgrader upgrader() {
		return new EModelEvolutionModelUpgrader(evolution);
	}

	Version version(String nsUri) throws ModelEvolutionException {
		EPackage ePackage = evolution.findEModel(nsUri).getRootEPackage().getEPackage();
		EClass container = (EClass) ePackage.getEClassifiers().get(0);
		EClass item = (EClass) ePackage.getEClassifiers().get(1);
		return new Version(nsUri, container, (EReference) container.getEStructuralFeatures().get(0), item,
				(EAttribute) item.getEStructuralFeatures().get(0));
	}

	/** Writes {@code model/bindery.test/<id>/<version>/<id>.ecore}, where the evolution builder looks. */
	private static void writeEcore(Path model, String id, String version, String itemsName, String itemName,
			String titleName, boolean papers) throws IOException {
		EcoreFactory f = EcoreFactory.eINSTANCE;
		EPackage pkg = f.createEPackage();
		pkg.setName(id.toLowerCase());
		pkg.setNsPrefix(id.toLowerCase());
		pkg.setNsURI(HOST + id + "/" + version);
		EClass container = f.createEClass();
		container.setName(id);
		EClass item = f.createEClass();
		item.setName(itemName);
		EAttribute title = f.createEAttribute();
		title.setName(titleName);
		title.setEType(EcorePackage.Literals.ESTRING);
		item.getEStructuralFeatures().add(title);
		EReference items = f.createEReference();
		items.setName(itemsName);
		items.setEType(item);
		items.setContainment(true);
		items.setResolveProxies(true);
		items.setUpperBound(-1);
		container.getEStructuralFeatures().add(items);
		pkg.getEClassifiers().add(container);
		pkg.getEClassifiers().add(item);
		if (papers) {
			EClass paper = f.createEClass();
			paper.setName("Paper");
			EAttribute paperTitle = f.createEAttribute();
			paperTitle.setName("title");
			paperTitle.setEType(EcorePackage.Literals.ESTRING);
			paper.getEStructuralFeatures().add(paperTitle);
			EReference belongsTo = f.createEReference();
			belongsTo.setName("belongsTo");
			belongsTo.setEType(item);
			paper.getEStructuralFeatures().add(belongsTo);
			EReference held = f.createEReference();
			held.setName("papers");
			held.setEType(paper);
			held.setContainment(true);
			held.setUpperBound(-1);
			item.getEStructuralFeatures().add(held);
			pkg.getEClassifiers().add(paper);
		}
		Path file = model.resolve("bindery.test").resolve(id).resolve(version).resolve(id + ".ecore");
		Files.createDirectories(file.getParent());
		Resource resource = new XMIResourceImpl(URI.createFileURI(file.toString()));
		resource.getContents().add(pkg);
		resource.save(null);
	}

	private static final class Builder extends BaseEvolutionBuilder {

		private final URI modelDirectory;
		private final String id;
		private final IMigrator migrator;

		Builder(URI modelDirectory, String id, IMigrator migrator) {
			this.modelDirectory = modelDirectory;
			this.id = id;
			this.migrator = migrator;
		}

		/** Builds the package's versions by scanning the ecore files under {@code model/}. */
		private EPackageEvolutionBuilderFactory factory() {
			return packageId -> List.of(new DynamicEPackageEvolutionBuilder(modelDirectory,
					new String[] { id + ".ecore" }, new NsUriMetadataExtractor()));
		}

		@Override
		public EPackageEvolutionBuilderFactory getPackageEvolutionBuilderFactory() {
			return factory();
		}

		@Override
		protected String[] getPackageIds() {
			return new String[] { id };
		}

		@Override
		public String getNSURIRegExPattern() {
			return "http://bindery\\.test/" + id + "/\\d+\\.\\d+\\.\\d+$";
		}

		@Override
		protected String getFileExtension(VersionedEPackageDescriptor descriptor) {
			return "xmi";
		}

		@Override
		public void buildEModels() throws VersionedEPackageException {
			try {
				EModel next = createEModel(id, new VersionIdentifier(2, 0, 0), EPackageDescriptorType.DYNAMIC);
				eModelEvolution.getModels().add(next);
				eModelEvolution.getModels()
						.add(createEModel(id, new VersionIdentifier(1, 0, 0), EPackageDescriptorType.DYNAMIC, next));
			} catch (VersionException e) {
				throw new IllegalStateException(e);
			}
			autoWireScannedMigrators(List.of(migrator));
		}
	}

	/** Version and package ID from the ecore's own nsURI, {@code http://bindery.test/<id>/<version>}. */
	private static final class NsUriMetadataExtractor extends BaseMetadataExtractor {

		@Override
		public VersionIdentifier extractVersion(URI ecoreFileURI) throws EPackageEvolutionFactoryException {
			URI ns = URI.createURI(getNsURI(ecoreFileURI));
			try {
				return new VersionIdentifier(ns.segment(ns.segmentCount() - 1));
			} catch (VersionException e) {
				throw new EPackageEvolutionFactoryException(e);
			}
		}

		@Override
		public String extractPackageId(URI ecoreFileURI) throws EPackageEvolutionFactoryException {
			URI ns = URI.createURI(getNsURI(ecoreFileURI));
			return ns.segment(ns.segmentCount() - 2);
		}

		@Override
		public String extractNsURISchemeAndHostName(URI ecoreFileURI) throws EPackageEvolutionFactoryException {
			URI ns = URI.createURI(getNsURI(ecoreFileURI));
			return ns.scheme() + "://" + ns.host();
		}
	}

	/** Shelf 1.0.0 to 2.0.0: renames a book's {@code title}; reads nothing outside the partition (L0). */
	@MigrationLocality(Locality.L0)
	public static final class ShelfMigrator extends CopierMigrator {

		public ShelfMigrator() {
			super(SHELF_OLD, SHELF_NEW);
		}

		@Override
		public VersionCopier createCopier(EModel targetEModel) {
			return new RenamingCopier(targetEModel, "Book");
		}
	}

	/** Album 1.0.0 to 2.0.0: renames a track's {@code title}, and declares no locality. */
	public static final class AlbumMigrator extends CopierMigrator {

		public AlbumMigrator() {
			super(ALBUM_OLD, ALBUM_NEW);
		}

		@Override
		public VersionCopier createCopier(EModel targetEModel) {
			return new RenamingCopier(targetEModel, "Track");
		}
	}

	/**
	 * Desk 1.0.0 to 2.0.0: renames a drawer's {@code title}, and moves each paper to the drawer it belongs to,
	 * which may be in another partition (L2). It says which papers move where, so the driver can run it one
	 * partition at a time.
	 */
	@MigrationLocality(Locality.L2)
	public static final class DeskMigrator extends CopierMigrator implements MovePlanner {

		public DeskMigrator() {
			super(DESK_OLD, DESK_NEW);
		}

		@Override
		public VersionCopier createCopier(EModel targetEModel) {
			return new RenamingCopier(targetEModel, "Drawer");
		}

		@Override
		public void planMoves(EObject root, MovePlan plan) {
			for (Iterator<EObject> it = EcoreUtil.getAllProperContents(Collections.singleton(root), false); it
					.hasNext();) {
				EObject object = it.next();
				EStructuralFeature belongsTo = object.eClass().getEStructuralFeature("belongsTo");
				if (belongsTo == null) {
					continue;
				}
				// Without resolving: a drawer in another partition stays a proxy.
				EObject drawer = (EObject) object.eGet(belongsTo, false);
				if (drawer != null && drawer != object.eContainer()) {
					plan.move(object, drawer, "papers");
				}
			}
		}
	}

	/** Tray 1.0.0 to 2.0.0: as {@link DeskMigrator}, but it doesn't say which objects it moves. */
	@MigrationLocality(Locality.L2)
	public static final class TrayMigrator extends CopierMigrator {

		public TrayMigrator() {
			super(TRAY_OLD, TRAY_NEW);
		}

		@Override
		public VersionCopier createCopier(EModel targetEModel) {
			return new RenamingCopier(targetEModel, "Drawer");
		}
	}

	/**
	 * Renames an item's {@code title} to {@code name}. It fails on an item titled {@link #UNREADABLE}, so a test
	 * can make an upgrade fail partway through.
	 */
	static final class RenamingCopier extends NameMatchingVersionCopier {

		private static final long serialVersionUID = 1L;

		RenamingCopier(EModel targetEModel, String itemName) {
			super(targetEModel);
			declareFeatureRename(itemName, "title", "name");
		}

		@Override
		protected MetadataExtractor getMetadataExtractor() {
			// nsURI shape http://<host>/<packageId>/<version>.
			return new URISegmentMetadataExtractor(0, 0, 1, "http");
		}

		@Override
		protected void copyAttribute(EAttribute sourceEAttribute, EObject sourceEObject, EObject targetEObject) {
			if (UNREADABLE.equals(sourceEObject.eGet(sourceEAttribute))) {
				throw new IllegalStateException("cannot read " + UNREADABLE);
			}
			super.copyAttribute(sourceEAttribute, sourceEObject, targetEObject);
		}

		@Override
		public void finalize(EObject sourceEObject, EObject copiedEObject) {
			// Nothing per root.
		}
	}
}
