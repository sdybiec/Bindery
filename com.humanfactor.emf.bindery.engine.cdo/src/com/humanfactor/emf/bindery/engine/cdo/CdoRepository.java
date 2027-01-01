/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.engine.cdo;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.emf.cdo.common.CDOCommonRepository;
import org.eclipse.emf.cdo.common.CDOCommonRepository.IDGenerationLocation;
import org.eclipse.emf.common.util.URI;

/**
 * What a CDO repository offers beyond online editing, as its server was set up (ON-11). An application can tell the
 * user why it has no history, for example, and an administrator which setting that needs.
 * {@link CdoDocumentEngine#getRepository} asks the server for it, and {@link CdoDocument#getRepository} has it at hand.
 *
 * @param uri         the repository's address
 * @param storeType   the kind of storage the server keeps it in, as CDO names it, such as {@code db}
 * @param audits      whether it keeps past states ({@code supportingAudits})
 * @param branches    whether it can have branches ({@code supportingBranches})
 * @param idsByClient whether clients make the object IDs ({@code idGenerationLocation} is {@code CLIENT})
 */
public record CdoRepository(URI uri, String storeType, boolean audits, boolean branches, boolean idsByClient) {

	/** Something a repository offers only if it was set up for it. */
	public enum Offer {
		/** Past commits, and opening a document as of one (ON-06): {@link CdoDocument#getHistory}. */
		HISTORY,
		/** Branches (ON-06): {@link CdoDocument#getBranches}. */
		BRANCHES,
		/** Offline mode, which also needs the engine's offline fragment (EDOC-109). */
		OFFLINE
	}

	static CdoRepository of(CdoAddress address, CDOCommonRepository info) {
		return new CdoRepository(address.repositoryURI(), info.getStoreType(), info.isSupportingAudits(),
				info.isSupportingBranches(), info.getIDGenerationLocation() == IDGenerationLocation.CLIENT);
	}

	/** @return whether the repository offers {@code offer} */
	public boolean offers(Offer offer) {
		return getMissingSettings(offer).isEmpty();
	}

	/**
	 * @return the settings the repository would need for {@code offer} and doesn't have, by the name of the property in
	 *         {@code cdo-server.xml}, with the value it needs; empty if it offers it
	 */
	public Map<String, String> getMissingSettings(Offer offer) {
		Map<String, String> missing = new LinkedHashMap<>();
		if (offer == Offer.OFFLINE && !idsByClient) {
			missing.put("idGenerationLocation", "CLIENT");
		}
		if (offer != Offer.BRANCHES && !audits) {
			missing.put("supportingAudits", "true");
		}
		if (offer != Offer.HISTORY && !branches) {
			missing.put("supportingBranches", "true");
		}
		return Collections.unmodifiableMap(missing);
	}
}
