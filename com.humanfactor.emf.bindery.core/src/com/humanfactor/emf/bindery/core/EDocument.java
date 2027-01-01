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

import java.time.Duration;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.edit.domain.AdapterFactoryEditingDomain;

/**
 * A persisted EMF model that a user opens, edits and saves as one unit (00-overview.md, Terminology).
 * An engine returns one from {@link EDocumentEngine#create New} or {@link EDocumentEngine#open Open};
 * the document then carries out Save, Save As..., Save On... and Close (SPI-03, SPI-09).
 * <p>
 * Code written against this interface runs unchanged on any engine. Failures throw
 * {@link EDocumentException} with a catalog code (SPI-07).
 */
public interface EDocument {

	/**
	 * Option key for New and Open: the {@link AdapterFactoryProvider} whose adapter factory the
	 * editing domain uses (SPI-06). Without it, the engine uses the global registry of item providers.
	 */
	String OPTION_ADAPTER_FACTORY_PROVIDER = "com.humanfactor.emf.bindery.core.adapterFactoryProvider";

	/**
	 * Option key for New and Open: the {@link EDocumentEditingDomainFactory} that creates the editing domain
	 * from the engine's command stack, resource set and read-only rule (SPI-06). Without it, the engine
	 * creates an {@link AdapterFactoryEditingDomain} of its own.
	 */
	String OPTION_EDITING_DOMAIN_FACTORY = "com.humanfactor.emf.bindery.core.editingDomainFactory";

	/**
	 * Option key for every action: the {@link EDocumentWarningHandler} that answers warnings partway
	 * through it (03-errors.md, Answering warnings). Without it, every warning cancels the action.
	 */
	String OPTION_WARNING_HANDLER = "com.humanfactor.emf.bindery.core.warningHandler";

	/**
	 * Option key for Open: {@link Boolean#TRUE} opens the document read-only (SPI-03). Save fails with
	 * EDOC-402, and Save As... writes a new document that is not read-only. A document that needs a Cambium
	 * upgrade opens upgraded in memory without asking (SPI-05): this is the read-only recovery of EDOC-202,
	 * which the caller takes after Cancel.
	 */
	String OPTION_READ_ONLY = "com.humanfactor.emf.bindery.core.readOnly";

	/**
	 * Option for New, Open and Save On... on shared engines (SH-07): the {@link EDocumentCredentialProvider}
	 * to ask when the server needs a sign-in.
	 */
	String OPTION_CREDENTIAL_PROVIDER = "com.humanfactor.emf.bindery.core.credentialProvider";

	/**
	 * New and Open option (ON-06): the path of the branch to open the document on, such as {@code MAIN/release},
	 * rather than on the one the repository started with. Engines without branches ignore it.
	 */
	String OPTION_BRANCH = "com.humanfactor.emf.bindery.core.branch";

	/**
	 * Save and Commit option (ON-06): the comment the commit records, a string, which
	 * {@link EDocumentCommit#comment()} returns. Engines without history ignore it.
	 */
	String OPTION_COMMIT_COMMENT = "com.humanfactor.emf.bindery.core.commitComment";

	/**
	 * Sync and Open option (OFF-01): how long Sync waits for other users who are syncing or commit first, a
	 * {@link Duration}, rather than {@link #DEFAULT_SYNC_TIMEOUT}. Given to Open, it is the document's default. With
	 * {@link Duration#ZERO}, Sync tries once. Canceling the action's monitor ends the wait sooner.
	 */
	String OPTION_SYNC_TIMEOUT = "com.humanfactor.emf.bindery.core.syncTimeout";

	/**
	 * New and Open option (SPI-11): the {@link EDocumentChangeThread} on which other users' changes come into the
	 * open document. Pass the thread that reads the model without a pause, such as the user interface's, so that no
	 * list changes while it is read. Without it, a shared engine that brings changes in by itself, such as CDO, does
	 * so on a thread of its own. Engines that bring changes in only when told to ignore it.
	 */
	String OPTION_CHANGE_THREAD = "com.humanfactor.emf.bindery.core.changeThread";

	/**
	 * New and Open option, a {@link java.io.File}: the folder in which an engine whose Save sends the changes to a
	 * server keeps those not saved yet, to restore them after a crash (EDOC-409, {@link EDocumentRecoveryHandler}). The
	 * files hold model content and aren't encrypted. Without it, or with another value, none are kept. Only CDO
	 * documents in online mode use it: other engines keep changes where they are.
	 */
	String OPTION_RECOVERY_FOLDER = "com.humanfactor.emf.bindery.core.recoveryFolder";

	/** How long Sync waits for other users unless {@link #OPTION_SYNC_TIMEOUT} says otherwise. */
	Duration DEFAULT_SYNC_TIMEOUT = Duration.ofSeconds(30);

	/** @return the document's URI (SPI-02); its scheme names the owning engine */
	URI getURI();

	/** @return the document's name for messages and titles, such as "Orders" */
	default String getDisplayName() {
		return getEngine().getDisplayName(getURI());
	}

	/** @return the engine that stores this document */
	EDocumentEngine getEngine();

	/**
	 * @return the content type (SPI-08): the nsURI, including its version, of the root element's
	 *         EPackage
	 */
	String getContentType();

	/** @return the one resource that holds the document's root element (SPI-04) */
	Resource getRootResource();

	/** @return the document's root element (SPI-04) */
	EObject getRoot();

	/**
	 * @return the editing domain (SPI-06), an {@link AdapterFactoryEditingDomain} whose command stack is an
	 *         {@link EDocumentCommandStack}, using the adapter factory from the
	 *         {@link #OPTION_ADAPTER_FACTORY_PROVIDER} option
	 */
	AdapterFactoryEditingDomain getEditingDomain();

	/**
	 * @return the editing domain's command stack (SPI-06), which tells listeners when the document's
	 *         changes are saved or made
	 */
	default EDocumentCommandStack getCommandStack() {
		return (EDocumentCommandStack) getEditingDomain().getCommandStack();
	}

	/** @return whether the document is open; after {@link #close} it is not */
	boolean isOpen();

	/** @return whether the document has changes not yet saved */
	boolean isSaveNeeded();

	/**
	 * @return whether the document was opened read-only ({@link #OPTION_READ_ONLY}): Save fails with
	 *         EDOC-402 until Save As... gives it a new URI
	 */
	boolean isReadOnly();

	/**
	 * Upgrade needed (SPI-05): whether the document as stored uses an older version of its metamodel than
	 * the upgraded model in memory. True after Open upgraded it with Cambium, until Save, Save As... or Close
	 * with {@link UnsavedChanges#SAVE} writes it at the new version; a document opened read-only stays so,
	 * because Save cannot write it. Editors show the Upgrade needed overlay while it is true (04-icons.md).
	 *
	 * @return whether the stored document still needs the upgrade written; false for engines that don't
	 *         upgrade on Open
	 */
	default boolean isUpgradeNeeded() {
		return false;
	}

	/**
	 * Whether the document has the connection to its server that it needs, as far as its engine last heard, without
	 * asking the server. An online CDO document without one stays open with its uncommitted changes; what needs the
	 * server, such as Save, fails with EDOC-602 until the connection is back (02-engines.md, CDO engine, Connection
	 * lost). Listeners hear {@link EDocumentListener#connectionChanged}.
	 *
	 * @return true for documents that work without a server: files, and local copies
	 */
	default boolean isConnected() {
		return true;
	}

	/**
	 * @return the document's attachments (FS-04), which create attachment values and read their content
	 */
	EDocumentAttachments getAttachments();

	/** Save (SPI-03): stores the document's changes where it already lives. */
	void save(Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * Save As... (SPI-03): stores the document under a new URI on the same engine, and the document
	 * takes that URI. To store it on another engine, use {@link #saveOn}.
	 */
	void saveAs(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * Save On... (SPI-09): stores the document on the engine that owns {@code uri}'s scheme, under that
	 * URI, and returns the document there. Then this document closes, discarding its changes, which the
	 * new document has; as after Save As..., an editor goes on with the new document. If Save On... fails,
	 * this document stays open as it was. If it succeeds but this document cannot close, it stays open.
	 */
	EDocument saveOn(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * @return what this document holds beyond its model and attachments, which Save On... (SPI-09) leaves
	 *         behind and asks about first (EDOC-801), such as the version history of a shared document. None by
	 *         default.
	 */
	default Set<EDocumentFeature> getFeatures() {
		return Set.of();
	}

	/**
	 * Close (SPI-03). If the document has unsaved changes, {@code unsavedChanges} says what to do with
	 * them, as 02-engines.md, Closing with unsaved changes, describes for each engine. If saving fails or
	 * a warning is cancelled, the document stays open with its changes and this throws.
	 */
	void close(UnsavedChanges unsavedChanges, Map<String, ?> options, Monitor monitor) throws EDocumentException;

	/**
	 * Adds a listener told when this document is saved, closed, updated or committed (SPI-11). Adding one
	 * already added does nothing.
	 */
	void addListener(EDocumentListener listener);

	/** Removes a listener added with {@link #addListener}, if it is there. */
	void removeListener(EDocumentListener listener);

	/**
	 * Element state (SH-08): whether {@code object} is new, changed, in conflict or not yet loaded, for
	 * editors' element overlays.
	 *
	 * @return the state, or null if this engine doesn't track sharing, as XMI doesn't, or {@code object}
	 *         is not in this document
	 */
	default EDocumentObjectState getObjectState(EObject object) {
		return null;
	}

	/**
	 * Element locks (ON-10): who holds a lock on each element, and taking and releasing the user's own.
	 *
	 * @return the locks, or null if this engine has none, as XMI doesn't
	 */
	default EDocumentLocks getLocks() {
		return null;
	}

	/**
	 * Share, Commit, Update and Sync (OFF-01), the same on every engine with a server.
	 *
	 * @return the actions, or null if this engine has no server, as XMI doesn't
	 */
	default EDocumentSynchronization getSynchronization() {
		return null;
	}

	/**
	 * Conflicts (SH-09): the elements in conflict, with my values and theirs, and resolving them.
	 *
	 * @return the conflicts, or null if this engine doesn't share, as XMI doesn't
	 */
	default EDocumentConflicts getConflicts() {
		return null;
	}

	/**
	 * @return the document's past commits (ON-06), or null for engines without history and for a server that keeps
	 *         none
	 */
	default EDocumentHistory getHistory() {
		return null;
	}

	/**
	 * @return queries run on the server (ON-05), or null for engines without them and for a document showing an
	 *         upgraded copy (SPI-05)
	 */
	default EDocumentQueries getQueries() {
		return null;
	}

	/**
	 * @return the branches of the document's repository (ON-06), or null for engines without branches and for a
	 *         server that keeps none
	 */
	default EDocumentBranches getBranches() {
		return null;
	}

	/** The user's choice for unsaved changes on Close; Cancel means Close is never called. */
	enum UnsavedChanges {
		/** Save the changes, then close. */
		SAVE,
		/** Discard the changes, then close. */
		DISCARD
	}
}
