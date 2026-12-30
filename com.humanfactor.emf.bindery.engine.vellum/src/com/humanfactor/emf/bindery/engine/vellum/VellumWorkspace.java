/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.vellum;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import com.humanfactor.emf.repository.version.Branch;
import com.humanfactor.emf.repository.clientkit.emf.workspace.EmfWorkspaceProject;
import com.humanfactor.emf.repository.clientkit.emf.workspace.KeptCopy;
import com.humanfactor.emf.repository.version.VersionId;

/**
 * The engine's local workspace (02-engines.md, Vellum engine, Local workspace): one folder per server and project,
 * and in it one for each branch but the first (ON-06), each
 * holding the document's local copy, the operations kept beside it, and a record of the version the copy holds, its
 * history, and its metamodel.
 * <p>
 * Save deletes the record, writes the copy and its operations ({@code keepWithPending}), then writes the record to a
 * temporary file moved over atomically. A Save cut off before the record is written leaves a copy with no record,
 * which Open does not use: it checks the project out instead. Unlike Vellum's {@code KeptCopies}, reading the
 * record does not remove it, because the copy holds saved changes the server hasn't received, and they must survive
 * the application stopping without a Close (Closing with unsaved changes, Offline local saves).
 */
final class VellumWorkspace {

	/** The copy's file name in a project's folder. */
	static final String COPY = "model.xmi";

	/** The record's version for a copy that was never shared: it has no version on any server. */
	static final String LOCAL = "local";

	/** The record's file name in a project's folder. */
	static final String RECORD = "model.record";

	/** The file name in a project's folder of what a merge that waits to be committed wrote. */
	static final String MERGE = "model.merge";

	/** The folder in a project's folder that holds one for each branch but the first. */
	static final String BRANCHES = "branches";

	private final Path root;

	VellumWorkspace(Path root) {
		this.root = root;
	}

	/** The local copy of {@code address}'s project and its record, as last saved, if there is one. */
	record Kept(KeptCopy copy, String nsURI) {
	}

	/**
	 * @return the local copy of {@code address}'s project as last saved, or empty if there is none
	 * @throws UncheckedIOException if the record exists and cannot be read
	 */
	Optional<Kept> find(VellumAddress address) {
		Path folder = folder(address);
		Path record = folder.resolve(RECORD);
		if (!Files.isRegularFile(record) || !Files.isRegularFile(folder.resolve(COPY))) {
			return Optional.empty();
		}
		try {
			List<String> lines = Files.readAllLines(record, StandardCharsets.UTF_8);
			String version = lines.isEmpty() ? "" : lines.get(0).strip();
			String lineage = lines.size() > 1 && !lines.get(1).isBlank() ? lines.get(1).strip() : null;
			String nsURI = lines.size() > 2 && !lines.get(2).isBlank() ? lines.get(2).strip() : null;
			if (version.isEmpty() || nsURI == null) {
				return Optional.empty();
			}
			if (LOCAL.equals(version)) {
				return Optional.of(new Kept(new KeptCopy(address.project(), null, folder.resolve(COPY), null,
						address.branch()), nsURI));
			}
			return Optional.of(new Kept(new KeptCopy(address.project(), VersionId.of(version), folder.resolve(COPY),
					lineage, address.branch()), nsURI));
		} catch (IOException e) {
			throw new UncheckedIOException("Could not read the local copy's record for " + address.toURI(), e);
		}
	}

	/**
	 * @return the branches of {@code address}'s project that have a local copy (ON-06): the first branch before the
	 *         others, which are by name
	 */
	List<String> branches(VellumAddress address) {
		VellumAddress first = address.onBranch(Branch.DEFAULT);
		List<String> branches = new ArrayList<>();
		for (VellumAddress each : branchFolders(address)) {
			if (find(each).isPresent()) {
				branches.add(each.branch());
			}
		}
		branches.sort(null);
		if (find(first).isPresent()) {
			branches.add(0, first.branch());
		}
		return branches;
	}

	/** @return the address of each branch but the first that has a folder with a record that names it */
	private List<VellumAddress> branchFolders(VellumAddress address) {
		Path parent = folder(address.onBranch(Branch.DEFAULT)).resolve(BRANCHES);
		if (!Files.isDirectory(parent)) {
			return List.of();
		}
		List<VellumAddress> found = new ArrayList<>();
		try (Stream<Path> folders = Files.list(parent)) {
			for (Path folder : (Iterable<Path>) folders::iterator) {
				Path record = folder.resolve(RECORD);
				List<String> lines = Files.isRegularFile(record) ? Files.readAllLines(record, StandardCharsets.UTF_8)
						: List.of();
				if (lines.size() > 3) {
					found.add(address.onBranch(lines.get(3)));
				}
			}
		} catch (IOException e) {
			throw new UncheckedIOException("Could not list the local copies of " + address.toURI(), e);
		}
		return found;
	}

	/**
	 * @return whether the local copy of {@code address}'s project was saved with changes the server hasn't received,
	 *         which Vellum keeps in a folder beside the copy
	 */
	boolean hasUncommitted(VellumAddress address) {
		try (Stream<Path> files = Files.list(folder(address))) {
			return files.anyMatch(file -> file.getFileName().toString().startsWith(COPY + ".pending-"));
		} catch (IOException e) {
			return true; // can't tell: treat the copy as one with changes to lose
		}
	}

	/**
	 * Removes the local copies of {@code address}'s project, one for each branch, whose document was deleted from the
	 * server (ADM-02), with the attachment content kept beside each. A copy with changes the server never got stays, as does one that can't
	 * be read or was never shared. A file that can't be removed is left, without failing: the record goes first, so
	 * what remains isn't taken for a copy.
	 */
	void removeCommitted(VellumAddress address) {
		try {
			for (VellumAddress branch : branchFolders(address)) {
				removeCopy(branch);
			}
		} catch (UncheckedIOException e) {
			// The document is gone from the server all the same.
		}
		removeCopy(address.onBranch(Branch.DEFAULT));
	}

	private void removeCopy(VellumAddress address) {
		try {
			Optional<Kept> kept = find(address);
			if (kept.isEmpty() || kept.get().copy().version() == null || hasUncommitted(address)) {
				return;
			}
			Path folder = folder(address);
			Files.delete(folder.resolve(RECORD));
			List<Path> files;
			Path branches = folder.resolve(BRANCHES); // of the first branch's folder: the copies that stay
			try (Stream<Path> walk = Files.walk(folder)) {
				files = walk.filter(file -> !file.startsWith(branches)).sorted(Comparator.reverseOrder()).toList();
			}
			for (Path file : files) {
				if (file.equals(folder)) {
					deleteIfEmpty(branches);
					deleteIfEmpty(folder);
				} else {
					Files.deleteIfExists(file);
				}
			}
		} catch (IOException | UncheckedIOException e) {
			// The document is gone from the server all the same.
		}
	}

	/**
	 * Remembers beside the local copy what a merge of another branch wrote (ON-06), until the merge is committed.
	 *
	 * @param from the version that was merged
	 */
	void keepMerge(VellumAddress address, VersionId from, Set<String> written) throws IOException {
		List<String> lines = new ArrayList<>(List.of(from.value()));
		lines.addAll(written);
		Files.write(folder(address).resolve(MERGE), lines, StandardCharsets.UTF_8);
	}

	/**
	 * @param from the version whose merge waits in the local copy
	 * @return what {@link #keepMerge} remembered of it, or nothing if that can't be told
	 */
	Set<String> keptMerge(VellumAddress address, VersionId from) {
		try {
			Path file = folder(address).resolve(MERGE);
			List<String> lines = Files.isRegularFile(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
			return lines.isEmpty() || !lines.get(0).equals(from.value()) ? Set.of()
					: new HashSet<>(lines.subList(1, lines.size()));
		} catch (IOException e) {
			return Set.of(); // a duplicate it made is then all mine, and still asked about
		}
	}

	private static void deleteIfEmpty(Path folder) throws IOException {
		try {
			Files.deleteIfExists(folder);
		} catch (DirectoryNotEmptyException e) {
			// It holds a copy that stays.
		}
	}

	/**
	 * Save: writes {@code handle}'s model and the operations it holds that the server hasn't received, then the
	 * record. A project that was never shared records {@link #LOCAL} as its version.
	 *
	 * @throws IOException          if a file could not be written
	 * @throws UncheckedIOException if Vellum could not write the copy
	 */
	void keep(VellumAddress address, EmfWorkspaceProject handle, String nsURI) throws IOException {
		Path folder = folder(address);
		Files.createDirectories(folder);
		Path record = folder.resolve(RECORD);
		Files.deleteIfExists(record);
		KeptCopy kept = handle.keepWithPending(folder.resolve(COPY));
		Path partial = folder.resolve(RECORD + ".part");
		String version = kept.version() == null ? LOCAL : kept.version().value();
		Files.writeString(partial, version + "\n" + (kept.lineage() == null ? "" : kept.lineage()) + "\n"
				+ nsURI + "\n" + address.branch() + "\n", StandardCharsets.UTF_8);
		Files.move(partial, record, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
	}

	/**
	 * @return the folder of {@code address}'s project: the server's folder, then the project's, and in it one for each
	 *         branch but the first
	 */
	Path folder(VellumAddress address) {
		Path folder = root.resolve(name(address.server())).resolve(name(address.project()));
		return address.isDefaultBranch() ? folder : folder.resolve(BRANCHES).resolve(name(address.branch()));
	}

	/** A server or project name as one folder name that no other name maps to. */
	static String name(String text) {
		StringBuilder name = new StringBuilder();
		for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
			int c = b & 0xff;
			if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-' || c == '.' && name.length() > 0) {
				name.append((char) c);
			} else {
				name.append('_').append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 15, 16));
			}
		}
		return name.toString();
	}
}
