/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.emfstore;

import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.eclipse.emf.common.util.Monitor;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.emfstore.client.ESLocalProject;
import org.eclipse.emf.emfstore.client.ESProjectRole;
import org.eclipse.emf.emfstore.client.ESRemoteProject;
import org.eclipse.emf.emfstore.client.directory.Directory;
import org.eclipse.emf.emfstore.client.util.RunESCommand;
import org.eclipse.emf.emfstore.server.exceptions.ESException;
import org.eclipse.emf.emfstore.server.exceptions.ESUnknownUserException;
import org.eclipse.emf.emfstore.server.model.ESHistoryInfo;
import org.eclipse.emf.emfstore.server.model.ESLogMessage;
import org.eclipse.emf.emfstore.server.model.query.ESHistoryQuery;
import org.eclipse.emf.emfstore.server.model.versionspec.ESPrimaryVersionSpec;
import org.eclipse.emf.emfstore.server.model.versionspec.ESVersionSpec;

import com.humanfactor.emf.bindery.core.EDocumentAdministration;
import com.humanfactor.emf.bindery.core.EDocumentDetails;
import com.humanfactor.emf.bindery.core.EDocumentError;
import com.humanfactor.emf.bindery.core.EDocumentException;
import com.humanfactor.emf.bindery.core.EDocumentWarningHandler;

/**
 * Details and deletion of documents in EMFStore projects, and access to the projects (ADM-01 to ADM-03; 02-engines.md, EMFStore engine, Administration).
 */
final class EmfStoreAdministration implements EDocumentAdministration {

	private final EmfStoreDocumentEngine engine;

	EmfStoreAdministration(EmfStoreDocumentEngine engine) {
		this.engine = engine;
	}

	/** A server and one project on it. */
	private record Found(EmfStoreDocumentEngine.Server server, ESRemoteProject project) {
	}

	/** How many versions {@link #lastChange} asks for at once. */
	private static final int VERSIONS = 50;
	private static final int MAX_REFERRERS = 5;

	@Override
	public EDocumentDetails getDetails(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		EmfStoreAddress address = engine.checkAddress(uri);
		Found found = find(address, options);
		try {
			ESPrimaryVersionSpec head = head(found, monitor);
			ESHistoryInfo info = null;
			if (!address.path().isEmpty()) {
				ESLocalProject project = engine.fetch(found.project, address, head, monitor);
				EmfStoreFolders.Item document = findDocument(EmfStoreFolders.of(project), address);
				info = document.node() == null ? null
						: lastChange(found, head, new EmfStoreVersions(project, document.root()), monitor);
			}
			if (info == null) {
				List<ESHistoryInfo> infos = history(found, head, 0, false, monitor);
				info = infos.isEmpty() ? null : infos.get(0);
			}
			ESLogMessage log = info == null ? null : info.getLogMessage();
			Date date = log == null ? null : log.getDate() != null ? log.getDate() : log.getClientDate();
			// EMFStore doesn't record the metamodel, and finding it means fetching the project.
			return new EDocumentDetails(address.toURI(), date == null ? null : date.toInstant(),
					log == null ? null : log.getAuthor(), null);
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
	}

	private static ESPrimaryVersionSpec head(Found found, Monitor monitor) throws ESException {
		return found.project.resolveVersionSpec(found.server.session, ESVersionSpec.FACTORY.createHEAD(),
				EmfStoreDocumentEngine.progress(monitor));
	}

	/** @return {@code version} and up to {@code older} versions before it, newest first */
	private static List<ESHistoryInfo> history(Found found, ESPrimaryVersionSpec version, int older, boolean withChanges,
			Monitor monitor) throws ESException {
		List<ESHistoryInfo> infos = new ArrayList<>(found.project.getHistoryInfos(found.server.session,
				ESHistoryQuery.FACTORY.rangeQuery(version, 0, older, false, false, false, withChanges),
				EmfStoreDocumentEngine.progress(monitor)));
		infos.sort((a, b) -> Integer.compare(b.getPrimarySpec().getIdentifier(), a.getPrimarySpec().getIdentifier()));
		return infos;
	}

	/** @return the newest version that changed the document (DIR-04), or null */
	private static ESHistoryInfo lastChange(Found found, ESPrimaryVersionSpec head, EmfStoreVersions versions,
			Monitor monitor) throws ESException {
		ESPrimaryVersionSpec from = head;
		while (true) {
			List<ESHistoryInfo> infos = history(found, from, VERSIONS - 1, true, monitor);
			for (ESHistoryInfo info : infos) {
				if (versions.changed(info)) {
					return info;
				}
			}
			int oldest = infos.isEmpty() ? 0 : infos.get(infos.size() - 1).getPrimarySpec().getIdentifier();
			if (oldest <= 0 || oldest >= from.getIdentifier() && infos.size() > 1) {
				return null;
			}
			from = ESVersionSpec.FACTORY.createPRIMARY(head.getBranch(), oldest - 1);
		}
	}

	/** @throws EDocumentException EDOC-101 if there is nothing at {@code address}; EDOC-102 if it is a folder */
	private EmfStoreFolders.Item findDocument(EmfStoreFolders folders, EmfStoreAddress address)
			throws EDocumentException {
		EmfStoreFolders.Item item = folders.find(address.path());
		if (item == null) {
			throw engine.diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
		}
		if (item.isFolder()) {
			throw engine.diagnostic(EDocumentError.INVALID_URI, address.toURI()).value("engine", engine.getName())
					.toException();
		}
		return item;
	}

	/**
	 * Deletes a project, if {@code uri} is its own address or that of the only document of a project without folders, or
	 * else one document, which takes a commit.
	 */
	@Override
	public void delete(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		EmfStoreAddress address = engine.checkAddress(uri);
		synchronized (engine) {
			checkClosed(address);
			Found found = find(address, options);
			ESLocalProject local = EmfStoreDocumentEngine.findLocal(address);
			boolean whole = address.path().isEmpty();
			boolean onlyLocal = false;
			if (!whole) {
				EmfStoreFolders stored = stored(found, address, monitor);
				if (stored.find(address.path()) == null && local != null
						&& EmfStoreFolders.of(local).find(address.path()) != null && local.hasUncommitedChanges()) {
					onlyLocal = true;
					findDocument(EmfStoreFolders.of(local), address);
				} else {
					whole = findDocument(stored, address).node() == null && stored.getPaths().size() == 1;
				}
			}
			if (whole) {
				checkProjectClosed(address);
			}
			EDocumentWarningHandler.confirm(options, engine.diagnostic(EDocumentError.DELETE_DOCUMENT, address.toURI())
					.value("server", address.serverName()).build());
			checkClosed(address); // the handler may have let the user open it
			if (whole) {
				checkProjectClosed(address);
				deleteProject(address, found, local, monitor);
			} else if (onlyLocal) {
				engine.deleteAdded(local, address, () -> checkReferrers(local, address), options);
			} else {
				deleteStored(address, local, options, monitor);
			}
		}
	}

	private EmfStoreFolders stored(Found found, EmfStoreAddress address, Monitor monitor) throws EDocumentException {
		try {
			return EmfStoreFolders.of(engine.fetch(found.project, address, head(found, monitor), monitor));
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
		}
	}

	private void deleteProject(EmfStoreAddress address, Found found, ESLocalProject local, Monitor monitor)
			throws EDocumentException {
		try {
			found.project.delete(found.server.session, EmfStoreDocumentEngine.progress(monitor));
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.NOT_DELETED, "administrator");
		}
		if (local != null && !local.hasUncommitedChanges()) {
			EmfStoreDocumentEngine.deleteQuietly(local);
		}
	}

	/** Deletes one document in a copy of its own, so that the commit holds nothing of the user's. */
	private void deleteStored(EmfStoreAddress address, ESLocalProject local, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		ESLocalProject copy = engine.checkOut(address, options, monitor);
		try {
			findDocument(EmfStoreFolders.of(copy), address);
			checkReferrers(copy, address);
			remove(copy, address);
			copy.commit("", null, EmfStoreDocumentEngine.progress(monitor));
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.NOT_DELETED, "write");
		} finally {
			EmfStoreDocumentEngine.deleteQuietly(copy);
		}
		if (local != null && !local.hasUncommitedChanges() && !engine.isProjectOpen(address)) {
			try {
				local.update(EmfStoreDocumentEngine.progress(monitor));
				local.save();
			} catch (ESException | RuntimeException e) {
				// the next Update brings the deletion in
			}
		}
	}

	/** Takes a document out of the local copy. */
	static void remove(ESLocalProject project, EmfStoreAddress address) {
		EmfStoreFolders.Item item = EmfStoreFolders.of(project).find(address.path());
		RunESCommand.run(() -> {
			if (item.node() == null) {
				project.getModelElements().remove(item.root());
			} else if (item.node().eContainer() instanceof Directory folder) {
				folder.getChildren().remove(item.node());
			} else {
				project.getModelElements().remove(item.node());
			}
			return null;
		});
	}

	/** @throws EDocumentException EDOC-111 if other documents link to elements of this one (DIR-03), naming them */
	private void checkReferrers(ESLocalProject project, EmfStoreAddress address) throws EDocumentException {
		EmfStoreFolders folders = EmfStoreFolders.of(project);
		EObject root = folders.find(address.path()).root();
		Set<String> names = new TreeSet<>();
		for (EmfStoreFolders.Item other : folders.getDocuments()) {
			if (other.root() != root && linksTo(other.root(), root)) {
				names.add(String.join("/", other.path()));
			}
		}
		if (names.isEmpty()) {
			return;
		}
		List<String> shown = new ArrayList<>(names);
		if (shown.size() > MAX_REFERRERS) {
			shown = new ArrayList<>(shown.subList(0, MAX_REFERRERS));
			shown.add((names.size() - MAX_REFERRERS) + " more");
		}
		String detail = shown.size() == 1 ? shown.get(0) + " refers to its elements"
				: String.join(", ", shown.subList(0, shown.size() - 1)) + " and " + shown.get(shown.size() - 1)
						+ " refer to its elements";
		throw engine.diagnostic(EDocumentError.NOT_DELETED, address.toURI()).value("detail", detail).toException();
	}

	private static boolean linksTo(EObject from, EObject root) {
		for (Iterator<EObject> all = EcoreUtil.getAllContents(List.of(from), false); all.hasNext();) {
			for (EObject target : all.next().eCrossReferences()) {
				if (EcoreUtil.isAncestor(root, target)) {
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public boolean hasAccess() {
		return true;
	}

	@Override
	public Map<String, Role> getAccess(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		EmfStoreAddress address = engine.checkAddress(uri);
		return roles(find(address, options), address, monitor);
	}

	private Map<String, Role> roles(Found found, EmfStoreAddress address, Monitor monitor) throws EDocumentException {
		try {
			Map<String, Role> roles = new TreeMap<>();
			found.project.getUserRoles(found.server.session, EmfStoreDocumentEngine.progress(monitor))
					.forEach((user, role) -> roles.put(user, switch (role) {
					case READER -> Role.READER;
					case WRITER -> Role.WRITER;
					case ADMINISTRATOR -> Role.ADMINISTRATOR;
					}));
			return roles;
		} catch (ESException | RuntimeException e) {
			throw engine.failure(e, address, EDocumentError.UNREADABLE, "administrator");
		}
	}

	@Override
	public void grant(URI uri, String user, Role role, Map<String, ?> options, Monitor monitor)
			throws EDocumentException {
		ESProjectRole theirs = switch (role) {
		case READER -> ESProjectRole.READER;
		case WRITER -> ESProjectRole.WRITER;
		case ADMINISTRATOR -> ESProjectRole.ADMINISTRATOR;
		};
		change(uri, user, role != Role.ADMINISTRATOR, options, monitor, found -> found.project
				.setUserRole(found.server.session, user, theirs, EmfStoreDocumentEngine.progress(monitor)));
	}

	@Override
	public void revoke(URI uri, String user, Map<String, ?> options, Monitor monitor) throws EDocumentException {
		change(uri, user, true, options, monitor, found -> found.project.removeUserRole(found.server.session, user,
				EmfStoreDocumentEngine.progress(monitor)));
	}

	private interface Change {
		void apply(Found found) throws ESException;
	}

	private void change(URI uri, String user, boolean lowers, Map<String, ?> options, Monitor monitor, Change change)
			throws EDocumentException {
		checkUser(user);
		EmfStoreAddress address = engine.checkAddress(uri);
		Found found = find(address, options);
		// Reading the roles also refuses anyone who isn't an administrator, so a refusal after this is about the change.
		Map<String, Role> roles = roles(found, address, monitor);
		// EMFStore's server would let a server administrator remove the last one.
		if (lowers && roles.get(user) == Role.ADMINISTRATOR
				&& roles.values().stream().filter(Role.ADMINISTRATOR::equals).count() == 1) {
			throw engine.diagnostic(EDocumentError.LAST_ADMINISTRATOR, address.toURI()).value("user", user)
					.toException();
		}
		try {
			change.apply(found);
		} catch (ESUnknownUserException e) {
			throw engine.diagnostic(EDocumentError.UNKNOWN_USER, address.toURI()).value("user", user)
					.value("server", address.serverName()).cause(e).toException();
		} catch (ESException | RuntimeException e) {
			throw notChanged(e, address, user, "server administrator");
		}
	}

	private static String checkUser(String user) {
		if (user.isBlank()) {
			throw new IllegalArgumentException("The user name is blank");
		}
		return user;
	}

	/** Like the engine's own mapping, but anything it doesn't know is EDOC-506, which names the user. */
	private EDocumentException notChanged(Exception e, EmfStoreAddress address, String user, String permission) {
		EDocumentException failure = engine.failure(e, address, EDocumentError.ACCESS_NOT_CHANGED, permission);
		if (failure.getError() != EDocumentError.ACCESS_NOT_CHANGED) {
			return failure;
		}
		return engine.diagnostic(EDocumentError.ACCESS_NOT_CHANGED, address.toURI()).value("user", user)
				.value("detail", failure.getDiagnostic().getValues().get("detail")).cause(e).toException();
	}

	private void checkClosed(EmfStoreAddress address) throws EDocumentException {
		if (engine.isOpen(address.toURI())) {
			throw engine.diagnostic(EDocumentError.ALREADY_OPEN, address.toURI()).toException();
		}
	}

	private void checkProjectClosed(EmfStoreAddress address) throws EDocumentException {
		if (engine.isProjectOpen(address)) {
			throw engine.diagnostic(EDocumentError.ALREADY_OPEN, address.toURI()).toException();
		}
	}

	private Found find(EmfStoreAddress address, Map<String, ?> options) throws EDocumentException {
		if (address.kind() == EmfStoreAddress.Kind.PROJECT) {
			EmfStoreDocumentEngine.Server server = engine.signIn(address, options);
			try {
				ESRemoteProject project = server.remoteProject(address.id());
				if (project != null) {
					return new Found(server, project);
				}
			} catch (ESException | RuntimeException e) {
				throw engine.failure(e, address, EDocumentError.UNREADABLE, "read");
			}
		}
		// A project that was never shared isn't on the server.
		throw engine.diagnostic(EDocumentError.NOT_FOUND, address.toURI()).toException();
	}
}
