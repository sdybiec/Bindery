/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.emf.common.util.URI;
import org.osgi.service.prefs.BackingStoreException;

import com.humanfactor.emf.bindery.core.EDocument;

/**
 * The documents an {@link EDocumentEditor} last opened or saved, on any engine, most recent first, for the
 * File menu (01-base-spi.md, Recent documents). It keeps {@link #MAX_ENTRIES}, by URI and display name, in
 * the bundle's preferences.
 */
public final class EDocumentRecentDocuments {

	/** How many documents the list keeps. */
	public static final int MAX_ENTRIES = 10;

	/** The preference that holds the list: one "URI, tab, display name" line per document. */
	public static final String PREFERENCE = "recentDocuments";

	/** One document in the list. */
	public record Entry(URI uri, String displayName) {
	}

	/** Where the list is kept between sessions. */
	public interface Store {
		/** @return the text {@link #save} last saved, or null */
		String load();

		void save(String text);
	}

	private static EDocumentRecentDocuments defaultInstance;

	private final Store store;
	private final List<Entry> entries = new ArrayList<>();

	public EDocumentRecentDocuments(Store store) {
		this.store = store;
		read(store.load());
	}

	/** @return the workbench's list, kept in the instance preferences of {@code com.humanfactor.emf.bindery.ui} */
	public static synchronized EDocumentRecentDocuments getDefault() {
		if (defaultInstance == null) {
			IEclipsePreferences node = InstanceScope.INSTANCE.getNode("com.humanfactor.emf.bindery.ui");
			defaultInstance = new EDocumentRecentDocuments(new Store() {
				@Override
				public String load() {
					return node.get(PREFERENCE, null);
				}

				@Override
				public void save(String text) {
					node.put(PREFERENCE, text);
					try {
						node.flush();
					} catch (BackingStoreException e) {
						// Kept for this session; written with the workbench's other preferences on exit.
					}
				}
			});
		}
		return defaultInstance;
	}

	/** @return the documents, most recent first */
	public synchronized List<Entry> getEntries() {
		return List.copyOf(entries);
	}

	/** Puts {@code document} first, by its URI and display name. */
	public void add(EDocument document) {
		add(document.getURI(), document.getDisplayName());
	}

	/** Puts the document at {@code uri} first; the list keeps {@link #MAX_ENTRIES}. */
	public synchronized void add(URI uri, String displayName) {
		entries.removeIf(entry -> entry.uri().equals(uri));
		entries.add(0, new Entry(uri, oneLine(displayName == null ? uri.lastSegment() : displayName)));
		while (entries.size() > MAX_ENTRIES) {
			entries.remove(entries.size() - 1);
		}
		write();
	}

	/** Takes the document at {@code uri} off the list, such as after EDOC-101. */
	public synchronized void remove(URI uri) {
		if (entries.removeIf(entry -> entry.uri().equals(uri))) {
			write();
		}
	}

	private void read(String text) {
		if (text == null) {
			return;
		}
		for (String line : text.split("\n")) {
			int tab = line.indexOf('\t');
			if (tab > 0 && entries.size() < MAX_ENTRIES) {
				try {
					entries.add(new Entry(URI.createURI(line.substring(0, tab)), line.substring(tab + 1)));
				} catch (IllegalArgumentException e) {
					// A damaged line is dropped.
				}
			}
		}
	}

	private void write() {
		StringBuilder text = new StringBuilder();
		for (Entry entry : entries) {
			text.append(entry.uri()).append('\t').append(entry.displayName()).append('\n');
		}
		store.save(text.toString());
	}

	private static String oneLine(String name) {
		return name == null ? "" : name.replaceAll("[\\t\\r\\n]+", " ");
	}
}
