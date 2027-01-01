/*
 * Copyright (c) 2026 Bindery contributors.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package com.humanfactor.emf.bindery.ui.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.swt.widgets.Shell;

import com.humanfactor.emf.bindery.core.EDocument;
import com.humanfactor.emf.bindery.core.EDocumentEngine;
import com.humanfactor.emf.bindery.core.EDocumentEngines;
import com.humanfactor.emf.bindery.core.EDocumentLinkHandler;
import com.humanfactor.emf.bindery.core.EDocumentRecoveryHandler;
import com.humanfactor.emf.bindery.ui.EDocumentActions;
import com.humanfactor.emf.bindery.ui.dialogs.EDocumentDialogs;

/** The document actions as the workbench's commands run them: with dialogs, on the shared engine registry. */
public final class WorkbenchActions {

	/** The scheme of the engine New and Open use: the filesystem engine (FS-01). */
	static final String LOCAL_SCHEME = "file";

	private WorkbenchActions() {
	}

	/** @return the actions, or {@code null} if no engine is configured */
	public static EDocumentActions create(EDocumentEngines engines, Supplier<Shell> shell) {
		EDocumentEngine local = engines.findEngine(LOCAL_SCHEME).orElse(null);
		if (local == null) {
			for (String scheme : engines.getSchemes()) {
				local = engines.findEngine(scheme).orElse(null);
				if (local != null) {
					break;
				}
			}
		}
		if (local == null) {
			return null;
		}
		return new EDocumentActions(engines, local, EDocumentDialogs.locationChooser(shell),
				EDocumentDialogs.closeConfirmer(shell),
				options(shell));
	}

	/** @return the options the workbench's actions pass to the SPI: its warning dialogs and sign-in (SH-07) */
	public static Map<String, ?> options(Supplier<Shell> shell) {
		Map<String, Object> options = new HashMap<>(Map.of(EDocument.OPTION_WARNING_HANDLER,
				EDocumentDialogs.warningHandler(shell), EDocumentLinkHandler.OPTION_LINK_HANDLER,
				EDocumentDialogs.linkHandler(shell), EDocumentRecoveryHandler.OPTION_RECOVERY_HANDLER,
				EDocumentDialogs.recoveryHandler(shell), EDocument.OPTION_CREDENTIAL_PROVIDER,
				EDocumentDialogs.credentialProvider(shell)));
		RecoveryFolder.addTo(options);
		return options;
	}
}
