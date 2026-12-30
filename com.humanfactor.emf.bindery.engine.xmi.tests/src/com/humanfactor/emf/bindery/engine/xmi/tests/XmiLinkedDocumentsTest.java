/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.xmi.tests;

import static com.humanfactor.emf.bindery.engine.xmi.tests.XmiPartitioningTest.sections;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.edit.command.SetCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentDiagnostic;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler.LinkedDocument;
import com.humanfactor.emf.bindery.core.EDocumentLinks;

/** Links to and from partitioned documents (FS-03) when a document is stored on a shared engine (DIR-05). */
class XmiLinkedDocumentsTest {

	@TempDir
	Path dir;
	/** Its model and engines. */
	private final XmiPartitioningTest shelves = new XmiPartitioningTest();

	private static final EDocumentLinks.Project PROJECT = new EDocumentLinks.Project() {

		@Override
		public String getName() {
			return "test";
		}

		@Override
		public EObject find(EObject element) {
			return null;
		}

		@Override
		public List<String> getPath() {
			return List.of("Main");
		}

		@Override
		public URI getAddress(List<String> path) {
			return URI.createURI("test://server/" + String.join("/", path));
		}
	};

	private List<LinkedDocument> asked;

	/** Two partitioned documents; Main's favorite is a section of Other, and Other's one of Main. */
	@BeforeEach
	void writeDocuments() throws Exception {
		asked = new ArrayList<>();
		XmiPartitioningTest.registerTestModel();
		shelves.dir = dir;
		shelves.setUp();
		EDocument main = shelves.engines.create(shelves.uri("Main.shelf"), shelves.newShelf("Main", 2), null, null);
		EDocument other = shelves.engines.create(shelves.uri("Other.shelf"), shelves.newShelf("Other", 3), null, null);
		favor(main, sections(other.getRoot()).get(1));
		favor(other, sections(main.getRoot()).get(0));
		main.save(null, null);
		other.save(null, null);
		main.close(EDocument.UnsavedChanges.DISCARD, null, null);
		other.close(EDocument.UnsavedChanges.DISCARD, null, null);
	}

	private void favor(EDocument document, EObject section) {
		shelves.execute(document, SetCommand.create(document.getEditingDomain(), document.getRoot(),
				XmiPartitioningTest.favorite, section));
	}

	private EDocumentLinks.Copy copy(EDocument main, EDocumentLinkHandler.Decision decision) throws Exception {
		EDocumentLinkHandler handler = (question, documents) -> {
			asked = documents;
			documents.forEach(document -> assertTrue(
					decision != EDocumentLinkHandler.Decision.ADD || document.canBeAdded(), document.problem()));
			return decision;
		};
		return new EDocumentLinks(shelves.engines, PROJECT, main.getRoot(),
				Map.of(EDocumentLinkHandler.OPTION_LINK_HANDLER, handler)).copy(
						EDocumentDiagnostic.of(EDocumentError.LINKED_DOCUMENTS).document(main.getURI(), "Main").engine("xmi"));
	}

	@Test
	void dir05_anOpenPartitionedDocumentIsCopiedWhole() throws Exception {
		EDocument main = shelves.engines.open(shelves.uri("Main.shelf"), null, null);
		shelves.engines.open(shelves.uri("Other.shelf"), null, null);

		EDocumentLinks.Copy copy = copy(main, EDocumentLinkHandler.Decision.ADD);

		assertEquals(List.of(shelves.uri("Other.shelf")), asked.stream().map(LinkedDocument::source).toList());
		assertEquals(1, copy.added().size());
		EObject other = copy.added().get(0).root();
		assertEquals("Other", other.eGet(XmiPartitioningTest.shelfName));
		assertEquals(3, sections(other).size());
		assertNotSame(main.getRoot(), copy.root());
		assertEquals(sections(other).get(1), copy.root().eGet(XmiPartitioningTest.favorite));
		assertEquals(sections(copy.root()).get(0), other.eGet(XmiPartitioningTest.favorite), "and back");
	}

	@Test
	void dir05_aClosedPartitionedDocumentIsNotCopiedInPart() throws Exception {
		EDocument main = shelves.engines.open(shelves.uri("Main.shelf"), null, null);

		EDocumentLinks.Copy copy = copy(main, EDocumentLinkHandler.Decision.LEAVE_OUT);

		assertEquals(List.of(shelves.uri("Other.shelf")), asked.stream().map(LinkedDocument::source).toList());
		assertNull(asked.get(0).target());
		assertTrue(asked.get(0).problem().contains("stored in several files"), asked.get(0).problem());
		assertNull(copy.root().eGet(XmiPartitioningTest.favorite));
	}
}
