/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.core;

import java.util.List;

import org.eclipse.emf.common.util.Monitor;

/**
 * Branches of the repository a document is in (ON-06), from {@link EDocument#getBranches}. On CDO a branch is named by
 * its path, such as {@code MAIN} or {@code MAIN/release}. Vellum's branches have no parents, and the first is
 * {@code trunk}.
 */
public interface EDocumentBranches {

	/** The path of the branch every CDO repository starts with. {@link #getBranches} has it first, as it has Vellum's. */
	String MAIN = "MAIN";

	/** @return the path of the branch the document is on */
	String getBranch();

	/**
	 * @return the path of every branch in the repository: the one it started with first, then in path order. An engine
	 *         that {@linkplain #isKeptPerBranch() keeps a local copy of each} gives those it has a copy of when the
	 *         server can't be reached.
	 * @throws EDocumentException EDOC-602 if the server can't be reached
	 */
	List<String> getBranches(Monitor monitor) throws EDocumentException;

	/**
	 * @return whether the user has a local copy of each branch the document has been on, with its own uncommitted
	 *         changes. {@link #switchTo} then leaves them there, for when the document comes back to the branch, so an
	 *         application needn't ask about them first.
	 */
	default boolean isKeptPerBranch() {
		return false;
	}

	/**
	 * Creates a branch under the document's branch, or under the branch {@code from} was made on. The document stays
	 * on its branch. Uncommitted changes aren't in the new branch.
	 *
	 * @param name the new branch's name, without its parent's path
	 * @param from a commit of {@link EDocumentHistory#getCommits} to branch from, as it left the model, or null for
	 *             the document's branch as it is now, or as the local copy last had it from the server
	 * @return the new branch's path
	 * @throws EDocumentException EDOC-107 if the document's branch already has a branch of that name; EDOC-602 if
	 *                            the server can't be reached
	 */
	String createBranch(String name, EDocumentCommit from, Monitor monitor) throws EDocumentException;

	/**
	 * Shows the document as it is on {@code branch}. Listeners hear {@code updating}, the notifications of the
	 * elements that differ, then {@code updated} (SPI-11), and the command stack is emptied.
	 * <p>
	 * An engine that {@linkplain #isKeptPerBranch() keeps a local copy of each branch} saves the document and shows
	 * another copy instead: listeners hear {@code saved}, if there was something to save, then {@code updated}, and the
	 * document has another root resource, as after Save As....
	 *
	 * @throws IllegalStateException if the document has uncommitted changes, unless {@link #isKeptPerBranch()}
	 * @throws EDocumentException    EDOC-106 if the repository has no such branch; EDOC-101 if the document isn't on
	 *                               it; EDOC-202 if the branch is of an older version of the metamodel; each leaves the
	 *                               document on its branch
	 */
	void switchTo(String branch, Monitor monitor) throws EDocumentException;

	/**
	 * Merges {@code branch} as it is now into the document's uncommitted changes, for the user to commit or roll
	 * back. Changes made on one branch only are taken. Where both branches changed the same feature of an element,
	 * or {@code branch} deleted an element this one changed, this branch's value is kept and the element is
	 * reported by {@link EDocument#getConflicts()} (SH-09) until it is resolved, Commit keeps this branch's value, or
	 * Rollback discards the merge. An element this branch deleted that {@code branch} changed stays deleted.
	 * Listeners hear {@code updating} and {@code updated} around it, and the command stack is emptied.
	 * <p>
	 * An engine that {@linkplain #isKeptPerBranch() keeps a local copy of each branch} merges as its Update does.
	 * With conflicts it changes nothing and fails with EDOC-702, and resolving them merges. Listeners hear only
	 * {@code updated}. The merge is saved, and has to be committed even if it brought no changes, so that the next one
	 * starts after it. Only what {@code branch} did since the two last met is merged.
	 *
	 * @throws EDocumentException EDOC-106 if the repository has no such branch; EDOC-602 if the server can't be
	 *                            reached; EDOC-402 if the document is read-only; EDOC-702 on conflicts, as above;
	 *                            EDOC-709 if a merge of another branch waits to be committed
	 */
	void merge(String branch, Monitor monitor) throws EDocumentException;
}
