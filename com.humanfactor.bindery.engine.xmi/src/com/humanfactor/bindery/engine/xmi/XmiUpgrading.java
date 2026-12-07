package com.humanfactor.bindery.engine.xmi;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.emf.common.EMFPlugin;
import org.eclipse.emf.ecore.EPackage;

import com.humanfactor.emf.emodel.EModel;
import com.humanfactor.emf.emodel.EModelEvolution;
import com.humanfactor.emf.emodel.VersionedEPackageDescriptor;
import com.humanfactor.emf.emodel.registry.EModelExtensionReader;
import com.humanfactor.emf.emodel.upgrade.EModelEvolutionModelUpgrader;
import com.humanfactor.emf.upgrade.IModelUpgrader;
import com.humanfactor.emf.upgrade.ModelEvolutionException;

/**
 * The Cambium upgraders the XMI engine asks whether a document needs an upgrade (SPI-05, EDOC-202).
 * <p>
 * {@link #getDefault()} holds an {@link EModelEvolutionModelUpgrader} for each evolution in Cambium's
 * global registry ({@link EModelEvolution.Registry#INSTANCE}), which in Eclipse Cambium fills from its
 * {@code emodel_evolution} and {@code emodel_migrator} extension points. Standalone, register evolutions
 * there, or register upgraders here with {@link #register}.
 */
public final class XmiUpgrading {

	private static XmiUpgrading instance;

	private final List<IModelUpgrader> upgraders = new CopyOnWriteArrayList<>();
	private final boolean readsCambiumRegistry;
	private boolean cambiumRegistryRead;

	/** An empty set of upgraders, for standalone use and tests. */
	public XmiUpgrading() {
		this(false);
	}

	private XmiUpgrading(boolean readsCambiumRegistry) {
		this.readsCambiumRegistry = readsCambiumRegistry;
	}

	/** @return the shared upgraders: one for each evolution in Cambium's global registry, plus any registered */
	public static synchronized XmiUpgrading getDefault() {
		if (instance == null) {
			instance = new XmiUpgrading(true);
		}
		return instance;
	}

	/** Adds an upgrader, asked after those already registered. */
	public void register(IModelUpgrader upgrader) {
		upgraders.add(upgrader);
	}

	/**
	 * What upgrading a document of one content type involves.
	 *
	 * @param upgrader the Cambium upgrader whose evolution has the content type
	 * @param from     the document's content type, the nsURI of its metamodel version (SPI-08)
	 * @param to       the content type of the newest version
	 */
	record Upgrade(IModelUpgrader upgrader, String from, String to) {

		/** @return the version part of {@link #from()} for messages, such as {@code 1.0.0} */
		String fromVersion() {
			return version(from);
		}

		/** @return the version part of {@link #to()} for messages */
		String toVersion() {
			return version(to);
		}

		/**
		 * Registers the packages of the {@link #from()} version in {@code registry}, so a model spread over
		 * several files (FS-03) loads at that version before Cambium upgrades it. For a Cambium evolution
		 * they are the version's root package and the packages it depends on. For any other upgrader they
		 * must already be in the global package registry.
		 *
		 * @throws ModelEvolutionException if the evolution has no such version
		 */
		void registerSourcePackages(EPackage.Registry registry) throws ModelEvolutionException {
			if (upgrader instanceof EModelEvolutionModelUpgrader cambium) {
				EModel model = cambium.getEvolution().findEModel(from);
				List<VersionedEPackageDescriptor> packages = new ArrayList<>(model.getDependentEPackages());
				packages.add(model.getRootEPackage());
				for (VersionedEPackageDescriptor descriptor : packages) {
					if (descriptor != null && descriptor.getNsURI() != null) {
						registry.put(descriptor.getNsURI(), descriptor);
					}
				}
			}
		}
	}

	/** @return the version segment of a versioned nsURI, such as {@code 1.0.0}, or the whole nsURI if it has none */
	static String version(String nsUri) {
		String last = lastSegment(nsUri);
		return isVersion(last) ? last : nsUri;
	}

	private static String lastSegment(String nsUri) {
		int slash = nsUri.lastIndexOf('/');
		return slash < 0 ? nsUri : nsUri.substring(slash + 1);
	}

	private static boolean isVersion(String segment) {
		return segment.matches("\\d+(\\.\\d+)*");
	}

	/** @return a negative number, zero or a positive number as version {@code a} is lower, equal or higher */
	private static int compareVersions(String a, String b) {
		String[] x = a.split("\\.");
		String[] y = b.split("\\.");
		for (int i = 0; i < Math.max(x.length, y.length); i++) {
			long p = i < x.length ? Long.parseLong(x[i]) : 0;
			long q = i < y.length ? Long.parseLong(y[i]) : 0;
			if (p != q) {
				return Long.compare(p, q);
			}
		}
		return 0;
	}

	/** @return whether no upgrader is known, so documents need not be checked */
	boolean isEmpty() {
		return upgraders().isEmpty();
	}

	/**
	 * @return the upgrade a document of {@code contentType} needs, or {@code null} if it is current or no
	 *         upgrader's evolution has it
	 */
	Upgrade find(String contentType) {
		if (contentType == null) {
			return null;
		}
		for (IModelUpgrader upgrader : upgraders()) {
			try {
				if (upgrader.needsUpgrade(contentType)) {
					return new Upgrade(upgrader, contentType, upgrader.getMostRecentContentType());
				}
			} catch (ModelEvolutionException | RuntimeException e) {
				// Not this upgrader's metamodel: Cambium throws for a content type its evolution lacks.
			}
		}
		return null;
	}

	/**
	 * EDOC-204: whether a document of {@code contentType} is newer than every version an upgrader knows.
	 * Cambium 1.0.0 does not tell a newer version from an unknown one, so this compares nsURIs: the content
	 * type is newer if it differs from an upgrader's most recent content type only in a higher version in
	 * its last segment. That relies on the convention that nsURIs end in their version (SPI-08).
	 *
	 * @return the newer version, such as {@code 3.0.0}, or {@code null}
	 */
	String newerVersion(String contentType) {
		if (contentType == null) {
			return null;
		}
		String version = lastSegment(contentType);
		if (!isVersion(version)) {
			return null;
		}
		String prefix = contentType.substring(0, contentType.length() - version.length());
		for (IModelUpgrader upgrader : upgraders()) {
			String newest = upgrader.getMostRecentContentType();
			if (newest == null || !newest.startsWith(prefix)) {
				continue;
			}
			String newestVersion = newest.substring(prefix.length());
			if (isVersion(newestVersion) && compareVersions(version, newestVersion) > 0) {
				return version;
			}
		}
		return null;
	}

	private List<IModelUpgrader> upgraders() {
		synchronized (this) {
			if (readsCambiumRegistry && !cambiumRegistryRead) {
				cambiumRegistryRead = true;
				if (EMFPlugin.IS_ECLIPSE_RUNNING) {
					EModelExtensionReader.readAll();
				}
				List<IModelUpgrader> fromRegistry = new ArrayList<>();
				for (String nsUri : List.copyOf(EModelEvolution.Registry.INSTANCE.keySet())) {
					EModelEvolution evolution = EModelEvolution.Registry.INSTANCE.getEModelEvolution(nsUri);
					if (evolution != null) {
						fromRegistry.add(new EModelEvolutionModelUpgrader(evolution));
					}
				}
				upgraders.addAll(0, fromRegistry);
			}
		}
		return upgraders;
	}
}
