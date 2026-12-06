package com.humanfactor.bindery.engine.xmi;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.emf.common.EMFPlugin;

import com.humanfactor.emf.emodel.EModelEvolution;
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

		private static String version(String nsUri) {
			int slash = nsUri.lastIndexOf('/');
			String last = slash < 0 ? nsUri : nsUri.substring(slash + 1);
			return last.matches("\\d+(\\.\\d+)*") ? last : nsUri;
		}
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
