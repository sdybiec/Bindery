/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.resource.URIConverter;
import org.eclipse.emf.ecore.resource.URIHandler;
import org.eclipse.emf.ecore.resource.impl.URIHandlerImpl;

/**
 * Upgrades XMI files with Cambium as a document's resource set reads them (SPI-05). It is the first
 * handler of the resource set's URI converter, and reads through the handler that would otherwise
 * read the file, so the converter's URI map still applies.
 * <ul>
 * <li>The document's own file is upgraded only with the {@link XmiUpgrading.Upgrade} the user agreed to
 * before Open loaded it (EDOC-202).</li>
 * <li>A file the document references that needs an upgrade is upgraded in memory without asking, and
 * recorded: the document treats it as read-only and never writes it,
 * since it belongs to another document.</li>
 * </ul>
 */
final class UpgradingURIHandler extends URIHandlerImpl {

	/** A failed Cambium upgrade (EDOC-203), as an {@link IOException} so it reaches Open through EMF's load. */
	static final class UpgradeFailedException extends IOException {
		private static final long serialVersionUID = 1L;
		final transient XmiUpgrading.Upgrade upgrade;
		final URI uri;

		UpgradeFailedException(XmiUpgrading.Upgrade upgrade, URI uri, Throwable cause) {
			super("Upgrading " + uri + " from " + upgrade.from() + " to " + upgrade.to() + " failed", cause);
			this.upgrade = upgrade;
			this.uri = uri;
		}
	}

	private final XmiUpgrading upgrading;
	private final Supplier<URI> documentUri;
	private final Set<URI> upgradedReferences = ConcurrentHashMap.newKeySet();
	private XmiUpgrading.Upgrade agreed;
	private Monitor monitor;
	private URIConverter converter;

	/**
	 * @param documentUri the document's current URI, whose file is upgraded only with the agreed upgrade
	 */
	UpgradingURIHandler(XmiUpgrading upgrading, Supplier<URI> documentUri) {
		this.upgrading = upgrading;
		this.documentUri = documentUri;
	}

	/** Puts this handler first in {@code converter}'s handlers. */
	void install(URIConverter converter) {
		this.converter = converter;
		converter.getURIHandlers().add(0, this);
	}

	/** The upgrade the user agreed to for the document's own file, and Open's monitor for Cambium. */
	void agree(XmiUpgrading.Upgrade upgrade, Monitor openMonitor) {
		this.agreed = upgrade;
		this.monitor = openMonitor;
	}

	/** Called once Open has loaded the document: later reads report no progress to Open's monitor. */
	void loaded() {
		this.agreed = null;
		this.monitor = null;
	}

	/** @return whether {@code uri} is a referenced file that was upgraded in memory, so must not be written */
	boolean isUpgradedReference(URI uri) {
		return uri != null && converter != null && upgradedReferences.contains(converter.normalize(uri));
	}

	@Override
	public boolean canHandle(URI uri) {
		return converter != null && (uri.isFile() || uri.isPlatformResource() || uri.isArchive());
	}

	@Override
	public InputStream createInputStream(URI uri, Map<?, ?> options) throws IOException {
		URIHandler next = next(uri);
		boolean isDocument = uri.equals(converter.normalize(documentUri.get()));
		XmiUpgrading.Upgrade upgrade;
		if (isDocument) {
			upgrade = agreed;
		} else {
			upgrade = upgrading.find(RootNamespace.of(next.createInputStream(uri, options)));
		}
		InputStream in = next.createInputStream(uri, options);
		if (upgrade == null) {
			return in;
		}
		try (in) {
			// Under the file's own URI, so Cambium keeps its references to other documents as they are.
			InputStream upgraded = upgrade.upgrader().upgradeModel(in, uri, upgrade.from(), upgrade.to(),
					monitor != null ? monitor : new BasicMonitor());
			if (!isDocument) {
				upgradedReferences.add(uri);
			}
			return upgraded;
		} catch (IOException e) {
			throw e;
		} catch (Exception e) {
			throw new UpgradeFailedException(upgrade, uri, e);
		}
	}

	@Override
	public OutputStream createOutputStream(URI uri, Map<?, ?> options) throws IOException {
		return next(uri).createOutputStream(uri, options);
	}

	@Override
	public void delete(URI uri, Map<?, ?> options) throws IOException {
		next(uri).delete(uri, options);
	}

	@Override
	public Map<String, ?> contentDescription(URI uri, Map<?, ?> options) throws IOException {
		return next(uri).contentDescription(uri, options);
	}

	@Override
	public boolean exists(URI uri, Map<?, ?> options) {
		return next(uri).exists(uri, options);
	}

	@Override
	public Map<String, ?> getAttributes(URI uri, Map<?, ?> options) {
		return next(uri).getAttributes(uri, options);
	}

	@Override
	public void setAttributes(URI uri, Map<String, ?> attributes, Map<?, ?> options) throws IOException {
		next(uri).setAttributes(uri, attributes, options);
	}

	/**
	 * @return the handler that would read {@code uri} without this one: the first after this one that can. Not the
	 *         first other one: Tessera's save journal, which puts itself first while a save runs, passes reads on to
	 *         the first handler other than itself, so choosing it back would loop.
	 */
	private URIHandler next(URI uri) {
		List<URIHandler> handlers = converter.getURIHandlers();
		for (int i = handlers.indexOf(this) + 1; i < handlers.size(); i++) {
			URIHandler handler = handlers.get(i);
			if (handler.canHandle(uri)) {
				return handler;
			}
		}
		throw new IllegalStateException("No URI handler for " + uri);
	}
}
