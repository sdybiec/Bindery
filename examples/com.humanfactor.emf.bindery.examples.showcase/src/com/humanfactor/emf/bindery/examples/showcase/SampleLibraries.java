/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.showcase;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentAttachments;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.examples.library.Author;
import com.humanfactor.emf.bindery.examples.library.Book;
import com.humanfactor.emf.bindery.examples.library.Library;
import com.humanfactor.emf.bindery.examples.library.LibraryFactory;

/**
 * Makes the showcase's sample documents with the EDocument API, as any application would: New with a model, then the
 * covers as attachments (FS-04), then Save.
 */
public final class SampleLibraries {

	/** One sample book: its title, author, year, ISBN-free, and the cover's file under {@code samples/covers/}. */
	private record Sample(String title, String author, int year, String cover, String summary) {
	}

	private static final List<Sample> CLASSICS = List.of(
			new Sample("Pride and Prejudice", "Jane Austen", 1813, "pride-and-prejudice.png",
					"Elizabeth Bennet and Mr. Darcy misjudge each other, then don't."),
			new Sample("Emma", "Jane Austen", 1815, "emma.png", "A matchmaker learns to mind her own heart."),
			new Sample("Frankenstein", "Mary Shelley", 1818, "frankenstein.png",
					"A scientist makes a creature and abandons it."),
			new Sample("Jane Eyre", "Charlotte Bront\u00eb", 1847, "jane-eyre.png",
					"A governess, a locked attic, and a choice of her own."),
			new Sample("Moby-Dick", "Herman Melville", 1851, "moby-dick.png", "A captain hunts the whale that maimed him."),
			new Sample("Middlemarch", "George Eliot", 1871, "middlemarch.png", "A provincial town, a dozen ambitions."),
			new Sample("Adventures of Huckleberry Finn", "Mark Twain", 1884, "huckleberry-finn.png",
					"Huck and Jim go down the Mississippi on a raft."),
			new Sample("Dracula", "Bram Stoker", 1897, "dracula.png", "Letters and diaries track a count to London."));

	private SampleLibraries() {
	}

	/**
	 * Creates a library of eight classics, each with its cover as an attachment, at {@code uri}, saves it, and
	 * returns it open.
	 */
	public static EDocument createClassics(EDocumentEngines engines, URI uri, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		LibraryFactory factory = LibraryFactory.eINSTANCE;
		Library library = factory.createLibrary();
		library.setName("Classics");
		Map<String, Author> authors = new HashMap<>();
		for (Sample sample : CLASSICS) {
			Book book = factory.createBook();
			book.setTitle(sample.title());
			book.setYear(sample.year());
			book.setSummary(sample.summary());
			Author author = authors.computeIfAbsent(sample.author(), name -> {
				Author created = factory.createAuthor();
				created.setName(name);
				library.getAuthors().add(created);
				return created;
			});
			book.getAuthors().add(author);
			library.getBooks().add(book);
		}
		library.setFeatured(library.getBooks().get(4));
		EDocument document = engines.create(uri, library, options, monitor);
		boolean done = false;
		try {
			EDocumentAttachments attachments = document.getAttachments();
			for (int i = 0; i < CLASSICS.size(); i++) {
				Sample sample = CLASSICS.get(i);
				try (InputStream cover = SampleLibraries.class.getResourceAsStream("/samples/covers/" + sample.cover())) {
					((Book) ((Library) document.getRoot()).getBooks().get(i))
							.setCover(attachments.create(cover, "image/png", sample.cover()));
				} catch (java.io.IOException e) {
					throw new IllegalStateException("The showcase's cover " + sample.cover() + " is missing", e);
				}
			}
			document.save(Map.of(), monitor);
			done = true;
			return document;
		} finally {
			if (!done) {
				document.close(EDocument.UnsavedChanges.DISCARD, Map.of(), monitor);
			}
		}
	}

	/**
	 * Creates a library of {@code books} generated books by {@code books / 10} authors at {@code uri}, which the XMI
	 * engine writes partitioned, one partition per book (FS-03), saves it, and returns it open.
	 */
	public static EDocument createLarge(EDocumentEngines engines, URI uri, int books, Map<String, ?> options,
			Monitor monitor) throws EDocumentException {
		LibraryFactory factory = LibraryFactory.eINSTANCE;
		Library library = factory.createLibrary();
		library.setName("Large library (" + books + " books)");
		int authorCount = Math.max(1, books / 10);
		for (int a = 0; a < authorCount; a++) {
			Author author = factory.createAuthor();
			author.setName("Author " + (a + 1));
			library.getAuthors().add(author);
		}
		for (int b = 0; b < books; b++) {
			Book book = factory.createBook();
			book.setTitle("Book " + (b + 1));
			book.setYear(1800 + b % 225);
			book.setSummary("Generated book " + (b + 1) + " of " + books + ".");
			book.getAuthors().add(library.getAuthors().get(b % authorCount));
			library.getBooks().add(book);
		}
		EDocument document = engines.create(uri, library, options, monitor);
		document.save(Map.of(), monitor);
		return document;
	}
}
