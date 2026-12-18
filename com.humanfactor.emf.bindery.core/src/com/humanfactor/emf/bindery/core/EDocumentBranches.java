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
 * Branches of the repository a document is in (ON-06), from {@link EDocument#getBranches}. A branch is named by its
 * path, such as {@code MAIN} or {@code MAIN/release}.
 */
public interface EDocumentBranches {

	/** The path of the branch every repository starts with. */
	String MAIN = "MAIN";

	/** @return the path of the branch the document is on */
	String getBranch();

	/**
	 * @return the path of every branch in the repository: {@link #MAIN} first, then in path order
	 * @throws EDocumentException EDOC-602 if the server can't be reached
	 */
	List<String> getBranches(Monitor monitor) throws EDocumentException;

	/**
	 * Creates a branch under the document's branch, or under the branch {@code from} was made on. The document stays
	 * on its branch.
	 *
	 * @param name the new branch's name, without its parent's path
	 * @param from a commit of {@link EDocumentHistory#getCommits} to branch from, as it left the model, or null for
	 *             the document's branch as it is now
	 * @return the new branch's path
	 * @throws EDocumentException EDOC-107 if the document's branch already has a branch of that name; EDOC-602 if
	 *                            the server can't be reached
	 */
	String createBranch(String name, EDocumentCommit from, Monitor monitor) throws EDocumentException;

	/**
	 * Shows the document as it is on {@code branch}. Listeners hear {@code updating}, the notifications of the
	 * elements that differ, then {@code updated} (SPI-11), and the command stack is emptied.
	 *
	 * @throws IllegalStateException if the document has uncommitted changes
	 * @throws EDocumentException    EDOC-106 if the repository has no such branch; EDOC-101 if the document isn't on
	 *                               it; either leaves the document on its branch
	 */
	void switchTo(String branch, Monitor monitor) throws EDocumentException;

	/**
	 * Merges {@code branch} as it is now into the document's uncommitted changes, for the user to commit or roll
	 * back. Changes made on one branch only are taken. Where both branches changed the same feature of an element,
	 * or {@code branch} deleted an element this one changed, this branch's value is kept and the element is
	 * reported by {@link EDocument#getConflicts()} (SH-09) until it is resolved, Commit keeps this branch's value, or
	 * Rollback discards the merge. An element this branch deleted that {@code branch} changed stays deleted.
	 * Listeners hear {@code updating} and {@code updated} around it, and the command stack is emptied.
	 *
	 * @throws EDocumentException EDOC-106 if the repository has no such branch; EDOC-602 if the server can't be
	 *                            reached
	 */
	void merge(String branch, Monitor monitor) throws EDocumentException;
}
