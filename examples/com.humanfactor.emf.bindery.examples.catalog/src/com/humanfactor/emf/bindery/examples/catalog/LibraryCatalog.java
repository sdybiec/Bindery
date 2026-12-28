/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.examples.catalog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.emf.common.util.BasicMonitor;
import org.eclipse.emf.common.util.URI;

import com.humanfactor.emf.bindery.core.EDocumentAttachment;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentReplica;
import com.humanfactor.emf.bindery.core.EDocumentReplicaChange;
import com.humanfactor.emf.bindery.core.EDocumentReplicaListener;
import com.humanfactor.emf.bindery.core.EDocumentReplicaModel;
import com.humanfactor.emf.bindery.core.EDocumentReplicas;
import com.humanfactor.emf.bindery.examples.library.Author;
import com.humanfactor.emf.bindery.examples.library.Book;
import com.humanfactor.emf.bindery.examples.library.Library;

/**
 * What the web pages show of one library, read from a replica of it (08-replicas.md). Any number of threads may ask at
 * once. It knows no engine: the library's URI decides where it comes from.
 */
public final class LibraryCatalog implements AutoCloseable {

	/** An answer as JSON, with a tag that changes when the answer does, for HTTP caching. */
	public record Page(String json, String tag) {
	}

	private record Cached(long generation, Page page) {
	}

	/** Counts the changes heard, so that a page made from an older version isn't kept. */
	private final AtomicLong generation = new AtomicLong();
	private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
	private final EDocumentReplica replica;
	private volatile Cached overview;

	/**
	 * Opens the library at {@code uri}, which loads it.
	 *
	 * @param options the credential provider, and {@link EDocumentReplicas#OPTION_FOLDER} to start again without the
	 *                server
	 */
	public LibraryCatalog(URI uri, Map<String, ?> options) throws EDocumentException {
		// docs:start open
		EDocumentEngine engine = EDocumentEngines.getDefault().getEngine(uri);
		EDocumentReplicas replicas = engine == null ? null : engine.getReplicas();
		if (replicas == null) { // XMI and CDO have none
			throw new IllegalArgumentException("Bindery has no replicas for " + uri);
		}
		replica = replicas.open(uri, options, new EDocumentReplicaListener() {
			@Override
			public void changed(EDocumentReplica changed, EDocumentReplicaChange change) {
				generation.incrementAndGet(); // drops what was made from the version before
				listeners.forEach(Runnable::run);
			}

			@Override
			public void deleted(EDocumentReplica deleted) {
				listeners.forEach(Runnable::run); // the last version can still be read
			}
		}, new BasicMonitor());
		// docs:end open
	}

	/** Runs {@code listener} after each change to the library, on the replica's thread, so it must be quick. */
	public void addListener(Runnable listener) {
		listeners.add(listener);
	}

	public void removeListener(Runnable listener) {
		listeners.remove(listener);
	}

	// docs:start cache
	/** @return the library's name and its books, made once for each version */
	public Page overview() {
		long now = generation.get(); // before reading: a change in between leaves this one out of date, not the next
		Cached cached = overview;
		if (cached == null || cached.generation() != now) {
			cached = new Cached(now, page(replica.read(LibraryCatalog::describe)));
			overview = cached;
		}
		return cached.page();
	}
	// docs:end cache

	// docs:start read
	private static Map<String, Object> describe(EDocumentReplicaModel model) {
		Map<String, Object> described = new LinkedHashMap<>();
		if (model.getRoot() instanceof Library library) { // null if a commit deleted it
			described.put("name", library.getName());
			described.put("books", library.getBooks().stream().map(book -> summarize(model, book)).toList());
		}
		return described; // text, numbers and lists: nothing of the model leaves the read
	}
	// docs:end read

	private static Map<String, Object> summarize(EDocumentReplicaModel model, Book book) {
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("id", model.getID(book));
		summary.put("title", book.getTitle());
		summary.put("year", book.getYear());
		summary.put("authors", book.getAuthors().stream().map(Author::getName).toList());
		return summary;
	}

	// docs:start element
	/** @return one book, or null if the library has none with this ID, such as one deleted since the page was made */
	public Page book(String id) {
		Map<String, Object> book = replica.read(model -> {
			if (!(model.getElement(id) instanceof Book found)) {
				return null;
			}
			Map<String, Object> details = summarize(model, found);
			details.put("summary", found.getSummary());
			EDocumentAttachment cover = found.getCover(); // its name and type, but not its content
			details.put("cover", cover == null ? null : cover.getName());
			return details;
		});
		return book == null ? null : page(book);
	}
	// docs:end element

	// docs:start status
	/** @return how current the library is, for the page to show and for monitoring */
	public Page status() {
		EDocumentException problem = replica.getProblem();
		Instant lastCurrent = replica.getLastCurrent();
		Map<String, Object> status = new LinkedHashMap<>();
		status.put("version", replica.getVersion());
		status.put("lastCurrent", lastCurrent == null ? null : lastCurrent.toString());
		status.put("problem", problem == null ? null : problem.getError().getCode());
		status.put("message", problem == null ? null : problem.getMessage());
		return page(status);
	}
	// docs:end status

	/** Stops following the library, and frees its folder. */
	@Override
	public void close() {
		replica.close();
	}

	// --- JSON ---

	private static Page page(Object value) {
		StringBuilder json = new StringBuilder();
		write(value, json);
		String text = json.toString();
		return new Page(text, tag(text));
	}

	/** A digest of the content, not the version: one version can have other content after an upgrade or a restore. */
	private static String tag(String text) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
			return '"' + HexFormat.of().formatHex(digest, 0, 16) + '"';
		} catch (NoSuchAlgorithmException absent) {
			throw new IllegalStateException("every Java runtime has SHA-256", absent);
		}
	}

	private static void write(Object value, StringBuilder json) {
		switch (value) {
		case null -> json.append("null");
		case Map<?, ?> map -> {
			String separator = "{";
			for (Map.Entry<?, ?> entry : map.entrySet()) {
				json.append(separator);
				write(entry.getKey(), json);
				json.append(':');
				write(entry.getValue(), json);
				separator = ",";
			}
			json.append(map.isEmpty() ? "{}" : "}");
		}
		case List<?> list -> {
			String separator = "[";
			for (Object each : list) {
				json.append(separator);
				write(each, json);
				separator = ",";
			}
			json.append(list.isEmpty() ? "[]" : "]");
		}
		case Number number -> json.append(number);
		default -> quote(value.toString(), json);
		}
	}

	private static void quote(String text, StringBuilder json) {
		json.append('"');
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '"' || c == '\\') {
				json.append('\\').append(c);
			} else if (c < ' ') {
				json.append(String.format("\\u%04x", (int) c));
			} else {
				json.append(c);
			}
		}
		json.append('"');
	}
}
