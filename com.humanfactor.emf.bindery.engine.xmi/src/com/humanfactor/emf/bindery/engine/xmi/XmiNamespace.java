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
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.eclipse.emf.common.CommonPlugin;
import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentNamespace;

/**
 * The XMI engine's namespace (SPI-01): the file system's directory tree. {@code platform:/resource}
 * URIs are resolved to files through EMF's platform mapping, and children keep the scheme of the
 * container they were asked for.
 */
final class XmiNamespace implements EDocumentNamespace {

	private final XmiDocumentEngine engine;

	XmiNamespace(XmiDocumentEngine engine) {
		this.engine = engine;
	}

	/** @return the file system's roots, such as {@code file:/} */
	@Override
	public List<URI> getRoots() {
		List<URI> roots = new ArrayList<>();
		for (Path root : FileSystems.getDefault().getRootDirectories()) {
			roots.add(URI.createFileURI(root.toString()));
		}
		return roots;
	}

	@Override
	public List<URI> getChildren(URI container) throws EDocumentException {
		Path path = toPath(container);
		if (!Files.isDirectory(path)) {
			throw engine.diagnostic(EDocumentError.NOT_FOUND, container).toException();
		}
		List<URI> children = new ArrayList<>();
		try (Stream<Path> entries = Files.list(path)) {
			URI base = container.hasTrailingPathSeparator() ? container.trimSegments(1) : container;
			for (Path child : entries.sorted().toList()) {
				if (Files.isDirectory(child) && PartitionDescriptor.isPartitionFolderName(child.getFileName().toString())) {
					continue; // partitions, or their backup: the namespace lists the descriptor (FS-03, SPI-05)
				}
				if (Files.isDirectory(child) && XmiAttachments.isFolderName(child.getFileName().toString())) {
					continue; // a document's attachment content (FS-04)
				}
				children.add(base.appendSegment(child.getFileName().toString()));
			}
		} catch (IOException e) {
			throw engine.diagnostic(EDocumentError.UNREADABLE, container).value("detail", "the folder could not be listed")
					.cause(e).toException();
		}
		return children;
	}

	@Override
	public boolean isContainer(URI uri) throws EDocumentException {
		return Files.isDirectory(toPath(uri));
	}

	@Override
	public boolean exists(URI uri) throws EDocumentException {
		return Files.exists(toPath(uri));
	}

	private Path toPath(URI uri) throws EDocumentException {
		engine.checkAddress(uri);
		URI file = uri.isFile() ? uri : CommonPlugin.resolve(uri);
		if (!file.isFile()) {
			// platform:/resource outside a running workspace, with no URI mapping for it
			throw engine.diagnostic(EDocumentError.NOT_FOUND, uri).toException();
		}
		return Paths.get(file.toFileString());
	}
}
